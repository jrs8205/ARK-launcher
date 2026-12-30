package org.arkikeskus.launcher.ui

import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.os.Process
import android.os.UserHandle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.arkikeskus.launcher.LauncherActivity
import org.arkikeskus.launcher.LauncherApplication
import org.arkikeskus.launcher.data.HiddenAppsPassword
import org.arkikeskus.launcher.data.SettingsRepository
import org.arkikeskus.launcher.data.di.DataModule
import org.arkikeskus.launcher.data.testing.InMemoryPreferences
import org.arkikeskus.launcher.designsystem.theme.LauncherTheme
import org.arkikeskus.launcher.feature.appdrawer.AppDrawerViewModel
import org.arkikeskus.launcher.feature.home.HomeUiState
import org.arkikeskus.launcher.feature.settings.SettingsScreen
import org.arkikeskus.launcher.model.DockDrawerButton
import org.arkikeskus.launcher.model.LauncherSettings
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter.from

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = LauncherApplication::class, qualifiers = "en-w400dp-h720dp",
    shadows = [DrawerOpeningTest.DrawerSettings::class])
class DrawerOpeningTest {
    // All startup readers share the same settings. Opening the drawer must not depend on a file rename.
    @Implements(DataModule::class, isInAndroidSdk = false)
    class DrawerSettings {
        @Implementation
        @Suppress("UNUSED_PARAMETER")
        fun provideMainSettingsFile(context: Context, scope: CoroutineScope): DataStore<Preferences> =
            InMemoryPreferences().also { file ->
                val settings = SettingsRepository(file)
                runBlocking {
                    settings.setOnboardingDone()
                    settings.setDrawerKeyboard(true)
                }
            }
    }

    init {
        installFakeApp(RuntimeEnvironment.getApplication(), "com.mail", "Mail")
    }

    @get:Rule val compose = createAndroidComposeRule<LauncherActivity>()
    private val signals = MutableSharedFlow<Boolean>(extraBufferCapacity = 1)
    private lateinit var drawer: AppDrawerViewModel
    private val field get() = compose.onNodeWithTag("drawer-search-field")
    private var shows = 0
    private val keyboard = object : SoftwareKeyboardController {
        override fun show() { shows++ }
        override fun hide() = Unit
    }

    @Test fun savingInSettingsUpdatesTheAlreadyRunningDrawer() {
        show()
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            !drawer.uiState.value.passwordSet
        }
        compose.runOnUiThread {
            compose.activity.setContent { LauncherTheme { SettingsScreen(openPage = "drawer") } }
        }
        val row = "Password for hidden apps"
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            compose.onAllNodesWithText(row).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(row).performScrollTo().assertIsEnabled().performClick()
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("Rose")
        fields[1].performTextInput("Rose")
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            compose.onAllNodesWithText("Password set", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        // The drawer was loaded before the write. A separate instance would still say false.
        assertThat(drawer.uiState.value.passwordSet).isTrue()
    }

    @Test fun onlyTheLauncherWindowResizesForTheKeyboard() {
        val activity = compose.activity
        val mode = activity.packageManager.getActivityInfo(activity.componentName, 0).softInputMode
        assertThat(mode and WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST)
            .isEqualTo(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    private fun show(password: Boolean = false) {
        val settings = LauncherSettings(swipeUpForDrawer = true, dockDrawerButton = DockDrawerButton.MIDDLE,
            showDockLabels = false, defaultReminderDismissed = true)
        val frame = HomeUiState(loaded = true, homeProfileId = 1, settings = settings)
        val activity = compose.activity
        var ready = !password
        compose.runOnUiThread {
            drawer = ViewModelProvider(activity)[AppDrawerViewModel::class.java]
            if (password) activity.lifecycleScope.launch {
                val store = ReflectionHelpers.getField<SettingsRepository>(drawer, "settingsRepository")
                store.setAppHidden("com.mail/com.mail.Main/0", true)
                ReflectionHelpers.getField<HiddenAppsPassword>(drawer, "password").replace("Rose")
                ready = true
            }
            activity.setContent {
                LauncherTheme {
                    CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboard) {
                        LauncherShell(frame, settings, {}, signals, {})
                    }
                }
            }
        }
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            ready && drawer.uiState.value.drawerKeyboard
        }
        settle()
    }

    private fun settle() {
        repeat(3) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            compose.mainClock.advanceTimeBy(500)
            compose.waitForIdle()
        }
    }

    private fun dock() {
        compose.onNodeWithContentDescription("Apps").performClick()
        settle()
        field.assertIsFocused()
    }

    private fun holdAtTop() {
        compose.onRoot().performTouchInput {
            down(center)
            repeat(14) { moveBy(Offset(0f, -height / 10f), delayMillis = 16) }
        }
        settle()
        assertThat(field.fetchSemanticsNode().boundsInRoot.top).isLessThan(80f)
        field.assertIsNotFocused()
        assertThat(shows).isEqualTo(0)
    }

    @Test fun theTopOfADragIsNotItsRelease() {
        show()
        holdAtTop()
        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()
        field.assertIsFocused()
        assertThat(shows).isEqualTo(1)
    }

    @Test fun anOpeningInterruptedByHomeNeverAsksForFocus() {
        show()
        holdAtTop()
        compose.runOnIdle { signals.tryEmit(true) }
        compose.waitForIdle()
        compose.onRoot().performTouchInput { cancel() }
        compose.waitForIdle()
        field.assertIsNotFocused()
        assertThat(shows).isEqualTo(0)
    }

    @Test fun theDockButtonAsksOnceAndADragOutCannotAskAgain() {
        show()
        dock()
        assertThat(shows).isEqualTo(1)
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            drawer.uiState.value.apps.any { it.packageName == "com.mail" }
        }
        val tile = compose.onNodeWithText(drawer.uiState.value.apps.first { it.packageName == "com.mail" }.label)
        tile.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(1500)
        tile.performTouchInput { repeat(10) { moveBy(Offset(0f, 12f), delayMillis = 16) } }
        compose.waitForIdle()
        field.assertIsNotFocused()
        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()
        assertThat(shows).isEqualTo(1)
    }

    private fun reveal() {
        show(password = true)
        dock()
        field.performTextInput("Rose")
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            drawer.uiState.value.showingHidden
        }
        compose.onNodeWithText("Hidden apps").assertExists()
    }

    @Test fun backEndsTheReveal() {
        reveal()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        settle()
        assertThat(drawer.uiState.value.showingHidden).isFalse()
    }

    @Test fun aClosingPullEndsTheRevealAndAPartialPullDoesNot() {
        reveal()
        fun pull(distance: Float) {
            val heading = compose.onNodeWithText("Hidden apps")
            val start = heading.fetchSemanticsNode().boundsInRoot.center
            compose.onRoot().performTouchInput {
                down(start)
                repeat(12) { moveBy(Offset(0f, height * distance / 12), delayMillis = if (distance < 0.5f) 32 else 16) }
            }
            compose.waitForIdle()
            assertThat(heading.fetchSemanticsNode().boundsInRoot.center.y).isGreaterThan(start.y)
            compose.onRoot().performTouchInput { up() }
            settle()
        }
        pull(0.1f)
        assertThat(drawer.uiState.value.showingHidden).isTrue()
        pull(0.8f)
        assertThat(drawer.uiState.value.showingHidden).isFalse()
    }
}

private fun installFakeApp(context: Context, packageName: String, label: String, user: UserHandle = Process.myUserHandle()) {
    val applicationInfo = ApplicationInfo().apply {
        this.packageName = packageName
        flags = ApplicationInfo.FLAG_INSTALLED
    }
    val activityInfo = ActivityInfo().apply {
        this.packageName = packageName
        name = "$packageName.Main"
        nonLocalizedLabel = label
        this.applicationInfo = applicationInfo
    }
    val internalClass = Class.forName("android.content.pm.LauncherActivityInfoInternal")
    val internal: Any = ReflectionHelpers.callConstructor(
        internalClass,
        from(ActivityInfo::class.java, activityInfo),
        from(Class.forName("android.content.pm.IncrementalStatesInfo"), null),
        from(UserHandle::class.java, user),
    )
    val info: LauncherActivityInfo = ReflectionHelpers.callConstructor(
        LauncherActivityInfo::class.java,
        from(Context::class.java, context),
        from(internalClass, internal),
    )
    val launcherApps = shadowOf(context.getSystemService(LauncherApps::class.java))
    launcherApps.addApplicationInfo(user, packageName, applicationInfo)
    launcherApps.addEnabledPackage(user, packageName)
    launcherApps.addActivity(user, info)
}
