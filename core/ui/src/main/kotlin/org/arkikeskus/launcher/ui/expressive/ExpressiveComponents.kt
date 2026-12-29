package org.arkikeskus.launcher.ui.expressive

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.arkikeskus.launcher.ui.LauncherIcons
import androidx.compose.ui.graphics.Color

@Composable
fun ExpressiveSectionTitle(text: String, color: Color = LocalExpressivePalette.current.text) {
    Text(
        text = text, color = color, fontSize = 20.sp, fontWeight = FontWeight.Bold,
        letterSpacing = (-0.2).sp,
        modifier = Modifier.padding(top = 26.dp, start = 4.dp, bottom = 12.dp),
    )
}

/** A card of the hand-made surfaces: on its own, or as a row of an [ExpressiveGroup], which then shapes it. */
@Composable
fun ExpressiveCard(
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val p = LocalExpressivePalette.current
    Surface(
        color = p.surfaceHi,
        shape = expressiveCardShape(),
        shadowElevation = expressiveCardShadow(),
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = expressiveCardGap())
            .then(if (onClick != null) Modifier.clickable(enabled = enabled, onClick = onClick) else Modifier),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

/** Accent title + dim description, with a trailing vector icon (chevron = opens a sub-screen, add =
 *  "+"); the add icon is accented, the chevron is faint. */
@Composable
fun ExpressiveActionRow(
    label: String,
    description: String,
    @DrawableRes trailingIcon: Int = LauncherIcons.ChevronRight,
    enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    ExpressiveCard(onClick = onClick, enabled = enabled) {
        leading?.invoke()
        Column(modifier = Modifier.weight(1f)) {
            Text(label, color = if (enabled) p.accent else p.dim, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text(description, color = p.dim, fontSize = 12.5.sp)
        }
        Icon(
            painter = painterResource(trailingIcon),
            contentDescription = null,
            tint = if (trailingIcon == LauncherIcons.Add) p.accent else p.faint,
            modifier = Modifier.size(22.dp),
        )
    }
}

/** A switch's colours on the hand-made surfaces: the fill when on, with the fill's own content colour as the thumb
 *  (white on most colours, dark on a light fill such as yellow); off, it is told by its thumb, not by its track. */
@Composable
fun expressiveSwitchColors(palette: ExpressivePalette = LocalExpressivePalette.current): SwitchColors =
    SwitchDefaults.colors(
        checkedTrackColor = palette.fill,
        checkedThumbColor = palette.onFill,
        checkedBorderColor = palette.fill,
        uncheckedTrackColor = palette.trackOff,
        uncheckedThumbColor = palette.thumbOff,
        uncheckedBorderColor = palette.trackOff,
    )

/** The one switch of Settings and the drawer's managers. */
@Composable
fun ExpressiveSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
        colors = expressiveSwitchColors(),
    )
}

/** A filled button: the fill with its content colour on it; disabled, both fade. */
@Composable
fun expressiveButtonColors(palette: ExpressivePalette = LocalExpressivePalette.current): ButtonColors =
    ButtonDefaults.buttonColors(
        containerColor = palette.fill,
        contentColor = palette.onFill,
        disabledContainerColor = palette.fill.copy(alpha = 0.5f),
        disabledContentColor = palette.onFill.copy(alpha = 0.7f),
    )

/** A slider drawn in the fill. Its step ticks take their track's colour, so they do not show. */
@Composable
fun expressiveSliderColors(palette: ExpressivePalette = LocalExpressivePalette.current): SliderColors =
    SliderDefaults.colors(
        thumbColor = palette.fill,
        activeTrackColor = palette.fill,
        inactiveTrackColor = palette.trackOff,
        activeTickColor = palette.fill,
        inactiveTickColor = palette.trackOff,
    )
