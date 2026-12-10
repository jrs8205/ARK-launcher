package org.arkikeskus.launcher.feature.home

import android.app.Application
import android.os.Process
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.google.common.truth.Truth.assertThat
import org.arkikeskus.launcher.designsystem.theme.LauncherTheme
import org.arkikeskus.launcher.model.AppItem
import org.arkikeskus.launcher.model.FolderStyle
import org.arkikeskus.launcher.ui.HomeDragController
import org.arkikeskus.launcher.ui.LocalSystemBarCovers
import org.arkikeskus.launcher.ui.SystemBarCovers
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The open folder's look (a Telegram request after 1.0.4): app names on or off, the icons' size,
 * the spacing between the rows and a background colour of its own.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en")
class FolderCardStyleTest {
    @get:Rule val compose = createComposeRule()

    private val user = Process.myUserHandle()
    private val apps = (1..8).map { AppItem("com.app$it", "Main", user, 0L, "App $it") }
    private val folder = PlacedFolder(id = 7, name = "Tools", children = apps.folderRows(), page = 0, cellX = 0, cellY = 0)
    private var style by mutableStateOf(FolderStyle())
    private val launched = mutableListOf<AppItem>()

    private fun show() {
        compose.setContent {
            LauncherTheme {
                Box(Modifier.fillMaxSize()) {
                    FolderCard(
                        folder = folder, badges = emptyMap(), badgeShowCount = false, badgeScale = 1f, locked = false,
                        dragController = HomeDragController(), onRename = {}, onAppClick = { launched += it },
                        onRenameApp = {}, onRemoveFromFolder = {}, onPinShortcut = {}, onReorder = { _, _ -> },
                        onDropOnHome = { _, _, _, _ -> }, onDropOnDock = { _, _ -> }, onDropOnRemove = {},
                        onDragOutEnd = {}, onDismiss = {}, style = style,
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun gridHeight() = compose.onNodeWithTag("folderGrid").fetchSemanticsNode().size.height
    private fun iconHeight() = compose.onNodeWithContentDescription("App 1").fetchSemanticsNode().size.height

    private fun memberColor(name: String): androidx.compose.ui.graphics.Color {
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        val node = compose.onNodeWithText(name, useUnmergedTree = true).fetchSemanticsNode()
        node.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        return layouts.single().layoutInput.style.color
    }

    @Test fun memberColourCanBeSetAndClearedOnATranslucentCard() {
        style = FolderStyle(backgroundOpacity = 0.4f)
        show()
        val initial = memberColor("App 1")
        style = style.copy(labelColor = android.graphics.Color.MAGENTA)
        assertThat(memberColor("App 1")).isEqualTo(Color.Magenta)
        style = style.copy(labelColor = null)
        assertThat(memberColor("App 1")).isEqualTo(initial)
    }

    @Test fun withoutAppNamesTheIconsStayAndStillOpenTheirApps() {
        show()
        compose.onNodeWithText("App 1").assertExists()

        style = FolderStyle(showLabels = false)
        compose.waitForIdle()

        assertThat(compose.onAllNodesWithText("App 1").fetchSemanticsNodes()).isEmpty()
        compose.onNodeWithContentDescription("App 1").performClick()
        compose.waitForIdle()
        assertThat(launched.map { it.label }).containsExactly("App 1")
    }

    @Test fun withoutAppNamesTheRowsAreShorter() {
        show()
        val withNames = gridHeight()

        style = FolderStyle(showLabels = false)
        compose.waitForIdle()

        assertThat(gridHeight()).isLessThan(withNames)
    }

    @Test fun theIconSizeSettingScalesTheIcons() {
        show()
        val normal = iconHeight()

        style = FolderStyle(iconScale = 0.7f)
        compose.waitForIdle()

        assertThat(iconHeight()).isLessThan(normal)
    }

    @Test fun theSpacingSettingPacksTheRowsTighterOrLooser() {
        show()
        val normal = gridHeight()

        style = FolderStyle(spacing = 0.5f)
        compose.waitForIdle()
        val tight = gridHeight()
        style = FolderStyle(spacing = 1.5f)
        compose.waitForIdle()

        assertThat(tight).isLessThan(normal)
        assertThat(gridHeight()).isGreaterThan(normal)
    }

    /** No colour chosen and solid: the theme's surface and its text colour, as before. Anything else
     *  takes black or white text by the contrast with what the card looks like over the home screen
     *  behind it (the wallpaper; nothing is darkened under the card since 1.2.1). */
    @Test fun theCardColours() {
        val surface = Color(0xFFFBFCFF)
        val onSurface = Color(0xFF1A1C1E)
        val blackWallpaper = 0xFF000000.toInt()
        val whiteWallpaper = 0xFFFFFFFF.toInt()
        assertThat(folderCardColors(FolderStyle(), surface, onSurface, blackWallpaper)).isEqualTo(FolderCardColors(surface, onSurface))

        val black = folderCardColors(FolderStyle(backgroundColor = 0xFF000000.toInt()), surface, onSurface, whiteWallpaper)
        assertThat(black).isEqualTo(FolderCardColors(Color.Black, Color.White))
        // The offered blue, solid: black text reads far better than white (7.9:1 against 2.65:1).
        assertThat(folderCardColors(FolderStyle(backgroundColor = 0xFF42A5F5.toInt()), surface, onSurface, blackWallpaper).content)
            .isEqualTo(Color.Black)
        // A faint light card over a dark home screen is dark: light text.
        assertThat(folderCardColors(FolderStyle(backgroundColor = 0xFFFFFFFF.toInt(), backgroundOpacity = 0.25f), surface, onSurface, blackWallpaper).content)
            .isEqualTo(Color.White)
        // A faint dark card over a white home screen is still light: dark text. (Under the 50 % scrim the
        // card used to lie on, the same card was dark and took white text.)
        assertThat(folderCardColors(FolderStyle(backgroundColor = 0xFF000000.toInt(), backgroundOpacity = 0.3f), surface, onSurface, whiteWallpaper).content)
            .isEqualTo(Color.Black)
    }

    /** The open folder darkens nothing behind it (it did, by half, until 1.2.1): the system bars' glyph
     *  colour is told of no scrim, open or closed. */
    @Test fun theOpenFolderReportsNoScrimToTheSystemBars() {
        val covers = SystemBarCovers()
        var open by mutableStateOf(true)
        compose.setContent {
            CompositionLocalProvider(LocalSystemBarCovers provides covers) {
                LauncherTheme {
                    Box(Modifier.fillMaxSize()) {
                        if (open) {
                            FolderCard(
                                folder = folder, badges = emptyMap(), badgeShowCount = false, badgeScale = 1f, locked = false,
                                dragController = HomeDragController(), onRename = {}, onAppClick = {},
                                onRenameApp = {}, onRemoveFromFolder = {}, onPinShortcut = {}, onReorder = { _, _ -> },
                                onDropOnHome = { _, _, _, _ -> }, onDropOnDock = { _, _ -> }, onDropOnRemove = {},
                                onDragOutEnd = {}, onDismiss = {},
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        assertThat(covers.homeDim).isEqualTo(0f)

        open = false
        compose.waitForIdle()
        assertThat(covers.homeDim).isEqualTo(0f)
    }

    /** The editor's "Delete folder" is the theme's accent on the theme's card; on any other card it takes
     *  the card's own text colour (a pale accent on a white card of the user's was unreadable). */
    @Test fun theDeleteButtonReadsOnTheCard() {
        val onSurface = Color(0xFFE2E2E9)
        val accent = Color(0xFFB0C6FF)
        assertThat(folderActionColor(FolderCardColors(Color(0xFF111318), onSurface), themeText = onSurface, accent = accent)).isEqualTo(accent)
        assertThat(folderActionColor(FolderCardColors(Color.White, Color.Black), themeText = onSurface, accent = accent)).isEqualTo(Color.Black)
    }

    /** The theme's own light surface at 20 % over a black wallpaper is a nearly black card: its text
     *  must turn light too, not stay the theme's dark one. */
    @Test fun theThemesSurfaceMadeSeeThroughTakesReadableText() {
        val surface = Color(0xFFFBFCFF)
        val onSurface = Color(0xFF1A1C1E)
        val faint = folderCardColors(FolderStyle(backgroundOpacity = 0.2f), surface, onSurface, wallpaper = 0xFF000000.toInt())
        assertThat(faint.container).isEqualTo(surface.copy(alpha = 0.2f))
        assertThat(faint.content).isEqualTo(Color.White)
        // Nearly solid it is still a light card.
        assertThat(folderCardColors(FolderStyle(backgroundOpacity = 0.9f), surface, onSurface, wallpaper = 0xFF000000.toInt()).content)
            .isEqualTo(Color.Black)
    }
}
