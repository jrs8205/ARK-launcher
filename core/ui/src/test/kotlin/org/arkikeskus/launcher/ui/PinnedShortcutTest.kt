package org.arkikeskus.launcher.ui

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.os.Process
import android.os.UserHandle
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowToast

@Implements(LauncherApps::class)
class ReportedPins {
    companion object { var requested = emptyList<String>() }

    @Implementation
    fun getShortcuts(query: LauncherApps.ShortcutQuery, user: UserHandle): List<ShortcutInfo> = listOf(
        ShortcutInfo.Builder(RuntimeEnvironment.getApplication(), "system").setShortLabel("System").build(),
    )

    @Implementation
    fun pinShortcuts(pkg: String, ids: List<String>, user: UserHandle) { requested = ids.toList() }
}

/** A shortcut pinned on home: what it resolves to, and what tapping it does when it can't start. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PinnedShortcutTest {
    private val context: Application = RuntimeEnvironment.getApplication()
    private val launcherApps = context.getSystemService(LauncherApps::class.java)

    /** Publishes a shortcut of this test package the way the system hands it to a launcher. */
    private fun publish(id: String, disabled: Boolean = false, disabledMessage: String? = null): ShortcutInfo {
        val info = ShortcutInfo.Builder(context, id)
            .setShortLabel("Mia")
            .setLongLabel("Chat with Mia")
            .setActivity(ComponentName(context.packageName, "${context.packageName}.Main"))
            .setIntent(Intent(Intent.ACTION_VIEW))
            .apply { if (disabledMessage != null) setDisabledMessage(disabledMessage) }
            .build()
        if (disabled) {
            // The system sets this flag when the app disables the shortcut; it has no public setter.
            val flag = ShortcutInfo::class.java.getField("FLAG_DISABLED").getInt(null)
            ShortcutInfo::class.java.getMethod("addFlags", Int::class.javaPrimitiveType).invoke(info, flag)
        }
        shadowOf(launcherApps).addDynamicShortcut(info)
        return info
    }

    @Test fun aShortcutTheAppDisabledStillResolvesWithTheAppsReason() {
        val info = publish("chat-mia", disabled = true, disabledMessage = "This chat was deleted")

        val resolved = AppShortcuts.resolve(context, context.packageName, userSerial = 0L, info = info)

        assertThat(resolved).isNotNull()
        assertThat(resolved.enabled).isFalse()
        assertThat(resolved.disabledMessage).isEqualTo("This chat was deleted")
    }

    @Test fun anEnabledShortcutResolvesAsEnabled() {
        val info = publish("chat-mia")

        val resolved = AppShortcuts.resolve(context, context.packageName, userSerial = 0L, info = info)

        assertThat(resolved.label).isEqualTo("Chat with Mia")
        assertThat(resolved.enabled).isTrue()
    }

    @Config(shadows = [ReportedPins::class])
    @Test fun pinningAddsToTheSystemListAndThePagesHeldInFolders() = runTest {
        ReportedPins.requested = emptyList()
        val item = AppShortcuts.Item(context.packageName, "new", Process.myUserHandle(), 0, "New", "New", null)
        assertThat(AppShortcuts.pin(context, item, listOf("folder", "system"))).isTrue()
        assertThat(ReportedPins.requested).containsExactly("new", "system", "folder")
    }

    private val unavailable get() = context.getString(R.string.shortcut_unavailable)

    @Test fun tappingAShortcutTheAppDisabledShowsTheAppsReason() {
        AppShortcuts.startById(context, context.packageName, "chat-mia", 0L, enabled = false, disabledMessage = "This chat was deleted")

        assertThat(ShadowToast.getTextOfLatestToast()).isEqualTo("This chat was deleted")
    }

    @Test fun aDisabledShortcutWithoutAReasonSaysItIsNotAvailable() {
        AppShortcuts.startById(context, context.packageName, "chat-mia", 0L, enabled = false, disabledMessage = null)

        assertThat(ShadowToast.getTextOfLatestToast()).isEqualTo(unavailable)
    }

    // Robolectric's startShortcut always throws, like a real start of a shortcut that is gone.
    @Test fun aPinnedShortcutThatFailsToStartSaysItIsNotAvailable() {
        publish("chat-mia")

        AppShortcuts.startById(context, context.packageName, "chat-mia", 0L, enabled = true, disabledMessage = null)

        assertThat(ShadowToast.getTextOfLatestToast()).isEqualTo(unavailable)
    }

    @Test fun aPopupShortcutThatFailsToStartSaysItIsNotAvailable() {
        publish("chat-mia")
        val item = AppShortcuts.Item(context.packageName, "chat-mia", Process.myUserHandle(), 0L, "Chat with Mia", "Mia", null)

        AppShortcuts.start(context, item)

        assertThat(ShadowToast.getTextOfLatestToast()).isEqualTo(unavailable)
    }
}
