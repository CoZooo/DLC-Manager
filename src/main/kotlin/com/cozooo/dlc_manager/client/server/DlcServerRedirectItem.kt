package com.cozooo.dlc_manager.client.server

import com.cozooo.dlc_manager.core.putIfNotNull
import com.cozooo.dlc_manager.core.putStringMap
import com.cozooo.dlc_manager.core.stringMap
import com.cozooo.dlc_manager.core.stringOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject

data class DlcServerRedirectItem @JvmOverloads constructor(
    @JvmField val redirectUrl: String? = null,
    @JvmField val fallbackName: String? = null,
    @JvmField val displayNames: Map<String, String> = emptyMap(),
    @JvmField val notices: Map<String, String> = emptyMap(),
    @JvmField val tips: Map<String, String> = emptyMap(),
) {
    fun toJson(): JsonObject = buildJsonObject {
        putIfNotNull("redirectUrl", redirectUrl)
        putIfNotNull("fallbackName", fallbackName)
        putStringMap("displayNames", displayNames)
        putStringMap("notices", notices)
        putStringMap("tips", tips)
    }

    companion object {
        fun fromJson(obj: JsonObject): DlcServerRedirectItem = DlcServerRedirectItem(
            redirectUrl = obj.stringOrNull("redirectUrl"),
            fallbackName = obj.stringOrNull("fallbackName"),
            displayNames = obj.stringMap("displayNames"),
            notices = obj.stringMap("notices"),
            tips = obj.stringMap("tips"),
        )
    }
}
