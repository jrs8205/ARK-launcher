package org.arkikeskus.launcher.feature.home

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import com.google.common.truth.Truth.assertThat
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.arkikeskus.launcher.data.ShortcutPinLock
import org.arkikeskus.launcher.data.local.HomeItemEntity
import org.arkikeskus.launcher.data.local.HomeItemEntity.Companion.DOCK
import org.arkikeskus.launcher.data.local.HomeItemEntity.Companion.HOME
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowLauncherApps

/**
 * An uninstall's home-row cleanup. The removal reaches the ViewModel through a pool that also keeps
 * it for a ViewModel created later (the activity was destroyed behind Settings), so by the time it is
 * handled the app may be back — reinstalled, with a shortcut already pinned through the confirmation
 * that runs without a ViewModel. Rows go only while the app is still gone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class HomeViewModelPackageRemovalTest {
    private val context: Application = RuntimeEnvironment.getApplication()
    private val launcherApps = shadowOf(context.getSystemService(LauncherApps::class.java))

    private suspend fun ProductionWiring.homeRow(packageName: String): Long =
        dao.insert(HomeItemEntity(packageName = packageName, className = "Main", page = 0, cellX = 0, cellY = 0))

    /** The dock holding [packages] in slot order. */
    private suspend fun ProductionWiring.dockRows(vararg packages: String) {
        packages.forEachIndexed { slot, pkg ->
            dao.insert(HomeItemEntity(containerId = DOCK, packageName = pkg, className = "Main", page = 0, cellX = slot, cellY = 0))
        }
    }

    private fun installed(packageName: String) {
        launcherApps.addApplicationInfo(Process.myUserHandle(), packageName, ApplicationInfo().also { it.packageName = packageName })
    }

    @Config(shadows = [ObservedInstallChecks::class])
    @Test fun anUninstallChecksThePackageWhileAnotherPinHoldsTheLock() = runTest {
        val wiring = ProductionWiring(context, this, inMemorySettings = true)
        val vm = wiring.homeViewModel()
        try {
            wiring.homeRow("com.gone")
            whileTheMainLooperTurns {
                ShortcutPinLock.withLock {
                    ObservedInstallChecks.count.set(0)
                    launcherApps.notifyPackageRemoved("com.gone")
                    withTimeout(2_000) {
                        while (ObservedInstallChecks.count.get() == 0) delay(10)
                    }
                    assertThat(wiring.dao.getContainer(HOME)).hasSize(1)
                }
            }
            awaitUntil("the removal after the pin") { wiring.dao.getContainer(HOME).isEmpty() }
        } finally {
            wiring.clear(vm)
            wiring.close()
        }
    }

    @Config(shadows = [ObservedInstallChecks::class])
    @Test fun aPinThatFinishesWhileTheUninstallWaitsSurvivesReinstallation() = runTest {
        val wiring = ProductionWiring(context, this, inMemorySettings = true)
        val vm = wiring.homeViewModel()
        try {
            whileTheMainLooperTurns {
                ShortcutPinLock.withLock {
                    ObservedInstallChecks.count.set(0)
                    launcherApps.notifyPackageRemoved("com.gone")
                    withTimeout(2_000) {
                        while (ObservedInstallChecks.count.get() == 0) delay(10)
                    }
                    installed("com.gone")
                    wiring.homeRow("com.gone")
                }
            }
            awaitUntil("a fresh install check after the pin") { ObservedInstallChecks.count.get() >= 2 }
            assertThat(wiring.dao.getContainer(HOME).map { it.packageName }).containsExactly("com.gone")
        } finally {
            wiring.clear(vm)
            wiring.close()
        }
    }

    @Test fun aRemovalHandledAfterTheAppCameBackKeepsItsRows() = runTest {
        val wiring = ProductionWiring(context, this)
        try {
            // Uninstalled while no ViewModel exists: the removal pools.
            launcherApps.notifyPackageRemoved("com.chat")
            shadowOf(Looper.getMainLooper()).idle()
            // Reinstalled, and a shortcut of it pinned on home through the confirmation.
            installed("com.chat")
            val row = wiring.homeRow("com.chat")

            val viewModel = wiring.homeViewModel()
            settle()

            assertThat(wiring.dao.getContainer(HOME).map { it.id }).containsExactly(row)
            wiring.clear(viewModel)
        } finally {
            wiring.close()
        }
    }

    @Test fun aRemovalOfAnAppStillGoneDropsItsRows() = runTest {
        val wiring = ProductionWiring(context, this)
        try {
            launcherApps.notifyPackageRemoved("com.gone")
            shadowOf(Looper.getMainLooper()).idle()
            wiring.homeRow("com.gone")

            val viewModel = wiring.homeViewModel()
            awaitUntil("the rows gone") { wiring.dao.getContainer(HOME).isEmpty() }

            wiring.clear(viewModel)
        } finally {
            wiring.close()
        }
    }

    /** The dock kept a row whose app is gone: it showed an empty slot, the user filled it, and when
     *  the app came back the dock ran past the column cap and the last icon fell off the dock (and
     *  off home). A dock row goes with the home rows while the app is still gone; the slots close. */
    @Test fun aRemovalOfAnAppStillGoneDropsItsDockRow() = runTest {
        val wiring = ProductionWiring(context, this)
        try {
            wiring.dockRows("com.a", "com.b", "com.gone", "com.c")
            launcherApps.notifyPackageRemoved("com.gone")
            shadowOf(Looper.getMainLooper()).idle()

            val viewModel = wiring.homeViewModel()
            awaitUntil("the dock row gone") {
                wiring.dao.getContainerOrdered(DOCK).map { it.packageName to it.cellX } == listOf("com.a" to 0, "com.b" to 1, "com.c" to 2)
            }

            wiring.clear(viewModel)
        } finally {
            wiring.close()
        }
    }

    @Test fun aRemovalHandledAfterTheAppCameBackKeepsItsDockRow() = runTest {
        val wiring = ProductionWiring(context, this)
        try {
            wiring.dockRows("com.a", "com.chat")
            launcherApps.notifyPackageRemoved("com.chat")
            shadowOf(Looper.getMainLooper()).idle()
            installed("com.chat")

            val viewModel = wiring.homeViewModel()
            settle()

            assertThat(wiring.dao.getContainerOrdered(DOCK).map { it.packageName }).containsExactly("com.a", "com.chat").inOrder()
            wiring.clear(viewModel)
        } finally {
            wiring.close()
        }
    }

    /** Lets the ViewModel's collectors run through their storage reads and main-looper hops. */
    private fun settle() {
        repeat(20) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    private suspend fun awaitUntil(what: String, done: suspend () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!done()) {
            check(System.currentTimeMillis() < deadline) { "Timed out waiting for $what" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }
}

@Implements(LauncherApps::class)
class ObservedInstallChecks : ShadowLauncherApps() {
    companion object { val count = AtomicInteger() }

    @Implementation
    override fun getApplicationInfo(pkg: String, flags: Int, user: UserHandle): ApplicationInfo {
        return try {
            super.getApplicationInfo(pkg, flags, user)
        } finally {
            if (pkg == "com.gone" && flags == 0) count.incrementAndGet()
        }
    }
}
