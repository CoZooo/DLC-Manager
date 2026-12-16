package com.cozooo.dlc_manager.client.server

import com.cozooo.dlc_manager.core.arrOrNull
import com.cozooo.dlc_manager.core.bool
import com.cozooo.dlc_manager.core.int
import com.cozooo.dlc_manager.core.long
import com.cozooo.dlc_manager.core.putIfNotNull
import com.cozooo.dlc_manager.core.stringOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

data class DlcServerRemoteStatus @JvmOverloads constructor(
    @JvmField val running: Boolean = false,
    @JvmField val finished: Boolean = false,
    @JvmField val success: Boolean = false,
    @JvmField val totalCount: Int = 0,
    @JvmField val completedCount: Int = 0,
    @JvmField val totalBytes: Long = 0,
    @JvmField val downloadedBytes: Long = 0,
    @JvmField val statusKey: String? = null,
    @JvmField val items: List<DlcServerRemoteItem> = emptyList(),
    @JvmField val error: String? = null,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("running", running)
        put("finished", finished)
        put("success", success)
        put("totalCount", totalCount)
        put("completedCount", completedCount)
        put("totalBytes", totalBytes)
        put("downloadedBytes", downloadedBytes)
        putIfNotNull("statusKey", statusKey)
        putJsonArray("items") {
            for (item in items) add(item.toJson())
        }
        putIfNotNull("error", error)
    }

    companion object {
        fun fromJson(obj: JsonObject): DlcServerRemoteStatus = DlcServerRemoteStatus(
            running = obj.bool("running"),
            finished = obj.bool("finished"),
            success = obj.bool("success"),
            totalCount = obj.int("totalCount"),
            completedCount = obj.int("completedCount"),
            totalBytes = obj.long("totalBytes"),
            downloadedBytes = obj.long("downloadedBytes"),
            statusKey = obj.stringOrNull("statusKey"),
            items = obj.arrOrNull("items")?.mapNotNull {
                (it as? JsonObject)?.toRemoteItem()
            }.orEmpty(),
            error = obj.stringOrNull("error"),
        )
    }
}
