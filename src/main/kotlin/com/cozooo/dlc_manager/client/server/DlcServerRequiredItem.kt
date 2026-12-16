package com.cozooo.dlc_manager.client.server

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

data class DlcServerRequiredItem @JvmOverloads constructor(
    @JvmField val id: String? = null,
    @JvmField val identifier: String? = null,
    @JvmField val name: String? = null,
    @JvmField val displayNames: Map<String, String> = emptyMap(),
    @JvmField val tips: Map<String, String> = emptyMap(),
    @JvmField val dependencies: List<String> = emptyList(),
    @JvmField val hidden: Boolean = false,
    @JvmField val hasFile: Boolean = false,
    @JvmField val needsApply: Boolean = false,
    @JvmField val applied: Boolean = false,
    @JvmField val fileName: String? = null,
) {
    fun toJson(): JsonObject = buildJsonObject {
        putIfNotNull("id", id)
        putIfNotNull("identifier", identifier)
        putIfNotNull("name", name)
        putStringMap("displayNames", displayNames)
        putStringMap("tips", tips)
        putStrings("dependencies", dependencies)
        put("hidden", hidden)
        put("hasFile", hasFile)
        put("needsApply", needsApply)
        put("applied", applied)
        putIfNotNull("fileName", fileName)
    }

    companion object {
        fun fromJson(obj: JsonObject): DlcServerRequiredItem = DlcServerRequiredItem(
            id = obj.stringOrNull("id"),
            identifier = obj.stringOrNull("identifier"),
            name = obj.stringOrNull("name"),
            displayNames = obj.stringMap("displayNames"),
            tips = obj.stringMap("tips"),
            dependencies = obj.stringList("dependencies"),
            hidden = obj.bool("hidden"),
            hasFile = obj.bool("hasFile"),
            needsApply = obj.bool("needsApply"),
            applied = obj.bool("applied"),
            fileName = obj.stringOrNull("fileName"),
        )
    }
}
