package com.cozooo.dlc_manager.client.server

import com.cozooo.dlc_manager.core.arrOrNull
import com.cozooo.dlc_manager.core.bool
import com.cozooo.dlc_manager.core.boolOrNull
import com.cozooo.dlc_manager.core.ensureParentDirectories
import com.cozooo.dlc_manager.core.int
import com.cozooo.dlc_manager.core.parseJsonObjectOrNull
import com.cozooo.dlc_manager.core.putIfNotBlank
import com.cozooo.dlc_manager.core.putStrings
import com.cozooo.dlc_manager.core.stringList
import com.cozooo.dlc_manager.core.stringOrNull
import com.cozooo.dlc_manager.core.toGsonJsonObject
import com.cozooo.dlc_manager.core.toJsonString
import com.cozooo.dlc_manager.core.toKxJsonObject
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.util.Base64
import java.util.UUID
import java.util.function.Consumer
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.fileSize
import kotlin.io.path.inputStream
import kotlin.io.path.isRegularFile
import kotlin.io.path.moveTo
import kotlin.io.path.name
import kotlin.io.path.outputStream

class DlcServerSession private constructor(private val socket: Socket) : AutoCloseable {
    private val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
    private val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8))

    @Throws(IOException::class)
    fun fetchList(): DlcServerInfo {
        val response = request("list", null)
        if (response.stringOrNull("type") != "list") throw IOException("invalid list response")
        val requiredMissing = response.int("requiredMissing")
        val hasRequired = response.bool("hasRequired") || requiredMissing > 0
        return DlcServerInfo(
            baseVersion = response.stringOrNull("base"),
            dlcVersion = response.stringOrNull("dlc"),
            mcVersion = response.stringOrNull("mcVersion"),
            loaderName = response.stringOrNull("loaderName"),
            remoteMissing = response.int("remoteMissing"),
            requiredMissing = requiredMissing,
            hasRequired = hasRequired,
            hasTaczMod = response.bool("hasTaczMod"),
            modpackUrl = response.stringOrNull("modpackUrl"),
            updateGitRepo = firstNonBlank(response.stringOrNull("updateGitRepo"), response.stringOrNull("updateGithubRepo")),
            items = response.arrOrNull("items")?.mapNotNull { (it as? JsonObject)?.let(DlcServerItem::fromJson) }.orEmpty(),
            presets = response.arrOrNull("presets")?.mapNotNull { (it as? JsonObject)?.let(DlcServerPresetItem::fromJson) }.orEmpty(),
            redirects = response.arrOrNull("redirects")?.mapNotNull { (it as? JsonObject)?.let(DlcServerRedirectItem::fromJson) }.orEmpty(),
        )
    }

    @Throws(IOException::class)
    fun listFiles(path: String?): List<DlcServerFileEntry> {
        val response = rawRequestKx("file_list", buildJsonObject { put("path", path.orEmpty()) })
        requireOkKx(response, "file_list")
        return response.arrOrNull("entries")?.mapNotNull { (it as? JsonObject)?.toServerFileEntry() }.orEmpty()
    }

    @Throws(IOException::class)
    fun uploadFile(remotePath: String?, localPath: Path?) {
        if (localPath == null || !localPath.isRegularFile()) throw IOException("missing local file: $localPath")
        val id = UUID.randomUUID().toString()
        requireOkKx(
            rawRequestKx(
                "file_upload_init",
                buildJsonObject {
                    put("id", id)
                    put("path", remotePath.orEmpty())
                    put("size", localPath.fileSize())
                },
            ),
            "file_upload_init",
        )
        val buffer = ByteArray(CHUNK_SIZE)
        localPath.inputStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                send(
                    withType(
                        "file_upload_chunk",
                        buildJsonObject {
                            put("id", id)
                            put("data", Base64.getEncoder().encodeToString(buffer.copyOf(read)))
                        },
                    ),
                )
            }
        }
        requireOkKx(rawRequestKx("file_upload_finish", buildJsonObject { put("id", id) }), "file_upload_finish")
    }

    @Throws(IOException::class)
    fun deleteFile(remotePath: String?) {
        requireOkKx(rawRequestKx("file_delete", buildJsonObject { put("path", remotePath.orEmpty()) }), "file_delete")
    }

    @Throws(IOException::class)
    fun setEnabled(id: String?, enabled: Boolean) {
        if (id.isNullOrBlank()) return
        requireOkKx(
            rawRequestKx(
                "set",
                buildJsonObject {
                    put("id", id)
                    put("enabled", enabled)
                },
            ),
            "set",
        )
    }

    @Throws(IOException::class)
    fun apply(): DlcServerConnection.ApplyResponse = applyWithMessages()

    @Throws(IOException::class)
    fun applyWithMessages(): DlcServerConnection.ApplyResponse {
        val response = rawRequestKx("apply", null)
        requireOkKx(response, "apply")
        return DlcServerConnection.ApplyResponse().apply {
            ok = true
            requiresRestart = response.bool("requiresRestart")
            messages = response.stringList("messages")
        }
    }

    @Throws(IOException::class) internal fun remoteListKx(): JsonObject = checkedKx("remote_list")
    @Throws(IOException::class) internal fun remoteDownloadKx(): JsonObject = rawRequestKx("remote_download", null)
    @Throws(IOException::class) internal fun remoteDownloadStartKx(keys: List<String>?): JsonObject = checkedWithStrings("remote_download_start", "keys", keys)
    @Throws(IOException::class) internal fun remoteDownloadStatusKx(): JsonObject = checkedKx("remote_download_status")
    @Throws(IOException::class) internal fun remoteDownloadCancelKx(): JsonObject = checkedKx("remote_download_cancel")
    @Throws(IOException::class) internal fun requiredListKx(): JsonObject = checkedKx("required_list")
    @Throws(IOException::class) internal fun requiredDownloadStartKx(ids: List<String>?): JsonObject = checkedWithStrings("required_download_start", "ids", ids)
    @Throws(IOException::class) internal fun requiredDownloadStatusKx(): JsonObject = checkedKx("required_download_status")
    @Throws(IOException::class) internal fun requiredDownloadCancelKx(): JsonObject = checkedKx("required_download_cancel")
    @Throws(IOException::class) internal fun requiredUninstallKx(ids: List<String>?): JsonObject = checkedWithStrings("required_uninstall", "ids", ids)
    @Throws(IOException::class) internal fun requiredApplyKx(ids: List<String>?): JsonObject = checkedWithStrings("required_apply", "ids", ids)
    @Throws(IOException::class) internal fun updateStateKx(): JsonObject = checkedKx("update_state")
    @Throws(IOException::class) internal fun updateListKx(): JsonObject = checkedKx("update_list")

    @Throws(IOException::class)
    internal fun updateApplyKx(baseOld: String?, dlcOld: String?, baseNew: String?, dlcNew: String?): JsonObject {
        val response = rawRequestKx(
            "update_apply",
            buildJsonObject {
                putIfNotBlank("baseOld", baseOld)
                putIfNotBlank("dlcOld", dlcOld)
                putIfNotBlank("baseNew", baseNew)
                putIfNotBlank("dlcNew", dlcNew)
            },
        )
        if (!response.bool("ok") && !response.bool("missing")) {
            requireOkKx(response, "update_apply")
        }
        return response
    }

    @Throws(IOException::class) internal fun packListKx(): JsonObject = checkedKx("pack_list")
    @Throws(IOException::class) internal fun packOrderKx(order: List<String>?): JsonObject = checkedWithStrings("pack_order", "order", order)
    @Throws(IOException::class) internal fun packApplyStartKx(order: List<String>?, uninstallIdentifiers: List<String>?, installArchives: List<String>?): JsonObject =
        checkedKx(
            "pack_apply_start",
            buildJsonObject {
                putStrings("order", order.orEmpty())
                putStrings("uninstallIdentifiers", uninstallIdentifiers.orEmpty())
                putStrings("installArchives", installArchives.orEmpty())
            },
        )
    @Throws(IOException::class) internal fun packApplyStatusKx(): JsonObject = packControlKx("pack_apply_status")
    @Throws(IOException::class) internal fun packApplyPauseKx(): JsonObject = packControlKx("pack_apply_pause")
    @Throws(IOException::class) internal fun packApplyResumeKx(): JsonObject = packControlKx("pack_apply_resume")
    @Throws(IOException::class) internal fun packApplyCancelKx(): JsonObject = packControlKx("pack_apply_cancel")

    private fun packControlKx(type: String): JsonObject {
        val response = rawRequestKx(type, null)
        val status = response["status"] as? JsonObject
        val legacy = !response.containsKey("ok") && !response.containsKey("error") && response.stringOrNull("type") == type &&
            status?.boolOrNull("running") != null &&
            status.boolOrNull("finished") != null
        if (!legacy) requireOkKx(response, type)
        return response
    }

    @Throws(IOException::class) internal fun configGetKx(): JsonObject = checkedKx("config_get")
    @Throws(IOException::class) internal fun configSetKx(config: JsonObject?): JsonObject =
        checkedKx("config_set", buildJsonObject { if (config != null) put("config", config) })

    @Throws(IOException::class) internal fun rconInfoKx(): JsonObject = checkedKx("rcon_info")
    @Throws(IOException::class) internal fun rconGetKx(): JsonObject = checkedKx("rcon_get")
    @Throws(IOException::class)
    internal fun rconSetKx(host: String?, port: Int, password: String?): JsonObject = checkedKx(
        "rcon_set",
        buildJsonObject {
            putIfNotBlank("host", host)
            put("port", port)
            if (password != null) put("password", password)
        },
    )
    @Throws(IOException::class) internal fun rconExecKx(command: String?): JsonObject = checkedWithString("rcon_exec", "command", command)
    @Throws(IOException::class) internal fun serverRestartKx(): JsonObject = checkedKx("server_restart")

    @Throws(IOException::class) fun packList(): com.google.gson.JsonObject = packListKx().toGsonJsonObject()
    @Throws(IOException::class) fun packApplyStart(): com.google.gson.JsonObject = packApplyStart(null, null, null)
    @Throws(IOException::class) fun packApplyStart(order: List<String>?, uninstallIdentifiers: List<String>?, installArchives: List<String>?): com.google.gson.JsonObject =
        packApplyStartKx(order, uninstallIdentifiers, installArchives).toGsonJsonObject()
    @Throws(IOException::class) fun packApplyStatus(): com.google.gson.JsonObject = packApplyStatusKx().toGsonJsonObject()
    @Throws(IOException::class) fun packApplyPause(): com.google.gson.JsonObject = packApplyPauseKx().toGsonJsonObject()
    @Throws(IOException::class) fun packApplyResume(): com.google.gson.JsonObject = packApplyResumeKx().toGsonJsonObject()
    @Throws(IOException::class) fun packApplyCancel(): com.google.gson.JsonObject = packApplyCancelKx().toGsonJsonObject()
    @Throws(IOException::class) fun configGet(): com.google.gson.JsonObject = configGetKx().toGsonJsonObject()
    @Throws(IOException::class) fun configSet(config: com.google.gson.JsonObject?): com.google.gson.JsonObject =
        configSetKx(config?.toKxJsonObject()).toGsonJsonObject()

    @Throws(IOException::class)
    fun pushInit(id: String?, mode: String?, targets: List<String>?, paths: List<String>?): com.google.gson.JsonObject =
        checkedKx(
            "push_init",
            buildJsonObject {
                putIfNotBlank("id", id)
                putIfNotBlank("mode", mode)
                if (targets != null) putStrings("targets", targets)
                if (paths != null) putStrings("paths", paths)
            },
        ).toGsonJsonObject()

    @Throws(IOException::class)
    fun pushChunk(id: String?, data: ByteArray?) {
        send(
            withType(
                "push_chunk",
                buildJsonObject {
                    putIfNotBlank("id", id)
                    if (data != null) put("data", Base64.getEncoder().encodeToString(data))
                },
            ),
        )
    }

    @Throws(IOException::class)
    fun pushFinish(): com.google.gson.JsonObject = checkedKx("push_finish").toGsonJsonObject()

    @Throws(IOException::class)
    fun downloadFile(remotePath: String?, outputDir: Path): Path {
        val init = rawRequestKx("file_download_init", buildJsonObject { put("path", remotePath.orEmpty()) })
        requireOkKx(init, "file_download_init")
        val name = firstNonBlank(init.stringOrNull("name"), "download.bin")
        outputDir.createDirectories()
        val target = outputDir.resolve(name)
        val temp = target.resolveSibling("${target.name}.part")
        if (!streamChunksToTemp(temp)) {
            temp.deleteIfExists()
            throw IOException("file_download_finish failed")
        }
        temp.moveTo(target, overwrite = true)
        return target
    }

    @Throws(IOException::class)
    fun downloadFileTo(remotePath: String?, target: Path?): Boolean {
        if (target == null) return false
        val init = rawRequestKx("file_download_init", buildJsonObject { put("path", remotePath.orEmpty()) })
        if (init.stringOrNull("type") != "file_download_init" || !init.bool("ok")) return false
        target.ensureParentDirectories()
        val temp = target.resolveSibling("${target.name}.part")
        if (!streamChunksToTemp(temp)) {
            temp.deleteIfExists()
            return false
        }
        temp.moveTo(target, overwrite = true)
        return true
    }

    @Throws(IOException::class)
    private fun streamChunksToTemp(temp: Path): Boolean {
        var ok = false
        try {
            temp.outputStream().use { out ->
                while (true) {
                    val chunk = readObject()
                    when (chunk.stringOrNull("type")) {
                        "file_download_chunk" -> {
                            val data = chunk.stringOrNull("data")
                            if (!data.isNullOrBlank()) out.write(Base64.getDecoder().decode(data))
                        }
                        "file_download_finish" -> {
                            ok = chunk.bool("ok")
                            break
                        }
                    }
                }
            }
        } catch (error: IOException) {
            temp.deleteIfExists()
            throw error
        }
        return ok
    }

    @Throws(IOException::class)
    fun pushZip(id: String?, mode: String?, targets: List<String>?, paths: List<String>?, zipPath: Path?): Boolean {
        if (zipPath == null || !zipPath.isRegularFile()) return false
        val init = buildJsonObject {
            putIfNotBlank("id", id)
            putIfNotBlank("mode", mode)
            putStrings("targets", targets.orEmpty())
            if (!paths.isNullOrEmpty()) putStrings("paths", paths)
            put("size", zipPath.fileSize())
        }
        if (!rawRequestKx("push_init", init).bool("ok")) return false
        zipPath.inputStream().use { input ->
            val buffer = ByteArray(CHUNK_SIZE)
            while (true) {
                val len = input.read(buffer)
                if (len <= 0) break
                pushChunk(id, buffer.copyOf(len))
            }
        }
        val finishResponse = rawRequestKx("push_finish", buildJsonObject { putIfNotBlank("id", id) })
        return finishResponse.bool("ok")
    }

    @Synchronized
    @Throws(IOException::class)
    fun syncRequest(payload: com.google.gson.JsonObject): com.google.gson.JsonObject {
        val id = UUID.randomUUID().toString()
        val body = buildJsonObject {
            for ((k, v) in payload.toKxJsonObject()) put(k, v)
            put("requestId", id)
        }
        send(withType("dlc_sync", body))
        while (true) {
            val response = readObject()
            if (response.stringOrNull("type") == "dlc_sync_progress") continue
            if (response.stringOrNull("requestId") != id) throw com.cozooo.dlc_manager.sync.DlcSyncFailure("unsupported")
            return response.toGsonJsonObject()
        }
    }

    @Throws(IOException::class)
    internal fun rawRequestKx(type: String, payload: JsonObject?): JsonObject {
        send(withType(type, payload))
        return readObject()
    }

    @Throws(IOException::class)
    private fun checkedKx(type: String, payload: JsonObject? = null): JsonObject =
        rawRequestKx(type, payload).also { requireOkKx(it, type) }

    @Throws(IOException::class)
    private fun checkedWithString(type: String, key: String, value: String?): JsonObject =
        checkedKx(type, buildJsonObject { putIfNotBlank(key, value) })

    @Throws(IOException::class)
    private fun checkedWithStrings(type: String, key: String, values: List<String>?): JsonObject =
        checkedKx(type, buildJsonObject { if (values != null) putStrings(key, values) })

    @Throws(IOException::class)
    private fun request(type: String, payload: JsonObject?): JsonObject {
        send(withType(type, payload))
        return readObject()
    }

    @Throws(IOException::class)
    private fun hello(password: String?, lang: String?, player: String?, uuid: String?) {
        send(
            buildJsonObject {
                put("type", "hello")
                put("password", password.orEmpty())
                putIfNotBlank("lang", lang)
                putIfNotBlank("player", player)
                putIfNotBlank("uuid", uuid)
            },
        )
        val response = readObject()
        if (response.stringOrNull("type") != "hello") throw IOException("invalid response")
        if (!response.bool("ok")) {
            throw IOException("auth_failed:" + firstNonBlank(response.stringOrNull("reason"), response.stringOrNull("message"), "unauthorized"))
        }
    }

    @Throws(IOException::class)
    private fun send(value: JsonObject) {
        writer.write(value.toJsonString())
        writer.newLine()
        writer.flush()
    }

    @Throws(IOException::class)
    private fun readObject(): JsonObject {
        val line = reader.readLine()
        if (line.isNullOrBlank()) throw IOException("empty server response")
        return line.parseJsonObjectOrNull() ?: throw IOException("invalid json response")
    }

    @Throws(IOException::class)
    override fun close() {
        socket.close()
    }

    companion object {
        private const val CHUNK_SIZE = 64 * 1024
        private val PORT_MULTIPLEXER_PREFACE = byteArrayOf('D'.code.toByte(), 'L'.code.toByte(), 'C'.code.toByte(), 'M'.code.toByte(), 1)

        @JvmStatic
        @Throws(IOException::class)
        fun connect(entry: DlcServerEntry?, timeoutMs: Int): DlcServerSession = connect(entry, timeoutMs) {}

        @JvmStatic
        @Throws(IOException::class)
        fun connect(entry: DlcServerEntry?, timeoutMs: Int, opened: Consumer<AutoCloseable>): DlcServerSession {
            if (entry == null) throw IOException("missing server entry")
            return connect(
                entry.host,
                entry.port,
                entry.password,
                timeoutMs,
                DlcPlatformServices.languageCode(),
                DlcPlatformServices.playerName(),
                DlcPlatformServices.playerUuid(),
                opened,
            )
        }

        @JvmStatic
        @Throws(IOException::class)
        fun connect(host: String?, port: Int, password: String?, timeoutMs: Int, lang: String?, player: String?, uuid: String?): DlcServerSession =
            connect(host, port, password, timeoutMs, lang, player, uuid) {}

        private fun connect(
            host: String?,
            port: Int,
            password: String?,
            timeoutMs: Int,
            lang: String?,
            player: String?,
            uuid: String?,
            opened: Consumer<AutoCloseable>,
        ): DlcServerSession {
            val socket = Socket()
            try {
                opened.accept(socket)
                socket.connect(InetSocketAddress(host.orEmpty(), port), timeoutMs)
                socket.soTimeout = timeoutMs
                val session = DlcServerSession(socket)
                socket.getOutputStream().write(PORT_MULTIPLEXER_PREFACE)
                socket.getOutputStream().flush()
                session.hello(password, lang, player, uuid)
                return session
            } catch (error: Throwable) {
                try {
                    socket.close()
                } catch (_: IOException) {
                }
                throw error
            }
        }

        @Throws(IOException::class)
        internal fun requireOkKx(response: JsonObject?, operation: String) {
            if (response?.bool("ok") != true) {
                throw IOException(firstNonBlank(response?.stringOrNull("error"), response?.stringOrNull("message"), "$operation failed"))
            }
        }

        private fun withType(type: String, payload: JsonObject?): JsonObject = buildJsonObject {
            if (payload != null) {
                for ((k, v) in payload) put(k, v)
            }
            put("type", type)
        }

        private fun firstNonBlank(vararg values: String?): String =
            values.firstOrNull { !it.isNullOrBlank() }.orEmpty()
    }
}
