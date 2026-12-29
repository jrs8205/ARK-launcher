package org.arkikeskus.launcher.feature.settings

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import org.arkikeskus.launcher.ui.expressive.LocalExpressivePalette
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import org.arkikeskus.launcher.ui.expressive.ExpressiveActionRow

internal const val DISCUSSIONS_URL = "https://github.com/jrs8205/ARK-launcher/discussions"
internal const val TELEGRAM_URL = "https://t.me/ARKLauncherUpdates"
internal const val REDDIT_URL = "https://www.reddit.com/r/ArkLauncher/"

internal const val INSTAGRAM_URL = "https://www.instagram.com/jrs8205_developer/"

@Composable
private fun ServiceMark(@DrawableRes drawable: Int, row: Int) {
    Icon(
        painterResource(drawable), contentDescription = null, tint = LocalExpressivePalette.current.accent,
        modifier = Modifier.padding(end = 12.dp).size(22.dp).testTag("feedback-mark-$row"),
    )
}

@Composable
internal fun FeedbackRows(onOpen: (String) -> Unit) {
    SettingRow("FB1") {
        ExpressiveActionRow(
            label = stringResource(R.string.settings_feedback_discussions),
            description = stringResource(R.string.settings_feedback_discussions_desc),
            leading = { ServiceMark(R.drawable.ic_feedback_github, 1) },
        ) { onOpen(DISCUSSIONS_URL) }
    }
    SettingRow("FB2") {
        ExpressiveActionRow(
            label = stringResource(R.string.settings_feedback_telegram),
            description = stringResource(R.string.settings_feedback_telegram_desc),
            leading = { ServiceMark(R.drawable.ic_feedback_telegram, 2) },
        ) { onOpen(TELEGRAM_URL) }
    }
    SettingRow("FB3") {
        ExpressiveActionRow(
            label = stringResource(R.string.settings_feedback_reddit),
            description = stringResource(R.string.settings_feedback_reddit_desc),
            leading = { ServiceMark(R.drawable.ic_feedback_reddit, 3) },
        ) { onOpen(REDDIT_URL) }
    }
    SettingRow("FB4") {
        ExpressiveActionRow(
            label = stringResource(R.string.settings_feedback_instagram),
            description = stringResource(R.string.settings_feedback_instagram_desc),
            leading = { ServiceMark(R.drawable.ic_feedback_instagram, 4) },
        ) { onOpen(INSTAGRAM_URL) }
    }
}
