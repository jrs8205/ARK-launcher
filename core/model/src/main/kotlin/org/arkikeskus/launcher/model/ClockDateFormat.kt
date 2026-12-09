package org.arkikeskus.launcher.model

enum class ClockDateFormat(val id: String) {
    AUTOMATIC("automatic"), SHORT("short"), NUMBERS("numbers");

    companion object {
        fun fromId(id: String?): ClockDateFormat = entries.firstOrNull { it.id == id } ?: AUTOMATIC
    }
}
