package com.cozooo.dlc_manager.model

import com.cozooo.dlc_manager.bootstrap.DlcEarlyInstaller
import com.cozooo.dlc_manager.client.server.DlcServerSession
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.io.IOException
import java.nio.file.Path

object RequiredInstallation {
    interface Remote {
        @Throws(IOException::class)
        fun list(): JsonObject

        @Throws(IOException::class)
        fun start(ids: List<String>)

        @Throws(IOException::class)
        fun status(): JsonObject
    }

    fun installLocal(gameDir: Path, logger: (String) -> Unit = { println("[dlc-manager] $it") }) {
        val provider = DlcPlatformServices.get()
        DlcEarlyInstaller.install(
            gameDir,
            gameDir.resolve("config"),
            provider.loaderName(),
            provider.mcVersion(),
            false,
            logger,
        )
    }

    suspend fun installRemote(session: DlcServerSession) {
        installRemote(
            object : Remote {
                override fun list(): JsonObject = session.requiredListKx()
                override fun start(ids: List<String>) {
                    session.requiredDownloadStartKx(ids)
                }
                override fun status(): JsonObject = session.requiredDownloadStatusKx()
            },
        )
    }

    suspend fun installRemote(remote: Remote, pollIntervalMs: Long = 250L) {
        val missing = pendingIds(remote.list())
        if (missing.isEmpty()) return
        remote.start(missing)
        while (true) {
            val response = remote.status()
            val status = response["status"] as? JsonObject
                ?: throw IOException("Missing required resource installation status")
            if (requireBoolean(status, "finished")) {
                if (!requireBoolean(status, "success")) {
                    val error = (status["error"] as? JsonPrimitive)
                        ?.takeUnless { it is JsonNull }
                        ?.content
                        ?: "unknown error"
                    throw IOException("Required resource installation failed: $error")
                }
                break
            }
            delay(pollIntervalMs)
        }
        if (pendingIds(remote.list()).isNotEmpty()) {
            throw IOException("Required resource installation incomplete")
        }
    }

    private fun pendingIds(response: JsonObject): List<String> {
        val items = response["items"] as? JsonArray
            ?: throw IOException("Missing required resource list")
        return buildList {
            for (element in items) {
                val item = element as? JsonObject ?: throw IOException("Invalid required resource entry")
                val hasFile = requireBoolean(item, "hasFile")
                val needsApply = requireBoolean(item, "needsApply")
                if (!hasFile || needsApply) {
                    val id = (item["id"] as? JsonPrimitive)
                        ?.takeIf { it.isString }
                        ?.content
                        ?.takeIf { it.isNotBlank() }
                        ?: throw IOException("Missing required resource identifier")
                    add(id)
                }
            }
        }
    }

    private fun requireBoolean(obj: JsonObject, key: String): Boolean {
        val value = obj[key]
        if (value !is JsonPrimitive || value.isString) {
            throw IOException("Invalid required resource field: $key")
        }
        return value.booleanOrNull ?: throw IOException("Invalid required resource field: $key")
    }
}
