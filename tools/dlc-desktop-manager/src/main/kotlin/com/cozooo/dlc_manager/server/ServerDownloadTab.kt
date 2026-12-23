package com.cozooo.dlc_manager.server

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import com.cozooo.dlc_manager.core.DlcType
import com.cozooo.dlc_manager.core.arrOrNull
import com.cozooo.dlc_manager.core.bool
import com.cozooo.dlc_manager.core.long
import com.cozooo.dlc_manager.core.objOrNull
import com.cozooo.dlc_manager.core.stringMap
import com.cozooo.dlc_manager.core.stringOrNull
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.model.RemoteDownloadListModel
import com.cozooo.dlc_manager.model.RemoteDownloadProgressModel
import com.cozooo.dlc_manager.model.ResourceDownloadActionFlow
import com.cozooo.dlc_manager.model.ResourceOperationModel
import com.cozooo.dlc_manager.model.TooltipText
import com.cozooo.dlc_manager.ui.shells.RemoteDownloadShellState
import com.cozooo.dlc_manager.ui.shells.RemoteDownloadShellView
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlin.math.roundToInt

data class ServerDownloadRow(
    val id: String,
    val title: String,
    val type: String,
    val folder: String,
    val detail: String,
    val missing: Boolean,
    val hidden: Boolean,
) {
    val dlcType: DlcType
        get() = runCatching { DlcType.valueOf(type) }.getOrDefault(DlcType.UNKNOWN)

    val groupFolder: String
        get() = RemoteDownloadListModel.normalizeFolder(folder)
}

@Stable
class ServerDownloadTab(
    private val store: ServerConnectionStore,
) {
    private val allRows = mutableListOf<ServerDownloadRow>()
    private val operationModel = ResourceOperationModel()
    private val actionFlow = ResourceDownloadActionFlow(RemoteDownloadActions())
    private var pollJob: Job? = null
    private var downloading = false
    private var singleDownload = false
    private var singleDownloadId = ""
    private var loadedForCurrentConnection = false

    val shellState: RemoteDownloadShellState<ServerDownloadRow> = RemoteDownloadShellState(
        adapter = RowAdapter(),
        onRefresh = ::refresh,
        onDownloadMissing = actionFlow::downloadMissing,
        onDownloadSelected = actionFlow::downloadSelected,
        onCancelBatch = ::cancelDownload,
        itemActionFactory = { row ->
            when {
                !row.missing -> null
                operationModel.isSingleActive(row.id) -> ::cancelDownload
                !operationModel.isBatchActive(row.id) -> { { actionFlow.downloadOne(row) } }
                else -> null
            }
        },
    ).apply {
        available = store.isConnected
        statusText = I18n.tr("dlc_manager.status.disconnected")
    }

    init {
        store.scope.launch {
            store.connected.collect { connected ->
                clearConnectionState(connected)
            }
        }
    }

    fun onTabSelected() {
        if (!loadedForCurrentConnection && store.isConnected) {
            refresh()
        }
    }

    private fun clearConnectionState(connected: Boolean) {
        loadedForCurrentConnection = false
        pollJob?.cancel()
        pollJob = null
        allRows.clear()
        operationModel.reset()
        downloading = false
        singleDownload = false
        singleDownloadId = ""
        shellState.available = connected
        shellState.busy = false
        shellState.cancelVisible = false
        shellState.totalProgress = null
        shellState.totalProgressText = ""
        shellState.countText = ""
        shellState.setItems(emptyList())
        shellState.clearSelection()
        shellState.statusText = I18n.tr(
            if (connected) "dlc_manager.status.no_data" else "dlc_manager.status.disconnected",
        )
    }

    private fun refresh() {
        if (!store.isConnected) {
            shellState.statusText = I18n.tr("dlc_manager.status.disconnected")
            return
        }
        operationModel.reset()
        setBusy(true)
        shellState.statusText = I18n.tr("dlc_manager.status.loading")
        store.runAsync(
            action = { store.remoteList(it) },
            onSuccess = { response ->
                val parsed = parseRows(response)
                allRows.clear()
                allRows.addAll(parsed)
                shellState.setItems(parsed)
                val missing = parsed.count { it.missing }
                shellState.countText = I18n.tr("dlc_manager.server.count", parsed.size, missing)
                shellState.statusText = I18n.tr(
                    if (missing == 0) "dlc_manager.status.no_missing" else "dlc_manager.server.has_missing",
                )
                setBusy(false)
                loadedForCurrentConnection = true
            },
            onError = { err ->
                shellState.statusText = I18n.tr("dlc_manager.status.failed", ServerConnectionStore.safeMessage(err))
                setBusy(false)
            },
        )
    }

    private fun startDownload(items: List<ServerDownloadRow>) {
        val targets = if (items.isEmpty()) allRows.filter { it.missing } else items.filter { it.missing }
        val ids = targets.map { it.id }.filter { it.isNotBlank() }
        if (ids.isEmpty()) {
            shellState.statusText = I18n.tr("dlc_manager.status.no_missing_downloads")
            return
        }
        downloading = true
        singleDownload = ids.size == 1
        singleDownloadId = if (singleDownload) ids.first() else ""
        setBusy(true)
        shellState.cancelVisible = !singleDownload
        if (singleDownload) {
            operationModel.beginSingle(singleDownloadId)
        } else {
            operationModel.beginBatch(ids)
        }
        updateTotalProgress(0f)
        shellState.statusText = I18n.tr("dlc_manager.status.starting_download")
        shellState.refreshRows()

        store.runAsync(
            action = { store.remoteDownloadStart(it, ids) },
            onSuccess = { response ->
                shellState.statusText = I18n.tr("dlc_manager.status.download_started", summarizeStatus(response))
                shellState.clearSelection()
                startPolling()
            },
            onError = { err ->
                shellState.statusText = I18n.tr("dlc_manager.status.failed", ServerConnectionStore.safeMessage(err))
                resetOperationState()
                setBusy(false)
            },
        )
    }

    private fun cancelDownload() {
        operationModel.requestBatchCancel()
        shellState.statusText = I18n.tr("dlc_manager.pack.canceling")
        store.runAsync(
            action = { store.remoteDownloadCancel(it) },
            onSuccess = {
                shellState.statusText = I18n.tr("dlc_manager.pack.canceling")
                shellState.refreshRows()
            },
            onError = { err ->
                shellState.statusText = I18n.tr("dlc_manager.status.failed", ServerConnectionStore.safeMessage(err))
                resetOperationState()
                setBusy(false)
            },
        )
    }

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = store.scope.launch {
            while (isActive && store.isConnected) {
                val result = runCatching { store.withSession { store.remoteDownloadStatus(it) } }
                val response = result.getOrElse { err ->
                    shellState.statusText = I18n.tr("dlc_manager.status.failed", ServerConnectionStore.safeMessage(err))
                    break
                }
                applyDownloadStatus(response)
                val status = response.objOrNull("status")
                if (status != null && status.bool("finished")) break
                delay(250L)
            }
            val canceled = operationModel.isBatchCancelRequested()
            resetOperationState()
            setBusy(false)
            if (canceled) {
                shellState.statusText = I18n.tr("dlc_manager.status.download_canceled")
                shellState.refreshRows()
            } else if (store.isConnected) {
                refresh()
            }
        }
    }

    private fun resetOperationState() {
        downloading = false
        operationModel.finishBatch()
        if (singleDownload && singleDownloadId.isNotBlank()) {
            operationModel.finishSingle(singleDownloadId)
        }
        singleDownload = false
        singleDownloadId = ""
        shellState.cancelVisible = false
        shellState.totalProgress = null
        shellState.totalProgressText = ""
    }

    private fun setBusy(busy: Boolean) {
        shellState.busy = busy
        if (!busy || singleDownload) {
            shellState.totalProgress = null
            shellState.totalProgressText = ""
        }
    }

    private fun applyDownloadStatus(response: JsonObject) {
        val status = response.objOrNull("status") ?: return
        val totalBytes = status.long("totalBytes")
        val downloadedBytes = status.long("downloadedBytes")
        val total = status.long("totalCount").toInt()
        val completed = status.long("completedCount").toInt()
        val hasItems = status.arrOrNull("items")?.isNotEmpty() == true
        if (hasItems) {
            RemoteDownloadProgressModel.applyItemProgress(status, operationModel)
            updateTotalProgress(operationModel.batchProgress())
        } else if (totalBytes > 0) {
            val p = (downloadedBytes / totalBytes.toFloat()).coerceIn(0f, 1f)
            operationModel.activeBatchKeys().forEach { operationModel.setProgress(it, p) }
            updateTotalProgress(p)
        } else if (singleDownload) {
            shellState.totalProgress = null
            shellState.totalProgressText = ""
        } else {
            shellState.totalProgress = -1f
            shellState.totalProgressText = if (total > 0) "$completed/$total" else ""
        }
        shellState.statusText = summarizeStatus(response)
        shellState.refreshRows()
    }

    private fun updateTotalProgress(progress: Float) {
        if (singleDownload) {
            shellState.totalProgress = null
            shellState.totalProgressText = ""
            return
        }
        val clamped = progress.coerceIn(0f, 1f)
        shellState.totalProgress = clamped
        shellState.totalProgressText = "${(clamped * 100f).roundToInt()}%"
    }

    private inner class RemoteDownloadActions : ResourceDownloadActionFlow.Actions<ServerDownloadRow> {
        override fun requireAvailable() = store.isConnected
        override fun missingItems() = allRows.filter { it.missing }
        override fun selectedItems() = shellState.selectedItems()
        override fun startDownload(items: List<ServerDownloadRow>) = this@ServerDownloadTab.startDownload(items)
        override fun showNoMissingDownloads() {
            shellState.statusText = I18n.tr("dlc_manager.status.no_missing_downloads")
        }
        override fun showSelectListItem() {
            shellState.statusText = I18n.tr("dlc_manager.status.select_list_item")
        }
    }

    private inner class RowAdapter : RemoteDownloadShellState.Adapter<ServerDownloadRow> {
        override fun id(item: ServerDownloadRow) = item.id
        override fun title(item: ServerDownloadRow) = item.title
        override fun type(item: ServerDownloadRow) = item.dlcType
        override fun folder(item: ServerDownloadRow) = item.groupFolder
        override fun tooltip(item: ServerDownloadRow) = item.detail
        override fun missing(item: ServerDownloadRow) = item.missing
        override fun hidden(item: ServerDownloadRow) = item.hidden
        override fun itemActionVisible(item: ServerDownloadRow) =
            item.missing && (!operationModel.isBatchActive(item.id) || operationModel.isSingleActive(item.id))
        override fun itemActionDanger(item: ServerDownloadRow) = operationModel.isSingleActive(item.id)
        override fun itemActionText(item: ServerDownloadRow) = I18n.tr(
            if (operationModel.isSingleActive(item.id)) "dlc_manager.common.cancel" else "dlc_manager.server.download",
        )
        override fun progress(item: ServerDownloadRow) = operationModel.progress(item.id)
        override fun progressText(item: ServerDownloadRow): String {
            val p = operationModel.progress(item.id)
            return if (p.isNaN()) "" else "${(p.coerceIn(0f, 1f) * 100f).roundToInt()}%"
        }
    }

    companion object {
        private fun parseRows(response: JsonObject): List<ServerDownloadRow> {
            val items = response.arrOrNull("items") ?: return emptyList()
            return buildList {
                for (el in items) {
                    val obj = el as? JsonObject ?: continue
                    val key = obj.stringOrNull("key").orEmpty()
                    val name = obj.stringOrNull("name").orEmpty()
                    val type = obj.stringOrNull("type").orEmpty()
                    val folder = obj.stringOrNull("folder").orEmpty()
                    val hidden = obj.bool("hidden")
                    val done = obj.bool("done")
                    val success = obj.bool("success")
                    val error = obj.stringOrNull("error").orEmpty()
                    val missing = !(done && success)
                    val tip = buildString {
                        TooltipText.appendBlock(this, TooltipText.resolveLocalized(obj.stringMap("tips")))
                        if (error.isNotBlank()) {
                            TooltipText.appendBlock(this, "§c${I18n.tr("dlc_manager.tooltip.error")}$error§r")
                        }
                    }
                    add(
                        ServerDownloadRow(
                            id = key.ifBlank { name },
                            title = name.ifBlank { key }.ifBlank { I18n.tr("dlc_manager.status.unnamed") },
                            type = type,
                            folder = folder.ifBlank { RemoteDownloadListModel.ROOT_GROUP },
                            detail = tip,
                            missing = missing,
                            hidden = hidden,
                        ),
                    )
                }
            }
        }

        fun summarizeStatus(response: JsonObject): String {
            val status = response.objOrNull("status")
            if (status != null) {
                val running = status.bool("running")
                val finished = status.bool("finished")
                val success = status.bool("success")
                val total = status.long("totalCount").toInt()
                val completed = status.long("completedCount").toInt()
                val label = when {
                    finished && success -> I18n.tr("dlc_manager.status.completed_short")
                    finished -> I18n.tr("dlc_manager.status.completed_with_failures")
                    running -> I18n.tr("dlc_manager.status.downloading_short")
                    else -> I18n.tr("dlc_manager.status.not_running")
                }
                return if (total > 0 || completed > 0) "$label $completed/$total" else label
            }
            val items = response.arrOrNull("items")
            return if (items != null) I18n.tr("dlc_manager.common.count_items", items.size)
            else I18n.tr("dlc_manager.status.ok")
        }
    }
}

@Composable
fun ServerDownloadTabView(tab: ServerDownloadTab) {
    RemoteDownloadShellView(state = tab.shellState)
}
