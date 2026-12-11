package org.arkikeskus.launcher.feature.home

import android.app.Application
import android.os.Process
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import org.arkikeskus.launcher.model.AppItem
import org.arkikeskus.launcher.model.DockDrawerButton
import org.arkikeskus.launcher.ui.DockTarget
import org.arkikeskus.launcher.ui.DragSource
import org.arkikeskus.launcher.ui.HomeDragController
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A folder in a dock slot: its tile shows the folder's name under the preview, a tap opens it, a
 * hold and a pull lift it into the shared controller as a folder drag out of the dock, and the dock
 * publishes its slots so a drop onto a tile can be told from a drop between tiles.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en")
class DockFolderTest {
    @get:Rule val compose = createComposeRule()

    private val drag = HomeDragController()
    private val maps = AppItem("com.maps", "maps.Main", Process.myUserHandle(), 0L, "Maps")
    private val mail = AppItem("com.mail", "mail.Main", Process.myUserHandle(), 0L, "Mail")
    private val chat = AppItem("com.chat", "chat.Main", Process.myUserHandle(), 0L, "Chat")
    private val tools = PlacedFolder(id = 7L, name = "Tools", children = listOf(mail, chat).folderRows(), page = DOCK_PAGE, cellX = 1, cellY = 0)
    private val entries = mutableStateOf<List<DockEntry>>(listOf(DockApp(1L, maps), DockFolder(tools)))
    private val opened = mutableListOf<PlacedFolder>()
    private val openedBounds = mutableListOf<Rect>()
    private val reorders = mutableListOf<List<Long>>()
    private val folderMoves = mutableListOf<Triple<Int, Int, Int>>()
    private val tileDrops = mutableListOf<Pair<String, Int>>()
    private var longPress = 0L

    private val homeDrops = mutableListOf<Pair<AppItem, DockTarget>>()
    private val page = PlacedShortcut(19, "com.maps", "web", 0, "Web page", null, true, null, 0, 1, 0)
    private val gridDrops = mutableListOf<Pair<Long, Long>>()
    private val dockDrops = mutableListOf<Pair<Long, Int>>()
    private val moves = mutableListOf<Long>()
    private var opens = 0
    private fun show(showLabels: Boolean = true, showFolderNames: Boolean = true,
        button: DockDrawerButton = DockDrawerButton.OFF,
        locked: Boolean = false, side: Int? = null, withWorkspace: Boolean = false) {
        compose.setContent {
            longPress = LocalViewConfiguration.current.longPressTimeoutMillis
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                if (withWorkspace) {
                    Workspace(
                        pageCount = 1, columns = 3, rows = 2, entries = listOf(PlacedApp(chat, 0, 0, 0, 12), page, tools.copy(page = 0, cellX = 2, name = "Home folder")),
                        badges = emptyMap(), badgeShowCount = false, badgeScale = 1f, showLabels = true,
                        showPageIndicator = false, locked = false, homeSignals = kotlinx.coroutines.flow.emptyFlow(),
                        homePage = 0, dragController = drag,
                        widgetDragController = androidx.compose.runtime.remember { WidgetDragController(drag) },
                        onAddWidget = { _, _ -> }, onAppClick = {}, onAppMenu = { _, _, _ -> },
                        onMove = { _, _, _, _ -> true }, onMoveFolder = { row, _, _, _ -> moves += row; true },
                        onDropOnTile = { row, target -> gridDrops += row to target; false },
                        onShortcutToDock = { row, target -> dockDrops += row to target.index; false },
                        onDropOnDock = { app, target -> homeDrops += app to target },
                        onRemoveFromHome = {}, onOpenFolder = { _, _ -> }, onLaunchShortcut = {},
                        onRemoveShortcut = {}, onCreateFolder = { _, _ -> }, onAddToFolder = { _, _ -> },
                        onEmptyAreaMenu = { _, _ -> }, modifier = Modifier.align(Alignment.TopCenter).size(300.dp, 180.dp),
                    )
                }
                Dock(
                    entries = entries.value,
                    badges = emptyMap(),
                    badgeShowCount = false,
                    badgeScale = 1f,
                    showLabels = showLabels,
                    showFolderNames = showFolderNames,
                    backgroundAlpha = 1f,
                    locked = locked, drawerButton = button, onOpenDrawer = { opens++ },
                    dragController = drag,
                    onAppClick = {},
                    onReorder = { reorders += it.map { e -> e.rowId } },
                    onMoveToHome = { _, _, _, _ -> },
                    onOpenFolder = { folder, bounds -> opened += folder; openedBounds += bounds },
                    onMoveFolderToHome = { _, page, x, y -> folderMoves += Triple(page, x, y) },
                    onDropOnTile = { app, target -> tileDrops += app.label to target.index },
                    modifier = Modifier.size(300.dp, 100.dp).then(if (side == null) Modifier else
                        Modifier.homeDockPadding(sideSpacing = side.dp, slotCount = entries.value.size + if (button == DockDrawerButton.OFF) 0 else 1)),
                    onAppMenu = { _, _ -> },
                )
            }
        }
        compose.waitForIdle()
    }

    @Test fun zeroSideRoomUsesTheFullBarAndBothEndSlots() = checkSideRoom(0)
    @Test fun wideSideRoomMovesBothEndSlots() = checkSideRoom(48)
    private fun checkSideRoom(side: Int) {
        show(side = side)
        val width = with(compose.density) { (300 - 2 * side).dp.toPx() }
        assertThat(drag.dockBounds.width).isWithin(1.5f).of(width)
        assertThat(drag.dockTargetAt(drag.dockSlots.first().center)).isEqualTo(DockTarget.Onto(0))
        assertThat(drag.dockTargetAt(drag.dockSlots.last().center)).isEqualTo(DockTarget.Onto(1))
    }

    @Test fun narrowDockGivesUpSideRoomBeforeItShrinksEightSlots() {
        entries.value = List(7) { DockApp(it + 1L, maps.copy(packageName = "com.tile" + it)) }
        show(side = 48, button = DockDrawerButton.MIDDLE)
        val min = with(compose.density) { 32.dp.roundToPx() }.toFloat()
        compose.onNodeWithText("Apps").assertExists()
        assertThat(drag.dockSlots.minOf { it.width }).isAtLeast(min)
    }

    @Test fun middleButtonHasAnInsertionIndexAndNoItemOfItsOwn() {
        show(button = DockDrawerButton.MIDDLE, locked = true)
        val button = compose.onNodeWithText("Apps")
        button.performClick()
        assertThat(opens).isEqualTo(1)
        val middle = button.fetchSemanticsNode().boundsInRoot.center
        assertThat(drag.dockSlots).hasSize(2)
        assertThat(drag.start(mail, DragSource.Home, Offset.Zero, Any())).isTrue()
        assertThat(drag.dockTargetAt(middle)).isEqualTo(DockTarget.Between(1))
        drag.dockHasSpace = true
        assertThat(drag.dockAccepts(middle)).isTrue()
        drag.dockHasSpace = false
        assertThat(drag.dockAccepts(middle)).isFalse()
        assertThat(drag.dockTargetAt(drag.dockSlots.last().center)).isEqualTo(DockTarget.Onto(1))
        assertThat(drag.dockAccepts(drag.dockSlots.last().center)).isTrue()
        drag.cancel()
        assertThat(drag.startShortcut(71, DragSource.Home, Offset.Zero, Any(), 48.dp)).isTrue()
        assertThat(drag.dockAccepts(middle)).isFalse()
        drag.dockHasSpace = true
        assertThat(drag.dockAccepts(middle)).isTrue()
        drag.cancel()
        entries.value = emptyList()
        compose.waitForIdle()
        assertThat(drag.dockSlots).isEmpty()
        button.performClick()
        assertThat(opens).isEqualTo(2)
    }

    @Test fun browserPageDropsOnGridAndDockTilesButNotOnTheDrawerButton() {
        show(button = DockDrawerButton.MIDDLE, withWorkspace = true)
        val tile = compose.onNodeWithText("Web page")
        fun drop(at: Offset) {
            tile.performTouchInput { down(center) }
            compose.mainClock.advanceTimeBy(longPress + 50)
            compose.waitForIdle()
            val delta = at - drag.rootPosition
            tile.performTouchInput { repeat(12) { moveBy(delta / 12f) }; up() }
            compose.waitForIdle()
        }
        drop(compose.onNodeWithText("Chat").fetchSemanticsNode().boundsInRoot.center)
        drop(compose.onNodeWithText("Home folder").fetchSemanticsNode().boundsInRoot.center)
        drop(drag.dockSlots.first().center)
        drop(drag.dockSlots.last().center)
        drop(compose.onNodeWithText("Apps").fetchSemanticsNode().boundsInRoot.center)
        assertThat(gridDrops).containsExactly(19L to 12L, 19L to 7L).inOrder()
        assertThat(dockDrops).containsExactly(19L to 0, 19L to 1).inOrder()
        assertThat(moves).isEmpty()
    }

    @Test fun aHomeAppDroppedAfterTheMiddleButtonReachesTheRealFolder() {
        show(button = DockDrawerButton.MIDDLE, withWorkspace = true)
        val button = compose.onNodeWithText("Apps").fetchSemanticsNode().boundsInRoot
        val folder = drag.dockSlots.last()
        assertThat(folder.center.x).isGreaterThan(button.right)
        val app = compose.onNodeWithText("Chat")
        app.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(longPress + 50)
        compose.waitForIdle()
        assertThat(drag.source).isEqualTo(DragSource.Home)
        val delta = folder.center - drag.rootPosition
        app.performTouchInput { repeat(12) { moveBy(delta / 12f) }; up() }
        compose.waitForIdle()
        assertThat(homeDrops).containsExactly(chat to DockTarget.Onto(1))
    }

    @Test fun theMiddleButtonFollowsTheLargerHalf() {
        assertThat((0..5).map { DockDrawerButton.MIDDLE.index(it) }).containsExactly(0, 1, 1, 2, 2, 3).inOrder()
    }

    @Test fun ownItemsReleasedOnTheButtonMoveInAFullDockToo() {
        entries.value = listOf(DockApp(1, maps), DockApp(2, mail), DockApp(3, chat), DockFolder(tools))
        show(button = DockDrawerButton.MIDDLE)
        val button = compose.onNodeWithText("Apps").fetchSemanticsNode().boundsInRoot.center
        fun releaseOnButton(label: String) {
            val item = compose.onNodeWithText(label)
            item.performTouchInput { down(center) }
            compose.mainClock.advanceTimeBy(longPress + 50)
            compose.waitForIdle()
            val delta = button - drag.rootPosition
            item.performTouchInput { repeat(10) { moveBy(delta / 10f) }; up() }
            compose.waitForIdle()
        }
        for (room in listOf(true, false)) {
            drag.dockHasSpace = room
            reorders.clear()
            releaseOnButton("Maps")
            releaseOnButton("Tools")
            assertThat(reorders).containsExactly(listOf(2L, 1L, 3L, 7L), listOf(1L, 2L, 7L, 3L)).inOrder()
        }
    }

    @Test fun reorderAndDragOutAcrossTheMiddleButton() {
        show(button = DockDrawerButton.MIDDLE)
        compose.onNodeWithText("Apps").assertExists()
        val app = compose.onNodeWithText("Maps")
        app.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(longPress + 50)
        val dx = drag.dockSlots.last().center.x - drag.dockSlots.first().center.x
        app.performTouchInput { repeat(10) { moveBy(Offset(dx / 10f, 0f)) }; up() }
        compose.waitForIdle()
        assertThat(reorders).containsExactly(listOf(7L, 1L))
        val folder = compose.onNodeWithText("Tools")
        folder.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(longPress + 50)
        folder.performTouchInput { repeat(10) { moveBy(Offset(-dx / 10f, 0f)) }; up() }
        compose.waitForIdle()
        assertThat(reorders).containsExactly(listOf(7L, 1L), listOf(7L, 1L))
        drag.gridBounds = Rect(0f, 0f, drag.dockBounds.right, drag.dockBounds.top)
        folder.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(longPress + 50)
        folder.performTouchInput { repeat(8) { moveBy(Offset(0f, -12f)) }; up() }
        compose.waitForIdle()
        assertThat(folderMoves).hasSize(1)
    }

    @Test fun aDockFolderShowsItsNameAndOpensOnTap() {
        show()
        compose.onNodeWithText("Tools").assertExists()

        compose.onNodeWithText("Tools").performClick()
        compose.waitForIdle()

        assertThat(opened.map { it.id }).containsExactly(7L)
        assertThat(drag.isDragging).isFalse()
        // The folder's card opens by its icon: the tap hands on where the icon is.
        val slot = compose.onNodeWithText("Tools").fetchSemanticsNode().boundsInRoot
        assertThat(openedBounds.single().isEmpty).isFalse()
        assertThat(slot.contains(openedBounds.single().center)).isTrue()
    }

    @Test fun theFolderNameFollowsTheSwitchLikeOnHome() {
        show(showFolderNames = false)
        compose.onNodeWithText("Tools").assertDoesNotExist()
        compose.onNodeWithText("Maps").assertExists()
    }

    @Test fun aHeldDockFolderPulledAwayIsAFolderDragOutOfTheDock() {
        show()
        compose.onNodeWithText("Tools").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(longPress + 50)
        compose.waitForIdle()
        assertThat(drag.draggedFolderId).isEqualTo(7L)
        assertThat(drag.source).isEqualTo(DragSource.Dock)
        assertThat(drag.moving).isFalse()

        compose.onNodeWithText("Tools").performTouchInput { repeat(8) { moveBy(Offset(0f, -40f)) } }
        compose.waitForIdle()

        assertThat(drag.moving).isTrue()
        assertThat(drag.isIncomingFrom(DragSource.Dock)).isTrue()
        assertThat(drag.draggedApp).isNull()

        compose.onNodeWithText("Tools").performTouchInput { up() }
        compose.waitForIdle()
        assertThat(drag.isDragging).isFalse()
    }

    @Test fun theDockPublishesItsSlotsForDropsOntoATile() {
        show()
        assertThat(drag.dockSlots).hasSize(2)
        val folderSlot = drag.dockSlots[1]
        assertThat(drag.dockTargetAt(folderSlot.center)).isEqualTo(DockTarget.Onto(1))
        assertThat(drag.dockTargetAt(Offset(folderSlot.left + 2f, folderSlot.center.y))).isEqualTo(DockTarget.Between(1))
    }

    @Test fun aDockAppDroppedOntoTheFolderTileJoinsItInsteadOfReordering() {
        show()
        val folderSlot = drag.dockSlots[1]
        compose.onNodeWithText("Maps").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(longPress + 50)
        compose.waitForIdle()
        assertThat(drag.draggedApp).isEqualTo(maps)

        // Pull Maps onto the middle of the Tools tile and let go there.
        compose.onNodeWithText("Maps").performTouchInput {
            val mapsSlot = drag.dockSlots[0]
            val dx = folderSlot.center.x - mapsSlot.center.x
            repeat(10) { moveBy(Offset(dx / 10f, 0f)) }
        }
        compose.waitForIdle()
        assertThat(drag.dockTargetAt(drag.rootPosition)).isEqualTo(DockTarget.Onto(1))
        // Resting there arms the fold (a release while still on the move would reorder past it).
        compose.mainClock.advanceTimeBy(DOCK_FOLD_HOVER_MS + 50)
        compose.waitForIdle()
        compose.onNodeWithText("Maps").performTouchInput { up() }
        compose.waitForIdle()

        assertThat(tileDrops).containsExactly("Maps" to 1)
        assertThat(reorders).isEmpty()
    }

    @Test fun aDockAppReleasedOnAnotherTileWhileStillMovingReordersInstead() {
        show()
        val folderSlot = drag.dockSlots[1]
        compose.onNodeWithText("Maps").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(longPress + 50)
        compose.waitForIdle()
        compose.onNodeWithText("Maps").performTouchInput {
            val dx = folderSlot.center.x - drag.dockSlots[0].center.x
            repeat(10) { moveBy(Offset(dx / 10f, 0f)) }
            up()
        }
        compose.waitForIdle()

        assertThat(tileDrops).isEmpty()
        assertThat(reorders).containsExactly(listOf(7L, 1L))
    }

    @Test fun aDockFolderOpensFromTheAccessibilityClickAction() {
        show()

        compose.onNodeWithText("Tools").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()

        assertThat(opened.map { it.id }).containsExactly(7L)
    }

    @Test fun aVerticalFlickFromADockFolderOpensNothingLikeFromADockApp() {
        // The dock owns every touch that starts on it (HomeScreen's root swipe detector bails over the
        // dock so a hold's drift never half-opens the drawer): a flick that leaves the tile is dropped,
        // it neither opens the folder nor lifts it.
        show()
        compose.onNodeWithText("Tools").performTouchInput {
            down(center)
            repeat(6) { moveBy(Offset(0f, -60f)) }
            up()
        }
        compose.waitForIdle()

        assertThat(opened).isEmpty()
        assertThat(drag.isDragging).isFalse()
    }

    @Test fun aReorderAfterTheRowIdsChangedUsesTheCurrentIds() {
        // A restored backup keeps the same apps under NEW row ids; the slot's gesture detector lives on
        // (its keys are the app, not the row) and must report the ids the dock holds now.
        show()
        entries.value = listOf(DockApp(11L, maps), DockFolder(tools.copy(id = 17L)))
        compose.waitForIdle()
        val folderSlot = drag.dockSlots[1]
        compose.onNodeWithText("Maps").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(longPress + 50)
        compose.waitForIdle()
        compose.onNodeWithText("Maps").performTouchInput {
            val dx = folderSlot.center.x - drag.dockSlots[0].center.x
            repeat(10) { moveBy(Offset(dx / 10f, 0f)) }
            up()
        }
        compose.waitForIdle()

        assertThat(reorders).containsExactly(listOf(17L, 11L))
    }
}
