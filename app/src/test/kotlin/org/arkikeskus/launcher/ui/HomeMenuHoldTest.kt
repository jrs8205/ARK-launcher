package org.arkikeskus.launcher.ui

import androidx.activity.compose.setContent
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import com.google.common.truth.Truth.assertThat
import org.arkikeskus.launcher.LauncherActivity
import org.arkikeskus.launcher.LauncherApplication
import org.arkikeskus.launcher.designsystem.theme.LauncherTheme
import org.arkikeskus.launcher.feature.home.HomeScreen
import org.arkikeskus.launcher.feature.home.HomeUiState
import org.arkikeskus.launcher.model.LauncherSettings
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = LauncherApplication::class, shadows = [HomeMenuHoldTest.Shade::class])
class HomeMenuHoldTest {
    @get:Rule val compose = createAndroidComposeRule<LauncherActivity>()

    @Implements(className = "android.app.StatusBarManager", isInAndroidSdk = false)
    class Shade {
        @Implementation fun expandNotificationsPanel() { opens++ }
        companion object { var opens = 0 }
    }

    @Test fun thePageDotsKeepAnUpwardSwipeAfterOpeningTheMenu() =
        checkMenuDrift("homeMenuPageDots", Offset(0f, -160f))

    @Test fun thePageDotsKeepASidewaysSwipeAfterOpeningTheMenu() =
        checkMenuDrift("homeMenuPageDots", Offset(-180f, 0f))

    @Test fun theStatusBarKeepsAnUpwardSwipeAfterOpeningTheMenu() =
        checkMenuDrift("homeMenuStatusBar", Offset(0f, -160f))

    @Test fun theStatusBarKeepsADownwardSwipeAfterOpeningTheMenu() =
        checkMenuDrift("homeMenuStatusBar", Offset(0f, 160f))

    @Test fun theStatusBarKeepsASidewaysSwipeAfterOpeningTheMenu() =
        checkMenuDrift("homeMenuStatusBar", Offset(-180f, 0f))

    @Test fun aMenuHoldPreservesTheSwipeBlockUsedByTheWidgetEditor() =
        checkMenuDrift("homeMenuPageDots", Offset(-180f, 0f), widgetEditorOpen = true)

    private fun checkMenuDrift(tag: String, delta: Offset, widgetEditorOpen: Boolean = false) {
        val drag = HomeDragController()
        val settings = LauncherSettings(showPageIndicator = true, showStatusBar = true,
            swipeUpForDrawer = true, swipeDownForNotifications = true, defaultReminderDismissed = true)
        val frame = HomeUiState(loaded = true, homeProfileId = 1, settings = settings, pageCount = 2)
        var drawerRequests = 0
        val consumedMoves = mutableListOf<Boolean>()
        Shade.opens = 0
        compose.runOnUiThread {
            compose.activity.setContent {
                LauncherTheme {
                    HomeScreen(frame, dragController = drag,
                        onOpenDrawer = { drawerRequests++ }, onDrawerDrag = { drawerRequests++ },
                        onOpenSettings = {}, onManageProfiles = {},
                        modifier = Modifier.pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val change = awaitPointerEvent(PointerEventPass.Final).changes.first()
                                    if (change.pressed && change.position != change.previousPosition) consumedMoves += change.isConsumed
                                }
                            }
                        })
                }
            }
        }
        val surface = compose.onNodeWithTag(tag)
        // The workspace sets this for as long as a widget editor is open.
        if (widgetEditorOpen) compose.runOnIdle { drag.localGestureActive = true }
        surface.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(650)
        val menu = compose.onNodeWithText("Lock desktop")
        menu.assertExists()
        surface.performTouchInput { moveTo(center + delta / 2f); moveTo(center + delta); up() }
        compose.waitForIdle()
        assertThat(drawerRequests).isEqualTo(0)
        assertThat(Shade.opens).isEqualTo(0)
        assertThat(drag.currentPage).isEqualTo(0)
        assertThat(consumedMoves).containsExactly(true, true)
        menu.assertExists()
        assertThat(drag.homeMenuHeld).isFalse()
        assertThat(drag.localGestureActive).isEqualTo(widgetEditorOpen)
    }
}
