package org.arkikeskus.launcher.model

enum class DockDrawerButton(val id: String) {
    OFF("off"), START("start"), MIDDLE("middle"), END("end");

    fun index(count: Int): Int? = when (this) {
        OFF -> null
        START -> 0
        MIDDLE -> (count + 1) / 2
        END -> count
    }

    companion object {
        fun fromId(id: String?): DockDrawerButton = entries.firstOrNull { it.id == id } ?: OFF
    }
}
