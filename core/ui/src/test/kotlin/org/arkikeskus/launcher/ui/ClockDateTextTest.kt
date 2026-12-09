package org.arkikeskus.launcher.ui

import android.app.Application
import android.text.format.DateUtils
import com.google.common.truth.Truth.assertThat
import org.arkikeskus.launcher.model.ClockDateFormat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ClockDateTextTest {
    private val context = RuntimeEnvironment.getApplication()
    private val day = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 9, 12, 0) }.timeInMillis

    private fun checkForms(short: String, numbers: String) {
        val flags = DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_WEEKDAY or
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NO_YEAR
        assertThat(clockDateText(context, day, ClockDateFormat.AUTOMATIC)).isEqualTo(DateUtils.formatDateTime(context, day, flags))
        assertThat(clockDateText(context, day, ClockDateFormat.SHORT)).isEqualTo(short)
        assertThat(clockDateText(context, day, ClockDateFormat.NUMBERS)).isEqualTo(numbers)
    }

    @Config(qualifiers = "en-rUS") @Test fun englishForms() = checkForms("Wed, Dec 9", "12/9")
    @Config(qualifiers = "fi-rFI") @Test fun finnishForms() = checkForms("ke 9.12.", "9.12.")
}
