package org.arkikeskus.launcher.data

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Serialises every change to the system's pinned-shortcut sets together with the home rows that
 * mirror them. `LauncherApps.pinShortcuts` replaces a package's whole set, so a pin, an unpin and a
 * restore's re-pin that interleave can each overwrite another's result — a shortcut pinned during
 * a restore stayed on home with its system pin gone.
 */
object ShortcutPinLock {
    private val mutex = Mutex()

    @Volatile private var generation = 0L

    suspend fun <T> withLock(block: suspend () -> T): T = mutex.withLock { change(block) }

    /** Check without holding up pins. If another pin or restore finished in the meantime, its
     * publisher may have been reinstalled: ask again before committing the removal. */
    suspend fun withLockIf(needed: () -> Boolean, block: suspend () -> Unit) {
        while (true) {
            val before = generation
            if (!needed()) return
            mutex.withLock {
                if (before == generation) {
                    change(block)
                    return
                }
            }
        }
    }

    private suspend fun <T> change(block: suspend () -> T): T = try {
        block()
    } finally {
        generation++
    }
}
