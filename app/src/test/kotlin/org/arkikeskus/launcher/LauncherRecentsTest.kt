package org.arkikeskus.launcher

import android.app.ActivityManager
import android.app.Application
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import org.robolectric.Robolectric
import android.content.Intent
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAppTask

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 35], application = Application::class)
class LauncherRecentsTest {
    private val context: Application = RuntimeEnvironment.getApplication()
    private val manager = shadowOf(context.getSystemService(ActivityManager::class.java))
    private val roles = shadowOf(context.getSystemService(RoleManager::class.java))

    private fun task(root: Class<*>, top: Class<*> = root, hidden: Boolean = true) =
        ShadowAppTask.newInstance().also { task ->
            shadowOf(task).setTaskInfo(ActivityManager.RecentTaskInfo().apply {
                baseIntent = Intent(context, root)
                baseActivity = ComponentName(context, root)
                topActivity = ComponentName(context, top)
            })
            task.setExcludeFromRecents(hidden)
        }

    @Test fun onlyLauncherRootsFollowTheHomeRoleOnEveryReturn() {
        val home = task(LauncherActivity::class.java)
        val settings = task(LauncherActivity::class.java, SettingsActivity::class.java)
        val pin = task(PinRequestActivity::class.java)
        val backup = task(BackupImportActivity::class.java)
        val other = task(SettingsActivity::class.java, hidden = false)
        manager.setAppTasks(listOf(home, settings, pin, backup, other))
        roles.addAvailableRole(RoleManager.ROLE_HOME)
        fun check(hidden: Boolean) {
            updateLauncherRecents(context)
            assertThat(shadowOf(home).isExcludedFromRecents).isEqualTo(hidden)
            assertThat(shadowOf(settings).isExcludedFromRecents).isEqualTo(hidden)
            assertThat(shadowOf(pin).isExcludedFromRecents).isTrue()
            assertThat(shadowOf(backup).isExcludedFromRecents).isTrue()
            assertThat(shadowOf(other).isExcludedFromRecents).isFalse()
        }
        check(false)
        roles.addHeldRole(RoleManager.ROLE_HOME)
        check(true)
        roles.removeHeldRole(RoleManager.ROLE_HOME)
        roles.addAvailableRole(RoleManager.ROLE_HOME)
        check(false)
    }

    @Test fun aRefusedRoleCheckHidesAnAlreadyListedTask() {
        val home = task(LauncherActivity::class.java, hidden = false)
        manager.setAppTasks(listOf(home))
        var asked = false
        val denied = object : ContextWrapper(context) {
            override fun getSystemService(name: String): Any? {
                if (name == Context.ROLE_SERVICE) {
                    asked = true
                    throw SecurityException("role service refused")
                }
                return super.getSystemService(name)
            }
        }
        updateLauncherRecents(denied)
        assertThat(asked).isTrue()
        assertThat(shadowOf(home).isExcludedFromRecents).isTrue()
    }

    @Config(sdk = [35], application = LauncherApplication::class)
    @Test fun launcherResumeUpdatesItsTask() = resume(LauncherActivity::class.java)

    @Config(sdk = [35], application = LauncherApplication::class)
    @Test fun settingsResumeUpdatesTheLauncherTask() = resume(SettingsActivity::class.java)

    private fun <T : android.app.Activity> resume(top: Class<T>) {
        val home = task(LauncherActivity::class.java, top)
        manager.setAppTasks(listOf(home))
        roles.addHeldRole(RoleManager.ROLE_HOME)
        val activity = Robolectric.buildActivity(top).create().start().resume().pause()
        try {
            roles.removeHeldRole(RoleManager.ROLE_HOME)
            roles.addAvailableRole(RoleManager.ROLE_HOME)
            assertThat(shadowOf(home).isExcludedFromRecents).isTrue()
            activity.resume()
            assertThat(shadowOf(home).isExcludedFromRecents).isFalse()
        } finally {
            activity.pause().stop().destroy()
        }
    }

    @Test fun aMissingRoleAnswerHidesAnAlreadyListedTask() {
        val home = task(LauncherActivity::class.java, hidden = false)
        manager.setAppTasks(listOf(home))
        updateLauncherRecents(context)
        assertThat(shadowOf(home).isExcludedFromRecents).isTrue()
    }
}
