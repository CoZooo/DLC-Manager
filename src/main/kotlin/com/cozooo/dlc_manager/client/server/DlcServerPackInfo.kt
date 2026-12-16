package com.cozooo.dlc_manager.client.server

import com.cozooo.dlc_manager.core.arrOrNull
import com.cozooo.dlc_manager.core.bool
import com.cozooo.dlc_manager.core.objOrNull
import com.cozooo.dlc_manager.core.putIfNotNull
import com.cozooo.dlc_manager.core.putStringMap
import com.cozooo.dlc_manager.core.putStrings
import com.cozooo.dlc_manager.core.rawStringList
import com.cozooo.dlc_manager.core.stringMap
import com.cozooo.dlc_manager.core.stringOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class DlcServerPackInfo @JvmOverloads constructor(
    @JvmField val archivePath: String? = null,
    @JvmField val orderKey: String? = null,
    @JvmField val fileName: String? = null,
    @JvmField val identifier: String? = null,
    @JvmField val version: String? = null,
    @JvmField val displayName: String? = null,
    @JvmField val description: String? = null,
    @JvmField val authors: List<String>? = null,
    @JvmField val links: Map<String, String>? = null,
    @JvmField val iconBase64: String? = null,
    @JvmField val format: String? = null,
    @JvmField val installed: Boolean = false,
    @JvmField val installedVersion: String? = null,
) {
    fun toJson(): JsonObject = buildJsonObject {
        putIfNotNull("archivePath", archivePath)
        putIfNotNull("orderKey", orderKey)
        putIfNotNull("fileName", fileName)
        putIfNotNull("identifier", identifier)
        putIfNotNull("version", version)
        putIfNotNull("displayName", displayName)
        putIfNotNull("description", description)
        authors?.let { putStrings("authors", it) }
        links?.let { putStringMap("links", it) }
        putIfNotNull("iconBase64", iconBase64)
        putIfNotNull("format", format)
        put("installed", installed)
        putIfNotNull("installedVersion", installedVersion)
    }

    companion object {
        fun fromJson(obj: JsonObject): DlcServerPackInfo = DlcServerPackInfo(
            archivePath = obj.stringOrNull("archivePath"),
            orderKey = obj.stringOrNull("orderKey"),
            fileName = obj.stringOrNull("fileName"),
            identifier = obj.stringOrNull("identifier"),
            version = obj.stringOrNull("version"),
            displayName = obj.stringOrNull("displayName"),
            description = obj.stringOrNull("description"),
            authors = if (obj.arrOrNull("authors") != null) obj.rawStringList("authors") else null,
            links = if (obj.objOrNull("links") != null) obj.stringMap("links") else null,
            iconBase64 = obj.stringOrNull("iconBase64"),
            format = obj.stringOrNull("format"),
            installed = obj.bool("installed"),
            installedVersion = obj.stringOrNull("installedVersion"),
        )
    }
}
