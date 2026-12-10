package org.arkikeskus.launcher.feature.settings

import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.app.Application
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en")
class DefaultLauncherRowTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val attempted = mutableListOf<String>()
    private val missing = mutableSetOf<String>()
    private val roles get() = shadowOf(compose.activity.getSystemService(RoleManager::class.java))
    private val registry = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(
            requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?,
        ) {
            val action = (input as Intent).action!!
            attempted += action
            if (action in missing) throw ActivityNotFoundException(action)
        }
    }

    private fun show(default: Boolean) {
        roles.addAvailableRole(RoleManager.ROLE_HOME)
        if (default) roles.addHeldRole(RoleManager.ROLE_HOME)
        val owner = object : ActivityResultRegistryOwner { override val activityResultRegistry = registry }
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) { DefaultLauncherRow() }
        }
    }

    private fun tap() = compose.onNodeWithText("Set as default launcher").performClick()

    @Test fun theCurrentHomeOpensTheSystemHomeChoice() {
        show(true)
        tap()
        assertThat(attempted).containsExactly(Settings.ACTION_HOME_SETTINGS)
    }

    @Test fun theDefaultAppsPageIsTriedWhenTheHomeChoiceIsMissing() {
        missing += Settings.ACTION_HOME_SETTINGS
        show(true)
        tap()
        assertThat(attempted).containsExactly(Settings.ACTION_HOME_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS).inOrder()
    }

    @Test fun missingBothSystemPagesLeavesTheRowUsable() {
        missing += listOf(Settings.ACTION_HOME_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
        show(true)
        tap()
        assertThat(attempted).containsExactly(Settings.ACTION_HOME_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS).inOrder()
        compose.onNodeWithText("ARK-Launcher is your default launcher. Tap to change.").assertExists()
    }

    @Test fun anUnselectedHomeRequestsTheRoleAndDescribesIt() {
        show(false)
        compose.onNodeWithText("Tap to set ARK-Launcher as your home app").assertExists()
        tap()
        assertThat(attempted).containsExactly(compose.activity.getSystemService(RoleManager::class.java).createRequestRoleIntent(RoleManager.ROLE_HOME).action)
    }

    @Test fun theCurrentHomeDescribesHowToChangeIt() {
        show(true)
        compose.onNodeWithText("ARK-Launcher is your default launcher. Tap to change.").assertExists()
    }
}
