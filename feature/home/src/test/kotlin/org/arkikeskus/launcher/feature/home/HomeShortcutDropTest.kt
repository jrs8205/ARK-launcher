package org.arkikeskus.launcher.feature.home

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import kotlin.math.roundToInt
import kotlinx.coroutines.test.TestScope
import org.arkikeskus.launcher.data.local.HomeItemEntity
import org.arkikeskus.launcher.data.local.HomeItemEntity.Companion.DOCK
import org.arkikeskus.launcher.data.local.HomeItemEntity.Companion.HOME
import org.arkikeskus.launcher.launcher.system.BatteryMonitor
import org.arkikeskus.launcher.model.AppItem
import org.arkikeskus.launcher.model.LauncherSettings
import org.arkikeskus.launcher.ui.HomeDragController
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, shadows = [DockLaunchRecorder::class], qualifiers = "en-w400dp-h720dp")
class HomeShortcutDropTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context: Application = RuntimeEnvironment.getApplication()
    private val wiring by lazy { ProductionWiring(context, TestScope(), inMemorySettings = true) }
    private val vm by lazy { whileTheMainLooperTurns { wiring.homeViewModel() } }
    private val drag = HomeDragController()
    private val present = mutableStateOf(true)
    private val appId = mutableLongStateOf(11)
    private val ticks = mutableListOf<HapticFeedbackType>()

    private var drawerDrags = 0
    private var settingsOpened = 0
    private val signals = kotlinx.coroutines.flow.MutableSharedFlow<Boolean>(extraBufferCapacity = 1)

    private fun show(disabled: Boolean = false, dockPage: Boolean = false, dockFolder: Boolean = false,
        own: Boolean = false, locked: Boolean = false, columns: Int = 4, duplicate: Boolean = false,
        unresolvedFirst: Boolean = false) {
        // Start the collectors before seeding the test layout.
        vm
        val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.MAGENTA)
        val page = PlacedShortcut(12, "browser", "grid", 0, "Page", bitmap.asImageBitmap(), true, null, 0, 3, 1)
        val child = page.copy(rowId = 14, shortcutId = if (duplicate) (if (dockPage) "dock" else "grid") else "card", label = "Bookmark", enabled = !disabled, disabledMessage = "Page paused")
        val app = AppItem(if (own) context.packageName else "maps", "Main", Process.myUserHandle(), 0, "Maps")
        val folder = PlacedFolder(13, "Folder", listOf(FolderChild.Shortcut(child), FolderChild.App(16, app)), 0, 0, 3)
        val camera = app.copy(packageName = if (own) context.packageName else "camera", label = "Camera")
        val dockChild = child.copy(rowId = 17, shortcutId = "dock", label = "Dock page")
        val folderSlot = if (dockPage) 2 else 1
        val row = HomeItemEntity(page = 0, cellX = 0, cellY = 0)
        whileTheMainLooperTurns {
            wiring.dao.insert(row.copy(id = 11, packageName = "maps", className = "Main", cellY = 1))
            wiring.dao.insert(row.copy(id = 12, packageName = "browser", shortcutId = "grid", cellX = 3, cellY = 1))
            wiring.dao.insert(row.copy(id = 13, folderName = "Folder", containerId = if (dockFolder) DOCK else HOME, cellX = if (dockFolder) folderSlot else 0, cellY = if (dockFolder) 0 else 3))
            wiring.dao.insert(row.copy(id = 14, containerId = 13, packageName = "browser", shortcutId = child.shortcutId))
            wiring.dao.insert(row.copy(id = 16, containerId = 13, packageName = "maps", className = "Main", cellX = 1))
            if (unresolvedFirst) wiring.dao.insert(row.copy(id = 18, containerId = DOCK, packageName = "gone", className = "Main"))
            if (dockPage) wiring.dao.insert(row.copy(id = 17, containerId = DOCK, packageName = "browser", shortcutId = "dock", cellX = if (unresolvedFirst) 2 else 1))
            wiring.dao.insert(row.copy(id = 15, containerId = DOCK, packageName = "camera", className = "Main", cellX = if (unresolvedFirst) 1 else 0))
        }
        val glow = ChargeGlowViewModel(BatteryMonitor(context))
        val haptics = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) { ticks += hapticFeedbackType }
        }
        compose.setContent {
            val state = HomeUiState(
                homeProfileId = 1, loaded = true,
                entries = listOf(PlacedApp(app, 0, 0, 1, appId.longValue), page) + listOfNotNull(folder.takeUnless { dockFolder }),
                dockEntries = listOfNotNull(DockApp(15, camera), DockShortcut(dockChild).takeIf { dockPage },
                    DockFolder(folder.copy(page = DOCK_PAGE, cellX = folderSlot, cellY = 0)).takeIf { dockFolder }),
                settings = LauncherSettings(defaultReminderDismissed = true, dockBackgroundOpacity = 1f,
                    showDockLabels = true, desktopLocked = locked, dockColumns = columns, folderIconScale = 0.6f, centerHomeFolders = false),
            )
            CompositionLocalProvider(LocalHapticFeedback provides haptics) {
                Box(Modifier.padding(start = 14.dp, top = 27.dp)) {
                    if (present.value) HomeScreen(state, viewModel = vm, chargeGlow = glow, dragController = drag,
                        onDrawerDrag = { drawerDrags++ }, homeSignals = signals, onOpenDrawer = {}, onOpenSettings = { settingsOpened++ }, onManageProfiles = {})
                }
            }
        }
        compose.waitForIdle()
    }

    @After fun close() {
        present.value = false
        compose.waitForIdle()
        DockLaunchRecorder.launched.clear()
        DockLaunchRecorder.shortcuts.clear()
        DockLaunchRecorder.pinWrites.clear()
        wiring.clear(vm)
        wiring.close()
    }

    private fun root() = compose.onAllNodes(isRoot()).onFirst()
    private fun center(label: String) = compose.onNodeWithText(label).fetchSemanticsNode().boundsInRoot.center
    private fun openFolder() = compose.onNodeWithText("Folder").performTouchInput { click() }
    private fun hold(label: String) {
        val at = center(label)
        root().performTouchInput { down(at) }
        compose.mainClock.advanceTimeBy(650)
        compose.waitForIdle()
    }

    private fun move(at: Offset) {
        root().performTouchInput { moveTo(at) }
        compose.waitForIdle()
    }

    private fun release() {
        root().performTouchInput { up() }
        compose.waitForIdle()
    }

    private fun rows() = whileTheMainLooperTurns { wiring.homeLayoutRepository.whileProfileStays { wiring.dao.getAll() } }

    private fun snapshot(): Bitmap {
        val view = compose.activity.window.decorView
        return Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { pixels ->
            compose.runOnUiThread { view.draw(Canvas(pixels)) }
        }
    }

    private fun pixelAt(image: Bitmap, position: Offset): Int {
        val node = root().fetchSemanticsNode()
        val at = position + node.boundsInWindow.topLeft - node.boundsInRoot.topLeft
        return image.getPixel(at.x.roundToInt(), at.y.roundToInt())
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun gridPageIsVisibleOverAnOpaqueDock() {
        show()
        val width = compose.onNodeWithContentDescription("Page", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.width
        checkLiftedPage("Page", width)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun aPageLeavingTheCardKeepsItsSizeAndCentreAtTheFinger() {
        show()
        openFolder()
        val width = compose.onNode(hasContentDescription("Bookmark") and hasAnyAncestor(hasTestTag("folderCard")), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.width
        checkLiftedPage("Bookmark", width)
    }

    private fun checkLiftedPage(label: String, sourceWidth: Float) {
        hold(label)
        val at = drag.dockSlots.first().center
        move(at)
        val image = snapshot()
        fun isPage(point: Offset): Boolean {
            val color = pixelAt(image, point)
            return android.graphics.Color.red(color) > 220 && android.graphics.Color.blue(color) > 220 &&
                android.graphics.Color.green(color) < 40
        }
        assertThat(isPage(at)).isTrue()
        val radius = sourceWidth.toInt() / 2 + 9
        for (axis in listOf(Offset(1f, 0f), Offset(0f, 1f))) {
            val pixels = (-radius..radius).filter { isPage(at + axis * it.toFloat()) }
            assertThat(pixels.size.toFloat()).isWithin(2f).of(sourceWidth * 1.1f)
            assertThat((pixels.first() + pixels.last()) / 2f).isWithin(1.5f).of(0f)
        }
        assertThat(pixelAt(image, at)).isNotEqualTo(android.graphics.Color.MAGENTA)
        release()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun aGridPageLightsTheBorderOfItsDockTarget() {
        show()
        val tile = drag.dockSlots.first()
        val edge = Offset(tile.left + 1f, tile.center.y)
        val before = pixelAt(snapshot(), edge)
        hold("Page")
        move(tile.center)
        assertThat(android.graphics.Color.red(pixelAt(snapshot(), edge))).isGreaterThan(android.graphics.Color.red(before) + 100)
        release()
    }

    @Test fun aPageDroppedOnTheDockCreatesTheFolderThere() {
        show()
        hold("Page")
        move(drag.dockSlots.first().center)
        val before = ticks.size
        release()
        assertThat(ticks.drop(before)).contains(HapticFeedbackType.LongPress)
        val folder = rows().single { it.containerId == DOCK }
        assertThat(folder.isFolder).isTrue()
        assertThat(rows().filter { it.containerId == folder.id }.map { it.id }).containsExactly(12L, 15L)
    }

    @Test fun gridAppDroppedOnAPageUsesItsReplacementRow() {
        show()
        val at = center("Page")
        hold("Maps")
        whileTheMainLooperTurns {
            val previous = wiring.dao.getById(11)!!
            wiring.dao.deleteById(11)
            wiring.dao.insert(previous.copy(id = 111))
        }
        compose.runOnIdle { appId.longValue = 111 }
        move(at)
        val before = ticks.size
        release()
        assertThat(ticks.drop(before)).contains(HapticFeedbackType.LongPress)
        val parent = rows().single { it.id == 12L }.containerId
        assertThat(parent).isGreaterThan(0L)
        assertThat(rows().single { it.id == 111L }.containerId).isEqualTo(parent)
    }

    @Test fun gridTileDropTicksAndHidesTheSourceUntilTheLayoutAnswers() {
        show()
        val at = center("Maps")
        hold("Page")
        move(at)
        val before = ticks.size
        release()
        assertThat(ticks.drop(before)).contains(HapticFeedbackType.LongPress)
        compose.onNodeWithText("Page").assertDoesNotExist()
    }

    @Test fun aRefusedPageDropRestoresTheGridIcon() {
        show()
        val at = center("Maps")
        hold("Page")
        move(at)
        whileTheMainLooperTurns { wiring.dao.deleteById(11) }
        release()
        assertThat(rows().single { it.id == 12L }.containerId).isEqualTo(HOME)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Page").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun aCardPageDroppedOnAGridTileJoinsThatTile() {
        show()
        val at = center("Page")
        openFolder()
        hold("Bookmark")
        move(drag.dockSlots.first().center)
        move(at)
        assertThat(drag.leftSource).isTrue()
        release()
        val parent = rows().single { it.id == 12L }.containerId
        assertThat(parent).isGreaterThan(0L)
        assertThat(rows().single { it.id == 14L }.containerId).isEqualTo(parent)
    }

    @Test fun aCardPageDroppedOnRemoveLosesItsRow() {
        show()
        openFolder()
        hold("Bookmark")
        move(drag.dockSlots.first().center)
        move(drag.removeBounds.center)
        release()
        assertThat(rows().any { it.id == 14L }).isFalse()
    }

    @Test fun theCardStartsItsOwnPage() {
        show(disabled = true)
        openFolder()
        compose.onNodeWithText("Bookmark").performTouchInput { click() }
        assertThat(ShadowToast.getTextOfLatestToast()).isEqualTo("Page paused")
    }

    @Test fun editInTheCardOpensTheShortcutsIconEditor() {
        show()
        openFolder()
        hold("Bookmark")
        release()
        compose.onNodeWithText("Edit").performClick()
        compose.onNodeWithContentDescription("Change icon").assertExists()
    }

    private fun dropInGap(label: String) {
        hold(label)
        val last = drag.dockSlots.last()
        val at = Offset(last.right - 2f, last.center.y)
        move(at)
        assertThat(drag.dockAccepts(at)).isEqualTo(drag.dockHasSpace)
        release()
    }

    @Test fun gridPageMovesToADockGapAndKeepsItsPin() {
        show()
        val before = DockLaunchRecorder.pinWrites.toList()
        dropInGap("Page")
        assertThat(DockLaunchRecorder.pinWrites).isEqualTo(before)
        assertThat(rows().single { it.id == 12L }.containerId).isEqualTo(DOCK)
        assertThat(whileTheMainLooperTurns { wiring.homeLayoutRepository.homeShortcutIds("browser", 0) }).contains("grid")
    }

    @Test fun aGridPageTakesTheMiddleGapAfterAnUnresolvedDockRow() {
        show(dockPage = true, unresolvedFirst = true)
        hold("Page")
        val tile = drag.dockSlots.last()
        move(Offset(tile.left + 2f, tile.center.y))
        release()
        val dock = rows().filter { it.containerId == DOCK }.sortedBy { it.cellX }
        assertThat(dock.map { it.id }).containsExactly(18L, 15L, 12L, 17L).inOrder()
        assertThat(dock.map { it.cellX }).containsExactly(0, 1, 2, 3).inOrder()
    }

    @Test fun aFullDockRefusesThePageInAGap() {
        show(columns = 1)
        dropInGap("Page")
        assertThat(rows().single { it.id == 12L }.containerId).isEqualTo(HOME)
    }

    @Test fun homeFolderPageMovesToADockGap() {
        show()
        openFolder()
        dropInGap("Bookmark")
        assertThat(rows().single { it.id == 14L }.containerId).isEqualTo(DOCK)
        assertThat(rows().any { it.id == 13L }).isFalse()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun aDockFolderRefusesItsOwnChildAndAnIdenticalGridPage() {
        show(dockFolder = true, duplicate = true)
        val tile = drag.dockSlots.last()
        val edge = Offset(tile.left + 1f, tile.center.y)
        val before = pixelAt(snapshot(), edge)
        val target = tile.center
        hold("Page")
        move(target)
        assertThat(drag.dockAccepts(target)).isFalse()
        assertThat(pixelAt(snapshot(), edge)).isEqualTo(before)
        release()
        openFolder()
        hold("Bookmark")
        move(drag.gridBounds.center)
        move(target)
        assertThat(drag.dockAccepts(target)).isFalse()
        release()
        assertThat(rows().single { it.id == 14L }.containerId).isEqualTo(13L)
        assertThat(rows().single { it.id == 12L }.containerId).isEqualTo(HOME)
    }


    @Test fun dockFolderPageMovesToADockGap() {
        show(dockFolder = true)
        openFolder()
        dropInGap("Bookmark")
        assertThat(rows().single { it.id == 14L }.containerId).isEqualTo(DOCK)
        assertThat(rows().single { it.id == 16L }.containerId).isEqualTo(DOCK)
    }

    @Test fun anEnabledDockPageStartsThePinnedId() {
        show(dockPage = true)
        compose.onNodeWithText("Dock page").performClick()
        assertThat(DockLaunchRecorder.shortcuts).containsExactly("browser/dock")
    }


    @Test fun aDockPageStartsAndItsStillHoldEdits() {
        show(disabled = true, dockPage = true)
        compose.onNodeWithText("Dock page").performTouchInput { click() }
        assertThat(ShadowToast.getTextOfLatestToast()).isEqualTo("Page paused")
        hold("Dock page")
        release()
        compose.onNodeWithContentDescription("Change icon").assertExists()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun liftedDockShortcutShowsItsIconAtTheFinger() {
        show(dockPage = true)
        val width = compose.onNodeWithContentDescription("Dock page", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.width
        checkLiftedPage("Dock page", width)
    }


    @Test fun aLockedDockPageHasOnlyTheClickAction() {
        show(disabled = true, dockPage = true, locked = true)
        val tile = compose.onNodeWithText("Dock page")
        assertThat(tile.fetchSemanticsNode().config.contains(androidx.compose.ui.semantics.SemanticsActions.OnLongClick)).isFalse()
        tile.performClick()
        assertThat(ShadowToast.getTextOfLatestToast()).isEqualTo("Page paused")
        hold("Dock page")
        release()
        compose.onNodeWithContentDescription("Change icon").assertDoesNotExist()
    }

    @Test fun aDockPagePassingAnotherTileReorders() {
        show(dockPage = true)
        hold("Dock page")
        move(drag.dockSlots.first().center)
        release()
        assertThat(rows().single { it.id == 17L }.cellX).isEqualTo(0)
        compose.onNodeWithContentDescription("Change icon").assertDoesNotExist()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun restingOnADockFolderThatAlreadyHoldsThePageKeepsTheOrder() {
        show(dockPage = true, dockFolder = true, duplicate = true)
        val before = rows().filter { it.containerId == DOCK }.associate { it.id to it.cellX }
        val tile = drag.dockSlots.last()
        val edge = Offset(tile.left + 1f, tile.center.y)
        val unlit = pixelAt(snapshot(), edge)
        hold("Dock page")
        val folder = tile.center
        move(folder)
        compose.mainClock.advanceTimeBy(DOCK_FOLD_HOVER_MS + 50)
        assertThat(drag.dockAccepts(folder)).isFalse()
        assertThat(pixelAt(snapshot(), edge)).isEqualTo(unlit)
        release()
        assertThat(rows().filter { it.containerId == DOCK }.associate { it.id to it.cellX }).isEqualTo(before)
    }


    @Test fun aDockPageRestingOverAnotherTileFolds() {
        show(dockPage = true)
        hold("Dock page")
        move(drag.dockSlots.first().center)
        compose.mainClock.advanceTimeBy(DOCK_FOLD_HOVER_MS + 50)
        release()
        val parent = rows().single { it.id == 17L }.containerId
        assertThat(parent).isGreaterThan(0L)
        assertThat(rows().single { it.id == 15L }.containerId).isEqualTo(parent)
    }

    @Test fun aDockPageMovesToAFreeHomeCell() {
        show(dockPage = true)
        hold("Dock page")
        move(drag.gridBounds.center)
        release()
        assertThat(rows().single { it.id == 17L }.containerId).isEqualTo(HOME)
    }

    @Test fun aDockPageDroppedOnAHomeTileFolds() {
        show(dockPage = true)
        hold("Dock page")
        move(center("Page"))
        release()
        val parent = rows().single { it.id == 17L }.containerId
        assertThat(parent).isGreaterThan(0L)
        assertThat(rows().single { it.id == 12L }.containerId).isEqualTo(parent)
    }

    @Test fun aDockPageDroppedOnRemoveGivesUpItsRow() {
        show(dockPage = true)
        hold("Dock page")
        move(drag.gridBounds.center)
        move(drag.removeBounds.center)
        release()
        assertThat(rows().any { it.id == 17L }).isFalse()
    }

    @Test fun aHomeAppDroppedOnADockPageCreatesAFolder() {
        show(dockPage = true)
        hold("Maps")
        move(drag.dockSlots.last().center)
        release()
        val parent = rows().single { it.id == 17L }.containerId
        assertThat(parent).isGreaterThan(0L)
        assertThat(rows().single { it.id == 11L }.containerId).isEqualTo(parent)
    }

    @Test fun homeDuringADockPageDragCancelsTheDrop() {
        show(dockPage = true)
        hold("Dock page")
        move(drag.gridBounds.center)
        signals.tryEmit(true)
        compose.waitForIdle()
        release()
        assertThat(rows().single { it.id == 17L }.containerId).isEqualTo(DOCK)
    }

    @Test fun ownGridIconOpensSettings() {
        show(own = true)
        compose.onNodeWithText("Maps").performTouchInput { click() }
        assertThat(settingsOpened).isEqualTo(1)
        assertThat(DockLaunchRecorder.launched).isEmpty()
    }

    @Test fun ownDockIconOpensSettings() {
        show(own = true)
        compose.onNodeWithText("Camera").performTouchInput { click() }
        assertThat(settingsOpened).isEqualTo(1)
        assertThat(DockLaunchRecorder.launched).isEmpty()
    }

    @Test fun ownHomeFolderChildOpensSettings() = checkOwnFolder(false)

    @Test fun ownDockFolderChildOpensSettings() = checkOwnFolder(true)

    private fun checkOwnFolder(inDock: Boolean) {
        show(own = true, dockFolder = inDock)
        openFolder()
        compose.onNode(hasAnyAncestor(hasTestTag("folderCard")) and androidx.compose.ui.test.hasText("Maps"))
            .performTouchInput { click() }
        assertThat(settingsOpened).isEqualTo(1)
        assertThat(DockLaunchRecorder.launched).isEmpty()
    }


    @Test fun ownLeftEdgeTargetOpensSettings() {
        installFakeApp(context, context.packageName, "Launcher", "Main")
        whileTheMainLooperTurns { wiring.settingsRepository.setLeftSwipeAppKey("${context.packageName}/Main/0") }
        show(own = true)
        compose.waitUntil(5_000) { vm.leftSwipeAvailable.value }
        val grid = drag.gridBounds
        root().performTouchInput {
            val from = Offset(grid.left + 2f, grid.center.y)
            down(from)
            moveTo(from + Offset(grid.width * 0.6f, 0f))
            up()
        }
        compose.waitForIdle()
        assertThat(settingsOpened).isEqualTo(1)
        assertThat(DockLaunchRecorder.launched).isEmpty()
    }

    @Test fun anotherDockAppStillStarts() {
        show()
        compose.onNodeWithText("Camera").performTouchInput { click() }
        assertThat(DockLaunchRecorder.launched).containsExactly("camera")
        assertThat(settingsOpened).isEqualTo(0)
    }

    @Test fun aFastSwipeOnADockPageDrivesTheDrawer() {
        show(dockPage = true)
        val from = center("Dock page")
        root().performTouchInput {
            down(from)
            moveTo(from - Offset(0f, 100f))
            up()
        }
        assertThat(drawerDrags).isGreaterThan(0)
        compose.onNodeWithContentDescription("Change icon").assertDoesNotExist()
    }

    @Test fun aSecondFingerCannotReplaceALiftedDockPage() {
        show(dockPage = true)
        hold("Dock page")
        val second = center("Maps")
        root().performTouchInput { down(1, second) }
        compose.mainClock.advanceTimeBy(700)
        assertThat(drag.draggedShortcutId).isEqualTo(17L)
        root().performTouchInput { up(1) }
        release()
    }

    @Test fun aDockAppRestingOnADockPageFoldsWithIt() {
        show(dockPage = true)
        hold("Camera")
        move(drag.dockSlots.last().center)
        compose.mainClock.advanceTimeBy(DOCK_FOLD_HOVER_MS + 50)
        release()
        val parent = rows().single { it.id == 17L }.containerId
        assertThat(parent).isGreaterThan(0L)
        assertThat(rows().single { it.id == 15L }.containerId).isEqualTo(parent)
    }

}

@org.robolectric.annotation.Implements(android.content.pm.LauncherApps::class)
class DockLaunchRecorder : org.robolectric.shadows.ShadowLauncherApps() {
    @org.robolectric.annotation.Implementation
    fun startMainActivity(component: android.content.ComponentName, user: android.os.UserHandle,
        bounds: android.graphics.Rect?, options: android.os.Bundle?) {
        launched += component.packageName
    }

    @org.robolectric.annotation.Implementation
    override fun startShortcut(pkg: String, id: String, bounds: android.graphics.Rect?,
        options: android.os.Bundle?, user: android.os.UserHandle) {
        shortcuts += "$pkg/$id"
    }

    @org.robolectric.annotation.Implementation
    override fun pinShortcuts(pkg: String, ids: List<String>, user: android.os.UserHandle) {
        pinWrites += ids.toList()
        super.pinShortcuts(pkg, ids, user)
    }

    companion object {
        val launched = mutableListOf<String>()
        val shortcuts = mutableListOf<String>()
        val pinWrites = mutableListOf<List<String>>()
    }
}
