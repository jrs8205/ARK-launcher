package org.arkikeskus.launcher.ui

import android.os.Build
import androidx.core.view.HapticFeedbackConstantsCompat

internal fun drawerOpeningTick(sdk: Int): Int =
    if (sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        HapticFeedbackConstantsCompat.SEGMENT_TICK
    } else {
        HapticFeedbackConstantsCompat.CLOCK_TICK
    }

/** One opening decision covers the gesture and the animation that follows its release. */
internal class DrawerOpeningFeedback {
    private var openingOrOpen = false

    fun beginDrag(progress: Float) {
        if (progress <= 0f) openingOrOpen = false
        if (progress >= 1f) openingOrOpen = true
    }

    fun decide(open: Boolean, enabled: Boolean): Boolean {
        val tick = enabled && open && !openingOrOpen
        openingOrOpen = open
        return tick
    }
}
