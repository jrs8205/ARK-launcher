package org.arkikeskus.launcher.feature.home

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.arkikeskus.launcher.data.ShortcutIconKey
import org.arkikeskus.launcher.data.ShortcutPinLock
import org.arkikeskus.launcher.data.local.HomeItemEntity
import org.arkikeskus.launcher.data.local.HomeItemEntity.Companion.HOME
import org.arkikeskus.launcher.model.CustomIcon
import org.arkikeskus.launcher.ui.AppShortcuts
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowLauncherApps

@Implements(LauncherApps::class)
class HomePinRequests : ShadowLauncherApps() {
    companion object { var last: List<String>? = null }

    @Implementation
    override fun getShortcuts(query: LauncherApps.ShortcutQuery, user: UserHandle): List<ShortcutInfo> = emptyList()

    @Implementation
    override fun pinShortcuts(pkg: String, ids: List<String>, user: UserHandle) { last = ids.toList() }
}

/**
 * Issue #23: the icon picked for a pinned shortcut goes with the shortcut's last copy in the same piece of
 * work as the row. Cleared after it, a restore queued behind the removal could re-file the shortcut with its
 * icon first and then lose the icon to the late clearing.
 *
 * The removal takes its profile's hold and then the pin lock, as a restore does, and the icon is cleared under
 * both. The test's "next one" is such a restore: it asks for the hold while the removal has it. The hold is
 * fair, so it runs right after the removal's whole work, and no moment has to be guessed. (What this cannot
 * tell apart is a clearing made under the hold but after the pin lock: nobody who takes both could come
 * between the two.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class HomeViewModelShortcutIconLockTest {
    private val context: Application = RuntimeEnvironment.getApplication()
    private val pack = CustomIcon.FromPack("com.example.pack", "octocat")

    @Config(shadows = [HomePinRequests::class])
    @Test fun dockRemovalKeepsAnotherProfilesPinAndOnlyItsChosenIcon() {
        val wiring = ProductionWiring(context, TestScope(), inMemorySettings = true)
        val vm = whileTheMainLooperTurns { wiring.homeViewModel() }
        try {
            wiring.allowShortcutQueries()
            whileTheMainLooperTurns {
                val dock = HomeItemEntity.DOCK
                val row = HomeItemEntity(containerId = dock, packageName = context.packageName,
                    shortcutId = "last", page = 0, cellX = 0, cellY = 0)
                val first = wiring.dao.insert(row)
                val second = wiring.dao.insert(row.copy(shortcutId = "shared", cellX = 1))
                wiring.homeLayoutRepository.inProfile(2) { wiring.dao.insert(row.copy(shortcutId = "shared")) }
                val last = ShortcutIconKey.of(context.packageName, "last", 0)
                val shared = ShortcutIconKey.of(context.packageName, "shared", 0)
                wiring.settingsRepository.editShortcut(last, pack, "Last", true)
                wiring.settingsRepository.editShortcut(shared, pack, "Shared", true)
                HomePinRequests.last = null
                vm.removeFolderShortcut(first, dock, 1).join()
                assertThat(wiring.dao.getById(second)!!.cellX).isEqualTo(0)
                vm.removeFolderShortcut(second, dock, 1).join()
                assertThat(HomePinRequests.last).containsExactly("shared")
                assertThat(wiring.settingsRepository.shortcutIcons.first().keys).containsExactly(shared)
                assertThat(wiring.settingsRepository.shortcutLabels.first()).containsExactly(shared, "Shared")
            }
        } finally {
            wiring.clear(vm)
            wiring.close()
        }
    }


    @Test fun aRefusedIconCleanupKeepsTheShortcutRemoved() = runTest {
        val wiring = ProductionWiring(context, this)
        try {
            wiring.publishShortcut("github")
            val row = wiring.dao.insert(HomeItemEntity(packageName = context.packageName, shortcutId = "github", page = 0, cellX = 0, cellY = 0))
            val key = ShortcutIconKey.of(context.packageName, "github", 0L)
            wiring.settingsRepository.setShortcutIcon(key, pack)
            val vm = wiring.homeViewModel()
            try {
                val scratch = java.io.File(wiring.settingsOnDisk.path + ".tmp")
                check(scratch.mkdir())
                val removed = vm.removeShortcut(row, profile = 1)
                awaitUntil("the removal") { removed.isCompleted }
                assertThat(removed.isCancelled).isFalse()
                assertThat(wiring.dao.getContainer(HOME)).isEmpty()
                assertThat(wiring.settingsRepository.shortcutIcons.first()[key]).isEqualTo(pack)
            } finally {
                wiring.clear(vm)
            }
        } finally {
            wiring.close()
        }
    }

    @Test fun theIconIsClearedBeforeTheNextOneWhoTakesTheHoldAndThePinLockRuns() = runTest {
        val wiring = ProductionWiring(context, this)
        try {
            wiring.publishShortcut("github")
            val row = wiring.dao.insert(HomeItemEntity(packageName = context.packageName, shortcutId = "github", page = 0, cellX = 0, cellY = 0))
            val key = ShortcutIconKey.of(context.packageName, "github", 0L)
            wiring.settingsRepository.setShortcutIcon(key, pack)
            val viewModel = wiring.homeViewModel()

            // Someone holds the pin lock (a pin being confirmed): the removal takes its profile's hold and
            // then waits at the pin lock.
            val holding = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val holder = launch(Dispatchers.Default) { ShortcutPinLock.withLock { holding.complete(Unit); release.await() } }
            holding.await()
            // Runs on this thread up to its first wait, and the hold is free: the removal HAS its profile's
            // hold when this returns (it then reads which profile is on, and goes on to the pin lock).
            viewModel.removeShortcut(row, profile = 1)
            var rowsWhenTheNextOneRan = -1
            var iconWhenTheNextOneRan: CustomIcon? = pack
            val next = launch(Dispatchers.Default) {
                wiring.homeLayoutRepository.whileProfileStays {
                    ShortcutPinLock.withLock {
                        rowsWhenTheNextOneRan = wiring.dao.getContainer(HOME).size
                        iconWhenTheNextOneRan = wiring.settingsRepository.shortcutIcons.first()[key]
                    }
                }
            }
            release.complete(Unit)
            awaitUntil("the next one") { next.isCompleted }
            holder.join()

            // It ran after the removal (the row was gone), and found the icon gone with it.
            assertThat(rowsWhenTheNextOneRan).isEqualTo(0)
            assertThat(iconWhenTheNextOneRan).isNull()
            wiring.clear(viewModel)
        } finally {
            wiring.close()
        }
    }

    @Config(shadows = [HomePinRequests::class])
    @Test fun deletingAFolderReleasesOnlyTheIconsWithoutACopyInAnyProfile() {
        val wiring = ProductionWiring(context, TestScope(), inMemorySettings = true)
        var model: HomeViewModel? = null
        try {
            wiring.allowShortcutQueries()
            wiring.publishShortcut("one")
            wiring.publishShortcut("two")
            whileTheMainLooperTurns {
                val vm = wiring.homeViewModel()
                model = vm
                val folder = wiring.dao.insert(HomeItemEntity(folderName = "Pages", page = 0, cellX = 0, cellY = 0))
                val row = HomeItemEntity(containerId = folder, packageName = context.packageName, shortcutId = "one",
                    page = 0, cellX = 0, cellY = 0)
                wiring.dao.insert(row)
                wiring.dao.insert(row.copy(shortcutId = "two", cellX = 1))
                wiring.homeLayoutRepository.inProfile(2) { wiring.dao.insert(row.copy(containerId = HOME)) }
                val shared = ShortcutIconKey.of(context.packageName, "one", 0)
                val last = ShortcutIconKey.of(context.packageName, "two", 0)
                wiring.settingsRepository.editShortcut(shared, pack, "Shared", true)
                wiring.settingsRepository.editShortcut(last, pack, "Last", true)
                HomePinRequests.last = null
                vm.deleteFolder(folder, 1).join()
                assertThat(HomePinRequests.last).isEqualTo(listOf("one"))
                assertThat(wiring.dao.getContainerOrdered(folder)).isEmpty()
                assertThat(wiring.settingsRepository.shortcutIcons.first().keys).containsExactly(shared)
                assertThat(wiring.settingsRepository.shortcutLabels.first()).containsExactly(shared, "Shared")
            }
        } finally {
            model?.let(wiring::clear)
            wiring.close()
        }
    }

    @Config(shadows = [HomePinRequests::class])
    @Test fun pinFromHomeIncludesPagesHeldOnlyByTheLayout() {
        val wiring = ProductionWiring(context, TestScope(), inMemorySettings = true)
        val vm = whileTheMainLooperTurns { wiring.homeViewModel() }
        try {
            whileTheMainLooperTurns {
                wiring.pinOnHome("held")
                HomePinRequests.last = null
                val item = AppShortcuts.Item(context.packageName, "new", Process.myUserHandle(), 0, "New", "New", null)
                vm.pinShortcut(item, 1).join()
                assertThat(HomePinRequests.last).isEqualTo(listOf("held", "new"))
            }
        } finally {
            wiring.clear(vm)
            wiring.close()
        }
    }

    @Config(shadows = [HomePinRequests::class])
    @Test fun purgingAnEmptyLookingPageReleasesItsMissingPin() {
        val wiring = ProductionWiring(context, TestScope(), inMemorySettings = true)
        wiring.allowShortcutQueries()
        shadowOf(context.getSystemService(LauncherApps::class.java)).addApplicationInfo(
            Process.myUserHandle(), context.packageName, ApplicationInfo().apply { packageName = context.packageName },
        )
        val vm = whileTheMainLooperTurns { wiring.homeViewModel() }
        try {
            whileTheMainLooperTurns {
                vm.uiState.first { it.loaded }
                wiring.dao.insert(HomeItemEntity(packageName = context.packageName, shortcutId = "gone", page = 1, cellX = 0, cellY = 0))
                HomePinRequests.last = null
                assertThat(vm.removeEmptyPage(1, 1)).isEqualTo(0)
                assertThat(HomePinRequests.last).isEqualTo(emptyList<String>())
            }
        } finally {
            wiring.clear(vm)
            wiring.close()
        }
    }

    @Test fun aDragCannotRemoveAFolderOfUnresolvedPages() {
        val wiring = ProductionWiring(context, TestScope(), inMemorySettings = true)
        val vm = whileTheMainLooperTurns { wiring.homeViewModel() }
        try {
            whileTheMainLooperTurns {
                val folder = wiring.dao.insert(HomeItemEntity(folderName = "Pages", page = 0, cellX = 0, cellY = 0))
                val child = HomeItemEntity(containerId = folder, packageName = "browser", userSerial = 42, shortcutId = "paused", page = 0, cellX = 0, cellY = 0)
                wiring.dao.insert(child)
                wiring.dao.insert(child.copy(shortcutId = "unavailable", cellX = 1))
                vm.uiState.first { state -> state.entries.filterIsInstance<PlacedFolder>().any { it.id == folder && it.containsShortcuts && it.children.isEmpty() } }
                vm.removeFolder(folder, 1).join()
                assertThat(wiring.dao.getContainerOrdered(folder).map { it.shortcutId }).containsExactly("paused", "unavailable")
            }
        } finally {
            wiring.clear(vm)
            wiring.close()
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
