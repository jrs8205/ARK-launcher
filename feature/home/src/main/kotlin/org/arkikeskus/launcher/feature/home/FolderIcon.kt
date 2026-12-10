package org.arkikeskus.launcher.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.arkikeskus.launcher.model.CustomIcon
import org.arkikeskus.launcher.ui.component.AppIcon
import org.arkikeskus.launcher.ui.component.AppLabel
import org.arkikeskus.launcher.ui.component.NotificationBadge
import org.arkikeskus.launcher.ui.component.PickedIcon

/**
 * A home-screen folder: a rounded tile showing a 2×2 preview of the first four children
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
    // EVERYTHING inside scales with the tile — padding and gap included. A fixed padding/gap
    // with linearly scaled icons inverted the margin below ~45dp tiles (6–7 columns on a
    // narrow screen), squeezing the 2×2 preview asymmetrically out of its card.
    val scale = size / 52.dp
    Box(
        modifier = Modifier
            .size(size)
            .then(if (contentDescription == null) Modifier else Modifier.semantics { this.contentDescription = contentDescription })
            .background(Color.White.copy(alpha = 0.22f), RoundedCornerShape(15.dp))
            .padding(6.dp * scale),
        contentAlignment = Alignment.Center,
    ) {
        val mini = 17.dp * scale
        Column(verticalArrangement = Arrangement.spacedBy(2.dp * scale)) {
            PreviewRow(children.getOrNull(0), children.getOrNull(1), mini, gap = 2.dp * scale)
            PreviewRow(children.getOrNull(2), children.getOrNull(3), mini, gap = 2.dp * scale)
        }
    }
}

@Composable
private fun PreviewRow(left: FolderChild?, right: FolderChild?, size: Dp, gap: Dp = 2.dp) {
    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
        PreviewSlot(left, size)
        PreviewSlot(right, size)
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
