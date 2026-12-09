package org.arkikeskus.launcher.ui

import android.content.Context
import android.text.format.DateUtils
import org.arkikeskus.launcher.model.ClockDateFormat

fun clockDateText(context: Context, time: Long, format: ClockDateFormat): String {
    if (format == ClockDateFormat.AUTOMATIC) return DateUtils.formatDateTime(context, time,
        DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_WEEKDAY or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NO_YEAR)
    val locale = context.resources.configuration.locales[0]
    val skeleton = when {
        format == ClockDateFormat.NUMBERS -> "Md"
        locale.language == "fi" -> "EMd"
        else -> "EMMMd"
    }
    val pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton)
    return java.text.SimpleDateFormat(pattern, locale).format(java.util.Date(time))
}
