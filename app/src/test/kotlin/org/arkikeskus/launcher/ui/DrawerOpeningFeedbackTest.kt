package org.arkikeskus.launcher.ui

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DrawerOpeningFeedbackTest {
    @Test fun openingUsesAHapticConstantKnownToTheRunningSystem() {
        for (sdk in 30..33) {
            assertThat(drawerOpeningTick(sdk)).isEqualTo(android.view.HapticFeedbackConstants.CLOCK_TICK)
        }
        for (sdk in 34..37) {
            assertThat(drawerOpeningTick(sdk)).isEqualTo(android.view.HapticFeedbackConstants.SEGMENT_TICK)
        }
    }

    @Test fun onlyANewOpeningDecisionTicks() {
        val feedback = DrawerOpeningFeedback()
        feedback.beginDrag(0f)
        assertThat(feedback.decide(open = false, enabled = true)).isFalse()
        feedback.beginDrag(0f)
        assertThat(feedback.decide(open = true, enabled = true)).isTrue()
        assertThat(feedback.decide(open = true, enabled = true)).isFalse()
        feedback.beginDrag(1f)
        assertThat(feedback.decide(open = true, enabled = true)).isFalse()
        assertThat(feedback.decide(open = false, enabled = true)).isFalse()
        assertThat(feedback.decide(open = true, enabled = false)).isFalse()
        feedback.decide(open = false, enabled = false)
        assertThat(feedback.decide(open = true, enabled = true)).isTrue()
    }
}
