package org.arkikeskus.launcher.feature.home

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import org.arkikeskus.launcher.ui.HomeDragController
import org.arkikeskus.launcher.ui.awaitHoldRelease
import kotlin.math.roundToInt

@Composable
internal fun Modifier.homeMenuHold(
    dragController: HomeDragController,
    above: Boolean,
    onOpen: (IntOffset, Boolean) -> Unit,
): Modifier {
    var bounds by remember { mutableStateOf(Rect.Zero) }
    val open by rememberUpdatedState(onOpen)
    val haptics = LocalHapticFeedback.current
    fun show(x: Float) {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        open(IntOffset(x.roundToInt(), (if (above) bounds.top else bounds.bottom).roundToInt()), above)
    }
    return onGloballyPositioned { bounds = it.boundsInRoot() }
        .semantics { onLongClick { show(bounds.center.x); true } }
        .pointerInput(dragController, above, haptics) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    do {
                        val change = awaitPointerEvent().changes.singleOrNull()
                        if (change == null || change.id != down.id || !change.pressed || change.isConsumed ||
                            (change.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                    } while (true)
                    true
                }
                if (ended == null && !dragController.homeMenuHeld) {
                    // The root checks this before the held finger's moves reach this modifier.
                    dragController.homeMenuHeld = true
                    try {
                        show(bounds.left + down.position.x)
                        awaitHoldRelease(down.id)
                    } finally {
                        dragController.homeMenuHeld = false
                    }
                }
            }
        }
}
