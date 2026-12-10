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
@Config(sdk = [35], application = Application::class, qualifiers = "en-w400dp-h720dp")
class HomeShortcutDropTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context: Application = RuntimeEnvironment.getApplication()
    private val wiring = ProductionWiring(context, TestScope(), inMemorySettings = true)
    private val vm = whileTheMainLooperTurns { wiring.homeViewModel() }
    private val drag = HomeDragController()
    private val present = mutableStateOf(true)
    private val appId = mutableLongStateOf(11)
    private val ticks = mutableListOf<HapticFeedbackType>()

    private fun show(disabled: Boolean = false) {
        val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.MAGENTA)
        val page = PlacedShortcut(12, "browser", "grid", 0, "Page", bitmap.asImageBitmap(), true, null, 0, 3, 1)
        val child = page.copy(rowId = 14, shortcutId = "card", label = "Bookmark", enabled = !disabled, disabledMessage = "Page paused")
        val app = AppItem("maps", "Main", Process.myUserHandle(), 0, "Maps")
        val folder = PlacedFolder(13, "Folder", listOf(FolderChild.Shortcut(child), FolderChild.App(16, app)), 0, 0, 3)
        val camera = app.copy(packageName = "camera", label = "Camera")
        val row = HomeItemEntity(page = 0, cellX = 0, cellY = 0)
        whileTheMainLooperTurns {
            wiring.dao.insert(row.copy(id = 11, packageName = "maps", className = "Main", cellY = 1))
            wiring.dao.insert(row.copy(id = 12, packageName = "browser", shortcutId = "grid", cellX = 3, cellY = 1))
            wiring.dao.insert(row.copy(id = 13, folderName = "Folder", cellY = 3))
            wiring.dao.insert(row.copy(id = 14, containerId = 13, packageName = "browser", shortcutId = "card"))
            wiring.dao.insert(row.copy(id = 16, containerId = 13, packageName = "maps", className = "Main", cellX = 1))
            wiring.dao.insert(row.copy(id = 15, containerId = DOCK, packageName = "camera", className = "Main"))
        }
        val glow = ChargeGlowViewModel(BatteryMonitor(context))
        val haptics = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) { ticks += hapticFeedbackType }
        }
        compose.setContent {
            val state = HomeUiState(
                homeProfileId = 1, loaded = true,
                entries = listOf(PlacedApp(app, 0, 0, 1, appId.longValue), page, folder),
                dockEntries = listOf(DockApp(15, camera)),
                settings = LauncherSettings(defaultReminderDismissed = true, dockBackgroundOpacity = 1f,
                    folderIconScale = 0.6f, centerHomeFolders = false),
            )
            CompositionLocalProvider(LocalHapticFeedback provides haptics) {
                Box(Modifier.padding(start = 14.dp, top = 27.dp)) {
                    if (present.value) HomeScreen(state, viewModel = vm, chargeGlow = glow, dragController = drag,
                        onOpenDrawer = {}, onOpenSettings = {}, onManageProfiles = {})
                }
            }
        }
        compose.waitForIdle()
    }

    @After fun close() {
        present.value = false
        compose.waitForIdle()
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
}
