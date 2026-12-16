package com.cozooo.dlc_manager.client.preset

import com.cozooo.dlc_manager.core.DlcDcConfigIO
import java.nio.file.Path

class DlcPresetEntry(
    val id: String?,
    val fileName: String?,
    val sourcePath: Path?,
    displayName: Map<String, String>?,
    tip: Map<String, String>?,
    alarmTip: Map<String, String>?,
    enable: List<String>?,
    conflicts: List<String>?,
    val isAlarm: Boolean,
    status: DlcPresetStatus?,
) {
    constructor(
        id: String?, fileName: String?, sourcePath: Path?, displayName: Map<String, String>?, tip: Map<String, String>?,
        enable: List<String>?, conflicts: List<String>?, alarm: Boolean, status: DlcPresetStatus?
    ) : this(id, fileName, sourcePath, displayName, tip, emptyMap(), enable, conflicts, alarm, status)

    val displayNames = displayName.orEmpty()
    val tips = tip.orEmpty()
    val alarmTips = alarmTip.orEmpty()
    val enable: List<String> = buildList { addAll(enable.orEmpty()) }
    val conflicts: List<String> = buildList { addAll(conflicts.orEmpty()) }
    private var currentStatus = status ?: DlcPresetStatus.OFF
    val status: DlcPresetStatus get() = currentStatus

    fun setStatus(status: DlcPresetStatus?) {
        currentStatus = status ?: DlcPresetStatus.OFF
    }

    private fun Map<String, String>.translation(key: String?): String? =
        key?.let(::get)?.takeIf(String::isNotBlank)

    fun resolveDisplayName(lang: String?): String? =
        displayNames.translation(DlcDcConfigIO.normalizeLangKey(lang)) ?: displayNames.translation("en_us") ?: fileName

    fun resolveTip(lang: String?): String? =
        tips.translation(DlcDcConfigIO.normalizeLangKey(lang)) ?: tips.translation("en_us") ?:
            tips.values.firstOrNull { !it.isNullOrBlank() }

    fun resolveAlarmTip(lang: String?): String? {
        val key = DlcDcConfigIO.normalizeLangKey(lang)
        return alarmTips.translation(key) ?: tips.translation(key) ?: alarmTips.translation("en_us") ?: resolveTip(lang)
    }
}
