package com.cozooo.dlc_manager.server

import com.cozooo.dlc_manager.client.download.DlcDownloadService
import com.cozooo.dlc_manager.client.pack.DlcPackArchive
import com.cozooo.dlc_manager.client.pack.DlcPackInstaller
import com.cozooo.dlc_manager.client.pack.DlcPackMeta
import com.cozooo.dlc_manager.client.pack.DlcPackOrder
import com.cozooo.dlc_manager.client.pack.DlcPackPackage
import com.cozooo.dlc_manager.client.preset.DlcPresetRuntimeState
import com.cozooo.dlc_manager.client.remote.DlcRedirectEntry
import com.cozooo.dlc_manager.client.remote.DlcRedirectLoader
import com.cozooo.dlc_manager.client.server.DlcServerItem
import com.cozooo.dlc_manager.client.server.DlcServerPackApplyStatus
import com.cozooo.dlc_manager.client.server.DlcServerPackInfo
import com.cozooo.dlc_manager.client.server.DlcServerPresetItem
import com.cozooo.dlc_manager.client.server.DlcServerRedirectItem
import com.cozooo.dlc_manager.client.server.DlcServerRemoteStatus
import com.cozooo.dlc_manager.client.server.DlcServerRequiredStatus
import com.cozooo.dlc_manager.client.server.DlcServerUpdateInfo
import com.cozooo.dlc_manager.client.server.releaseAsset
import com.cozooo.dlc_manager.client.server.toHistoryJson
import com.cozooo.dlc_manager.client.server.toJson
import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService
import com.cozooo.dlc_manager.client.update.DlcUpdateMeta
import com.cozooo.dlc_manager.client.update.DlcUpdatePackage
import com.cozooo.dlc_manager.client.update.DlcUpdateService
import com.cozooo.dlc_manager.client.update.DlcUpdateVersion
import com.cozooo.dlc_manager.core.DlcApplier
import com.cozooo.dlc_manager.core.DlcApplyMode
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcItem
import com.cozooo.dlc_manager.core.DlcPaths
import com.cozooo.dlc_manager.core.DlcRuntimeState
import com.cozooo.dlc_manager.core.DlcScanner
import com.cozooo.dlc_manager.core.DlcTmpPaths
import com.cozooo.dlc_manager.core.DlcType
import com.cozooo.dlc_manager.core.bool
import com.cozooo.dlc_manager.core.deleteTreeQuietly
import com.cozooo.dlc_manager.core.ensureParentDirectories
import com.cozooo.dlc_manager.core.intOrNull
import com.cozooo.dlc_manager.core.listDirectoryEntriesOrEmpty
import com.cozooo.dlc_manager.core.objOrNull
import com.cozooo.dlc_manager.core.parseJsonObjectOrNull
import com.cozooo.dlc_manager.core.putIfNotNull
import com.cozooo.dlc_manager.core.putStrings
import com.cozooo.dlc_manager.core.rawStringList
import com.cozooo.dlc_manager.core.stringOrNull
import com.cozooo.dlc_manager.core.toDcObject
import com.cozooo.dlc_manager.core.toGsonJsonObject
import com.cozooo.dlc_manager.core.toJsonString
import com.cozooo.dlc_manager.core.toKxJsonObject
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import com.cozooo.dlc_manager.platform.DlcTextCompat
import com.mojang.logging.LogUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import java.io.BufferedWriter
import java.io.IOException
import java.io.InputStream
import java.net.Socket
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.fileSize
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.inputStream
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.moveTo
import kotlin.io.path.name
import kotlin.io.path.outputStream
import kotlin.io.path.readBytes
import kotlin.io.path.useDirectoryEntries
import kotlin.io.path.walk

object DlcServerService {
    private val LOGGER = LogUtils.getLogger()
    private const val FILE_CHUNK_SIZE = 64 * 1024
    private val HEARTBEAT_SYNC_ACTIONS = setOf(
        "prepare", "read", "read_end", "write_end", "apply", "rollback", "recover", "recover_operation",
    )
    private val LOGGED_CONNECTION_KEYS = ConcurrentHashMap.newKeySet<String>()
    private val packOperations = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val packApplyLock = Any()
    private var packApplyJob: PackApplyJob? = null
    @Volatile
    private var currentServer: MinecraftServer? = null

    fun updateServerStatus(server: MinecraftServer?) {
        if (!DlcConfig.isServerSupportOnServer()) return
        currentServer = server
        if (server == null) return
        val label = getServerVersionLabel()
        if (label.isBlank()) return
        val motd = server.motd
        val combined = when {
            motd.isNullOrBlank() -> label
            label in motd -> motd
            else -> "$motd\n$label"
        }
        DlcServerCompat.setStatusDescription(server, DlcTextCompat.literal(combined))
    }

    fun getServerVersionLabel(): String {
        if (!DlcConfig.isServerSupportOnServer()) return ""
        val version = DlcUpdateVersion.load(DlcConfig.getDlcRoot())
        val base = version.base
        val dlc = version.dlc
        if (base.isNullOrBlank() || dlc.isNullOrBlank()) return ""
        return "$base+$dlc"
    }

    @JvmStatic
    fun handleClient(socket: Socket) {
        try {
            com.cozooo.dlc_manager.sync.DlcSyncEndpoint(com.cozooo.dlc_manager.client.sync.DlcSyncAdapter { canceled ->
                DlcServerDownloadService.cancelRemoteDownload()
                DlcServerDownloadService.cancelRequiredDownload()
                if (!DlcServerDownloadService.awaitAllStopped(30_000L) { canceled.asBoolean }) {
                    throw com.cozooo.dlc_manager.sync.DlcSyncFailure("server_downloads_stop")
                }
            }).use { sync ->
                socket.use { client ->
                    client.getInputStream().bufferedReader().use { reader ->
                        client.getOutputStream().bufferedWriter().use { writer ->
                            var authed = false
                            var clientLang: String? = null
                            val overrides = mutableMapOf<String, Boolean>()
                            var pushState: PushState? = null
                            var uploadState: UploadState? = null
                            while (true) {
                                val line = reader.readLine() ?: break
                                if (line.isBlank()) continue
                                val request = line.parseJsonObjectOrNull()
                                val type = request?.stringOrNull("type")
                                if (request == null || type == null) {
                                    writeError(writer, "invalid request")
                                    continue
                                }
                                request.stringOrNull("lang")?.let { clientLang = it }
                                if (type == "hello") {
                                    authed = handleHello(request, writer, client.inetAddress?.hostAddress.orEmpty())
                                    if (!authed) break
                                    continue
                                }
                                if (!authed) {
                                    writeError(writer, "unauthorized")
                                    continue
                                }
                                if (type == "dlc_sync") {
                                    handleSync(sync, request, writer)
                                    continue
                                }
                                val guard = try {
                                    com.cozooo.dlc_manager.sync.DlcSyncEndpoint.guard(DlcConfig.getDlcRoot().resolve("tmp/sync"))
                                } catch (busy: IOException) {
                                    writeError(writer, busy.message ?: "DLC synchronization is in progress")
                                    continue
                                }
                                guard.use {
                                    when (type) {
                                        "list" -> writeList(writer, clientLang)
                                        "remote_list" -> handleRemoteList(writer, clientLang)
                                        "remote_download_start" -> handleRemoteDownloadStart(request, writer, clientLang)
                                        "remote_download_status" -> handleRemoteDownloadStatus(writer, clientLang)
                                        "remote_download_cancel" -> handleRemoteDownloadCancel(writer)
                                        "remote_download" -> handleRemoteDownload(writer)
                                        "required_list" -> handleRequiredList(writer, clientLang)
                                        "required_download_start" -> handleRequiredDownloadStart(request, writer, clientLang)
                                        "required_download_status" -> handleRequiredDownloadStatus(writer, clientLang)
                                        "required_download_cancel" -> handleRequiredDownloadCancel(writer)
                                        "required_uninstall" -> handleRequiredUninstall(request, writer)
                                        "required_apply" -> handleRequiredApply(request, writer)
                                        "update_state" -> writeUpdateState(writer)
                                        "update_list" -> writeUpdateList(writer)
                                        "update_apply" -> handleUpdateApply(request, writer)
                                        "update_rollback" -> handleUpdateRollback(request, writer)
                                        "update_import" -> handleUpdateImport(request, writer)
                                        "update_import_url" -> handleUpdateImportUrl(request, writer)
                                        "update_import_release" -> handleReleaseImport(request, writer)
                                        "pack_list" -> handlePackList(writer, clientLang)
                                        "pack_install" -> handlePackInstall(request, writer)
                                        "pack_uninstall" -> handlePackUninstall(request, writer)
                                        "pack_delete" -> handlePackDelete(request, writer)
                                        "pack_import" -> handlePackImport(request, writer)
                                        "pack_import_url" -> handlePackImportUrl(request, writer)
                                        "pack_order" -> handlePackOrder(request, writer)
                                        "pack_apply_start", "pack_apply_status", "pack_apply_pause",
                                        "pack_apply_resume", "pack_apply_cancel" -> handlePackApply(type, request, writer)
                                        "set" -> handleSet(request, overrides, writer)
                                        "apply" -> {
                                            handleApply(overrides, writer)
                                            overrides.clear()
                                        }
                                        "push_init" -> pushState = handlePushInit(request, writer)
                                        "push_chunk" -> handlePushChunk(request, pushState)
                                        "push_finish" -> {
                                            handlePushFinish(pushState, writer)
                                            pushState = null
                                        }
                                        "file_list" -> handleFileList(request, writer)
                                        "file_delete" -> handleFileDelete(request, writer)
                                        "file_upload_init" -> uploadState = handleFileUploadInit(request, writer)
                                        "file_upload_chunk" -> handleFileUploadChunk(request, uploadState)
                                        "file_upload_finish" -> {
                                            handleFileUploadFinish(uploadState, writer)
                                            uploadState = null
                                        }
                                        "file_download_init" -> handleFileDownload(request, writer)
                                        "config_get" -> handleConfigGet(writer)
                                        "config_set" -> handleConfigSet(request, writer)
                                        "rcon_info" -> handleRconInfo(writer)
                                        "rcon_get" -> handleRconGet(writer)
                                        "rcon_set" -> handleRconSet(request, writer)
                                        "rcon_exec" -> handleRconExec(request, writer)
                                        "server_restart" -> handleServerRestart(writer)
                                        else -> writeError(writer, "unknown request")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } catch (_: IOException) {
        }
    }

    @Throws(IOException::class)
    private fun handleSync(sync: com.cozooo.dlc_manager.sync.DlcSyncEndpoint, request: JsonObject, writer: BufferedWriter) {
        val actor = Thread.currentThread()
        val finished = AtomicBoolean(false)
        val action = request.stringOrNull("action").orEmpty()
        val heartbeat = if (action in HEARTBEAT_SYNC_ACTIONS) {
            packOperations.launch {
                val progress = buildJsonObject {
                    put("type", "dlc_sync_progress")
                    request["requestId"]?.let { put("requestId", it) }
                }
                delay(1000)
                while (isActive && !finished.get()) {
                    try {
                        synchronized(writer) { writeLine(writer, progress) }
                    } catch (_: IOException) {
                        if (!finished.get()) {
                            sync.disconnectCurrent()
                            actor.interrupt()
                        }
                        break
                    }
                    delay(1000)
                }
            }
        } else null
        val response = try {
            sync.call(request.toGsonJsonObject()).toKxJsonObject()
        } finally {
            finished.set(true)
            heartbeat?.cancel()
        }
        synchronized(writer) { writeLine(writer, response) }
    }

    private fun handleHello(request: JsonObject, writer: BufferedWriter, remoteAddress: String): Boolean {
        val expected = DlcConfig.getServerPassword()
        val provided = request.stringOrNull("password").orEmpty()
        val player = request.stringOrNull("player").orEmpty()
        val uuid = request.stringOrNull("uuid").orEmpty()
        val passwordOk = if (expected.isNullOrBlank()) provided.isBlank() else expected == provided
        val response = buildJsonObject {
            put("type", "hello")
            put("ok", passwordOk)
            if (!passwordOk) {
                put("reason", "password")
            }
        }
        if (!passwordOk) {
            LOGGER.info("[dlc-manager] server manager auth failed: reason=password player={} uuid={}", player, uuid)
        } else {
            logConnectedOnce(player, uuid, remoteAddress)
        }
        writeLine(writer, response)
        return passwordOk
    }

    private fun logConnectedOnce(player: String, uuid: String, remoteAddress: String) {
        val key = connectionLogKey(player, uuid, remoteAddress)
        if (LOGGED_CONNECTION_KEYS.add(key)) {
            LOGGER.info("[dlc-manager] server manager connected: player={} uuid={}", player, uuid)
        }
    }

    private fun connectionLogKey(player: String, uuid: String, remoteAddress: String): String {
        val normalizedUuid = uuid.trim()
        if (normalizedUuid.isNotEmpty()) return "uuid:$normalizedUuid"
        val normalizedPlayer = player.trim()
        if (normalizedPlayer.isNotEmpty()) return "player:$normalizedPlayer"
        val normalizedRemote = remoteAddress.trim()
        return if (normalizedRemote.isNotEmpty()) "remote:$normalizedRemote" else "unknown"
    }

    @Throws(IOException::class)
    private fun writeList(writer: BufferedWriter, lang: String?) {
        val effectiveLang = if (lang.isNullOrBlank()) DlcPlatformServices.languageCode() else lang
        val items = scanDlcItemsForServer(true).map { toServerItem(it, effectiveLang) }
        val dlcRoot = DlcConfig.getDlcRoot()
        val version = DlcUpdateVersion.load(dlcRoot)
        val remoteMissing = DlcServerDownloadService.collectMissingRemote(dlcRoot).size
        val requiredMissing = DlcServerDownloadService.collectMissingRequired(dlcRoot).size
        val redirects = loadVisibleRedirectItems(dlcRoot, effectiveLang)
        val presets = toServerPresetItems()
        val response = buildJsonObject {
            put("type", "list")
            putIfNotNull("base", version.base)
            putIfNotNull("version", version.version)
            putIfNotNull("dlc", version.dlc)
            putIfNotNull("mcVersion", DlcPlatformServices.mcVersion())
            putIfNotNull("loaderName", DlcPlatformServices.loaderName())
            put("remoteMissing", remoteMissing)
            put("requiredMissing", requiredMissing)
            put("hasRequired", DlcServerDownloadService.hasRequiredEntries(dlcRoot))
            put("hasTaczMod", DlcPlatformServices.isModLoaded("tacz"))
            putUpdateSource()
            putJsonArray("redirects") { for (entry in redirects) add(entry.toJson()) }
            putJsonArray("presets") { for (entry in presets) add(entry.toJson()) }
            putJsonArray("items") { for (entry in items) add(entry.toJson()) }
        }
        writeLine(writer, response)
    }

    private fun JsonObjectBuilder.putUpdateSource() {
        putIfNotNull("modpackUrl", DlcConfig.getServerModpackUrl())
        put("updateManifestUrl", DlcConfig.getServerUpdateManifestUrl())
    }

    private fun toServerPresetItems(): List<DlcServerPresetItem> =
        DlcPresetRuntimeState.getPresets().map(DlcServerPresetItem::fromPreset)

    private fun scanDlcItemsForServer(detectInstalledState: Boolean): List<DlcItem> {
        val grouped = DlcScanner().scan(detectInstalledState)
        val items = DlcType.values().flatMap { grouped[it]?.filterNotNull().orEmpty() }
        if (DlcConfig.isPresetFuncOn()) {
            DlcPresetRuntimeState.reload()
        } else {
            DlcPresetRuntimeState.clearAll()
        }
        for (item in items) {
            DlcRuntimeState.ensureBaseline(item.getId(), item.isEnabled())
            DlcRuntimeState.getOverride(item.getId())?.let { item.setEnabled(it) }
        }
        DlcRuntimeState.updateItemIndex(items)
        if (DlcConfig.isPresetFuncOn()) {
            DlcPresetRuntimeState.applyOverridesToRuntime()
        }
        for (item in items) {
            DlcRuntimeState.getOverride(item.getId())?.let { item.setEnabled(it) }
        }
        return items
    }

    private fun toServerItem(item: DlcItem, lang: String?): DlcServerItem = DlcServerItem(
        id = item.getId(),
        identifier = item.getIdentifier(),
        name = item.getName(),
        displayNames = item.getDisplayNames(),
        tips = item.getTooltips(),
        alarmTips = item.getAlarmTips(),
        type = item.getType()?.name,
        enabled = item.isEnabled(),
        baselineEnabled = DlcRuntimeState.getBaselineEnabled(item.getId()) ?: item.isEnabled(),
        dependencies = item.getDependencies(),
        conflicts = item.getConflicts(),
        allowEnableByAll = item.AllowEnableByAll(),
        alarm = item.isAlarm(),
        hidden = item.isHidden(),
        configType = item.isConfigType(),
        appliedTargetRaw = item.getAppliedTargetRaw(),
        redirectUrl = item.getRedirectUrl(),
        presetBlocked = DlcPresetRuntimeState.isDlcBlocked(item.getIdentifier()),
        presetBlockers = DlcPresetRuntimeState.getDlcBlockerNames(item.getIdentifier(), lang),
        path = resolveGroupLabel(item),
    )

    private fun loadVisibleRedirectItems(dlcRoot: Path?, lang: String?): List<DlcServerRedirectItem> {
        if (dlcRoot == null) return emptyList()
        return DlcRedirectLoader.load(dlcRoot)
            .filter { !it.isHidden() && it.isAvailableFor(lang) }
            .map(::toServerRedirectItem)
    }

    private fun toServerRedirectItem(entry: DlcRedirectEntry): DlcServerRedirectItem = DlcServerRedirectItem(
        redirectUrl = entry.getRedirectUrl(),
        fallbackName = entry.getFallbackName(),
        displayNames = entry.getDisplayNames(),
        notices = entry.getNotices(),
        tips = entry.getTips(),
    )

    @Throws(IOException::class)
    private fun handleRemoteDownload(writer: BufferedWriter) {
        val result = DlcServerDownloadService.downloadMissingRemote(DlcConfig.getDlcRoot())
        writeLine(
            writer,
            buildJsonObject {
                put("type", "remote_download")
                put("ok", result.success)
                put("downloaded", result.downloadedCount)
                if (!result.success) putIfNotNull("error", result.error)
            },
        )
    }

    @Throws(IOException::class)
    private fun handleRemoteList(writer: BufferedWriter, lang: String?) {
        val items = DlcServerDownloadService.collectRemoteItems(DlcConfig.getDlcRoot(), lang)
        writeLine(
            writer,
            buildJsonObject {
                put("type", "remote_list")
                put("ok", true)
                putJsonArray("items") { for (item in items) add(item.toJson()) }
            },
        )
    }

    private fun resolveGroupLabel(item: DlcItem): String = try {
        val source = item.getSourcePath()
        var relative: String? = null
        for (dlcRoot in DlcConfig.getDlcRoots()) {
            if (source != null && source.startsWith(dlcRoot)) {
                relative = dlcRoot.relativize(source).invariantSeparatorsPathString
                break
            }
        }
        if (relative == null && source != null) {
            relative = DlcPaths.gameDir().relativize(source).invariantSeparatorsPathString
        }
        val normalized = relative?.replace('\\', '/')
        val visible = when {
            normalized == "remote" || normalized == "downloaded/DLCs" -> ""
            normalized?.startsWith("remote/") == true -> normalized.removePrefix("remote/")
            normalized?.startsWith("downloaded/DLCs/") == true -> normalized.removePrefix("downloaded/DLCs/")
            else -> normalized.orEmpty()
        }
        val lastSlash = visible.lastIndexOf('/')
        if (lastSlash <= 0) "__root__" else visible.substring(0, lastSlash)
    } catch (_: Exception) {
        "__root__"
    }

    @Throws(IOException::class)
    private fun handleRemoteDownloadStart(request: JsonObject, writer: BufferedWriter, lang: String?) {
        val status: DlcServerRemoteStatus =
            DlcServerDownloadService.startRemoteDownload(DlcConfig.getDlcRoot(), request.rawStringList("keys"), lang)
        writeLine(
            writer,
            buildJsonObject {
                put("type", "remote_download_start")
                put("ok", true)
                put("status", status.toJson())
            },
        )
    }

    @Throws(IOException::class)
    private fun handleRemoteDownloadStatus(writer: BufferedWriter, lang: String?) {
        val status: DlcServerRemoteStatus = DlcServerDownloadService.getRemoteDownloadStatus(lang)
        writeLine(
            writer,
            buildJsonObject {
                put("type", "remote_download_status")
                put("ok", true)
                put("status", status.toJson())
            },
        )
    }

    @Throws(IOException::class)
    private fun handleRemoteDownloadCancel(writer: BufferedWriter) {
        writeLine(
            writer,
            buildJsonObject {
                put("type", "remote_download_cancel")
                put("ok", true)
                put("canceled", DlcServerDownloadService.cancelRemoteDownload())
            },
        )
    }

    @Throws(IOException::class)
    private fun handleRequiredList(writer: BufferedWriter, lang: String?) {
        val items = DlcServerDownloadService.collectRequiredItems(DlcConfig.getDlcRoot(), lang)
        writeLine(
            writer,
            buildJsonObject {
                put("type", "required_list")
                put("ok", true)
                putJsonArray("items") { for (item in items) add(item.toJson()) }
            },
        )
    }

    @Throws(IOException::class)
    private fun handleRequiredDownloadStart(request: JsonObject, writer: BufferedWriter, lang: String?) {
        val status: DlcServerRequiredStatus =
            DlcServerDownloadService.startRequiredDownload(DlcConfig.getDlcRoot(), request.rawStringList("ids"), lang)
        writeLine(
            writer,
            buildJsonObject {
                put("type", "required_download_start")
                put("ok", true)
                put("status", status.toJson())
            },
        )
    }

    @Throws(IOException::class)
    private fun handleRequiredDownloadStatus(writer: BufferedWriter, lang: String?) {
        val status: DlcServerRequiredStatus = DlcServerDownloadService.getRequiredDownloadStatus(lang)
        writeLine(
            writer,
            buildJsonObject {
                put("type", "required_download_status")
                put("ok", true)
                put("status", status.toJson())
            },
        )
    }

    @Throws(IOException::class)
    private fun handleRequiredDownloadCancel(writer: BufferedWriter) {
        writeLine(
            writer,
            buildJsonObject {
                put("type", "required_download_cancel")
                put("ok", true)
                put("canceled", DlcServerDownloadService.cancelRequiredDownload())
            },
        )
    }

    @Throws(IOException::class)
    private fun handleRequiredUninstall(request: JsonObject, writer: BufferedWriter) {
        writeLine(
            writer,
            buildJsonObject {
                put("type", "required_uninstall")
                put("ok", true)
                put("removed", DlcServerDownloadService.uninstallRequired(DlcConfig.getDlcRoot(), request.rawStringList("ids")))
            },
        )
    }

    @Throws(IOException::class)
    private fun handleRequiredApply(request: JsonObject, writer: BufferedWriter) {
        writeLine(
            writer,
            buildJsonObject {
                put("type", "required_apply")
                put("ok", true)
                put("applied", DlcServerDownloadService.applyRequiredByIds(DlcConfig.getDlcRoot(), request.rawStringList("ids")))
            },
        )
    }

    @Throws(IOException::class)
    private fun handleSet(request: JsonObject, overrides: MutableMap<String, Boolean>, writer: BufferedWriter) {
        val id = request.stringOrNull("id")
        val enabled = request.bool("enabled")
        if (!id.isNullOrBlank()) overrides[id] = enabled
        writeLine(writer, buildJsonObject { put("type", "set"); put("ok", true) })
    }

    @Throws(IOException::class)
    private fun handleApply(overrides: Map<String, Boolean>, writer: BufferedWriter) {
        val items = scanDlcItemsForServer(true)
        for (item in items) {
            overrides[item.getId()]?.let { item.setEnabled(it) }
        }
        val result = DlcApplier.apply(items, DlcApplyMode.RESTART_ONLY)
        for (item in items) {
            val id = item.getId() ?: continue
            DlcRuntimeState.updateBaseline(id, item.isEnabled())
            DlcRuntimeState.clearOverride(id)
        }
        writeLine(
            writer,
            buildJsonObject {
                put("type", "apply")
                put("ok", true)
                put("requiresRestart", result.requiresRestart())
                putStrings("messages", result.messages().filterNot { it.isNullOrBlank() })
            },
        )
    }

    @Throws(IOException::class)
    private fun writeUpdateState(writer: BufferedWriter) {
        val dlcRoot = DlcConfig.getDlcRoot()
        val version = DlcUpdateVersion.load(dlcRoot)
        val base = version.base
        val dlc = version.dlc
        val rollbackFrom = version.rollbackFrom
        val rolledBack = DlcUpdateService.isRollbackMarkerActive(rollbackFrom, base, dlc)
        val history: List<DlcUpdateMeta?> = if (rolledBack) {
            DlcUpdateService.listUpdateHistoryFrom(rollbackFrom)
        } else {
            DlcUpdateService.listUpdateHistory()
        }
        val updates = if (!rolledBack) {
            DlcUpdateService.checkForUpdates().updates.mapNotNull { pkg ->
                val manifest = pkg?.manifest
                val info = manifest?.version ?: return@mapNotNull null
                DlcServerUpdateInfo().apply {
                    name = pkg.name
                    baseOld = info.base
                    baseNew = info.baseNew
                    dlcOld = info.dlcOld
                    dlcNew = info.dlcNew
                    hidden = manifest.isHidden
                    changelog = LinkedHashMap(manifest.changelog)
                }
            }
        } else {
            emptyList()
        }
        writeLine(
            writer,
            buildJsonObject {
                put("type", "update_state")
                put("ok", true)
                put("base", base.orEmpty())
                put("dlc", dlc.orEmpty())
                putUpdateSource()
                if (!rollbackFrom.isNullOrBlank()) put("rollbackFrom", rollbackFrom)
                putJsonArray("history") { for (entry in history) add(entry?.toHistoryJson() ?: JsonNull) }
                putJsonArray("updates") { for (entry in updates) add(entry.toJson()) }
            },
        )
    }

    @Throws(IOException::class)
    private fun writeUpdateList(writer: BufferedWriter) {
        val updates = DlcUpdateService.checkForUpdates().updates.mapNotNull { pkg ->
            val manifest = pkg?.manifest ?: return@mapNotNull null
            val version = manifest.version ?: return@mapNotNull null
            DlcServerUpdateInfo().apply {
                name = pkg.name
                baseOld = version.base
                baseNew = version.baseNew
                dlcOld = version.dlcOld
                dlcNew = version.dlcNew
                changelog = LinkedHashMap(manifest.changelog)
            }
        }
        writeLine(
            writer,
            buildJsonObject {
                put("type", "update_list")
                put("ok", true)
                putJsonArray("updates") { for (entry in updates) add(entry.toJson()) }
            },
        )
    }

    @Throws(IOException::class)
    private fun handleUpdateApply(request: JsonObject, writer: BufferedWriter) {
        val baseOld = request.stringOrNull("baseOld")
        val dlcOld = request.stringOrNull("dlcOld")
        val baseNew = request.stringOrNull("baseNew")
        val dlcNew = request.stringOrNull("dlcNew")
        val updates: MutableList<DlcUpdatePackage?> = if (!baseOld.isNullOrBlank() &&
            !dlcOld.isNullOrBlank() &&
            !baseNew.isNullOrBlank() &&
            !dlcNew.isNullOrBlank()
        ) {
            DlcUpdateService.resolveUpdateChainTo(baseOld, dlcOld, baseNew, dlcNew, true)
        } else {
            DlcUpdateService.checkForUpdates().updates
        }
        val apply = DlcUpdateService.applyUpdates(updates, false)
        writeLine(
            writer,
            buildJsonObject {
                put("type", "update_apply")
                put("ok", apply.isSuccess)
                if (apply.isMissing) {
                    putStrings("missing", apply.missingPaths.filterNotNull())
                } else {
                    put("missing", false)
                }
                put("message", apply.message.orEmpty())
            },
        )
    }

    @Throws(IOException::class)
    private fun handleUpdateRollback(request: JsonObject, writer: BufferedWriter) {
        val result = DlcUpdateService.rollbackTo(request.stringOrNull("target"))
        writeLine(
            writer,
            buildJsonObject {
                put("type", "update_rollback")
                put("ok", result.isSuccess)
                put("message", result.message.orEmpty())
            },
        )
    }

    @Throws(IOException::class)
    private fun handleUpdateImport(request: JsonObject, writer: BufferedWriter) {
        val target = safeResolve(DlcPlatformServices.gameDir(), request.stringOrNull("path").orEmpty())
        val ok = target != null && DlcUpdateService.importUpdatePackage(target)
        writeLine(writer, buildJsonObject { put("type", "update_import"); put("ok", ok) })
    }

    private fun handleReleaseImport(request: JsonObject, writer: BufferedWriter) {
        val error = try {
            DlcPackReleaseUpdateService.downloadAndImport(request.releaseAsset(), DlcPackReleaseUpdateService.Side.SERVER)
            null
        } catch (failure: Exception) {
            failure.message ?: "download_failed"
        }
        writeLine(writer, buildJsonObject {
            put("type", "update_import_release")
            put("ok", error == null)
            put("message", error.orEmpty())
        })
    }

    @Throws(IOException::class)
    private fun handleUpdateImportUrl(request: JsonObject, writer: BufferedWriter) {
        val url = request.stringOrNull("url").orEmpty()
        val fileName = request.stringOrNull("fileName").orEmpty()
        var ok = false
        var message = ""
        if (url.isBlank()) {
            message = "missing_url"
        } else {
            val updateDir = DlcUpdateService.updateDir
            if (updateDir == null) {
                message = "missing_dlc_root"
            } else {
                try {
                    val downloaded = DlcDownloadService.download(
                        url, updateDir, fileName, null as DlcDownloadService.ProgressListener?, null as DlcDownloadService.CancelChecker?,
                    )
                    ok = DlcUpdateService.importUpdatePackage(downloaded)
                    if (!ok) message = "import_failed"
                } catch (_: DlcDownloadService.DownloadCanceledException) {
                    message = "canceled"
                } catch (error: Exception) {
                    message = error.message ?: "download_failed"
                }
            }
        }
        writeLine(
            writer,
            buildJsonObject {
                put("type", "update_import_url")
                put("ok", ok)
                put("message", message)
            },
        )
    }

    @Throws(IOException::class)
    private fun handlePackList(writer: BufferedWriter, lang: String?) {
        val packs = scanServerPackArchives(lang)
        val order = DlcPackOrder.load(packOrderPath())
        writeLine(
            writer,
            buildJsonObject {
                put("type", "pack_list")
                put("ok", true)
                putJsonArray("packs") { for (pack in packs) add(pack.toJson()) }
                putStrings("order", order)
            },
        )
    }

    @Throws(IOException::class)
    private fun handlePackOrder(request: JsonObject, writer: BufferedWriter) {
        val ok = DlcPackOrder.save(packOrderPath(), request.rawStringList("order"))
        writeLine(
            writer,
            buildJsonObject {
                put("type", "pack_order")
                put("ok", ok)
                put("message", if (ok) "saved" else "save_failed")
            },
        )
    }

    @Throws(IOException::class)
    private fun handlePackInstall(request: JsonObject, writer: BufferedWriter) {
        val result = installServerPack(request.stringOrNull("archivePath").orEmpty())
        writeLine(
            writer,
            buildJsonObject {
                put("type", "pack_install")
                put("ok", result.ok)
                put("message", result.message)
            },
        )
    }

    @Throws(IOException::class)
    private fun handlePackUninstall(request: JsonObject, writer: BufferedWriter) {
        val result = uninstallServerPack(request.stringOrNull("identifier").orEmpty())
        writeLine(
            writer,
            buildJsonObject {
                put("type", "pack_uninstall")
                put("ok", result.ok)
                put("message", result.message)
            },
        )
    }

    @Throws(IOException::class)
    private fun handlePackDelete(request: JsonObject, writer: BufferedWriter) {
        val result = deleteServerPack(request.stringOrNull("archivePath").orEmpty())
        writeLine(
            writer,
            buildJsonObject {
                put("type", "pack_delete")
                put("ok", result.ok)
                put("message", result.message)
            },
        )
    }

    @Throws(IOException::class)
    private fun handlePackImport(request: JsonObject, writer: BufferedWriter) {
        val target = safeResolve(DlcPlatformServices.gameDir(), request.stringOrNull("path").orEmpty())
        val ok = target != null && target.isRegularFile() && target.startsWith(packArchiveRoot())
        writeLine(
            writer,
            buildJsonObject {
                put("type", "pack_import")
                put("ok", ok)
                put("message", if (ok) "" else "invalid pack archive")
            },
        )
    }

    @Throws(IOException::class)
    private fun handlePackImportUrl(request: JsonObject, writer: BufferedWriter) {
        val url = request.stringOrNull("url").orEmpty()
        val fileName = request.stringOrNull("fileName").orEmpty()
        var ok = false
        var message = ""
        if (url.isBlank()) {
            message = "missing_url"
        } else {
            try {
                val packRoot = packArchiveRoot().also { it.createDirectories() }
                val downloaded = DlcDownloadService.download(
                    url, packRoot, fileName, null as DlcDownloadService.ProgressListener?, null as DlcDownloadService.CancelChecker?,
                )
                ok = downloaded.isRegularFile()
                if (!ok) message = "download_failed"
            } catch (_: DlcDownloadService.DownloadCanceledException) {
                message = "canceled"
            } catch (error: Exception) {
                message = error.message ?: "download_failed"
            }
        }
        writeLine(
            writer,
            buildJsonObject {
                put("type", "pack_import_url")
                put("ok", ok)
                put("message", message)
            },
        )
    }

    @Throws(IOException::class)
    private fun handlePackApply(type: String, request: JsonObject, writer: BufferedWriter) {
        val status = synchronized(packApplyLock) {
            val current = packApplyJob
            when (type) {
                "pack_apply_start" -> if (current?.running != true) {
                    val job = PackApplyJob(
                        request.rawStringList("order"),
                        request.rawStringList("uninstallIdentifiers"),
                        request.rawStringList("installArchives"),
                    )
                    packApplyJob = job
                    packOperations.launch { job.run() }
                }
                "pack_apply_pause" -> current?.pause()
                "pack_apply_resume" -> current?.resume()
                "pack_apply_cancel" -> current?.cancel()
            }
            packApplyJob?.toStatus() ?: DlcServerPackApplyStatus(finished = true, success = true, progress = 1f)
        }
        writeLine(
            writer,
            buildJsonObject {
                put("type", type)
                put("ok", true)
                put("status", status.toJson())
            },
        )
    }

    private fun scanServerPackArchives(lang: String?): List<DlcServerPackInfo> {
        val packRoot = packArchiveRoot()
        try {
            packRoot.createDirectories()
        } catch (_: IOException) {
        }
        val installed = loadInstalledPacks()
        val archives = try {
            DlcPackArchive.findArchives(DlcConfig.getDlcRoot())
        } catch (_: Exception) {
            return emptyList()
        }
        return archives.asSequence()
            .filter { it.isRegularFile() && DlcPackArchive.isArchiveFileName(it.name) }
            .sortedBy { it.name.lowercase() }
            .mapNotNull { inspectServerPackArchive(it, packRoot, installed, lang) }
            .toList()
    }

    private fun inspectServerPackArchive(archive: Path, packRoot: Path, installed: Map<String, DlcPackMeta>, lang: String?): DlcServerPackInfo? {
        var staging: Path? = null
        return try {
            staging = DlcPackArchive.extractPreviewToStaging(archive, DlcConfig.getDlcRoot(), includeManifests = true).stagingDir
            val result = DlcPackPackage.inspect(staging)
            if (!result.valid || result.pack == null) return null
            val pack = result.pack
            val relative = packRoot.relativize(archive.toAbsolutePath().normalize()).invariantSeparatorsPathString
            val metadata = pack.metadata
            val meta = installed[metadata.identifier]
            DlcServerPackInfo(
                archivePath = relative,
                orderKey = "$relative#${metadata.identifier}@${metadata.version}",
                fileName = archive.name,
                identifier = metadata.identifier,
                version = metadata.version,
                displayName = metadata.resolveDisplayName(lang),
                description = metadata.resolveDescription(lang),
                authors = metadata.authors.toList(),
                links = metadata.links.toMap(),
                iconBase64 = readPackIconBase64(pack.iconFile),
                format = pack.format.name,
                installed = meta != null && metadata.version == meta.version,
                installedVersion = meta?.version.orEmpty(),
            )
        } catch (_: Exception) {
            null
        } finally {
            DlcPackArchive.deleteRecursive(staging)
        }
    }

    private fun installServerPack(
        archivePath: String?,
        progressListener: DlcPackInstaller.ProgressListener? = null,
        cancelChecker: DlcDownloadService.CancelChecker? = null,
    ): UpdatePackActionResult {
        val archive = resolvePackArchive(archivePath)
        if (archive == null || !archive.isRegularFile()) return UpdatePackActionResult.fail("invalid pack archive")
        var staging: Path? = null
        return try {
            DlcDownloadService.checkCanceled(cancelChecker)
            staging = DlcPackArchive.extractToStaging(archive, DlcConfig.getDlcRoot()).stagingDir
            val result = DlcPackPackage.inspect(staging)
            DlcDownloadService.checkCanceled(cancelChecker)
            if (!result.valid || result.pack == null) return UpdatePackActionResult.fail(result.error ?: "invalid DLC Pack")
            val installer = DlcPackInstaller(DlcPaths.gameDir(), DlcConfig.getDlcRoot())
            val precheck = installer.precheck(result.pack)
            if (precheck.hasBlockingIssues()) return UpdatePackActionResult.fail(describePackPrecheck(precheck))
            val replace = metadataContainsPack(result.pack.metadata.identifier)
            val options = if (precheck.requiresRuntimeConfirmation()) {
                DlcPackInstaller.InstallOptions.applyConfirmedRuntimeChanges()
            } else {
                DlcPackInstaller.InstallOptions.strict()
            }.withProgressListener(progressListener).withCancelChecker(cancelChecker)
            DlcDownloadService.checkCanceled(cancelChecker)
            installer.install(result.pack, replace, options)
            UpdatePackActionResult.ok("installed")
        } catch (error: DlcDownloadService.DownloadCanceledException) {
            if (cancelChecker != null) throw error
            UpdatePackActionResult.fail(error.message ?: "canceled")
        } catch (error: Exception) {
            UpdatePackActionResult.fail(error.message ?: error.javaClass.simpleName)
        } finally {
            DlcPackArchive.deleteRecursive(staging)
        }
    }

    private fun metadataContainsPack(identifier: String): Boolean = loadInstalledPacks().containsKey(identifier)

    private fun uninstallServerPack(identifier: String?, progressListener: DlcPackInstaller.ProgressListener? = null): UpdatePackActionResult {
        if (identifier.isNullOrBlank()) return UpdatePackActionResult.fail("missing identifier")
        return try {
            DlcPackInstaller(DlcPaths.gameDir(), DlcConfig.getDlcRoot()).uninstall(identifier, progressListener)
            UpdatePackActionResult.ok("uninstalled")
        } catch (error: Exception) {
            UpdatePackActionResult.fail(error.message ?: error.javaClass.simpleName)
        }
    }

    private fun deleteServerPack(archivePath: String?): UpdatePackActionResult {
        val archive = resolvePackArchive(archivePath)
        if (archive == null || !archive.isRegularFile()) return UpdatePackActionResult.fail("invalid pack archive")
        var identifier: String? = null
        var staging: Path? = null
        try {
            staging = DlcPackArchive.extractToStaging(archive, DlcConfig.getDlcRoot()).stagingDir
            val result = DlcPackPackage.inspect(staging)
            if (result.valid && result.pack != null) identifier = result.pack.metadata.identifier
        } catch (_: Exception) {
        } finally {
            DlcPackArchive.deleteRecursive(staging)
        }
        return try {
            if (!identifier.isNullOrBlank()) {
                val installed = DlcPackMeta.load(DlcConfig.getDlcRoot().resolve("tmp/pack/$identifier/meta.dc"))
                if (installed != null) DlcPackInstaller(DlcPaths.gameDir(), DlcConfig.getDlcRoot()).uninstall(identifier)
            }
            archive.deleteIfExists()
            UpdatePackActionResult.ok("deleted")
        } catch (error: Exception) {
            UpdatePackActionResult.fail(error.message ?: error.javaClass.simpleName)
        }
    }

    private fun loadInstalledPacks(): Map<String, DlcPackMeta> = buildMap {
        val root = DlcConfig.getDlcRoot().resolve("tmp/pack")
        if (!root.isDirectory()) return@buildMap
        try {
            root.useDirectoryEntries { paths ->
                for (dir in paths) {
                    if (!dir.isDirectory()) continue
                    val meta = DlcPackMeta.load(dir.resolve("meta.dc")) ?: continue
                    if (!meta.identifier.isNullOrBlank()) put(meta.identifier, meta)
                }
            }
        } catch (_: IOException) {
        }
    }

    private fun packArchiveRoot(): Path =
        DlcConfig.getDlcRoot().resolve("pack").toAbsolutePath().normalize()

    private fun packOrderPath(): Path =
        DlcPaths.migrateLegacyConfigFile("order.dc")

    private fun readPackIconBase64(iconFile: Path?): String? {
        if (iconFile == null || !iconFile.isRegularFile()) return null
        return try {
            if (iconFile.fileSize() in 1L..1_048_576L) Base64.getEncoder().encodeToString(iconFile.readBytes()) else null
        } catch (_: IOException) {
            null
        }
    }

    private fun resolvePackArchive(archivePath: String?): Path? {
        if (archivePath.isNullOrBlank()) return null
        return try {
            val local = packArchiveRoot()
            val downloaded = DlcConfig.getDlcRoot().resolve("downloaded/DLCs").toAbsolutePath().normalize()
            val target = local.resolve(archivePath).toAbsolutePath().normalize()
            if (target.startsWith(local) || target.startsWith(downloaded)) target else null
        } catch (_: java.nio.file.InvalidPathException) {
            null
        }
    }

    private fun describePackPrecheck(precheck: DlcPackInstaller.PrecheckResult): String {
        val lines = buildList {
            if (precheck.incompatibleVersions.isNotEmpty()) add("incompatible: " + precheck.incompatibleVersions.joinToString(", "))
            if (precheck.missingDependencies.isNotEmpty()) add("missing dependencies: " + precheck.missingDependencies.joinToString(", "))
            if (precheck.dlcToEnable.isNotEmpty()) add("enable DLC: " + precheck.dlcToEnable.joinToString(", "))
            if (precheck.presetsToEnable.isNotEmpty()) add("enable presets: " + precheck.presetsToEnable.joinToString(", "))
            if (precheck.dlcToDisable.isNotEmpty()) add("disable DLC: " + precheck.dlcToDisable.joinToString(", "))
            if (precheck.presetsToDisable.isNotEmpty()) add("disable presets: " + precheck.presetsToDisable.joinToString(", "))
        }
        return if (lines.isEmpty()) "precheck failed" else lines.joinToString("; ")
    }

    @Throws(IOException::class)
    private fun handlePushInit(request: JsonObject, writer: BufferedWriter): PushState? {
        val id = request.stringOrNull("id")
        val mode = request.stringOrNull("mode") ?: "overwrite"
        val targets = request.rawStringList("targets")
        val paths = request.rawStringList("paths")
        val tempDir = DlcTmpPaths.resolve(DlcConfig.getDlcRoot(), "server_ops")
        if (tempDir == null) {
            writeError(writer, "missing temp dir")
            return null
        }
        try {
            tempDir.createDirectories()
        } catch (_: IOException) {
        }
        val state = PushState(id, mode, targets, paths, tempDir.resolve("push_$id.bin"))
        writeLine(writer, buildJsonObject { put("type", "push_init"); put("ok", true) })
        return state
    }

    @Throws(IOException::class)
    private fun handlePushChunk(request: JsonObject, state: PushState?) {
        if (state == null) return
        val id = request.stringOrNull("id")
        if (id == null || id != state.id) return
        val data = request.stringOrNull("data")
        if (data.isNullOrBlank()) return
        val bytes = Base64.getDecoder().decode(data)
        state.tempFile.outputStream(StandardOpenOption.CREATE, StandardOpenOption.APPEND).use { it.write(bytes) }
    }

    @Throws(IOException::class)
    private fun handlePushFinish(state: PushState?, writer: BufferedWriter) {
        val ok = state != null && applyPushZip(state)
        writeLine(writer, buildJsonObject { put("type", "push_finish"); put("ok", ok) })
    }

    private fun applyPushZip(state: PushState): Boolean {
        if (!state.tempFile.exists()) return false
        val dlcRoot = DlcConfig.getDlcRoot()
        val configDir = DlcPlatformServices.configDir().resolve("dlc_manager")
        val gameDir = DlcPlatformServices.gameDir()
        val includeAll = state.targets.any { "all".equals(it, ignoreCase = true) }
        val includeDlc = includeAll || state.targets.any { "dlc".equals(it, ignoreCase = true) }
        val includeConfig = includeAll || state.targets.any { "config".equals(it, ignoreCase = true) }
        val includeFiles = state.paths.isNotEmpty()
        val mode = state.mode ?: "overwrite"
        try {
            DlcServerOps.begin(dlcRoot, gameDir, "push").use { op ->
                configDir.createDirectories()
                state.tempFile.inputStream().use { input ->
                    ZipInputStream(input).use { zip ->
                        var entry = zip.nextEntry
                        while (entry != null) {
                            val name = entry.name
                            if (name.isNullOrBlank()) {
                                zip.closeEntry()
                                entry = zip.nextEntry
                                continue
                            }
                            var targetRoot: Path? = null
                            var relativeName: String? = null
                            if (includeDlc && name.startsWith("dlc/")) {
                                targetRoot = dlcRoot
                                relativeName = name.removePrefix("dlc/")
                            } else if (includeConfig && name.startsWith("config/")) {
                                targetRoot = configDir
                                relativeName = name.removePrefix("config/")
                            } else if (includeFiles && name.startsWith("root/")) {
                                targetRoot = gameDir
                                relativeName = name.removePrefix("root/")
                            }
                            val target = if (targetRoot == null || relativeName.isNullOrBlank()) null else safeResolve(targetRoot, relativeName)
                            if (target == null) {
                                zip.closeEntry()
                                entry = zip.nextEntry
                                continue
                            }
                            if (entry.isDirectory) {
                                try {
                                    target.createDirectories()
                                } catch (_: IOException) {
                                }
                                zip.closeEntry()
                                entry = zip.nextEntry
                                continue
                            }
                            val exists = target.exists()
                            if (exists && "diff".equals(mode, ignoreCase = true)) {
                                drainEntry(zip)
                                op.log("SKIP ${op.displayPath(target)}")
                                zip.closeEntry()
                                entry = zip.nextEntry
                                continue
                            }
                            if (exists) op.backupIfExists(target)
                            try {
                                target.ensureParentDirectories()
                                writeEntry(zip, target)
                                op.log("WRITE ${op.displayPath(target)}")
                            } catch (_: IOException) {
                            }
                            zip.closeEntry()
                            entry = zip.nextEntry
                        }
                    }
                }
            }
        } catch (_: IOException) {
            return false
        } finally {
            state.tempFile.deleteTreeQuietly()
        }
        return true
    }

    @Throws(IOException::class)
    private fun handleFileList(request: JsonObject, writer: BufferedWriter) {
        val raw = request.stringOrNull("path").orEmpty()
        val target = safeResolve(DlcPlatformServices.gameDir(), raw)
        if (target == null) {
            writeError(writer, "invalid path")
            return
        }
        val entries = try {
            target.listDirectoryEntriesOrEmpty().map { path ->
                val isDir = path.isDirectory()
                val size = if (isDir) 0L else runCatching { path.fileSize() }.getOrDefault(0L)
                val modified = runCatching { path.getLastModifiedTime().toMillis() }.getOrDefault(0L)
                buildJsonObject {
                    put("name", path.name)
                    put("dir", isDir)
                    put("size", size)
                    put("modified", modified)
                }
            }
        } catch (_: IOException) {
            emptyList()
        }
        writeLine(
            writer,
            buildJsonObject {
                put("type", "file_list")
                put("ok", true)
                put("path", raw)
                putJsonArray("entries") { for (entry in entries) add(entry) }
            },
        )
    }

    @Throws(IOException::class)
    private fun handleFileDelete(request: JsonObject, writer: BufferedWriter) {
        val root = DlcPlatformServices.gameDir()
        val target = safeResolve(root, request.stringOrNull("path").orEmpty())
        if (target == null || !target.exists()) {
            writeError(writer, "invalid path")
            return
        }
        DlcServerOps.begin(DlcConfig.getDlcRoot(), root, "delete").use { op ->
            op.backupIfExists(target)
            op.deleteRecursive(target)
            writeLine(writer, buildJsonObject { put("type", "file_delete"); put("ok", true) })
        }
    }

    @Throws(IOException::class)
    private fun handleFileUploadInit(request: JsonObject, writer: BufferedWriter): UploadState? {
        val id = request.stringOrNull("id")
        val target = safeResolve(DlcPlatformServices.gameDir(), request.stringOrNull("path").orEmpty())
        if (target == null) {
            writeError(writer, "invalid path")
            return null
        }
        val tempDir = DlcTmpPaths.resolve(DlcConfig.getDlcRoot(), "server_ops")
        if (tempDir == null) {
            writeError(writer, "missing temp dir")
            return null
        }
        try {
            tempDir.createDirectories()
        } catch (_: IOException) {
        }
        val state = UploadState(id, tempDir.resolve("upload_$id.bin"), target)
        writeLine(writer, buildJsonObject { put("type", "file_upload_init"); put("ok", true) })
        return state
    }

    @Throws(IOException::class)
    private fun handleFileUploadChunk(request: JsonObject, state: UploadState?) {
        if (state == null) return
        val id = request.stringOrNull("id")
        if (id == null || id != state.id) return
        val data = request.stringOrNull("data")
        if (data.isNullOrBlank()) return
        val bytes = Base64.getDecoder().decode(data)
        state.tempFile.outputStream(StandardOpenOption.CREATE, StandardOpenOption.APPEND).use { it.write(bytes) }
    }

    @Throws(IOException::class)
    private fun handleFileUploadFinish(state: UploadState?, writer: BufferedWriter) {
        var ok = false
        if (state != null) {
            val root = DlcPlatformServices.gameDir()
            try {
                DlcServerOps.begin(DlcConfig.getDlcRoot(), root, "upload").use { op ->
                    val target = state.targetPath
                    if (target.exists()) op.backupIfExists(target)
                    target.ensureParentDirectories()
                    state.tempFile.moveTo(target, overwrite = true)
                    op.log("UPLOAD ${op.displayPath(target)}")
                    ok = true
                }
            } catch (_: IOException) {
                ok = false
            } finally {
                try {
                    state.tempFile.deleteIfExists()
                } catch (_: IOException) {
                }
            }
        }
        writeLine(writer, buildJsonObject { put("type", "file_upload_finish"); put("ok", ok) })
    }

    @Throws(IOException::class)
    private fun handleFileDownload(request: JsonObject, writer: BufferedWriter) {
        val root = DlcPlatformServices.gameDir()
        val target = safeResolve(root, request.stringOrNull("path").orEmpty())
        if (target == null || !target.exists()) {
            writeError(writer, "invalid path")
            return
        }
        val isDir = target.isDirectory()
        val dlcRoot = DlcConfig.getDlcRoot()
        var sendFile = target
        var tempZip: Path? = null
        if (isDir) {
            val tempDir = DlcTmpPaths.resolve(dlcRoot, "server_ops")
            if (tempDir == null) {
                writeError(writer, "zip failed")
                return
            }
            try {
                tempDir.createDirectories()
            } catch (_: IOException) {
            }
            tempZip = tempDir.resolve("download_${System.currentTimeMillis()}.zip")
            try {
                zipDirectory(target, tempZip)
                sendFile = tempZip
            } catch (_: IOException) {
                writeError(writer, "zip failed")
                return
            }
        }
        val size = try {
            sendFile.fileSize()
        } catch (_: IOException) {
            writeError(writer, "invalid path")
            return
        }
        DlcServerOps.begin(dlcRoot, root, "download").use { op ->
            op.log("DOWNLOAD ${op.displayPath(target)}")
        }
        writeLine(
            writer,
            buildJsonObject {
                put("type", "file_download_init")
                put("ok", true)
                put("name", target.name)
                put("size", size)
                put("dir", isDir)
            },
        )
        try {
            sendFile.inputStream().use { input ->
                val buffer = ByteArray(FILE_CHUNK_SIZE)
                var len = input.read(buffer)
                while (len >= 0) {
                    val data = Base64.getEncoder().encodeToString(if (len == buffer.size) buffer else buffer.copyOf(len))
                    writeLine(writer, buildJsonObject { put("type", "file_download_chunk"); put("data", data) })
                    len = input.read(buffer)
                }
            }
        } catch (_: IOException) {
        } finally {
            tempZip?.deleteTreeQuietly()
        }
        writeLine(writer, buildJsonObject { put("type", "file_download_finish"); put("ok", true) })
    }

    @OptIn(ExperimentalPathApi::class)
    @Throws(IOException::class)
    private fun zipDirectory(sourceDir: Path, zipPath: Path) {
        zipPath.toAbsolutePath().normalize().ensureParentDirectories()
        ZipOutputStream(zipPath.outputStream()).use { zip ->
            for (path in sourceDir.walk()) {
                if (path.isDirectory()) continue
                val relative = sourceDir.relativize(path).invariantSeparatorsPathString
                val entry = ZipEntry(relative)
                try {
                    path.inputStream().use { input ->
                        zip.putNextEntry(entry)
                        input.copyTo(zip, FILE_CHUNK_SIZE)
                        zip.closeEntry()
                    }
                } catch (_: IOException) {
                }
            }
        }
    }

    @Throws(IOException::class)
    private fun handleRconGet(writer: BufferedWriter) {
        writeLine(
            writer,
            buildJsonObject {
                put("type", "rcon_get")
                put("ok", true)
                putIfNotNull("host", DlcConfig.getServerRconHost())
                put("port", DlcConfig.getServerRconPort())
                putIfNotNull("password", DlcConfig.getServerRconPassword())
            },
        )
    }

    @Throws(IOException::class)
    private fun handleRconInfo(writer: BufferedWriter) {
        val info = DlcServerProperties.readRconInfo()
        writeLine(
            writer,
            buildJsonObject {
                put("type", "rcon_info")
                put("ok", true)
                put("enabled", info.enabled)
                put("port", info.port)
                put("passwordSet", info.passwordSet)
            },
        )
    }

    @Throws(IOException::class)
    private fun handleRconSet(request: JsonObject, writer: BufferedWriter) {
        val host = request.stringOrNull("host").orEmpty()
        val port = request.intOrNull("port") ?: DlcConfig.getServerRconPort()
        val password = request.stringOrNull("password").orEmpty()
        DlcConfig.setServerRconHost(host)
        DlcConfig.setServerRconPort(port)
        DlcConfig.setServerRconPassword(password)
        DlcConfig.saveServer()
        writeLine(writer, buildJsonObject { put("type", "rcon_set"); put("ok", true) })
    }

    @Throws(IOException::class)
    private fun handleConfigGet(writer: BufferedWriter) {
        writeLine(
            writer,
            buildJsonObject {
                put("type", "config_get")
                put("ok", true)
                put("config", DlcConfig.buildServerConfig().toKxJsonObject())
            },
        )
    }

    @Throws(IOException::class)
    private fun handleConfigSet(request: JsonObject, writer: BufferedWriter) {
        val config = request.objOrNull("config")
        val ok = if (config != null) {
            val dcConfig = config.toDcObject()
            DlcConfig.applySharedConfig(dcConfig)
            DlcConfig.applyServerConfig(dcConfig)
            DlcConfig.saveShared()
            DlcConfig.saveServer()
            true
        } else {
            false
        }
        writeLine(writer, buildJsonObject { put("type", "config_set"); put("ok", ok) })
    }

    @Throws(IOException::class)
    private fun handleRconExec(request: JsonObject, writer: BufferedWriter) {
        val command = request.stringOrNull("command").orEmpty()
        var message: String?
        var ok: Boolean
        val host = DlcConfig.getServerRconHost()
        val password = DlcConfig.getServerRconPassword()
        val port = DlcConfig.getServerRconPort()
        if (!host.isNullOrBlank() && !password.isNullOrBlank()) {
            message = DlcRconClient.execute(host, port, password, command, 5000)
            ok = message != null
        } else {
            ok = executeServerCommand(command)
            message = if (ok) "ok" else "failed"
        }
        writeLine(
            writer,
            buildJsonObject {
                put("type", "rcon_exec")
                put("ok", ok)
                put("message", message.orEmpty())
            },
        )
    }

    @Throws(IOException::class)
    private fun handleServerRestart(writer: BufferedWriter) {
        val server = currentServer
        var ok = false
        if (server != null) {
            LOGGER.info("[dlc-manager] Applying required resources/DLC, restarting server...")
            server.halt(false)
            ok = true
        }
        writeLine(writer, buildJsonObject { put("type", "server_restart"); put("ok", ok) })
    }

    private fun executeServerCommand(command: String): Boolean =
        DlcServerCompat.executeCommand(currentServer, command)

    private fun safeResolve(root: Path?, raw: String?): Path? {
        if (root == null) return null
        val value = raw.orEmpty().replace('\\', '/')
        val resolved = (if (value.isBlank()) root else root.resolve(value)).normalize()
        return resolved.takeIf { it.startsWith(root.normalize()) }
    }

    @Throws(IOException::class)
    private fun writeEntry(zip: InputStream, target: Path) {
        target.toAbsolutePath().normalize().ensureParentDirectories()
        target.outputStream(StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING).use { output ->
            zip.copyTo(output, 8192)
        }
    }

    @Throws(IOException::class)
    private fun drainEntry(zip: InputStream) {
        val buffer = ByteArray(8192)
        while (zip.read(buffer) > 0) {
        }
    }

    @Throws(IOException::class)
    private fun writeError(writer: BufferedWriter, message: String) {
        writeLine(
            writer,
            buildJsonObject {
                put("type", "error")
                put("ok", false)
                put("message", message)
            },
        )
    }

    @Throws(IOException::class)
    private fun writeLine(writer: BufferedWriter, obj: JsonObject) {
        writer.write(obj.toJsonString())
        writer.newLine()
        writer.flush()
    }

    private class PushState(
        val id: String?,
        val mode: String?,
        val targets: List<String>,
        val paths: List<String>,
        val tempFile: Path,
    )

    private class UploadState(
        val id: String?,
        val tempFile: Path,
        val targetPath: Path,
    )

    private class PackApplyJob(
        private val order: List<String>,
        private val uninstallIdentifiers: List<String>,
        private val installArchives: List<String>,
    ) {
        private sealed interface Phase {
            object Active : Phase
            object Paused : Phase
            object Canceling : Phase
            object Success : Phase
            object Canceled : Phase
            data class Failed(val reason: String) : Phase
        }

        private data class Snapshot(
            val phase: Phase = Phase.Active,
            val completed: Int = 0,
            val progress: Float = 0f,
            val message: String = "dlc_manager.pack.operation_applying",
            val detail: String? = null,
        ) {
            val running get() = phase == Phase.Active || phase == Phase.Paused || phase == Phase.Canceling
        }

        private val state = MutableStateFlow(Snapshot())
        val running get() = state.value.running

        fun pause() = state.update {
            if (it.phase == Phase.Active) it.copy(phase = Phase.Paused) else it
        }

        fun resume() = state.update {
            if (it.phase == Phase.Paused) it.copy(phase = Phase.Active) else it
        }

        fun cancel() = state.update {
            if (it.running) it.copy(phase = Phase.Canceling) else it
        }

        private suspend fun awaitReady() {
            if (state.first { it.phase != Phase.Paused }.phase == Phase.Canceling) {
                throw DlcDownloadService.DownloadCanceledException("canceled")
            }
        }

        private fun cancellationRequested(): Boolean {
            val snapshot = state.value
            if (snapshot.phase != Phase.Paused) return snapshot.phase == Phase.Canceling
            return runBlocking { state.first { it.phase != Phase.Paused }.phase == Phase.Canceling }
        }

        suspend fun run() {
            val outcome = try {
                awaitReady()
                if (!DlcPackOrder.save(packOrderPath(), order)) throw IOException("save order failed")
                val split = when {
                    uninstallIdentifiers.isEmpty() -> 0f
                    installArchives.isEmpty() -> 1f
                    else -> 0.35f
                }
                applySteps(uninstallIdentifiers, "dlc_manager.pack.operation_uninstalling", 0f, split) { id, progress ->
                    uninstallServerPack(id, progress)
                }
                applySteps(installArchives, "dlc_manager.pack.operation_installing", split, 1f - split) { archive, progress ->
                    installServerPack(archive, progress, ::cancellationRequested)
                }
                Phase.Success
            } catch (_: DlcDownloadService.DownloadCanceledException) {
                Phase.Canceled
            } catch (error: Throwable) {
                val failure = Phase.Failed(error.message ?: error.javaClass.simpleName)
                state.update { it.copy(phase = failure) }
                if (error is CancellationException || error !is Exception) throw error
                return
            }
            state.update { it.copy(phase = outcome) }
        }

        private suspend fun applySteps(
            entries: List<String>,
            label: String,
            start: Float,
            span: Float,
            action: (String, DlcPackInstaller.ProgressListener) -> UpdatePackActionResult,
        ) {
            if (entries.isEmpty()) return
            val weight = span / entries.size
            for ((index, entry) in entries.withIndex()) {
                awaitReady()
                val offset = start + index * weight
                state.update { it.copy(message = label, detail = null, progress = -1f) }
                val result = action(entry) { status, value ->
                    if (!cancellationRequested()) {
                        val message = normalizeProgressStatus(status, label)
                        val progress = if (value < 0f) -1f else (offset + value.coerceIn(0f, 1f) * weight).coerceIn(0f, 1f)
                        state.update { it.copy(message = message, detail = status, progress = progress) }
                    }
                }
                if (!result.ok) throw IOException(result.message)
                state.update { it.copy(completed = it.completed + 1, progress = (offset + weight).coerceAtMost(1f)) }
            }
        }

        private fun normalizeProgressStatus(status: String?, fallback: String): String {
            val raw = status?.trim()
            if (raw.isNullOrEmpty()) return fallback
            if (raw.startsWith("dlc_manager.")) return raw
            return when {
                raw.startsWith("Uninstalling") || raw.startsWith("Restoring") || raw.startsWith("Uninstalled") ->
                    "dlc_manager.pack.operation_uninstalling"
                raw.startsWith("Downloading") || raw.startsWith("Resolved") || raw.startsWith("Preparing") ||
                    raw.startsWith("Backing up") || raw.startsWith("Installing") || raw.startsWith("Writing metadata") ||
                    raw.startsWith("Installed") ->
                    "dlc_manager.pack.operation_installing"
                raw.startsWith("Applying") || raw.startsWith("Saving") || raw.startsWith("Applied") ->
                    "dlc_manager.pack.operation_applying"
                raw.startsWith("Canceling") || raw.startsWith("Canceled") ->
                    "dlc_manager.pack.canceling"
                raw.startsWith("Paused") ->
                    "dlc_manager.pack.paused"
                else -> fallback
            }
        }

        fun toStatus(): DlcServerPackApplyStatus {
            val snapshot = state.value
            val isRunning = snapshot.running
            val isSuccess = snapshot.phase == Phase.Success
            val isCanceled = snapshot.phase == Phase.Canceled
            return DlcServerPackApplyStatus(
                running = isRunning,
                finished = !isRunning,
                success = isSuccess,
                canceled = isCanceled,
                paused = snapshot.phase == Phase.Paused,
                totalCount = (uninstallIdentifiers.size + installArchives.size).coerceAtLeast(1),
                completedCount = snapshot.completed,
                progress = if (isSuccess) 1f else snapshot.progress,
                detail = snapshot.detail.takeIf { snapshot.phase == Phase.Active },
                message = when (val phase = snapshot.phase) {
                    Phase.Active -> snapshot.message
                    Phase.Paused -> "dlc_manager.pack.paused"
                    Phase.Canceling -> "dlc_manager.pack.canceling"
                    Phase.Success -> "dlc_manager.pack.apply_success"
                    Phase.Canceled -> "dlc_manager.pack.canceled"
                    is Phase.Failed -> phase.reason
                },
                error = if (isCanceled) "canceled" else (snapshot.phase as? Phase.Failed)?.reason,
            )
        }
    }

    private class UpdatePackActionResult private constructor(
        val ok: Boolean,
        val message: String,
    ) {
        companion object {
            fun ok(message: String?): UpdatePackActionResult = UpdatePackActionResult(true, message.orEmpty())
            fun fail(message: String?): UpdatePackActionResult = UpdatePackActionResult(false, message.orEmpty())
        }
    }
}
