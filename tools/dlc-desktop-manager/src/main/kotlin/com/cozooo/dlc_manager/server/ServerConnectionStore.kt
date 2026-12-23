package com.cozooo.dlc_manager.server

import androidx.compose.runtime.Stable
import com.cozooo.dlc_manager.client.server.DlcServerConnection
import com.cozooo.dlc_manager.client.server.DlcServerEntry
import com.cozooo.dlc_manager.client.server.DlcServerFileEntry
import com.cozooo.dlc_manager.client.server.DlcServerInfo
import com.cozooo.dlc_manager.client.server.DlcServerSession
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.bool
import com.cozooo.dlc_manager.core.objOrNull
import com.cozooo.dlc_manager.core.stringOrNull
import com.cozooo.dlc_manager.core.toKxJson
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.model.RequiredInstallation
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import kotlinx.serialization.json.JsonObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

enum class ServerConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    FAILED,
}

@Stable
class ServerConnectionStore(
    val scope: CoroutineScope,
    private val onGlobalStatus: (String) -> Unit = {},
    private val onConnectedReady: () -> Unit = {},
) {
    private val sessionMutex = Mutex()

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private val _connectionState = MutableStateFlow(ServerConnectionState.DISCONNECTED)
    val connectionState: StateFlow<ServerConnectionState> = _connectionState.asStateFlow()

    private val _statusText = MutableStateFlow(I18n.tr("dlc_manager.status.disconnected"))
    val statusText: StateFlow<String> = _statusText.asStateFlow()

    private val _serverInfoText = MutableStateFlow("")
    val serverInfoText: StateFlow<String> = _serverInfoText.asStateFlow()

    private val _lastServerInfo = MutableStateFlow<DlcServerInfo?>(null)
    val lastServerInfo: StateFlow<DlcServerInfo?> = _lastServerInfo.asStateFlow()

    @Volatile private var session: DlcServerSession? = null
    @Volatile private var connectedHost: String? = null
    @Volatile private var connectedPort: Int = 0
    @Volatile private var connectedPassword: String? = null

    val isConnected: Boolean get() = _connected.value

    fun currentSession(): DlcServerSession? = session

    fun currentEntry(): DlcServerEntry? {
        val host = connectedHost?.takeIf { it.isNotBlank() } ?: return null
        val port = connectedPort.takeIf { it > 0 } ?: return null
        return DlcServerEntry().apply {
            this.host = host
            this.port = port
            this.password = connectedPassword.orEmpty()
        }
    }

    fun rememberServerInfo(info: DlcServerInfo?) {
        _lastServerInfo.value = info
        if (_connectionState.value == ServerConnectionState.CONNECTED) {
            refreshServerInfoText()
        }
    }

    fun connectAsync(
        host: String,
        port: Int,
        password: String,
        timeoutMs: Int = 10000,
        onDone: (Throwable?) -> Unit = {},
    ) {
        val previous = session
        session = null
        if (previous != null) {
            runCatching { previous.close() }
        }
        _lastServerInfo.value = null
        _connectionState.value = ServerConnectionState.CONNECTING
        _connected.value = false
        connectedHost = null
        connectedPort = 0
        connectedPassword = null
        _statusText.value = I18n.tr("dlc_manager.server.connecting")
        _serverInfoText.value = ""

        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val created = DlcServerSession.connect(
                        host,
                        port,
                        password,
                        timeoutMs,
                        DlcPlatformServices.languageCode(),
                        PLAYER_NAME,
                        PLAYER_UUID,
                    )
                    val info = try {
                        created.fetchList()
                    } catch (err: Throwable) {
                        runCatching { created.close() }
                        throw err
                    }
                    created to info
                }
            }
            outcome.onSuccess { (created, info) ->
                session = created
                _lastServerInfo.value = info
                connectedHost = host
                connectedPort = port
                connectedPassword = password
                _connected.value = true
                _connectionState.value = ServerConnectionState.CONNECTED
                _statusText.value = I18n.tr("dlc_manager.server.connected_to", host, port)
                onGlobalStatus(I18n.tr("dlc_manager.server.connect_success"))
                refreshServerInfoText()
                onConnectedReady()
                onDone(null)
            }.onFailure { err ->
                _connected.value = false
                _connectionState.value = ServerConnectionState.FAILED
                _statusText.value = "${I18n.tr("dlc_manager.server.connect_failed")}: ${safeMessage(err)}"
                _serverInfoText.value = ""
                onDone(err)
            }
        }
    }

    fun disconnect() {
        val current = session
        session = null
        _lastServerInfo.value = null
        connectedHost = null
        connectedPort = 0
        connectedPassword = null
        if (current != null) {
            runCatching { current.close() }
        }
        _connected.value = false
        _connectionState.value = ServerConnectionState.DISCONNECTED
        _statusText.value = I18n.tr("dlc_manager.status.disconnected")
        _serverInfoText.value = ""
    }

    suspend fun <T> withSession(block: (DlcServerSession) -> T): T = withContext(Dispatchers.IO) {
        val current = session ?: throw IllegalStateException(I18n.tr("dlc_manager.server.not_connected"))
        sessionMutex.withLock {
            if (session !== current) {
                throw IllegalStateException(I18n.tr("dlc_manager.server.not_connected"))
            }
            block(current)
        }
    }

    fun <T> runAsync(
        action: (DlcServerSession) -> T,
        onSuccess: (T) -> Unit,
        onError: (Throwable) -> Unit,
    ) {
        scope.launch {
            val result = runCatching { withSession(action) }
            result.onSuccess(onSuccess).onFailure(onError)
        }
    }

    suspend fun installRequiredResources() {
        val current = session ?: throw IllegalStateException(I18n.tr("dlc_manager.server.not_connected"))
        withContext(Dispatchers.IO) {
            sessionMutex.withLock {
                RequiredInstallation.installRemote(current)
            }
        }
        if (session !== current) {
            throw IllegalStateException(I18n.tr("dlc_manager.server.not_connected"))
        }
    }

    suspend fun importUpdatePackageFromUrl(url: String, fileName: String): Boolean = try {
        withSession { current ->
            val response = current.rawRequestKx(
                "update_import_url",
                buildJsonObject {
                    put("url", url)
                    if (fileName.isNotBlank()) put("fileName", fileName)
                },
            )
            response.bool("ok")
        }
    } catch (_: IllegalStateException) {
        false
    }

    fun refreshLanguage() {
        when (_connectionState.value) {
            ServerConnectionState.CONNECTED -> {
                _statusText.value = I18n.tr("dlc_manager.server.connected_to", connectedHost.orEmpty(), connectedPort)
                refreshServerInfoText()
            }
            ServerConnectionState.CONNECTING -> {
                _statusText.value = I18n.tr("dlc_manager.server.connecting")
                _serverInfoText.value = ""
            }
            ServerConnectionState.FAILED -> {
                val current = _statusText.value
                if (current.isBlank() || current == I18n.tr("dlc_manager.status.disconnected")) {
                    _statusText.value = I18n.tr("dlc_manager.server.connect_failed")
                }
                _serverInfoText.value = ""
            }
            ServerConnectionState.DISCONNECTED -> {
                _statusText.value = I18n.tr("dlc_manager.status.disconnected")
                _serverInfoText.value = ""
            }
        }
    }

    // Protocol helpers (using DlcServerSession internal Kx / rawRequestKx methods)
    fun fetchList(s: DlcServerSession): DlcServerInfo = s.fetchList()
    fun setEnabled(s: DlcServerSession, id: String?, enabled: Boolean) = s.setEnabled(id, enabled)
    fun applyWithMessages(s: DlcServerSession): DlcServerConnection.ApplyResponse = s.applyWithMessages()

    fun remoteList(s: DlcServerSession): JsonObject = s.remoteListKx()
    fun remoteDownloadStart(s: DlcServerSession, keys: List<String>): JsonObject = s.remoteDownloadStartKx(keys)
    fun remoteDownloadStatus(s: DlcServerSession): JsonObject = s.remoteDownloadStatusKx()
    fun remoteDownloadCancel(s: DlcServerSession): JsonObject = s.remoteDownloadCancelKx()

    fun updateState(s: DlcServerSession): JsonObject = s.updateStateKx()
    fun updateApply(s: DlcServerSession, baseOld: String?, dlcOld: String?, baseNew: String?, dlcNew: String?): JsonObject =
        s.updateApplyKx(baseOld, dlcOld, baseNew, dlcNew)

    fun updateRollback(s: DlcServerSession, target: String): JsonObject =
        s.rawRequestKx("update_rollback", buildJsonObject { put("target", target) })
            .also { DlcServerSession.requireOkKx(it, "update_rollback") }

    fun updateImport(s: DlcServerSession, path: String): JsonObject =
        s.rawRequestKx("update_import", buildJsonObject { put("path", path) })
            .also { DlcServerSession.requireOkKx(it, "update_import") }

    fun updateImportUrl(s: DlcServerSession, url: String, fileName: String): JsonObject =
        s.rawRequestKx(
            "update_import_url",
            buildJsonObject {
                put("url", url)
                if (fileName.isNotBlank()) put("fileName", fileName)
            },
        ).also { DlcServerSession.requireOkKx(it, "update_import_url") }

    fun packList(s: DlcServerSession): JsonObject = s.packListKx()
    fun packOrder(s: DlcServerSession, order: List<String>): JsonObject = s.packOrderKx(order)
    fun packDelete(s: DlcServerSession, archivePath: String): JsonObject =
        s.rawRequestKx("pack_delete", buildJsonObject { put("archivePath", archivePath) })
            .also { DlcServerSession.requireOkKx(it, "pack_delete") }

    fun packImport(s: DlcServerSession, path: String): JsonObject =
        s.rawRequestKx("pack_import", buildJsonObject { put("path", path) })
            .also { DlcServerSession.requireOkKx(it, "pack_import") }

    fun packImportUrl(s: DlcServerSession, url: String, fileName: String): JsonObject =
        s.rawRequestKx(
            "pack_import_url",
            buildJsonObject {
                put("url", url)
                if (fileName.isNotBlank()) put("fileName", fileName)
            },
        ).also { DlcServerSession.requireOkKx(it, "pack_import_url") }

    fun packApplyStart(s: DlcServerSession, order: List<String>, uninstall: List<String>, install: List<String>): JsonObject =
        s.packApplyStartKx(order, uninstall, install)

    fun packApplyStatus(s: DlcServerSession): JsonObject = s.packApplyStatusKx()
    fun packApplyPause(s: DlcServerSession): JsonObject = s.packApplyPauseKx()
    fun packApplyResume(s: DlcServerSession): JsonObject = s.packApplyResumeKx()
    fun packApplyCancel(s: DlcServerSession): JsonObject = s.packApplyCancelKx()

    fun listFiles(s: DlcServerSession, path: String): List<DlcServerFileEntry> = s.listFiles(path)
    fun uploadFile(s: DlcServerSession, remotePath: String, localPath: Path) = s.uploadFile(remotePath, localPath)
    fun downloadFile(s: DlcServerSession, remotePath: String, outputDir: Path): Path = s.downloadFile(remotePath, outputDir)
    fun deleteFile(s: DlcServerSession, remotePath: String) = s.deleteFile(remotePath)

    fun configGet(s: DlcServerSession): com.google.gson.JsonObject = s.configGet()
    fun configSet(s: DlcServerSession, next: com.google.gson.JsonObject): com.google.gson.JsonObject =
        s.configSet(next)

    fun downloadNoticeTemp(s: DlcServerSession): Path {
        val response = s.configGetKx()
        val config = response.objOrNull("config")
        val primaryPath = "config/dlc_manager/notice.dc"
        val temp = Files.createTempFile("dlc-server-notice-", ".dc")
        temp.toFile().deleteOnExit()
        if (!s.downloadFileTo(primaryPath, temp)) {
            val dlcRoot = config?.objOrNull("paths")
                ?.stringOrNull("dlcRoot")?.takeIf { it.isNotBlank() }
                ?: DlcConfig.DEFAULT_DLC_ROOT
            val legacyPath = joinRemotePath(dlcRoot, "info/notice.dc")
            if (!s.downloadFileTo(legacyPath, temp)) {
                runCatching { Files.deleteIfExists(temp) }
                throw IOException(I18n.tr("dlc_manager.notice.unavailable"))
            }
        }
        return temp
    }

    private fun refreshServerInfoText() {
        val info = _lastServerInfo.value
        _serverInfoText.value = I18n.tr(
            "dlc_manager.server.info_runtime",
            displayValue(info?.mcVersion),
            displayValue(info?.loaderName),
        )
    }

    companion object {
        private const val PLAYER_NAME = "DLC Desktop Manager"
        private const val PLAYER_UUID = "dlc-desktop-manager"

        fun safeMessage(t: Throwable?): String =
            t?.message?.takeIf { it.isNotBlank() } ?: t?.javaClass?.simpleName.orEmpty()

        private fun displayValue(value: String?): String =
            if (value.isNullOrBlank()) "-" else value

        private fun joinRemotePath(left: String, right: String): String {
            val a = left.trim().replace('\\', '/').trimEnd('/')
            val b = right.trim().replace('\\', '/').trimStart('/')
            return if (a.isBlank()) b else "$a/$b"
        }
    }
}
