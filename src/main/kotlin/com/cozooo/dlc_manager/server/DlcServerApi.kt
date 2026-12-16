package com.cozooo.dlc_manager.server

import com.cozooo.dlc_manager.client.download.DlcDownloadService
import com.cozooo.dlc_manager.client.server.DlcServerRemoteStatus
import com.cozooo.dlc_manager.client.server.DlcServerRequiredStatus
import com.cozooo.dlc_manager.client.server.toHistoryJson
import com.cozooo.dlc_manager.client.server.toJson
import com.cozooo.dlc_manager.client.update.DlcUpdatePackage
import com.cozooo.dlc_manager.client.update.DlcUpdateService
import com.cozooo.dlc_manager.client.update.DlcUpdateVersion
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcPathUtil
import com.cozooo.dlc_manager.core.DlcPaths
import com.cozooo.dlc_manager.core.arrIgnoreCase
import com.cozooo.dlc_manager.core.boolIgnoreCase
import com.cozooo.dlc_manager.core.deleteTree
import com.cozooo.dlc_manager.core.ensureParentDirectories
import com.cozooo.dlc_manager.core.parseJsonObjectOrNull
import com.cozooo.dlc_manager.core.putStringMap
import com.cozooo.dlc_manager.core.putStrings
import com.cozooo.dlc_manager.core.stringIgnoreCase
import com.cozooo.dlc_manager.core.toJsonString
import com.mojang.logging.LogUtils
import com.sun.net.httpserver.Headers
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpHandler
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import net.minecraft.server.MinecraftServer
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.util.Base64
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.io.path.copyTo
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.isRegularFile
import kotlin.io.path.moveTo
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText

object DlcServerApi {
    private sealed interface Lifecycle {
        object Stopped : Lifecycle
        class Running(val server: HttpServer, val pool: ExecutorService) : Lifecycle
    }

    private val LOGGER = LogUtils.getLogger()
    private val lifecycle = MutableStateFlow<Lifecycle>(Lifecycle.Stopped)
    private val currentServerFlow = MutableStateFlow<MinecraftServer?>(null)
    private val clientStateChangedListener = MutableStateFlow<Runnable?>(null)

    @Synchronized
    fun start(server: MinecraftServer?) {
        currentServerFlow.value = server
        if (!DlcConfig.isApiEnabled()) {
            LOGGER.info("[dlc-manager] API disabled; skip DlcServerApi start")
            return
        }
        if (DlcConfig.getApiPort() == 0) {
            LOGGER.info("[dlc-manager] HTTP API disabled because apiPort is 0; Java API remains available")
            return
        }
        if (lifecycle.value is Lifecycle.Running) {
            return
        }
        var created: HttpServer? = null
        var pool: ExecutorService? = null
        try {
            created = HttpServer.create(InetSocketAddress(DlcConfig.getApiPort()), 0)
            created.createContext("/api", ApiHandler())
            pool = Executors.newCachedThreadPool { runnable ->
                Thread(runnable, "dlc-manager-api-client").apply { isDaemon = true }
            }
            created.executor = pool
            created.start()
            lifecycle.value = Lifecycle.Running(created, pool)
            if (DlcConfig.getApiToken().isNullOrBlank()) {
                LOGGER.warn(
                    "[dlc-manager] DlcServerApi started on port {} with empty token; all requests will be rejected until apiToken is configured",
                    DlcConfig.getApiPort(),
                )
            } else {
                LOGGER.info("[dlc-manager] DlcServerApi started on port {}", DlcConfig.getApiPort())
            }
        } catch (error: IOException) {
            created?.stop(0)
            pool?.shutdownNow()
            lifecycle.value = Lifecycle.Stopped
            LOGGER.warn("[dlc-manager] failed to start DlcServerApi", error)
        }
    }

    @Synchronized
    fun stop() {
        currentServerFlow.value = null
        val current = lifecycle.value
        lifecycle.value = Lifecycle.Stopped
        if (current is Lifecycle.Running) {
            current.server.stop(0)
            current.pool.shutdownNow()
        }
    }

    fun setClientStateChangedListener(listener: Runnable?) {
        clientStateChangedListener.value = listener
    }

    fun currentServer(): MinecraftServer? = currentServerFlow.value

    fun isRunning(): Boolean = lifecycle.value is Lifecycle.Running

    fun notifyClientStateChanged() {
        val listener = clientStateChangedListener.value ?: return
        try {
            listener.run()
        } catch (error: Throwable) {
            LOGGER.debug("[dlc-manager] client state changed listener failed", error)
        }
    }

    private class ApiHandler : HttpHandler {
        @Throws(IOException::class)
        override fun handle(exchange: HttpExchange) {
            try {
                addCors(exchange.responseHeaders)
                if ("OPTIONS".equals(exchange.requestMethod, ignoreCase = true)) {
                    sendJson(exchange, 204, null)
                    return
                }
                if (!isAuthorized(exchange)) {
                    sendError(exchange, 401, "unauthorized", "Invalid or missing API token.")
                    return
                }
                val path = normalizePath(exchange.requestURI)
                val method = exchange.requestMethod.uppercase(Locale.ROOT)
                when {
                    method == "GET" && path == "/api/ping" -> sendResult(exchange, DlcApiService.ping())
                    method == "GET" && path == "/api/version" -> sendResult(exchange, DlcApiService.version())
                    method == "GET" && path == "/api/state" -> sendResult(exchange, DlcApiService.state())
                    method == "GET" && path == "/api/dlc/list" -> sendResult(exchange, DlcApiService.listDlc())
                    method == "GET" && path == "/api/dlc/pending" -> sendResult(exchange, DlcApiService.listPendingDlc())
                    method == "POST" && path == "/api/dlc/apply" -> handleDlcApply(exchange)
                    method == "POST" && path == "/api/dlc/enable" -> handleDlcSetEnabled(exchange, true)
                    method == "POST" && path == "/api/dlc/disable" -> handleDlcSetEnabled(exchange, false)
                    method == "GET" && path == "/api/remote/list" -> handleRemoteList(exchange)
                    method == "POST" && path == "/api/remote/download" -> handleRemoteDownload(exchange)
                    method == "POST" && path == "/api/remote/download/start" -> handleRemoteDownloadStart(exchange)
                    method == "GET" && path == "/api/remote/download/status" -> handleRemoteDownloadStatus(exchange)
                    method == "POST" && path == "/api/remote/download/cancel" -> handleRemoteDownloadCancel(exchange)
                    method == "GET" && path == "/api/required/list" -> handleRequiredList(exchange)
                    method == "POST" && path == "/api/required/download/start" -> handleRequiredDownloadStart(exchange)
                    method == "GET" && path == "/api/required/download/status" -> handleRequiredDownloadStatus(exchange)
                    method == "POST" && path == "/api/required/download/cancel" -> handleRequiredDownloadCancel(exchange)
                    method == "POST" && path == "/api/required/uninstall" -> handleRequiredUninstall(exchange)
                    method == "POST" && path == "/api/required/apply" -> handleRequiredApply(exchange)
                    method == "GET" && path == "/api/update/state" -> handleUpdateState(exchange)
                    method == "GET" && path == "/api/update/list" -> handleUpdateList(exchange)
                    method == "POST" && path == "/api/update/apply" -> handleUpdateApply(exchange)
                    method == "POST" && path == "/api/update/rollback" -> handleUpdateRollback(exchange)
                    method == "POST" && path == "/api/update/import" -> handleUpdateImport(exchange)
                    method == "POST" && path == "/api/update/import-url" -> handleUpdateImportUrl(exchange)
                    method == "POST" && path == "/api/notice/content" -> handleNoticeContent(exchange)
                    method == "POST" && path == "/api/file/add" -> handleFileAdd(exchange)
                    method == "POST" && path == "/api/file/del" -> handleFileDelete(exchange)
                    method == "POST" && path == "/api/file/mv" -> handleFileMove(exchange)
                    method == "POST" && path == "/api/file/rename" -> handleFileRename(exchange)
                    method == "POST" && path == "/api/file/upload" -> handleFileUpload(exchange)
                    else -> sendError(exchange, 404, "not_found", "Unknown API route.")
                }
            } catch (error: Exception) {
                LOGGER.warn("[dlc-manager] DlcServerApi request failed", error)
                sendError(exchange, 500, "internal_error", "Internal server error.")
            } finally {
                exchange.close()
            }
        }
    }

    @Throws(IOException::class)
    private fun sendResult(exchange: HttpExchange, result: DlcApiService.ApiResult) {
        sendJson(exchange, result.status, result.body)
    }

    @Throws(IOException::class)
    private fun handleDlcApply(exchange: HttpExchange) {
        sendResult(exchange, DlcApiService.applyDlc(readJsonBody(exchange)))
    }

    @Throws(IOException::class)
    private fun handleDlcSetEnabled(exchange: HttpExchange, enabled: Boolean) {
        sendResult(exchange, DlcApiService.setDlcEnabled(readJsonBody(exchange), enabled))
    }

    @Throws(IOException::class)
    private fun handleRemoteList(exchange: HttpExchange) {
        val lang = exchange.requestHeaders.getFirst("X-Dlc-Lang").orEmpty()
        val items = DlcServerDownloadService.collectRemoteItems(DlcConfig.getDlcRoot(), lang)
        sendOk(exchange, buildJsonObject { putJsonArray("items") { for (item in items) add(item.toJson()) } })
    }

    @Throws(IOException::class)
    private fun handleRemoteDownload(exchange: HttpExchange) {
        val result = DlcServerDownloadService.downloadMissingRemote(DlcConfig.getDlcRoot())
        sendOk(
            exchange,
            buildJsonObject {
                put("success", result.success)
                put("downloaded", result.downloadedCount)
                put("error", result.error.orEmpty())
            },
        )
    }

    @Throws(IOException::class)
    private fun handleRemoteDownloadStart(exchange: HttpExchange) {
        val request = readJsonBody(exchange)
        val keys = readStringArray(request, "keys")
        val lang = getString(request, "lang")
        val status: DlcServerRemoteStatus = DlcServerDownloadService.startRemoteDownload(DlcConfig.getDlcRoot(), keys, lang)
        sendOk(exchange, buildJsonObject { put("status", status.toJson()) })
    }

    @Throws(IOException::class)
    private fun handleRemoteDownloadStatus(exchange: HttpExchange) {
        val lang = exchange.requestHeaders.getFirst("X-Dlc-Lang").orEmpty()
        val status: DlcServerRemoteStatus = DlcServerDownloadService.getRemoteDownloadStatus(lang)
        sendOk(exchange, buildJsonObject { put("status", status.toJson()) })
    }

    @Throws(IOException::class)
    private fun handleRemoteDownloadCancel(exchange: HttpExchange) {
        sendOk(exchange, buildJsonObject { put("canceled", DlcServerDownloadService.cancelRemoteDownload()) })
    }

    @Throws(IOException::class)
    private fun handleRequiredList(exchange: HttpExchange) {
        val lang = exchange.requestHeaders.getFirst("X-Dlc-Lang").orEmpty()
        val items = DlcServerDownloadService.collectRequiredItems(DlcConfig.getDlcRoot(), lang)
        sendOk(exchange, buildJsonObject { putJsonArray("items") { for (item in items) add(item.toJson()) } })
    }

    @Throws(IOException::class)
    private fun handleRequiredDownloadStart(exchange: HttpExchange) {
        val request = readJsonBody(exchange)
        val ids = readStringArray(request, "ids")
        val lang = getString(request, "lang")
        val status: DlcServerRequiredStatus = DlcServerDownloadService.startRequiredDownload(DlcConfig.getDlcRoot(), ids, lang)
        sendOk(exchange, buildJsonObject { put("status", status.toJson()) })
    }

    @Throws(IOException::class)
    private fun handleRequiredDownloadStatus(exchange: HttpExchange) {
        val lang = exchange.requestHeaders.getFirst("X-Dlc-Lang").orEmpty()
        val status: DlcServerRequiredStatus = DlcServerDownloadService.getRequiredDownloadStatus(lang)
        sendOk(exchange, buildJsonObject { put("status", status.toJson()) })
    }

    @Throws(IOException::class)
    private fun handleRequiredDownloadCancel(exchange: HttpExchange) {
        sendOk(exchange, buildJsonObject { put("canceled", DlcServerDownloadService.cancelRequiredDownload()) })
    }

    @Throws(IOException::class)
    private fun handleRequiredUninstall(exchange: HttpExchange) {
        val request = readJsonBody(exchange)
        val ids = readStringArray(request, "ids")
        sendOk(exchange, buildJsonObject { put("removed", DlcServerDownloadService.uninstallRequired(DlcConfig.getDlcRoot(), ids)) })
    }

    @Throws(IOException::class)
    private fun handleRequiredApply(exchange: HttpExchange) {
        val request = readJsonBody(exchange)
        val ids = readStringArray(request, "ids")
        sendOk(exchange, buildJsonObject { put("applied", DlcServerDownloadService.applyRequiredByIds(DlcConfig.getDlcRoot(), ids)) })
    }

    @Throws(IOException::class)
    private fun handleNoticeContent(exchange: HttpExchange) {
        val request = readJsonBody(exchange)
        val url = getString(request, "url")
        if (url.isBlank()) {
            sendError(exchange, 400, "url_missing", "URL is required.")
            return
        }
        sendOk(
            exchange,
            buildJsonObject {
                put("url", url)
                put("content", fetchNoticeContent(url).orEmpty())
            },
        )
    }

    @Throws(IOException::class)
    private fun handleFileAdd(exchange: HttpExchange) {
        val request = readJsonBody(exchange)
        val pathRaw = getString(request, "path")
        if (pathRaw.isBlank()) {
            sendError(exchange, 400, "path_missing", "Target path is required.")
            return
        }
        val target = resolveWritableGamePath(pathRaw)
        if (target == null) {
            sendError(exchange, 400, "invalid_path", "Target path is outside the allowed game workspace.")
            return
        }
        val content = getString(request, "content")
        val base64 = getString(request, "contentBase64")
        val sourceRaw = getString(request, "source")
        val directory = request.boolIgnoreCase("directory") ?: false
        if (directory) {
            target.createDirectories()
            sendOk(
                exchange,
                buildJsonObject {
                    put("path", DlcPathUtil.toGameRelativePath(target))
                    put("created", true)
                    put("directory", true)
                },
            )
            return
        }
        target.ensureParentDirectories()
        if (sourceRaw.isNotBlank()) {
            val source = resolveReadableGamePath(sourceRaw)
            if (source == null || !source.exists()) {
                sendError(exchange, 400, "invalid_source", "Source path is invalid.")
                return
            }
            source.copyTo(target)
        } else if (base64.isNotBlank()) {
            target.writeBytes(Base64.getDecoder().decode(base64))
        } else {
            target.writeText(content)
        }
        sendOk(
            exchange,
            buildJsonObject {
                put("path", DlcPathUtil.toGameRelativePath(target))
                put("created", true)
            },
        )
    }

    @Throws(IOException::class)
    private fun handleFileDelete(exchange: HttpExchange) {
        val request = readJsonBody(exchange)
        val pathRaw = getString(request, "path")
        if (pathRaw.isBlank()) {
            sendError(exchange, 400, "path_missing", "Target path is required.")
            return
        }
        val target = resolveReadableGamePath(pathRaw)
        if (target == null) {
            sendError(exchange, 400, "invalid_path", "Target path is outside the allowed game workspace.")
            return
        }
        sendOk(
            exchange,
            buildJsonObject {
                put("path", DlcPathUtil.toGameRelativePath(target))
                put("deleted", deleteRecursiveIfExists(target))
            },
        )
    }

    @Throws(IOException::class)
    private fun handleFileMove(exchange: HttpExchange) {
        val request = readJsonBody(exchange)
        val fromRaw = getString(request, "from")
        val toRaw = getString(request, "to")
        if (fromRaw.isBlank() || toRaw.isBlank()) {
            sendError(exchange, 400, "path_missing", "Both from and to paths are required.")
            return
        }
        val source = resolveReadableGamePath(fromRaw)
        val target = resolveWritableGamePath(toRaw)
        if (source == null || target == null) {
            sendError(exchange, 400, "invalid_path", "Path is outside the allowed game workspace.")
            return
        }
        if (!source.exists()) {
            sendError(exchange, 404, "not_found", "Source path does not exist.")
            return
        }
        target.ensureParentDirectories()
        source.moveTo(target, overwrite = true)
        sendOk(
            exchange,
            buildJsonObject {
                put("from", DlcPathUtil.toGameRelativePath(source))
                put("to", DlcPathUtil.toGameRelativePath(target))
                put("moved", true)
            },
        )
    }

    @Throws(IOException::class)
    private fun handleFileRename(exchange: HttpExchange) {
        val request = readJsonBody(exchange)
        val pathRaw = getString(request, "path")
        val nameRaw = getString(request, "name")
        if (pathRaw.isBlank() || nameRaw.isBlank()) {
            sendError(exchange, 400, "path_missing", "Path and new name are required.")
            return
        }
        if (nameRaw.contains("/") || nameRaw.contains("\\") || nameRaw == "." || nameRaw == "..") {
            sendError(exchange, 400, "invalid_name", "New name is invalid.")
            return
        }
        val source = resolveReadableGamePath(pathRaw)
        if (source == null) {
            sendError(exchange, 400, "invalid_path", "Path is outside the allowed game workspace.")
            return
        }
        if (!source.exists()) {
            sendError(exchange, 404, "not_found", "Source path does not exist.")
            return
        }
        val parent = source.parent
        if (parent == null) {
            sendError(exchange, 400, "invalid_path", "Source path cannot be renamed.")
            return
        }
        val target = parent.resolve(nameRaw).normalize()
        if (!target.startsWith(DlcPaths.gameDir().normalize())) {
            sendError(exchange, 400, "invalid_path", "Target path is outside the allowed game workspace.")
            return
        }
        source.moveTo(target, overwrite = true)
        sendOk(
            exchange,
            buildJsonObject {
                put("from", DlcPathUtil.toGameRelativePath(source))
                put("to", DlcPathUtil.toGameRelativePath(target))
                put("renamed", true)
            },
        )
    }

    @Throws(IOException::class)
    private fun handleFileUpload(exchange: HttpExchange) {
        var pathRaw = getQueryParam(exchange.requestURI, "path")
        if (pathRaw.isBlank()) {
            pathRaw = exchange.requestHeaders.getFirst("X-Dlc-Path").orEmpty()
        }
        if (pathRaw.isBlank()) {
            sendError(exchange, 400, "path_missing", "Upload target path is required.")
            return
        }
        val target = resolveWritableGamePath(pathRaw)
        if (target == null) {
            sendError(exchange, 400, "invalid_path", "Target path is outside the allowed game workspace.")
            return
        }
        val body = exchange.requestBody.readAllBytes()
        target.ensureParentDirectories()
        target.writeBytes(body)
        sendOk(
            exchange,
            buildJsonObject {
                put("path", DlcPathUtil.toGameRelativePath(target))
                put("uploaded", true)
                put("size", body.size)
            },
        )
    }

    @Throws(IOException::class)
    private fun handleUpdateState(exchange: HttpExchange) {
        val dlcRoot = DlcConfig.getDlcRoot()
        val version = DlcUpdateVersion.load(dlcRoot)
        val base = version.base.orEmpty()
        val dlc = version.dlc.orEmpty()
        val rollbackFrom = version.rollbackFrom.orEmpty()
        val rolledBack = DlcUpdateService.isRollbackMarkerActive(rollbackFrom, base, dlc)
        val history = if (rolledBack) {
            DlcUpdateService.listUpdateHistoryFrom(rollbackFrom)
        } else {
            DlcUpdateService.listUpdateHistory()
        }.orEmpty()
        sendOk(
            exchange,
            buildJsonObject {
                put("rollbackFrom", rollbackFrom)
                put("rolledBack", rolledBack)
                putJsonArray("history") {
                    for (entry in history) add(entry?.toHistoryJson() ?: JsonNull)
                }
            },
        )
    }

    @Throws(IOException::class)
    private fun handleUpdateList(exchange: HttpExchange) {
        val result = DlcUpdateService.checkForUpdates()
        val updates = result.updates.mapNotNull(::toUpdatePackageJson)
        sendOk(
            exchange,
            buildJsonObject {
                put("updates", JsonArray(updates))
                put("hasUpdates", updates.isNotEmpty())
            },
        )
    }

    @Throws(IOException::class)
    private fun handleUpdateApply(exchange: HttpExchange) {
        val request = readJsonBody(exchange)
        val baseOld = getString(request, "baseOld")
        val dlcOld = getString(request, "dlcOld")
        val baseNew = getString(request, "baseNew")
        val dlcNew = getString(request, "dlcNew")
        val updates = if (baseOld.isNotBlank() && dlcOld.isNotBlank() && baseNew.isNotBlank() && dlcNew.isNotBlank()) {
            DlcUpdateService.resolveUpdateChainTo(baseOld, dlcOld, baseNew, dlcNew, true)
        } else {
            DlcUpdateService.checkForUpdates().updates
        }
        val apply = DlcUpdateService.applyUpdates(updates, false)
        sendOk(
            exchange,
            buildJsonObject {
                put("success", apply.isSuccess)
                put("missing", apply.isMissing)
                put("message", apply.message.orEmpty())
                putStrings("missingPaths", apply.missingPaths.map { it.orEmpty() })
                put("addedRequired", apply.addedRequired)
                put("addedRemote", apply.addedRemote)
            },
        )
    }

    @Throws(IOException::class)
    private fun handleUpdateRollback(exchange: HttpExchange) {
        val request = readJsonBody(exchange)
        val target = getString(request, "target")
        if (target.isBlank()) {
            sendError(exchange, 400, "target_missing", "Rollback target is required.")
            return
        }
        val result = DlcUpdateService.rollbackTo(target)
        sendOk(
            exchange,
            buildJsonObject {
                put("success", result.isSuccess)
                put("message", result.message.orEmpty())
                put("version", result.version.orEmpty())
            },
        )
    }

    @Throws(IOException::class)
    private fun handleUpdateImport(exchange: HttpExchange) {
        val request = readJsonBody(exchange)
        val source = resolveGameRelativePath(getString(request, "path"))
        if (source == null || !source.isRegularFile()) {
            sendError(exchange, 400, "invalid_path", "Update package path is invalid.")
            return
        }
        sendOk(
            exchange,
            buildJsonObject {
                put("success", DlcUpdateService.importUpdatePackage(source))
                put("path", source.toString())
            },
        )
    }

    @Throws(IOException::class)
    private fun handleUpdateImportUrl(exchange: HttpExchange) {
        val request = readJsonBody(exchange)
        val url = getString(request, "url")
        val fileName = getString(request, "fileName")
        if (url.isBlank()) {
            sendError(exchange, 400, "url_missing", "URL is required.")
            return
        }
        val updateDir = DlcUpdateService.updateDir
        if (updateDir == null) {
            sendError(exchange, 400, "missing_dlc_root", "Missing DLC root.")
            return
        }
        var ok = false
        var message = ""
        var downloaded: Path? = null
        try {
            downloaded = DlcDownloadService.download(url, updateDir, fileName, null, null)
            ok = DlcUpdateService.importUpdatePackage(downloaded)
            if (!ok) message = "import_failed"
        } catch (_: DlcDownloadService.DownloadCanceledException) {
            message = "canceled"
        } catch (ex: Exception) {
            message = ex.message ?: "download_failed"
        }
        sendOk(
            exchange,
            buildJsonObject {
                put("success", ok)
                put("message", message)
                put("downloadedPath", downloaded?.toString().orEmpty())
            },
        )
    }

    private fun toUpdatePackageJson(pkg: DlcUpdatePackage?): JsonObject? {
        val manifest = pkg?.manifest ?: return null
        val info = manifest.version ?: return null
        return buildJsonObject {
            put("name", pkg.name)
            put("platform", info.platform.orEmpty())
            put("base", info.base.orEmpty())
            put("version", info.version.orEmpty())
            put("base_new", info.baseNew.orEmpty())
            put("version_new", info.versionNew.orEmpty())
            put("dlc", info.dlcOld.orEmpty())
            put("dlc_new", info.dlcNew.orEmpty())
            put("hidden", manifest.isHidden)
            putStringMap("changelog", manifest.changelog)
        }
    }

    private fun resolveGameRelativePath(rawPath: String?): Path? {
        val root = DlcPaths.gameDir()
        val value = rawPath?.replace('\\', '/').orEmpty()
        val resolved = if (value.isBlank()) root else root.resolve(value)
        val normalized = resolved.normalize()
        return normalized.takeIf { it.startsWith(root.normalize()) }
    }

    private fun resolveReadableGamePath(rawPath: String?): Path? = resolveGameRelativePath(rawPath)

    private fun resolveWritableGamePath(rawPath: String?): Path? = resolveGameRelativePath(rawPath)

    @Throws(IOException::class)
    private fun deleteRecursiveIfExists(path: Path?): Boolean {
        if (path == null || !path.exists()) return false
        path.deleteTree()
        return true
    }

    private fun fetchNoticeContent(rawUrl: String?): String? {
        val url = rawUrl.orEmpty()
        if (url.isBlank()) return null
        var connection: HttpURLConnection? = null
        return try {
            connection = URI.create(url).toURL().openConnection() as HttpURLConnection
            connection.connectTimeout = 3000
            connection.readTimeout = 5000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", "DLC-Manager-NoticeApi/1.0")
            if (connection.responseCode !in 200..299) return null
            connection.inputStream.use { input ->
                val text = String(input.readAllBytes(), StandardCharsets.UTF_8).removePrefix("\uFEFF")
                text.takeIf { it.isNotBlank() }
            }
        } catch (_: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun readStringArray(obj: JsonObject, key: String): List<String> =
        obj.arrIgnoreCase(key)?.mapNotNull { element ->
            val prim = (element as? JsonPrimitive)?.takeUnless { it is JsonNull } ?: return@mapNotNull null
            prim.content.takeIf { it.isNotBlank() }
        }.orEmpty()

    private fun getString(obj: JsonObject, key: String): String =
        obj.stringIgnoreCase(key).orEmpty()

    @Throws(IOException::class)
    private fun readJsonBody(exchange: HttpExchange): JsonObject {
        val body = String(exchange.requestBody.readAllBytes(), StandardCharsets.UTF_8)
        return body.takeIf { it.isNotBlank() }?.parseJsonObjectOrNull() ?: JsonObject(emptyMap())
    }

    @Throws(IOException::class)
    private fun sendOk(exchange: HttpExchange, data: JsonObject?) {
        sendJson(
            exchange,
            200,
            buildJsonObject {
                put("ok", true)
                put("data", data ?: JsonObject(emptyMap()))
            },
        )
    }

    @Throws(IOException::class)
    private fun sendError(exchange: HttpExchange, status: Int, code: String, message: String) {
        sendJson(
            exchange,
            status,
            buildJsonObject {
                put("ok", false)
                putJsonObject("error") {
                    put("code", code)
                    put("message", message)
                }
            },
        )
    }

    @Throws(IOException::class)
    private fun sendJson(exchange: HttpExchange, status: Int, body: JsonObject?) {
        val bytes = body?.toJsonString()?.toByteArray(StandardCharsets.UTF_8) ?: ByteArray(0)
        if (body != null) {
            exchange.responseHeaders["Content-Type"] = "application/json; charset=utf-8"
        }
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        if (bytes.isNotEmpty()) {
            exchange.responseBody.write(bytes)
        }
    }

    private fun addCors(headers: Headers) {
        headers["Access-Control-Allow-Origin"] = "*"
        headers["Access-Control-Allow-Methods"] = "GET,POST,OPTIONS"
        headers["Access-Control-Allow-Headers"] = "Authorization,Content-Type"
    }

    private fun isAuthorized(exchange: HttpExchange): Boolean {
        val expected = DlcConfig.getApiToken()
        if (expected.isNullOrBlank()) return false
        val authorization = exchange.requestHeaders.getFirst("Authorization")
        if (authorization.isNullOrBlank()) return false
        if (!authorization.regionMatches(0, "Bearer ", 0, 7, ignoreCase = true)) return false
        return expected == authorization.substring(7).trim()
    }

    private fun normalizePath(uri: URI?): String {
        val raw = uri?.path
        if (raw.isNullOrBlank()) return "/"
        return raw.trimEnd('/').ifEmpty { "/" }
    }

    private fun getQueryParam(uri: URI?, key: String?): String {
        val query = uri?.query
        if (query.isNullOrBlank() || key.isNullOrBlank()) return ""
        for (part in query.split("&")) {
            if (part.isBlank()) continue
            val index = part.indexOf('=')
            val rawKey = if (index >= 0) part.substring(0, index) else part
            if (key != rawKey) continue
            val rawValue = if (index >= 0) part.substring(index + 1) else ""
            return runCatching { URLDecoder.decode(rawValue, StandardCharsets.UTF_8) }.getOrDefault(rawValue)
        }
        return ""
    }
}
