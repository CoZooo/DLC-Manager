package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.server.DlcServerConnection
import com.cozooo.dlc_manager.client.server.DlcServerEntry
import com.cozooo.dlc_manager.client.server.DlcServerRemoteItem
import com.cozooo.dlc_manager.client.server.DlcServerRemoteStatus
import com.cozooo.dlc_manager.core.DlcDcConfigIO
import com.cozooo.dlc_manager.platform.DlcTextCompat
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen

class DlcServerRemoteDownloadScreen(
    parent: Screen?,
    private val serverEntry: DlcServerEntry?,
) : DlcRemotePageScreen(DlcUiPage.SERVER_REMOTE_DOWNLOAD, parent, DlcTextCompat.translatable("dlc_manager.remote.title")) {
    private sealed interface Phase {
        data object Loading : Phase
        data object Ready : Phase
        data object Failed : Phase
        class Downloading(val keys: List<String>) : Phase {
            val progress = mutableMapOf<String, Double>()
            var total = 0.0
                private set

            fun update(status: DlcServerRemoteStatus) {
                var sum = 0.0
                for (item in status.items) {
                    val value = when {
                        item.totalBytes > 0 -> (item.downloadedBytes.toDouble() / item.totalBytes).coerceIn(0.0, 1.0)
                        item.done -> 1.0
                        else -> 0.0
                    }
                    item.key?.let { progress[it] = value }
                    sum += value
                }
                val fraction = when {
                    status.items.isNotEmpty() -> sum / status.items.size
                    status.totalBytes > 0 -> status.downloadedBytes.toDouble() / status.totalBytes
                    status.totalCount > 0 -> status.completedCount.toDouble() / status.totalCount
                    else -> 0.0
                }
                total = fraction.coerceIn(total, 1.0)
            }
        }
    }

    private val scope by lazy { serverPageScope() }
    private var request: Job? = null
    private var phase: Phase = Phase.Loading
    private var rendered: Phase? = null
    private var items = emptyList<DlcServerRemoteItem>()
    private var selection = DlcServerRemoteSelection(items)
    private lateinit var downloadButton: DlcUiButton

    private fun loadMissing() {
        phase = Phase.Loading
        request = scope.launch {
            val list = serverRequest { DlcServerConnection.fetchRemoteMissingList(serverEntry, 8000) }
            when {
                list == null -> phase = Phase.Failed
                list.isEmpty() -> onEmpty()
                else -> {
                    items = list
                    selection = DlcServerRemoteSelection(items)
                    phase = Phase.Ready
                }
            }
        }
    }

    private fun onEmpty() {
        val client = Minecraft.getInstance()
        if (client.screen === this) client.setScreen(pageParent)
    }

    private fun download() {
        if (!shouldCloseOnEsc()) return
        val keys = selection.requestKeys() ?: return
        val batch = Phase.Downloading(keys)
        phase = batch
        monitor(batch, start = true)
    }

    private fun monitor(batch: Phase.Downloading, start: Boolean) {
        request = scope.launch {
            val initial = serverRequest {
                if (start) DlcServerConnection.startRemoteDownload(serverEntry, 8000, batch.keys)
                else DlcServerConnection.fetchRemoteDownloadStatus(serverEntry, 3000)
            }
            val result = initial?.let {
                pollServer(it, DlcServerRemoteStatus::finished, maxFailures = 3, progress = batch::update) {
                    serverRequest { DlcServerConnection.fetchRemoteDownloadStatus(serverEntry, 3000) }
                }
            }
            if (result == null) phase = Phase.Failed else finish(result)
        }
    }

    private fun finish(status: DlcServerRemoteStatus) {
        phase = Phase.Ready
        val client = Minecraft.getInstance()
        if (client.screen !== this) return
        val success = status.success && status.items.none { it.done && !it.success }
        val key = if (success) "dlc_manager.server.remote_missing_success" else "dlc_manager.server.remote_missing_failed"
        DlcScreenCompat.addOrUpdatePeriodicNotification(
            DlcScreenCompat.toastManager(client), DlcTextCompat.translatable(key), DlcTextCompat.empty(),
        )
        when (val parent = pageParent) {
            is DlcServerManagerScreen -> parent.refreshServerInfo()
            is DlcServerScreen -> parent.refreshServerInfo()
        }
        client.setScreen(pageParent)
    }

    override fun removed() {
        request?.cancel()
        request = null
        super.removed()
    }

    private fun DlcServerRemoteItem.displayName(lang: String?) =
        displayNames[lang]?.takeUnless(String::isBlank)
            ?: displayNames["en_us"]?.takeUnless(String::isBlank)
            ?: displayNames.values.firstOrNull()?.takeUnless(String::isBlank)
            ?: name?.takeUnless(String::isBlank) ?: key.orEmpty()

    override fun buildPage() {
        val batch = phase as? Phase.Downloading
        if (request == null) {
            if (phase == Phase.Loading) loadMissing()
            if (batch != null) monitor(batch, start = false)
        }
        rendered = phase
        val editable = { shouldCloseOnEsc() && items.isNotEmpty() }
        val list = remoteList({ selection.isAllSelected }, editable, selection::toggleAll)
        val lang = DlcDcConfigIO.normalizeLangKey(Minecraft.getInstance().options.languageCode)
        for (item in items) {
            val name = item.displayName(lang)
            val key = item.key
            val line = remoteRow(list, name, { selection.contains(key) }, editable) { selection.toggle(key) }
            remoteTip(line, name, item.tips)
            if (batch != null && key != null && selection.contains(key)) {
                remoteProgress(line) { batch.progress[key] ?: 0.0 }
            }
        }
        val summary = remoteStatus()
        when (phase) {
            Phase.Loading -> {
                text(summary, tr("dlc_manager.remote.detecting"), "remote-download-status")
                progress(summary) { -1.0 }
            }
            Phase.Failed -> {
                if (items.isEmpty()) action(summary, tr("dlc_manager.server.files_refresh")) { loadMissing() }
                text(summary, tr("dlc_manager.server.remote_missing_failed"), "page-error")
            }
            Phase.Ready -> Unit
            is Phase.Downloading -> {
                text(summary, tr("dlc_manager.remote.downloading_multi"), "remote-download-status")
                remoteProgress(node(summary, "div", "remote-total-progress")) { batch?.total ?: 0.0 }
            }
        }
        action(footer, tr("dlc_manager.remote.skip")) { onClose() }.setEnabled(shouldCloseOnEsc())
        downloadButton = action(footer, tr("dlc_manager.remote.download"), ::download)
        downloadButton.getElement().setAttribute("class", "button primary")
        downloadButton.setEnabled(editable() && selection.hasSelection())
    }

    override fun updatePage() {
        if (rendered !== phase) refreshPage()
        downloadButton.setEnabled(shouldCloseOnEsc() && selection.hasSelection())
    }

    override fun shouldCloseOnEsc() = phase == Phase.Ready || phase == Phase.Failed
}
