package com.cozooo.dlc_manager.client.server

import com.cozooo.dlc_manager.core.bool
import com.cozooo.dlc_manager.core.float
import com.cozooo.dlc_manager.core.int
import com.cozooo.dlc_manager.core.putIfNotNull
import com.cozooo.dlc_manager.core.stringOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class DlcServerPackApplyStatus @JvmOverloads constructor(
    @JvmField val running: Boolean = false,
    @JvmField val finished: Boolean = false,
    @JvmField val success: Boolean = false,
    @JvmField val canceled: Boolean = false,
    @JvmField val paused: Boolean = false,
    @JvmField val totalCount: Int = 0,
    @JvmField val completedCount: Int = 0,
    @JvmField val progress: Float = -1f,
    @JvmField val message: String? = null,
    @JvmField val detail: String? = null,
    @JvmField val error: String? = null,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("running", running)
        put("finished", finished)
        put("success", success)
        put("canceled", canceled)
        put("paused", paused)
        put("totalCount", totalCount)
        put("completedCount", completedCount)
        put("progress", progress)
        putIfNotNull("message", message)
        putIfNotNull("detail", detail)
        putIfNotNull("error", error)
    }

    companion object {
        fun fromJson(obj: JsonObject): DlcServerPackApplyStatus = DlcServerPackApplyStatus(
            running = obj.bool("running"),
            finished = obj.bool("finished"),
            success = obj.bool("success"),
            canceled = obj.bool("canceled"),
            paused = obj.bool("paused"),
            totalCount = obj.int("totalCount"),
            completedCount = obj.int("completedCount"),
            progress = obj.float("progress", default = -1f),
            message = obj.stringOrNull("message"),
            detail = obj.stringOrNull("detail"),
            error = obj.stringOrNull("error"),
        )
    }
}
