package org.arkikeskus.launcher.feature.appdrawer

import android.app.Application
import androidx.compose.ui.unit.dp
import android.os.Process
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.arkikeskus.launcher.designsystem.theme.LauncherTheme
import org.arkikeskus.launcher.model.AppItem
import org.arkikeskus.launcher.model.FolderStyle
import org.arkikeskus.launcher.ui.component.LocalAppLabelLines
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A drawer folder with more apps than its card shows at once: the card shows whole rows under its title and
 * scrolls for the rest. The whole card used to scroll under a fixed height, which ended in the middle of a
 * row: icons without their names, or names cut through (a user's report, 2026-11-18).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w360dp-h640dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DrawerFolderCardRowsTest {
    @get:Rule val compose = createComposeRule()

    private val user = Process.myUserHandle()

    private fun folderOf(names: List<String>) =
        DrawerFolderUi(id = 1, name = "Tools", apps = names.mapIndexed { i, name -> AppItem("com.app$i", "Main", user, 0L, name) })

    private var themeSurface = androidx.compose.ui.graphics.Color.Unspecified
    private var defaultInk = androidx.compose.ui.graphics.Color.Unspecified
    private val backdrop = androidx.compose.runtime.mutableIntStateOf(android.graphics.Color.BLACK)
    private val style = androidx.compose.runtime.mutableStateOf(FolderStyle())

    private fun show(folder: DrawerFolderUi, labelLines: Int = 1, modifier: Modifier = Modifier) {
        compose.setContent {
            LauncherTheme {
                CompositionLocalProvider(LocalAppLabelLines provides labelLines) {
                    themeSurface = androidx.compose.material3.MaterialTheme.colorScheme.surface
                    defaultInk = org.arkikeskus.launcher.ui.expressive.LocalExpressivePalette.current.text
                    Box(modifier.fillMaxSize()) {
                        DrawerFolderCard(
                            folder = folder,
                            bounds = Rect(left = 20f, top = 40f, right = 100f, bottom = 120f),
                            columns = 4,
                            style = style.value,
                            backdrop = backdrop.intValue,
                            badges = emptyMap(),
                            badgeShowCount = false,
                            badgeScale = 1f,
                            onAppClick = {},
                            onAppLongClick = { _, _ -> },
                            onDismiss = {},
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    /** The apps of the card as they are laid out: each an icon with its name, one node per app. */
    private fun cells(): List<SemanticsNode> =
        compose.onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag(DRAWER_FOLDER_CARD_TAG))).fetchSemanticsNodes()

    /** Every app that shows at all shows whole (its icon AND its name), and the list ends where its last row ends. */
    private fun assertWholeRows() {
        val shown = cells().filter { it.boundsInRoot.height > 0f }
        assertThat(shown).isNotEmpty()
        for (cell in shown) {
            assertWithMessage("the part that shows of an app %s px tall", cell.size.height)
                .that(cell.boundsInRoot.height).isWithin(2f).of(cell.size.height.toFloat())
        }
        val list = compose.onNodeWithTag(DRAWER_FOLDER_ROWS_TAG).fetchSemanticsNode().boundsInRoot
        assertWithMessage("the list's end against its last row's").that(list.bottom).isWithin(2f).of(shown.maxOf { it.boundsInRoot.bottom })
    }

    private fun memberColor(name: String): androidx.compose.ui.graphics.Color {
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        val node = compose.onNodeWithText(name, useUnmergedTree = true).fetchSemanticsNode()
        node.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        return layouts.single().layoutInput.style.color
    }

    @Test fun cardMemberColourCanBeSetAndCleared() {
        show(folderOf(listOf("Mail")))
        val initial = memberColor("Mail")
        assertThat(initial).isEqualTo(defaultInk)
        assertThat(memberColor("Tools")).isEqualTo(defaultInk)
        style.value = FolderStyle(labelColor = android.graphics.Color.MAGENTA)
        assertThat(memberColor("Mail")).isEqualTo(androidx.compose.ui.graphics.Color.Magenta)
        style.value = FolderStyle()
        assertThat(memberColor("Mail")).isEqualTo(initial)
    }

    @Test fun theSameTranslucentFolderChoosesInkOverTheDrawersLightAndDarkBackdrops() {
        style.value = FolderStyle(backgroundColor = android.graphics.Color.GRAY, backgroundOpacity = 0.2f)
        show(folderOf(listOf("Mail")))
        assertThat(memberColor("Tools")).isEqualTo(androidx.compose.ui.graphics.Color.White)
        backdrop.intValue = android.graphics.Color.WHITE
        assertThat(memberColor("Tools")).isEqualTo(androidx.compose.ui.graphics.Color.Black)
        assertThat(memberColor("Mail")).isEqualTo(androidx.compose.ui.graphics.Color.Black)
        style.value = style.value.copy(labelColor = android.graphics.Color.MAGENTA)
        assertThat(memberColor("Mail")).isEqualTo(androidx.compose.ui.graphics.Color.Magenta)
        assertThat(memberColor("Tools")).isEqualTo(androidx.compose.ui.graphics.Color.Black)
    }

    // Inspect the layers of the real popup. A window capture flattens the rounded corners
    // against its backdrop even when the row has no elevation.
    private fun assertPopupElevation(text: String) {
        val node = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
        compose.runOnIdle {
            val elevations = generateSequence(node.layoutInfo.coordinates) { it.parentCoordinates }
                .mapNotNull { coordinates ->
                    val layer = org.robolectric.util.ReflectionHelpers.getField<Any?>(coordinates, "layer")
                        ?: return@mapNotNull null
                    org.robolectric.util.ReflectionHelpers.getField<androidx.compose.ui.graphics.layer.GraphicsLayer>(
                        layer, "graphicsLayer",
                    ).shadowElevation
                }.toList()
            assertThat(elevations).contains(with(compose.density) { 10.dp.toPx() })
        }
    }

    @Test fun theOpaqueDrawerFolderCastsAShadow() {
        style.value = FolderStyle(backgroundColor = android.graphics.Color.GREEN, backgroundOpacity = 1f)
        show(folderOf(listOf("Mail")))
        assertPopupElevation("Mail")
    }

    @Test fun theOpaqueAppMenuCastsAShadow() {
        compose.setContent {
            LauncherTheme {
                org.arkikeskus.launcher.ui.AppActionPopup(
                    app = folderOf(listOf("Mail")).apps.single(),
                    anchor = androidx.compose.ui.unit.IntOffset(200, 200),
                    preferAbove = false,
                    actions = listOf(org.arkikeskus.launcher.ui.PopupAction("App info") {}),
                    onDismiss = {},
                    shortcutsOf = { emptyList() },
                )
            }
        }
        assertPopupElevation("App info")
    }

    @Test fun theTranslucentFolderHasAnEvenFillFromEdgeToMiddle() {
        backdrop.intValue = android.graphics.Color.WHITE
        style.value = FolderStyle(backgroundColor = android.graphics.Color.GREEN, backgroundOpacity = 0.6f)
        show(folderOf(listOf("Mail")), modifier = Modifier.background(Color.White))
        val pixels = compose.onNodeWithTag(DRAWER_FOLDER_CARD_TAG).captureToImage().toPixelMap()
        // The only app is on the left. Both samples are over the empty part of the same row.
        val y = pixels.height / 2
        assertWithMessage("card fill near its right edge").that(pixels[pixels.width - 2, y])
            .isEqualTo(pixels[pixels.width / 2, y])
    }

    @Test fun thePaintedCardUsesTheChosenFillAndLetsTheBackdropThrough() {
        val green = android.graphics.Color.rgb(24, 208, 55)
        style.value = FolderStyle(backgroundColor = green)
        show(folderOf(listOf("Mail")))
        fun fill() = compose.onNodeWithTag(DRAWER_FOLDER_CARD_TAG).captureToImage().toPixelMap().let {
            it[it.width * 3 / 4, it.height / 2]
        }
        val solid = fill()
        assertThat(solid.green).isWithin(0.02f).of(208f / 255)
        assertThat(solid.red).isWithin(0.02f).of(24f / 255)
        style.value = FolderStyle(backgroundColor = green, backgroundOpacity = 0.2f)
        assertThat(fill()).isNotEqualTo(solid)
        style.value = FolderStyle(backgroundColor = themeSurface.toArgb())
        val sameAsSurface = fill()
        assertThat(sameAsSurface.red).isWithin(0.01f).of(themeSurface.red)
        assertThat(sameAsSurface.green).isWithin(0.01f).of(themeSurface.green)
    }


    @Test fun editorMembersKeepTheirSurfaceColour() {
        var surfaceInk = androidx.compose.ui.graphics.Color.Unspecified
        compose.setContent {
            LauncherTheme {
                surfaceInk = androidx.compose.material3.MaterialTheme.colorScheme.onSurface
                DrawerFolderMembers(folderOf(listOf("Mail")).apps, 4, emptyMap(), false, 1f, {}, {})
            }
        }
        assertThat(memberColor("Mail")).isEqualTo(surfaceInk)
    }

    @Test fun aFullFolderShowsWholeRows() {
        show(folderOf((1..30).map { "App $it" }))

        assertWholeRows()
        // The title stays where it is: only the apps scroll.
        compose.onNodeWithTag(DRAWER_FOLDER_CARD_TAG).assertExists()
    }

    @Test fun rowsWithNamesOnTwoLinesAreWholeToo() {
        // One long name among short ones: every row is as tall as a row whose names wrap.
        show(folderOf((1..30).map { if (it == 2) "A calendar with a very long name indeed" else "App $it" }), labelLines = 2)

        assertWholeRows()
    }

    @Test fun aSmallFolderIsAsTallAsItsApps() {
        show(folderOf(listOf("Mail", "Maps", "Notes")))

        assertWholeRows()
        assertThat(cells()).hasSize(3)
    }
}
