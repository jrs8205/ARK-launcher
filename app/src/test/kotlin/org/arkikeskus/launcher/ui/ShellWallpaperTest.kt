package org.arkikeskus.launcher.ui

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.setContent
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performClick
import org.arkikeskus.launcher.model.DockDrawerButton
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import org.arkikeskus.launcher.LauncherActivity
import org.arkikeskus.launcher.LauncherApplication
import org.arkikeskus.launcher.feature.home.HomeUiState
import org.arkikeskus.launcher.feature.home.PlacedFolder
import org.arkikeskus.launcher.model.LauncherSettings
import org.arkikeskus.launcher.model.WallpaperLook
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = LauncherApplication::class, shadows = [ShellWallpaperTest.Colours::class])
class ShellWallpaperTest {
    @get:Rule val compose = createAndroidComposeRule<LauncherActivity>()

    @Implements(WallpaperManager::class)
    class Colours {
        @Implementation fun getWallpaperColors(which: Int): WallpaperColors? = null
        @Implementation fun addOnColorsChangedListener(callback: WallpaperManager.OnColorsChangedListener, handler: Handler?) {
            listeners += callback
        }
        @Implementation fun removeOnColorsChangedListener(callback: WallpaperManager.OnColorsChangedListener) {
            listeners -= callback
        }
        companion object {
            val listeners = mutableSetOf<WallpaperManager.OnColorsChangedListener>()
        }
    }

    private val folder = PlacedFolder(12, "Wallpaper check", emptyList(), 0, 0, 0)
    private val primary = 0xfffafafa.toInt()

    @Test fun theDrawerKeepsItsDockIdsAcrossBadgeAndLabelUpdates() {
        val tile = org.arkikeskus.launcher.feature.home.DockFolder(folder)
        val frame = androidx.compose.runtime.mutableStateOf(HomeUiState(loaded = true, dockEntries = listOf(tile)))
        var ids: List<Long>? = null
        compose.runOnUiThread {
            compose.activity.setContent { ids = rememberDrawnDockIds(frame.value, 1) }
        }
        compose.waitForIdle()
        val initial = ids
        assertThat(initial).containsExactly(12L)
        compose.runOnIdle { frame.value = frame.value.copy(badges = mapOf("mail" to 2)) }
        compose.runOnIdle { assertThat(ids).isSameInstanceAs(initial) }
        compose.runOnIdle {
            frame.value = frame.value.copy(dockEntries = listOf(tile.copy(folder = folder.copy(name = "Renamed"))))
        }
        compose.runOnIdle { assertThat(ids).isSameInstanceAs(initial) }
        compose.runOnIdle { frame.value = frame.value.copy(dockEntries = emptyList()) }
        compose.runOnIdle { assertThat(ids).isEmpty() }
        compose.runOnIdle { frame.value = frame.value.copy(homeProfileId = 2) }
        compose.runOnIdle { assertThat(ids).isNull() }
        compose.runOnIdle { frame.value = HomeUiState(loaded = false, homeProfileId = 1) }
        compose.runOnIdle { assertThat(ids).isNull() }
    }

    private fun showHome() {
        val settings = LauncherSettings(automaticHomeLabels = true, defaultReminderDismissed = true)
        val frame = HomeUiState(settings = settings, loaded = true, homeProfileId = 1, entries = listOf(folder))
        compose.runOnUiThread {
            // A constant profile frame lets only the shell's live wallpaper report recolour the folder.
            compose.activity.setContent {
                LauncherShell(frame, settings, onManageProfiles = {}, homeSignals = emptyFlow(), onOpenSettings = {})
            }
        }
        compose.onNodeWithText(folder.name, useUnmergedTree = true).assertExists()
    }

    private fun announceBrightWallpaper() = compose.runOnIdle {
        val report = WallpaperColors(android.graphics.Color.valueOf(primary), null, null, WallpaperColors.HINT_SUPPORTS_DARK_TEXT)
        Colours.listeners.toList().forEach { it.onColorsChanged(report, WallpaperManager.FLAG_SYSTEM) }
    }

    private fun folderInk(): Color {
        val node = compose.onNodeWithText(folder.name, useUnmergedTree = true).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        return layouts.single().layoutInput.style.color
    }

    @Test
    @Config(sdk = [33, 34])
    fun openingTheDrawerAsksTheViewForThePlatformsTick() {
        val ticks = mutableListOf<Int>()
        val recording = object : View(compose.activity) {
            override fun performHapticFeedback(feedbackConstant: Int): Boolean = ticks.add(feedbackConstant)
        }
        val settings = LauncherSettings(drawerOpenHaptic = true, dockDrawerButton = DockDrawerButton.END,
            defaultReminderDismissed = true)
        val frame = HomeUiState(settings = settings, loaded = true, homeProfileId = 1)
        compose.runOnUiThread {
            compose.activity.setContent {
                CompositionLocalProvider(LocalView provides recording) {
                    LauncherShell(frame, settings, onManageProfiles = {}, homeSignals = emptyFlow(), onOpenSettings = {})
                }
            }
        }
        compose.onNodeWithContentDescription("Apps").performClick()
        compose.runOnIdle {
            assertThat(ticks).containsExactly(if (Build.VERSION.SDK_INT < 34) HapticFeedbackConstants.CLOCK_TICK else HapticFeedbackConstants.SEGMENT_TICK)
        }
    }

    @Test fun aFullPageOffersLockFromTheDots() = menuFromFullPage("homeMenuPageDots", false)

    @Test fun aFullLockedPageOffersUnlockFromTheStatusBar() = menuFromFullPage("homeMenuStatusBar", true)

    private fun menuFromFullPage(tag: String, locked: Boolean) {
        val settings = LauncherSettings(homeColumns = 3, homeRows = 3, showStatusBar = true,
            showPageIndicator = true, desktopLocked = locked, defaultReminderDismissed = true)
        val folders = (0 until 9).map { folder.copy(id = it + 1L, name = "Folder $it", cellX = it % 3, cellY = it / 3) }
        val frame = HomeUiState(settings = settings, loaded = true, homeProfileId = 1, entries = folders, pageCount = 2)
        var stored: Boolean? = null
        compose.runOnUiThread {
            val activity = compose.activity
            val shell = ViewModelProvider(activity)[LauncherShellViewModel::class.java]
            activity.lifecycleScope.launch { shell.settings.collect { stored = it.desktopLocked } }
            ViewModelProvider(activity)[org.arkikeskus.launcher.feature.home.HomeViewModel::class.java]
                .setDesktopLocked(locked, frame.homeProfileId)
        }
        fun awaitLock(value: Boolean) = compose.waitUntil("desktop lock reaches $value", 10_000) {
            shadowOf(Looper.getMainLooper()).idle()
            stored == value
        }
        awaitLock(locked)
        compose.runOnUiThread {
            compose.activity.setContent {
                org.arkikeskus.launcher.designsystem.theme.LauncherTheme {
                    LauncherShell(frame, settings, onManageProfiles = {}, homeSignals = emptyFlow(), onOpenSettings = {})
                }
            }
        }
        val surface = compose.onNodeWithTag(tag)
        surface.performTouchInput { down(center); up() }
        val row = compose.onNodeWithText(if (locked) "Unlock desktop" else "Lock desktop")
        row.assertDoesNotExist()
        surface.performTouchInput {
            down(androidx.compose.ui.geometry.Offset(8f, center.y))
            moveTo(androidx.compose.ui.geometry.Offset(90f, center.y))
            advanceEventTime(android.view.ViewConfiguration.getLongPressTimeout().toLong() + 150)
            up()
        }
        row.assertDoesNotExist()
        surface.performTouchInput { longClick(position = androidx.compose.ui.geometry.Offset(8f, center.y)) }
        row.assertExists()
        row.performClick()
        awaitLock(!locked)
    }

    @Test fun theShellPassesTheAnnouncedLookToHome() {
        showHome()
        assertThat(folderInk()).isEqualTo(Color.White)
        announceBrightWallpaper()
        assertThat(folderInk()).isEqualTo(Color.Black)
    }

    @Test fun theShellSavesTheAnnouncedLookInSettings() {
        showHome()
        var stored: WallpaperLook? = null
        compose.runOnUiThread {
            val activity = compose.activity
            val shell = ViewModelProvider(activity)[LauncherShellViewModel::class.java]
            activity.lifecycleScope.launch { shell.settings.collect { stored = it.lastHomeWallpaper } }
        }
        compose.waitUntil("the settings reader has loaded the initial wallpaper", 10_000) {
            shadowOf(Looper.getMainLooper()).idle()
            stored != null
        }
        assertThat(stored).isEqualTo(WallpaperLook())
        announceBrightWallpaper()
        compose.waitUntil("the shell saves the announced hint and primary colour", 10_000) {
            shadowOf(Looper.getMainLooper()).idle()
            stored == WallpaperLook(true, primary)
        }
    }
}
