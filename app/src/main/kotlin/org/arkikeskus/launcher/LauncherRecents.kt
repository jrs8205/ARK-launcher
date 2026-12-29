package org.arkikeskus.launcher

import android.app.ActivityManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context

/** A task can outlive a change of home app. Settings may be on top when we come back. */
internal fun updateLauncherRecents(context: Context) {
    val home = ComponentName(context, LauncherActivity::class.java)
    val hidden = try {
        val roles = context.getSystemService(RoleManager::class.java)
        roles == null || !roles.isRoleAvailable(RoleManager.ROLE_HOME) || roles.isRoleHeld(RoleManager.ROLE_HOME)
    } catch (_: RuntimeException) {
        true
    }
    val tasks = try {
        context.getSystemService(ActivityManager::class.java)?.appTasks ?: return
    } catch (_: RuntimeException) {
        return
    }
    for (task in tasks) {
        try {
            val info = task.taskInfo ?: continue
            if ((info.baseActivity ?: info.baseIntent?.component) == home) task.setExcludeFromRecents(hidden)
        } catch (_: RuntimeException) {
            // A task can disappear between enumeration, reading its root and setting the flag.
        }
    }
}
