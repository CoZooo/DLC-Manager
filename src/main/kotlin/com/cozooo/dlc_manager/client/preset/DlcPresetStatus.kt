package com.cozooo.dlc_manager.client.preset

enum class DlcPresetStatus(private val configValue: String) {
    ON("On"),
    PART("Part"),
    OFF("Off");

    val isEnabled: Boolean get() = this != OFF

    fun toConfigValue(): String = configValue

    companion object {
        @JvmStatic
        fun fromString(raw: String?): DlcPresetStatus = when (raw?.trim()?.lowercase()) {
            "on" -> ON
            "part" -> PART
            else -> OFF
        }
    }
}
