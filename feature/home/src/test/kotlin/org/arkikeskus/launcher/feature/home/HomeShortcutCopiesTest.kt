package org.arkikeskus.launcher.feature.home

import android.app.Application
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.UserHandle
import androidx.compose.ui.graphics.asAndroidBitmap
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.delay
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import org.arkikeskus.launcher.data.ProfileKind
import org.arkikeskus.launcher.data.ProfileSnapshot
import org.arkikeskus.launcher.data.ShortcutPinLock
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import org.arkikeskus.launcher.data.local.HomeItemEntity
import org.arkikeskus.launcher.data.profile.HomeProfileRepository
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowLauncherApps
import org.robolectric.util.ReflectionHelpers
import java.io.File

@Implements(LauncherApps::class)
class ShortcutAnswers : ShadowLauncherApps() {
    @Volatile var colour: Int? = Color.BLUE
    @Volatile var beforePicture: (() -> Unit)? = null
    var started: String? = null
    @Volatile var refused = false
    @Volatile var queryAnswer: (() -> List<ShortcutInfo>)? = null

    @Implementation
    override fun getShortcuts(query: LauncherApps.ShortcutQuery, user: UserHandle): List<ShortcutInfo>? {
        if (refused || !hasShortcutHostPermission()) throw SecurityException()
        return queryAnswer?.invoke() ?: super.getShortcuts(query, user)
    }

    @Implementation
    fun getShortcutIconDrawable(info: ShortcutInfo, density: Int): Drawable? {
        val picture = colour
        beforePicture?.invoke()
        return picture?.let(::ColorDrawable)
    }

    var silentPinChange = false

    @Implementation
    override fun pinShortcuts(pkg: String, ids: List<String>, user: UserHandle) {
        if (!silentPinChange) super.pinShortcuts(pkg, ids, user)
    }

    @Implementation
    override fun startShortcut(pkg: String, id: String, bounds: Rect?, options: Bundle?, user: UserHandle) {
        started = id
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, shadows = [ShortcutAnswers::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeShortcutCopiesTest {
    private val context: Application = RuntimeEnvironment.getApplication()
    private val answers = shadowOf(context.getSystemService(LauncherApps::class.java)) as ShortcutAnswers
    private val directory = File(context.noBackupFilesDir, "shortcut-copies")
    private lateinit var wiring: ProductionWiring
    private var current: HomeViewModel? = null
    private val page = HomeItemEntity(packageName = context.packageName, shortcutId = "page", page = 0, cellX = 0, cellY = 0)

    @Before fun setUp() {
        installFakeApp(context, context.packageName, "Browser")
        wiring = ProductionWiring(context, TestScope(), inMemorySettings = true)
        wiring.allowShortcutQueries()
    }

    @After fun close() {
        current?.let(wiring::clear)
        wiring.close()
    }

    private fun publish(id: String = "page", name: String = "News") {
        ReflectionHelpers.getStaticField<MutableList<ShortcutInfo>>(ShadowLauncherApps::class.java, "shortcuts")
            .removeAll { it.id == id }
        answers.addDynamicShortcut(ShortcutInfo.Builder(context, id).setShortLabel(name)
            .setIntent(Intent(Intent.ACTION_VIEW)).build())
    }

    private fun start(): HomeUiState {
        current?.let(wiring::clear)
        val vm = whileTheMainLooperTurns { wiring.homeViewModel() }
        current = vm
        return whileTheMainLooperTurns { vm.uiState.first { it.loaded } }
    }

    private fun files() = directory.listFiles().orEmpty().filter { it.name.endsWith(".pin") }
    private fun awaitCopies(count: Int) = whileTheMainLooperTurns("shortcut copies") {
        repeat(500) {
            if (files().size == count) return@whileTheMainLooperTurns
            delay(10)
        }
        assertThat(files()).hasSize(count)
    }

    private fun HomeUiState.pages() = entries.filterIsInstance<PlacedShortcut>()
    private fun PlacedShortcut.pixel() = icon!!.asAndroidBitmap().getPixel(84, 84)

    @Test fun aShortcutNameWinsInEveryPlaceEvenOverTheKeptCopy() {
        whileTheMainLooperTurns {
            wiring.dao.insert(page)
            wiring.dao.insert(page.copy(containerId = HomeItemEntity.DOCK, shortcutId = "dock"))
            val folder = wiring.dao.insert(HomeItemEntity(folderName = "Links", page = 0, cellX = 1, cellY = 0))
            wiring.dao.insert(page.copy(containerId = folder, shortcutId = "link"))
            wiring.dao.insert(page.copy(containerId = folder, shortcutId = null, cellX = 1, className = "${context.packageName}.Main"))
        }
        val ids = listOf("page", "dock", "link")
        ids.forEach { publish(it) }
        fun tiles(state: HomeUiState) = with(state) {
            listOf(pages().single(), dockEntries.filterIsInstance<DockShortcut>().single().shortcut,
                entries.filterIsInstance<PlacedFolder>().single().children.filterIsInstance<FolderChild.Shortcut>().single().shortcut)
        }
        val originals = tiles(start())
        awaitCopies(3)
        whileTheMainLooperTurns {
            for (tile in originals) wiring.settingsRepository.editShortcut(tile.iconKey, null, tile.shortcutId, true)
        }
        assertThat(tiles(start()).map { it.label }).containsExactlyElementsIn(ids).inOrder()
        answers.setHasShortcutHostPermission(false)
        assertThat(tiles(start()).map { it.label }).containsExactlyElementsIn(ids).inOrder()
        whileTheMainLooperTurns {
            current!!.editShortcut(originals.first(), null, "", 1).join()
        }
        assertThat(start().pages().single().label).isEqualTo("News")
    }

    @Test fun aLateShortcutEditCannotReviveARemovedName() {
        publish()
        whileTheMainLooperTurns { wiring.dao.insert(page) }
        val tile = start().pages().single()
        whileTheMainLooperTurns {
            val vm = current!!
            vm.editShortcut(tile, null, "Site", 1).join()
            val repo = wiring.settingsRepository
            assertThat(repo.shortcutLabels.first()).containsEntry(tile.iconKey, "Site")
            vm.removeShortcut(tile.rowId, 1).join()
            vm.editShortcut(tile, null, "Late", 1).join()
            assertThat(repo.shortcutLabels.first()).isEmpty()
        }
    }

    @Test fun afterRestartWithoutHostAccessTheGridDockAndFolderKeepThePictureAndCanLaunch() {
        whileTheMainLooperTurns {
            wiring.dao.insert(page)
            wiring.dao.insert(page.copy(containerId = HomeItemEntity.DOCK, shortcutId = "dock"))
            val folder = wiring.dao.insert(HomeItemEntity(folderName = "Links", page = 0, cellX = 1, cellY = 0))
            wiring.dao.insert(page.copy(containerId = folder, shortcutId = "link"))
            wiring.dao.insert(page.copy(containerId = folder, shortcutId = null, cellX = 1,
                className = "${context.packageName}.Main"))
        }
        listOf("page", "dock", "link").forEach { publish(it) }
        assertThat(start().pages().single().label).isEqualTo("News")
        awaitCopies(3)
        answers.setHasShortcutHostPermission(false)
        val state = start()
        assertThat(state.pages()).hasSize(1)
        val grid = state.pages().single()
        val dock = state.dockEntries.filterIsInstance<DockShortcut>().single().shortcut
        val folder = state.entries.filterIsInstance<PlacedFolder>().single()
        val child = folder.children.filterIsInstance<FolderChild.Shortcut>().single().shortcut
        for (tile in listOf(grid, dock, child)) {
            assertThat(tile.label).isEqualTo("News")
            assertThat(tile.pixel()).isEqualTo(Color.BLUE)
            current!!.launchShortcut(tile)
            assertThat(answers.started).isEqualTo(tile.shortcutId)
        }
    }

    @Test fun withoutACopyThePublisherTakesTheCellEvenWhenTheQueryThrows() {
        answers.refused = true
        whileTheMainLooperTurns { wiring.dao.insert(page) }
        val tiles = start().pages()
        assertThat(tiles).hasSize(1)
        assertThat(tiles.single().label).isEqualTo(context.packageName)
        assertThat(tiles.single().icon).isNotNull()
    }

    @Test fun aCorruptPictureFallsBackToThePublisher() {
        live()
        val file = files().single()
        file.writeBytes(file.readBytes().also { it[it.lastIndex] = (it.last() + 1).toByte() })
        answers.setHasShortcutHostPermission(false)
        val tile = start().pages().single()
        assertThat(tile.label).isEqualTo(context.packageName)
        assertThat(tile.icon).isNotNull()
    }

    private fun live(): PlacedShortcut {
        publish()
        whileTheMainLooperTurns { wiring.dao.insert(page) }
        val tile = start().pages().single()
        assertThat(tile.label).isEqualTo("News")
        awaitCopies(1)
        return tile
    }

    @Test fun secondStartDoesNotRewriteAndALiveNameWithoutAPictureKeepsTheOldPicture() {
        live()
        val file = files().single()
        assertThat(file.setLastModified(100000L)).isTrue()
        assertThat(start().pages().single().pixel()).isEqualTo(Color.BLUE)
        whileTheMainLooperTurns { current!!.awaitShortcutSaves() }
        assertThat(file.lastModified()).isEqualTo(100000L)
        answers.colour = null
        publish(name = "Stories")
        val tile = start().pages().single()
        assertThat(tile.label).isEqualTo("Stories")
        assertThat(tile.pixel()).isEqualTo(Color.BLUE)
        whileTheMainLooperTurns { current!!.awaitShortcutSaves() }
        assertThat(file.lastModified()).isNotEqualTo(100000L)
        answers.setHasShortcutHostPermission(false)
        assertThat(start().pages().single().label).isEqualTo("Stories")
    }

    @Test fun aLivePictureChangeAloneReplacesTheCopy() {
        live()
        answers.colour = Color.RED
        assertThat(start().pages().single().pixel()).isEqualTo(Color.RED)
        whileTheMainLooperTurns { current!!.awaitShortcutSaves() }
        answers.setHasShortcutHostPermission(false)
        assertThat(start().pages().single().pixel()).isEqualTo(Color.RED)
    }

    @Test fun returningWithPermissionReplacesTheStandInWithoutRestart() {
        answers.setHasShortcutHostPermission(false)
        whileTheMainLooperTurns { wiring.appRepository.refreshShortcutAccess() }
        publish()
        whileTheMainLooperTurns { wiring.dao.insert(page) }
        assertThat(start().pages()).hasSize(1)
        answers.setHasShortcutHostPermission(true)
        val vm = current!!
        vm.refreshShortcutAccess()
        whileTheMainLooperTurns { vm.uiState.first { it.pages().singleOrNull()?.label == "News" } }
        awaitCopies(1)
    }

    @Test fun givingAwayTheRoleForgetsTheDisabledStateButKeepsThePicture() {
        val info = ShortcutInfo.Builder(context, "page").setShortLabel("News")
            .setIntent(Intent(Intent.ACTION_VIEW)).build()
        val disabled = ShortcutInfo::class.java.getField("FLAG_DISABLED").getInt(null)
        ShortcutInfo::class.java.getMethod("addFlags", Int::class.javaPrimitiveType).invoke(info, disabled)
        answers.addDynamicShortcut(info)
        whileTheMainLooperTurns { wiring.dao.insert(page) }
        assertThat(start().pages().single().enabled).isFalse()
        awaitCopies(1)
        val vm = current!!
        whileTheMainLooperTurns { vm.refreshShortcutAccess().join() }
        answers.setHasShortcutHostPermission(false)
        whileTheMainLooperTurns {
            vm.refreshShortcutAccess().join()
            repeat(500) {
                if (vm.uiState.value.pages().singleOrNull()?.enabled == true) return@whileTheMainLooperTurns
                delay(10)
            }
        }
        val tile = vm.uiState.value.pages().single()
        assertThat(tile.enabled).isTrue()
        assertThat(tile.pixel()).isEqualTo(Color.BLUE)
    }

    @Test fun unlockingAProfileRechecksALivePictureWithoutRestart() {
        live()
        answers.colour = Color.RED
        wiring.profileChanges.tryEmit(Unit)
        whileTheMainLooperTurns {
            repeat(500) {
                if (current!!.uiState.value.pages().singleOrNull()?.pixel() == Color.RED) return@whileTheMainLooperTurns
                delay(10)
            }
            assertThat(current!!.uiState.value.pages().single().pixel()).isEqualTo(Color.RED)
        }
    }

    @Test fun aConfirmedLossSweepsTheRowAndTheCopy() {
        live()
        wiring.withdrawShortcut("page")
        whileTheMainLooperTurns {
            current!!.uiState.first { it.loaded && it.pages().isEmpty() }
            while (wiring.dao.getAll().any { it.shortcutId == "page" }) delay(10)
        }
        awaitCopies(0)
        answers.setHasShortcutHostPermission(false)
        assertThat(start().pages()).isEmpty()
    }

    private fun profileWithTheLastCopy(): Long {
        val tile = live()
        val copied = whileTheMainLooperTurns {
            wiring.homeProfiles.create("Work", 1) as HomeProfileRepository.Created.Done
        }
        whileTheMainLooperTurns { current!!.removeShortcut(tile.rowId, 1).join() }
        assertThat(files()).hasSize(1)
        return copied.profile.id
    }

    @Test fun onlyDeletingTheLastHomeProfileWithTheRowRemovesTheCopy() {
        val last = profileWithTheLastCopy()
        val result = whileTheMainLooperTurns { wiring.homeProfiles.delete(last) }
        assertThat(result).isEqualTo(HomeProfileRepository.Deleted.Done)
        assertThat(files()).isEmpty()
    }

    @Implements(android.graphics.BitmapFactory::class)
    class HeldDecode {
        companion object {
            @Volatile var onDecode: (() -> Unit)? = null

            @JvmStatic @Implementation
            fun decodeByteArray(
                bytes: ByteArray, offset: Int, length: Int, options: android.graphics.BitmapFactory.Options,
            ): android.graphics.Bitmap? {
                if (options.inJustDecodeBounds) onDecode?.invoke()
                return null
            }
        }
    }

    @Test @Config(shadows = [HeldDecode::class])
    fun deletingTheLastProfileDuringDecodeLeavesNoCopy() {
        val last = profileWithTheLastCopy()
        val decoding = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        whileTheMainLooperTurns("profile removal during picture decoding") {
            coroutineScope {
                HeldDecode.onDecode = {
                    decoding.complete(Unit)
                    assertThat(release.await(10, TimeUnit.SECONDS)).isTrue()
                }
                val reader = launch(kotlinx.coroutines.Dispatchers.IO) { wiring.homeLayoutRepository.shortcutCopy(page) }
                try {
                    decoding.await()
                    assertThat(wiring.homeProfiles.delete(last)).isEqualTo(HomeProfileRepository.Deleted.Done)
                    assertThat(wiring.dao.validShortcutRows()).isEmpty()
                    assertThat(files()).isEmpty()
                } finally {
                    release.countDown()
                    HeldDecode.onDecode = null
                }
                reader.join()
                assertThat(files()).isEmpty()
            }
        }
    }

    @Test fun aPausedWorkShortcutFollowsItsPublishersVisibilityButAPrivateOneNeverShows() {
        val users = shadowOf(context.getSystemService(android.os.UserManager::class.java))
        users.addUser(0, "Owner", 0)
        users.addProfile(0, 10, "Work", 0)
        users.addProfile(0, 11, "Private", 0)
        val work = UserHandle.getUserHandleForUid(10 * 100_000)
        val info = context.getSystemService(LauncherApps::class.java)
            .getActivityList(context.packageName, android.os.Process.myUserHandle()).first()
        answers.addActivity(work, info)
        answers.addApplicationInfo(work, context.packageName, info.applicationInfo)
        wiring.otherProfiles = listOf(
            org.arkikeskus.launcher.data.ProfileSnapshot(10, org.arkikeskus.launcher.data.ProfileKind.Managed, true, true),
            org.arkikeskus.launcher.data.ProfileSnapshot(11, org.arkikeskus.launcher.data.ProfileKind.Private, true, true),
        )
        wiring.profileChanges.tryEmit(Unit)
        whileTheMainLooperTurns {
            wiring.dao.insert(page.copy(userSerial = 10))
            wiring.dao.insert(page.copy(userSerial = 11, cellX = 1))
            wiring.dao.insert(page.copy(userSerial = 12, cellX = 2))
            wiring.appRepository.apps.first { apps -> apps.any { it.userSerial == 10L } }
        }
        assertThat(start().pages().map { it.userSerial }).containsExactly(10L)
        assertThat(files()).isEmpty()
    }

    @Test fun lockingDuringAnEmptyAnswerKeepsTheRowAndItsPicture() {
        val pinned = live()
        current?.let(wiring::clear)
        current = null
        val users = shadowOf(context.getSystemService(android.os.UserManager::class.java))
        answers.queryAnswer = {
            users.setUserState(android.os.Process.myUserHandle(),
                org.robolectric.shadows.ShadowUserManager.UserState.STATE_RUNNING_LOCKED)
            emptyList()
        }
        assertThat(wiring.source.missingShortcuts(context.packageName, 0, listOf("page"))).isEmpty()
        wiring.allowShortcutQueries()
        val tile = start().pages().single()
        assertThat(tile.rowId).isEqualTo(pinned.rowId)
        assertThat(tile.label).isEqualTo("News")
        assertThat(tile.pixel()).isEqualTo(Color.BLUE)
        assertThat(whileTheMainLooperTurns { wiring.dao.getAll() }.map { it.id }).contains(pinned.rowId)
        assertThat(files()).hasSize(1)
    }

    private fun cacheOf(vm: HomeViewModel) =
        ReflectionHelpers.getField<PinnedShortcutCache>(vm, "shortcutCache")

    private fun changePublisher(vm: HomeViewModel) {
        val owners = setOf(context.packageName to 0L)
        cacheOf(vm).shortcutsChanged(owners, owners)
    }

    @Test fun aPublicationDuringLookupNeverBlanksAFrame() {
        publish()
        val vm = whileTheMainLooperTurns {
            wiring.dao.insert(page)
            wiring.homeViewModel()
        }
        current = vm
        val firstLookup = CompletableDeferred<Unit>()
        val retry = CompletableDeferred<Unit>()
        val firstGate = CountDownLatch(1)
        val retryGate = CountDownLatch(1)
        val calls = AtomicInteger()
        answers.beforePicture = {
            if (calls.incrementAndGet() == 1) {
                firstLookup.complete(Unit)
                firstGate.await(10, TimeUnit.SECONDS)
            } else {
                retry.complete(Unit)
                retryGate.await(10, TimeUnit.SECONDS)
            }
        }
        whileTheMainLooperTurns("the resolved frame and its replacement") {
            coroutineScope {
                val frames = mutableListOf<HomeUiState>()
                val drawn = CompletableDeferred<Unit>()
                val replaced = CompletableDeferred<Unit>()
                val observer = launch(kotlinx.coroutines.Dispatchers.Unconfined) {
                    vm.uiState.collect { frame ->
                        if (frame.loaded) {
                            frames.add(frame)
                            drawn.complete(Unit)
                            if (frame.pages().singleOrNull()?.pixel() == Color.RED) replaced.complete(Unit)
                        }
                    }
                }
                try {
                    firstLookup.await()
                    answers.colour = Color.RED
                    changePublisher(vm)
                    firstGate.countDown()
                    drawn.await()
                    retry.await()
                    vm.awaitShortcutSaves()
                    assertThat(files()).isEmpty()
                    assertThat(frames.first().pages()).hasSize(1)
                    assertThat(frames.first().pages().single().pixel()).isEqualTo(Color.BLUE)
                    retryGate.countDown()
                    replaced.await()
                    assertThat(frames.all { it.pages().size == 1 }).isTrue()
                    assertThat(frames.last().pages().single().pixel()).isEqualTo(Color.RED)
                } finally {
                    firstGate.countDown()
                    retryGate.countDown()
                    observer.cancel()
                }
            }
        }
    }

    @Test fun firstAccessReadingIsOnlyTheBaseline() {
        val repo = wiring.appRepository
        val before = repo.shortcutAccess.value
        whileTheMainLooperTurns {
            repo.refreshShortcutAccess()
            assertThat(repo.shortcutAccess.value).isEqualTo(before)
            answers.setHasShortcutHostPermission(false)
            repo.refreshShortcutAccess()
            repo.refreshShortcutAccess()
            assertThat(repo.shortcutAccess.value).isEqualTo(before + 1)
        }
    }

    @Test fun startPrunesAfterCommit() = checkPrune(false)
    @Test fun accessChangePrunesAfterCommit() = checkPrune(true)

    private fun checkPrune(onChange: Boolean) {
        directory.mkdirs()
        answers.setHasShortcutHostPermission(false)
        whileTheMainLooperTurns {
            wiring.dao.insert(page)
            wiring.appRepository.refreshShortcutAccess()
        }
        fun watchPrune(): CompletableDeferred<Pair<Boolean, Boolean>> {
            val read = CompletableDeferred<Pair<Boolean, Boolean>>()
            wiring.onValidPins = {
                val inTransaction = Class.forName("androidx.room.RoomDatabase")
                    .getMethod("inTransaction").invoke(wiring.db) as Boolean
                val lock = ReflectionHelpers.getStaticField<kotlinx.coroutines.sync.Mutex>(
                    ShortcutPinLock::class.java, "mutex")
                read.complete(inTransaction to lock.isLocked)
            }
            return read
        }
        val initial = watchPrune()
        start()
        val state = whileTheMainLooperTurns("prune while holding the pin lock") {
            val atStart = initial.await()
            ShortcutPinLock.withLock { }
            if (!onChange) return@whileTheMainLooperTurns atStart
            val next = watchPrune()
            answers.refused = true
            answers.setHasShortcutHostPermission(true)
            current!!.refreshShortcutAccess().join()
            next.await()
        }
        assertThat(state).isEqualTo(false to true)
    }

    @Test fun rollingBackTheStartupSweepKeepsTheFile() {
        val tile = live()
        wiring.clear(current!!)
        current = null
        answers.queryAnswer = { emptyList() }
        val swept = CompletableDeferred<Unit>()
        wiring.onPinRows = { rows ->
            if (rows.isEmpty()) {
                swept.complete(Unit)
                throw CancellationException("undo the sweep before commit")
            }
        }
        current = whileTheMainLooperTurns { wiring.homeViewModel() }
        whileTheMainLooperTurns("rolled back sweep") {
            swept.await()
            ShortcutPinLock.withLock { assertThat(wiring.dao.getById(tile.rowId)).isNotNull() }
        }
        assertThat(files()).hasSize(1)
    }

    private val workProfile = ProfileSnapshot(10, ProfileKind.Managed, badged = true, paused = false)

    private fun storeWorkPage(): HomeItemEntity {
        wiring.otherProfiles = listOf(workProfile)
        return whileTheMainLooperTurns {
            val work = page.copy(userSerial = 10)
            val row = work.copy(id = wiring.dao.insert(work))
            wiring.homeLayoutRepository.saveShortcutCopy(row, "Work page", workPicture()) { true }
            assertThat(files()).hasSize(1)
            row
        }
    }

    private fun workPicture() = androidx.core.graphics.createBitmap(168, 168).apply { eraseColor(Color.MAGENTA) }

    @Test fun aFailedProfileReadKeepsTheCopyForTheNextGoodRead() {
        val work = storeWorkPage()
        answers.setHasShortcutHostPermission(false)
        wiring.profileReadFailed = true
        whileTheMainLooperTurns {
            ShortcutPinLock.withLock { wiring.homeLayoutRepository.pruneShortcutCopies() }
        }
        assertThat(files()).hasSize(1)
        assertThat(wiring.appRepository.homeShortcuts(context.packageName, 10, listOf("page"), emptyList())).isEmpty()
        wiring.profileReadFailed = false
        val users = shadowOf(context.getSystemService(android.os.UserManager::class.java))
        users.addUser(0, "Owner", 0)
        users.addProfile(0, 10, "Work", 0)
        val handle = UserHandle.getUserHandleForUid(10 * 100_000)
        users.setUserState(handle, org.robolectric.shadows.ShadowUserManager.UserState.STATE_RUNNING_UNLOCKED)
        answers.addApplicationInfo(handle, context.packageName, context.applicationInfo)
        val tile = start().pages().single()
        assertThat(tile.rowId).isEqualTo(work.id)
        assertThat(tile.label).isEqualTo("Work page")
        assertThat(tile.pixel()).isEqualTo(Color.MAGENTA)
    }

    @Test fun restoredAccessSweepsOnlyTheConfirmedLoss() {
        publish("keep", "Still here")
        answers.setHasShortcutHostPermission(false)
        val rows = whileTheMainLooperTurns {
            wiring.appRepository.refreshShortcutAccess()
            listOf(page, page.copy(cellX = 1, shortcutId = "keep")).map { item ->
                val row = item.copy(id = wiring.dao.insert(item))
                wiring.homeLayoutRepository.saveShortcutCopy(row, item.shortcutId!!, workPicture()) { true }
                row
            }
        }
        // Finish the startup sweep while access is still absent. It must not be the one
        // that sees the missing id when access returns.
        val started = CompletableDeferred<Unit>()
        wiring.onValidPins = { started.complete(Unit) }
        assertThat(start().pages()).hasSize(2)
        whileTheMainLooperTurns { started.await(); ShortcutPinLock.withLock { } }
        assertThat(files()).hasSize(2)
        wiring.onValidPins = null
        answers.setHasShortcutHostPermission(true)
        whileTheMainLooperTurns("the confirmed shortcut loss after access returns") {
            current!!.refreshShortcutAccess().join()
            current!!.uiState.first { it.pages().singleOrNull()?.label == "Still here" }
            // Saving the surviving shortcut's new label also checks the valid pins, possibly before the sweep.
            wiring.dao.observeAll().first { items -> items.none { it.id == rows.first().id } }
            ShortcutPinLock.withLock {
                assertThat(wiring.dao.getAll().map { it.id }).containsExactly(rows.last().id)
                assertThat(wiring.homeLayoutRepository.shortcutCopy(rows.first())).isNull()
                assertThat(wiring.homeLayoutRepository.shortcutCopy(rows.last())).isNotNull()
            }
        }
    }

    @Test fun aQueuedWriteCannotOutliveThePublishersEpoch() {
        publish()
        whileTheMainLooperTurns {
            wiring.dao.insert(page)
            val vm = wiring.homeViewModel()
            current = vm
            val lookup = CompletableDeferred<Unit>()
            val resume = CountDownLatch(1)
            answers.beforePicture = {
                lookup.complete(Unit)
                resume.await(10, TimeUnit.SECONDS)
            }
            coroutineScope {
                val keepReading = launch { vm.uiState.collect() }
                try {
                    lookup.await()
                    ShortcutPinLock.withLock {
                        resume.countDown()
                        vm.uiState.first { it.pages().singleOrNull()?.label == "News" }
                        // A refused retry cannot hide the old write behind a newer picture.
                        answers.refused = true
                        changePublisher(vm)
                        vm.uiState.first { it.pages().singleOrNull()?.label == context.packageName }
                    }
                    vm.awaitShortcutSaves()
                    assertThat(files()).isEmpty()
                } finally {
                    resume.countDown()
                    keepReading.cancel()
                }
            }
        }
    }

    @Test fun aPrivateProfileCannotSaveAnImage() {
        wiring.otherProfiles = listOf(workProfile.copy(kind = ProfileKind.Private))
        whileTheMainLooperTurns {
            val item = page.copy(userSerial = 10)
            val row = item.copy(id = wiring.dao.insert(item))
            wiring.homeLayoutRepository.saveShortcutCopy(row, "Page", workPicture()) { true }
        }
        assertThat(files()).isEmpty()
    }

    @Test fun aKnownPrivateProfileLosesAnExistingImage() {
        val work = storeWorkPage()
        wiring.otherProfiles = listOf(workProfile.copy(kind = ProfileKind.Private))
        whileTheMainLooperTurns {
            ShortcutPinLock.withLock { wiring.homeLayoutRepository.pruneShortcutCopies() }
            assertThat(wiring.dao.getById(work.id)).isNotNull()
        }
        assertThat(files()).isEmpty()
    }

    @Test fun aPausedWorkPageNeedsItsPublisherInTheList() {
        val work = storeWorkPage()
        val users = shadowOf(context.getSystemService(android.os.UserManager::class.java))
        users.addUser(0, "Owner", 0)
        users.addProfile(0, 10, "Work", 0)
        answers.addApplicationInfo(UserHandle.getUserHandleForUid(10 * 100_000), context.packageName, context.applicationInfo)
        wiring.otherProfiles = listOf(workProfile.copy(paused = true))
        assertThat(start().pages()).isEmpty()
        assertThat(whileTheMainLooperTurns { wiring.dao.getById(work.id) }).isNotNull()
        assertThat(files()).hasSize(1)
    }

    @Test fun theStandInUsesThePublishersActualPicture() {
        val app = object : android.content.pm.ApplicationInfo(context.applicationInfo) {
            override fun loadIcon(pm: android.content.pm.PackageManager): Drawable = ColorDrawable(Color.CYAN)
        }
        answers.addApplicationInfo(android.os.Process.myUserHandle(), context.packageName, app)
        answers.setHasShortcutHostPermission(false)
        whileTheMainLooperTurns { wiring.dao.insert(page) }
        assertThat(start().pages().single().pixel()).isEqualTo(Color.CYAN)
    }

    @Test fun removingOnePinRefreshesItsSiblingFromTheSamePublisher() {
        publish()
        publish("other", "Other")
        val removed = whileTheMainLooperTurns {
            wiring.dao.insert(page.copy(shortcutId = "other", cellX = 1))
            wiring.dao.insert(page)
        }
        val tiles = start().pages()
        assertThat(tiles.map { it.pixel() }).containsExactly(Color.BLUE, Color.BLUE)
        awaitCopies(2)
        // A system callback would invalidate the package independently of the removal.
        answers.silentPinChange = true
        answers.colour = Color.RED
        val sibling = whileTheMainLooperTurns {
            val vm = current!!
            vm.removeShortcut(removed, 1).join()
            kotlinx.coroutines.withTimeoutOrNull(4_000) {
                vm.uiState.first { it.pages().singleOrNull()?.pixel() == Color.RED }
            }
            vm.uiState.value.pages().single()
        }
        assertThat(sibling.shortcutId).isEqualTo("other")
        assertThat(sibling.pixel()).isEqualTo(Color.RED)
    }

    @Test fun startupCleansAnOrphan() {
        directory.mkdirs()
        val orphan = File(directory, "0".repeat(64) + ".pin").apply { writeText("old") }
        start()
        awaitCopies(0)
        assertThat(orphan.exists()).isFalse()
    }
}
