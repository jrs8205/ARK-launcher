package org.arkikeskus.launcher.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.CancellationException
import org.arkikeskus.launcher.data.local.HomeItemDao
import org.arkikeskus.launcher.data.local.HomeItemEntity
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest

/** Disposable, device-local artwork. Call on IO. Readers only open the committed file. */
class ShortcutCopies(private val context: Context) {
    data class Copy(val label: String, val picture: Bitmap)

    private val directory get() = File(context.noBackupFilesDir, "shortcut-copies")

    private fun name(row: HomeItemEntity): String {
        val key = "${row.userSerial}:${row.packageName}:${row.shortcutId}"
        return digest(key.toByteArray()).toHexString() + ".pin"
    }

    private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)

    // Bound the file before allocating, then the image before decoding. A truncated image can
    // otherwise decode successfully as a partially blank bitmap.
    fun read(row: HomeItemEntity): Copy? = try {
        val file = File(directory, name(row))
        val checksum = ByteArray(32)
        val bytes = synchronized(fileAccess) {
            val length = file.length()
            if (length !in 33L..MAX_BYTES) return null
            val contents = ByteArray(length.toInt() - checksum.size)
            DataInputStream(file.inputStream()).use { stream ->
                stream.readFully(contents)
                stream.readFully(checksum)
                if (stream.read() != -1) return null
            }
            contents
        }
        if (!digest(bytes).contentEquals(checksum)) return null
        val data = DataInputStream(ByteArrayInputStream(bytes))
        val label = data.readUTF()
        val count = data.readInt()
        if (count <= 0 || count != data.available()) return null
        val offset = bytes.size - count
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, offset, count, bounds)
        if (bounds.outWidth != SIDE || bounds.outHeight != SIDE) return null
        BitmapFactory.decodeByteArray(bytes, offset, count)?.let { Copy(label, it) }
    } catch (_: Exception) {
        null
    }

    internal suspend fun save(dao: HomeItemDao, row: HomeItemEntity, label: String, picture: Bitmap, current: () -> Boolean) {
        try {
            if (picture.width != SIDE || picture.height != SIDE || !current()) return
            val old = read(row)
            if (old?.label == label && old.picture.sameAs(picture)) return
            val png = ByteArrayOutputStream()
            if (!picture.compress(Bitmap.CompressFormat.PNG, 100, png)) return
            val buffer = ByteArrayOutputStream()
            DataOutputStream(buffer).apply {
                writeUTF(label)
                writeInt(png.size())
                png.writeTo(this)
            }
            if (buffer.size() + 32 > MAX_BYTES) return
            val bytes = buffer.toByteArray()
            val checksum = digest(bytes)
            ShortcutPinLock.withLock {
                // A delete, restore or new publication may have won while the PNG was encoding.
                if (!current() || dao.validShortcutRows().none {
                        it.id == row.id && it.packageName == row.packageName &&
                            it.userSerial == row.userSerial && it.shortcutId == row.shortcutId
                    }) return@withLock
                val target = File(directory, name(row))
                directory.mkdirs()
                val staged = File(directory, target.name + ".new")
                try {
                    staged.outputStream().use {
                        it.write(bytes)
                        it.write(checksum)
                        it.fd.sync()
                    }
                    if (current()) Files.move(staged.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
                } finally {
                    staged.delete()
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The next live answer can rebuild a copy, including after a full disk.
        }
    }

    /** Under the pin lock, after the row transaction committed. Never infer an empty layout on failure. */
    internal suspend fun prune(dao: HomeItemDao, resolver: AppRowResolver) {
        try {
            val files = directory.listFiles() ?: return
            val allowed = mutableMapOf<Long, Boolean>()
            val keep = dao.validShortcutRows().filter {
                allowed.getOrPut(it.userSerial) { resolver.mayKeepShortcut(it.userSerial) != false }
            }.mapTo(HashSet(), ::name)
            for (file in files) if (file.name !in keep) synchronized(fileAccess) { file.delete() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Retry on the next launch.
        }
    }

    private companion object {
        // An open stream can prevent deletion. Restore and home share the directory across instances.
        // Hold this only for file access, never for a database query or picture decoding.
        val fileAccess = Any()
        const val SIDE = 168
        const val MAX_BYTES = 256L * 1024
    }
}
