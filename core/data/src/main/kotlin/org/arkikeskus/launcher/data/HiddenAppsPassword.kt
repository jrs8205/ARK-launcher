package org.arkikeskus.launcher.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class PasswordStatus(val ready: Boolean = false, val set: Boolean = false, val revision: Long = 0)

interface PasswordCheck {
    val state: StateFlow<PasswordStatus>
    suspend fun load()
    suspend fun matches(text: String): Boolean
}

private const val PASSWORD_ROUNDS = 40_000

/** One device-local verifier. The settings file and the backup codec never see it. */
@Singleton
class HiddenAppsPassword @Inject constructor(@ApplicationContext private val context: Context) : PasswordCheck {
    private val status = MutableStateFlow(PasswordStatus())
    override val state = status.asStateFlow()
    private val lock = Mutex()
    private val writes = Mutex()
    private var record: Record? = null

    private class Record(val rounds: Int, val salt: ByteArray, val hash: ByteArray) {
        fun encode(): ByteArray = ByteBuffer.allocate(56).putInt(1).putInt(rounds).put(salt).put(hash).array()
    }

    // Called under the same lock as the atomic replacement. No active writer owns these files.
    private fun recordFile(): File {
        val directory = context.noBackupFilesDir
        directory.listFiles { _, name -> name.startsWith("drawer") && name.endsWith(".tmp") }
            ?.forEach { if (it.isFile) it.delete() }
        return File(directory, "drawer-password")
    }

    private fun read(): Record? {
        val file = recordFile()
        val path = file.toPath()
        if (Files.notExists(path)) return null
        if (!Files.isRegularFile(path)) throw IOException()
        fun invalid(): Record? {
            Files.deleteIfExists(path)
            return null
        }
        if (Files.size(path) != 56L) return invalid()
        val contents = file.readBytes()
        if (contents.size != 56) return invalid()
        val bytes = ByteBuffer.wrap(contents)
        if (bytes.int != 1) return invalid()
        val rounds = bytes.int
        if (rounds !in 1..1_000_000) return invalid()
        return Record(rounds, ByteArray(16).also { bytes.get(it) }, ByteArray(32).also { bytes.get(it) })
    }

    override suspend fun load() {
        if (status.value.ready) return
        writes.withLock { loadIfNeeded() }
    }

    private suspend fun loadIfNeeded() {
        if (status.value.ready) return
        withContext(Dispatchers.IO) {
            lock.withLock {
                try {
                    record = read()
                    status.value = status.value.copy(ready = true, set = record != null)
                } catch (_: IOException) {
                    // Hold searches until the next opening can read the file or a write succeeds.
                    status.value = status.value.copy(set = true)
                }
            }
        }
    }

    private fun derive(text: String, salt: ByteArray, rounds: Int): ByteArray {
        val spec = PBEKeySpec(text.toCharArray(), salt, rounds, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    override suspend fun matches(text: String): Boolean {
        load()
        return withContext(Dispatchers.Default) {
            lock.withLock {
                val current = record ?: return@withLock false
                MessageDigest.isEqual(current.hash, derive(text.trim(), current.salt, current.rounds))
            }
        }
    }

    suspend fun replace(text: String?) = writes.withLock {
        val next = text?.trim()
        require(next == null || next.codePointCount(0, next.length) in 4..64)
        loadIfNeeded()
        // Invalidate a running comparison before waiting for its lock.
        val before = status.value
        status.value = before.copy(ready = false, revision = before.revision + 1)
        try {
            withContext(Dispatchers.IO) {
                lock.withLock {
                    val path = recordFile().toPath()
                    record = if (next == null) {
                        Files.deleteIfExists(path)
                        null
                    } else {
                        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
                        val fresh = Record(PASSWORD_ROUNDS, salt, derive(next, salt, PASSWORD_ROUNDS))
                        val temp = Files.createTempFile(path.parent, "drawer", ".tmp")
                        try {
                            FileOutputStream(temp.toFile()).use { output ->
                                output.write(fresh.encode())
                                output.fd.sync()
                            }
                            Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                        } finally {
                            Files.deleteIfExists(temp)
                        }
                        fresh
                    }
                    status.value = PasswordStatus(ready = true, set = record != null, revision = before.revision + 1)
                }
            }
        } finally {
            if (!status.value.ready) status.value = before.copy(revision = before.revision + 1)
        }
    }
}
