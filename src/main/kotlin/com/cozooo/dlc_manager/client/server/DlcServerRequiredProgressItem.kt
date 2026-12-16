package com.cozooo.dlc_manager.client.server

import com.cozooo.dlc_manager.core.bool
import com.cozooo.dlc_manager.core.long
import com.cozooo.dlc_manager.core.putIfNotNull
import com.cozooo.dlc_manager.core.stringOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class DlcServerRequiredProgressItem @JvmOverloads constructor(
    @JvmField val id: String? = null,
    @JvmField val name: String? = null,
    @JvmField val totalBytes: Long = 0,
    @JvmField val downloadedBytes: Long = 0,
    @JvmField val done: Boolean = false,
    @JvmField val success: Boolean = false,
    @JvmField val error: String? = null,
) {
    fun toJson(): JsonObject = buildJsonObject {
        putIfNotNull("id", id)
        putIfNotNull("name", name)
        put("totalBytes", totalBytes)
        put("downloadedBytes", downloadedBytes)
        put("done", done)
        put("success", success)
        putIfNotNull("error", error)
    }

    companion object {
        fun fromJson(obj: JsonObject): DlcServerRequiredProgressItem = DlcServerRequiredProgressItem(
            id = obj.stringOrNull("id"),
            name = obj.stringOrNull("name"),
            totalBytes = obj.long("totalBytes"),
            downloadedBytes = obj.long("downloadedBytes"),
            done = obj.bool("done"),
            success = obj.bool("success"),
            error = obj.stringOrNull("error"),
        )
    }
}
