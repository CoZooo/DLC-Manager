package com.cozooo.dlc_manager.client.server

import com.cozooo.dlc_manager.client.preset.DlcPresetEntry
import com.cozooo.dlc_manager.client.preset.DlcPresetStatus
import com.cozooo.dlc_manager.core.bool
import com.cozooo.dlc_manager.core.putIfNotNull
import com.cozooo.dlc_manager.core.putStringMap
import com.cozooo.dlc_manager.core.putStrings
import com.cozooo.dlc_manager.core.stringList
import com.cozooo.dlc_manager.core.stringMap
import com.cozooo.dlc_manager.core.stringOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class DlcServerPresetItem @JvmOverloads constructor(
    @JvmField val id: String? = null,
    @JvmField val fileName: String? = null,
    @JvmField val displayNames: Map<String, String> = emptyMap(),
    @JvmField val tips: Map<String, String> = emptyMap(),
    @JvmField val alarmTips: Map<String, String> = emptyMap(),
    @JvmField val enable: List<String> = emptyList(),
    @JvmField val conflicts: List<String> = emptyList(),
    @JvmField val alarm: Boolean = false,
    @JvmField val status: DlcPresetStatus = DlcPresetStatus.OFF,
) {
    fun toPresetEntry(): DlcPresetEntry =
        DlcPresetEntry(id, fileName, null, displayNames, tips, alarmTips, enable, conflicts, alarm, status)

    fun toJson(): JsonObject = buildJsonObject {
        putIfNotNull("id", id)
        putIfNotNull("fileName", fileName)
        putStringMap("displayNames", displayNames)
        putStringMap("tips", tips)
        putStringMap("alarmTips", alarmTips)
        putStrings("enable", enable)
        putStrings("conflicts", conflicts)
        put("alarm", alarm)
        put("status", status.name)
    }

    companion object {
        fun fromPreset(entry: DlcPresetEntry?): DlcServerPresetItem {
            if (entry == null) return DlcServerPresetItem()
            return DlcServerPresetItem(
                id = entry.id,
                fileName = entry.fileName,
                displayNames = entry.displayNames,
                tips = entry.tips,
                alarmTips = entry.alarmTips,
                enable = entry.enable,
                conflicts = entry.conflicts,
                alarm = entry.isAlarm,
                status = entry.status,
            )
        }

        fun fromJson(obj: JsonObject): DlcServerPresetItem = DlcServerPresetItem(
            id = obj.stringOrNull("id"),
            fileName = obj.stringOrNull("fileName"),
            displayNames = obj.stringMap("displayNames"),
            tips = obj.stringMap("tips"),
            alarmTips = obj.stringMap("alarmTips"),
            enable = obj.stringList("enable"),
            conflicts = obj.stringList("conflicts"),
            alarm = obj.bool("alarm"),
            status = obj.stringOrNull("status")?.let {
                runCatching { DlcPresetStatus.valueOf(it) }.getOrNull()
            } ?: DlcPresetStatus.OFF,
        )
    }
}
