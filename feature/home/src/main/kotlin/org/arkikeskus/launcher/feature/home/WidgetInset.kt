package org.arkikeskus.launcher.feature.home

import androidx.compose.ui.unit.Dp
import kotlin.math.roundToInt
import androidx.compose.ui.unit.dp

/** A widget's margin inside its cells, sideways and up/down ([widgetInsets]). */
internal data class WidgetInsets(val horizontal: Dp, val vertical: Dp)

/** Match the sides of the icon column. The full row height remains available to the provider. */
internal fun widgetInsets(cellWidth: Dp, iconSize: Dp, alignWithIcons: Boolean): WidgetInsets =
    WidgetInsets(if (alignWithIcons) widgetSideInsetDp(cellWidth.value, iconSize.value).dp else 0.dp, 0.dp)

internal fun widgetSideInsetDp(cellWidthDp: Float, iconDp: Float): Float =
    ((cellWidthDp - iconDp) / 2f).coerceAtLeast(0f)

/**
 * [insets] for a widget placed in a span of [spanWidthDp] x [spanHeightDp]: never so much that it is left less
 * than [minWidthDp] x [minHeightDp], the smallest its provider supports. The setting does not touch the layout, so
 * a widget placed before it was on may fill its cells exactly: that one keeps its size rather than clip its content.
 */
internal fun insetsWithinMinimum(
    insets: WidgetInsets, spanWidthDp: Float, spanHeightDp: Float, minWidthDp: Float, minHeightDp: Float, density: Float,
): WidgetInsets {
    // Padding is applied twice in whole pixels. An odd spare pixel stays inside the widget.
    fun limit(span: Float, minimum: Float): Dp {
        val sparePixels = ((span * density).roundToInt() - (minimum * density).roundToInt()).coerceAtLeast(0)
        return ((sparePixels / 2) / density).dp
    }
    return WidgetInsets(minOf(insets.horizontal, limit(spanWidthDp, minWidthDp)),
        minOf(insets.vertical, limit(spanHeightDp, minHeightDp)))
}
