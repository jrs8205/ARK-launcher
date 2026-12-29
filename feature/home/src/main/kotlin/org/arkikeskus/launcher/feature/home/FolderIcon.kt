package org.arkikeskus.launcher.feature.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.arkikeskus.launcher.model.CustomIcon
import org.arkikeskus.launcher.ui.FolderPlate
import org.arkikeskus.launcher.ui.component.AppIcon
import org.arkikeskus.launcher.ui.component.AppLabel
import org.arkikeskus.launcher.ui.component.NotificationBadge
import org.arkikeskus.launcher.ui.component.PickedIcon

/**
 * A home-screen folder: a tile showing a 2×2 preview of the first four children
 * — or the [customIcon] the user picked for it instead — an optional label, and a notification badge
 * (aggregated from its contents). With [showName] off the label block stays (the tile keeps its place
 * beside the app icons) but shows no name (issue #17); the preview then carries the name for TalkBack,
 * so hiding the text never hides the folder from an accessibility user.
 */
@Composable
fun FolderIcon(
    name: String,
    children: List<FolderChild>,
    showLabel: Boolean,
    badgeCount: Int,
    badgeShowCount: Boolean,
    badgeScale: Float = 1f,
    labelColor: Color = Color.White,
    size: Dp = 52.dp,
    modifier: Modifier = Modifier,
    customIcon: CustomIcon? = null,
    showName: Boolean = true,
) {
    // The label speaks the name while it is on screen; without one (names or labels off) the preview
    // does, once. A picked icon describes itself (PickedIcon), its fallback preview like any other.
    val spokenName = if (showLabel && showName) null else name
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(contentAlignment = Alignment.TopEnd) {
            if (customIcon != null) {
                // Its pack uninstalled or its picture gone: the preview again, never a blank tile.
                PickedIcon(customIcon, size, contentDescription = name, fallback = { FolderPreview(children, size, spokenName) })
            } else {
                FolderPreview(children, size, spokenName)
            }
            NotificationBadge(count = badgeCount, showCount = badgeShowCount, scale = badgeScale)
        }
        // Home-only tile in a fixed centred cell: reserve the full label block (see AppLabel).
        if (showLabel) AppLabel(if (showName) name else "", labelColor, reserveLines = true)
    }
}

/** The folder's 2×2 preview of its first four apps, described as [contentDescription] when given. */
@Composable
private fun FolderPreview(children: List<FolderChild>, size: Dp, contentDescription: String?) {
    FolderPlate(size, Color.White.copy(alpha = 0.22f), contentDescription, drawer = false) { index, mini ->
        PreviewSlot(children.getOrNull(index), mini)
    }
}

@Composable
private fun PreviewSlot(app: FolderChild?, size: Dp) {
    if (app == null) {
        Spacer(Modifier.size(size))
    } else if (app is FolderChild.Shortcut) {
        ShortcutIconContent(app.shortcut, showLabel = false, iconSize = size)
    } else if (app is FolderChild.App) {
        AppIcon(appItem = app.app, labelColor = Color.Transparent, showLabel = false, iconSize = size)
    }
}
