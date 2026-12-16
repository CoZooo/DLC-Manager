package com.cozooo.dlc_manager.client.server

import com.cozooo.dlc_manager.core.bool
import com.cozooo.dlc_manager.core.boolOrNull
import com.cozooo.dlc_manager.core.putIfNotNull
import com.cozooo.dlc_manager.core.putStringMap
import com.cozooo.dlc_manager.core.putStrings
import com.cozooo.dlc_manager.core.stringList
import com.cozooo.dlc_manager.core.stringMap
import com.cozooo.dlc_manager.core.stringOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class DlcServerItem @JvmOverloads constructor(
    @JvmField val id: String? = null,
    @JvmField val name: String? = null,
    @JvmField val identifier: String? = null,
    @JvmField val path: String? = null,
    @JvmField val type: String? = null,
    @JvmField var enabled: Boolean = false,
    @JvmField val baselineEnabled: Boolean? = null,
    @JvmField val displayNames: Map<String, String> = emptyMap(),
    @JvmField val tips: Map<String, String> = emptyMap(),
    @JvmField val alarmTips: Map<String, String> = emptyMap(),
    @JvmField val dependencies: List<String> = emptyList(),
    @JvmField val conflicts: List<String> = emptyList(),
    @JvmField val allowEnableByAll: Boolean = true,
    @JvmField val alarm: Boolean = false,
    @JvmField val hidden: Boolean = false,
    @JvmField val configType: Boolean = false,
    @JvmField val appliedTargetRaw: String? = null,
    @JvmField val redirectUrl: String? = null,
    @JvmField val presetBlocked: Boolean = false,
    @JvmField val presetBlockers: List<String> = emptyList(),
) {
    fun toJson(): JsonObject = buildJsonObject {
        putIfNotNull("id", id)
        putIfNotNull("name", name)
        putIfNotNull("identifier", identifier)
        putIfNotNull("path", path)
        putIfNotNull("type", type)
        put("enabled", enabled)
        baselineEnabled?.let { put("baselineEnabled", it) }
        putStringMap("displayNames", displayNames)
        putStringMap("tips", tips)
        putStringMap("alarmTips", alarmTips)
        putStrings("dependencies", dependencies)
        putStrings("conflicts", conflicts)
        put("allowEnableByAll", allowEnableByAll)
        put("alarm", alarm)
        put("hidden", hidden)
        put("configType", configType)
        putIfNotNull("appliedTargetRaw", appliedTargetRaw)
        putIfNotNull("redirectUrl", redirectUrl)
        put("presetBlocked", presetBlocked)
        putStrings("presetBlockers", presetBlockers)
    }

    companion object {
        fun fromJson(obj: JsonObject): DlcServerItem = DlcServerItem(
            id = obj.stringOrNull("id"),
            name = obj.stringOrNull("name"),
            identifier = obj.stringOrNull("identifier"),
            path = obj.stringOrNull("path"),
            type = obj.stringOrNull("type"),
            enabled = obj.bool("enabled"),
            baselineEnabled = obj.boolOrNull("baselineEnabled"),
            displayNames = obj.stringMap("displayNames"),
            tips = obj.stringMap("tips"),
            alarmTips = obj.stringMap("alarmTips"),
            dependencies = obj.stringList("dependencies"),
            conflicts = obj.stringList("conflicts"),
            allowEnableByAll = obj.bool("allowEnableByAll", default = true),
            alarm = obj.bool("alarm"),
            hidden = obj.bool("hidden"),
            configType = obj.bool("configType"),
            appliedTargetRaw = obj.stringOrNull("appliedTargetRaw"),
            redirectUrl = obj.stringOrNull("redirectUrl"),
            presetBlocked = obj.bool("presetBlocked"),
            presetBlockers = obj.stringList("presetBlockers"),
        )
    }
}
