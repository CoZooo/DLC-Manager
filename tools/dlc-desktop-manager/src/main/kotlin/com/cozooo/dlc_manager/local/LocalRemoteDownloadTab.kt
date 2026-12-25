package com.cozooo.dlc_manager.local

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import com.cozooo.dlc_manager.client.download.DlcSharedService
import com.cozooo.dlc_manager.client.remote.DlcRemoteEntry
import com.cozooo.dlc_manager.client.remote.DlcRemoteLoader
import com.cozooo.dlc_manager.client.remote.DlcRemoteService
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcType
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.model.RemoteDownloadListModel
import com.cozooo.dlc_manager.model.ResourceDownloadActionFlow
import com.cozooo.dlc_manager.model.ResourceOperationModel
import com.cozooo.dlc_manager.model.TooltipText
import com.cozooo.dlc_manager.ui.shells.RemoteDownloadShellState
import com.cozooo.dlc_manager.ui.shells.RemoteDownloadShellView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

@Stable
class LocalRemoteDownloadTab(
    private val scope: CoroutineScope,
) {
    private val allEntries = mutableListOf<DlcRemoteEntry>()
    private val operationModel = ResourceOperationModel()
    private val batchToken = AtomicLong(0L)
    private var gameDirSelected = false
    private var loadedForCurrentGameDir = false
    private var loading = false
    private var downloading = false

    val isBusy: Boolean get() = shellState.busy

    private val actionFlow = ResourceDownloadActionFlow(LocalActions())

    val shellState: RemoteDownloadShellState<DlcRemoteEntry> = RemoteDownloadShellState(
        adapter = LocalAdapter(),
        onRefresh = { if (gameDirSelected) refreshAsync() },
        onDownloadMissing = actionFlow::downloadMissing,
        onDownloadSelected = actionFlow::downloadSelected,
        onCancelBatch = {
            operationModel.requestBatchCancel()
            shellState.statusText = I18n.tr("dlc_manager.pack.canceling")
            updateState()
        },
        itemActionFactory = { entry ->
            val key = selectionId(entry)
            when {
                operationModel.isSingleActive(key) -> { { cancelSingle(key) } }
                DlcRemoteService.isMissing(entry) && !operationModel.isBatchActive(key) -> { { actionFlow.downloadOne(entry) } }
                else -> null
            }
        },
    ).apply {
        available = false
        statusText = I18n.tr("dlc_manager.status.select_game_dir")
    }

    fun onGameDirChanged() {
        gameDirSelected = true
        loadedForCurrentGameDir = false
        allEntries.clear()
        operationModel.reset()
        shellState.countText = ""
        shellState.statusText = I18n.tr("dlc_manager.server.game_dir_changed")
        shellState.available = true
        shellState.setItems(emptyList())
        shellState.clearSelection()
        refreshAsync()
    }

    fun onTabSelected() {
        if (!gameDirSelected || loadedForCurrentGameDir) return
        refreshAsync()
    }

    private fun refreshAsync() {
        if (!gameDirSelected) {
            shellState.statusText = I18n.tr("dlc_manager.status.select_game_dir")
            updateState()
            return
        }
        loadedForCurrentGameDir = true
        loading = true
        shellState.totalProgress = null
        shellState.statusText = I18n.tr("dlc_manager.server.loading_status")
        updateState()
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { DlcRemoteLoader.load(DlcConfig.getDlcRoot()) }
            }
            loading = false
            result.onSuccess { loaded ->
                allEntries.clear()
                allEntries.addAll(loaded)
                shellState.setItems(loaded)
                val missing = DlcRemoteService.countMissing(loaded)
                shellState.countText = I18n.tr("dlc_manager.server.count", loaded.size, missing)
                shellState.statusText = I18n.tr(if (missing == 0) "dlc_manager.status.no_missing" else "dlc_manager.server.has_missing")
            }.onFailure { err ->
                shellState.statusText = I18n.tr("dlc_manager.status.load_failed", safeMessage(err))
            }
            updateState()
        }
    }

    private fun downloadAll(targets: List<DlcRemoteEntry>) {
        if (!requireGameDir()) return
        downloading = true
        val token = batchToken.incrementAndGet()
        operationModel.beginBatch(targets.map(::selectionId))
        shellState.totalProgress = 0f
        shellState.totalProgressText = I18n.tr("dlc_manager.server.downloading_total", 0, targets.size)
        updateState()

        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    DlcSharedService.downloadAll(
                        targets,
                        object : DlcSharedService.BatchProgressListener<DlcRemoteEntry> {
                            override fun onEntryStart(entry: DlcRemoteEntry?, index: Int, total: Int) {
                                if (entry != null) scope.launch { if (batchToken.get() == token) updateEntry(entry, 0f, targets.size) }
                            }
                            override fun onEntryAttemptStart(entry: DlcRemoteEntry?, attemptId: Int, index: Int, total: Int) {
                                if (entry != null) scope.launch { if (batchToken.get() == token) updateEntry(entry, 0f, targets.size) }
                            }
                            override fun onEntryProgress(entry: DlcRemoteEntry?, downloadedBytes: Long, totalBytes: Long) {
                                if (entry != null && totalBytes > 0) {
                                    val p = (downloadedBytes / totalBytes.toFloat()).coerceAtMost(1f)
                                    scope.launch { if (batchToken.get() == token) updateEntry(entry, p, targets.size) }
                                }
                            }
                            override fun onEntrySuccess(entry: DlcRemoteEntry?, fileName: String?, completed: Int, total: Int) {
                                if (entry != null) scope.launch {
                                    if (batchToken.get() == token) {
                                        updateEntry(entry, 1f, total)
                                        shellState.totalProgressText = I18n.tr("dlc_manager.server.downloading_total", completed, total)
                                    }
                                }
                            }
                            override fun onEntryFailure(entry: DlcRemoteEntry?, error: Throwable?, completed: Int, total: Int) {
                                if (entry != null) scope.launch {
                                    if (batchToken.get() == token) {
                                        updateEntry(entry, 1f, total)
                                        shellState.totalProgressText = I18n.tr("dlc_manager.server.downloading_total", completed, total)
                                    }
                                }
                            }
                        },
                        operationModel::isBatchCancelRequested,
                        null,
                        DlcSharedService.EntryDownloader { entry, listener, cancelChecker, switchChecker ->
                            DlcRemoteService.downloadOne(entry, listener, cancelChecker, switchChecker)
                        },
                    )
                }.getOrElse { err ->
                    DlcSharedService.BatchResult(targets.size, 0, listOf(DlcSharedService.EntryError<DlcRemoteEntry>(null, err)))
                }
            }
            batchToken.incrementAndGet()
            val canceled = operationModel.isBatchCancelRequested()
            downloading = false
            operationModel.finishBatch()
            shellState.totalProgress = null
            shellState.totalProgressText = ""
            shellState.statusText = buildString {
                append(
                    if (canceled) I18n.tr("dlc_manager.status.download_canceled")
                    else I18n.tr("dlc_manager.status.completed", result.success, result.total),
                )
                if (result.errors.isNotEmpty()) {
                    append(I18n.tr("dlc_manager.status.failed_count_suffix", result.errors.size))
                }
            }
            updateState()
            if (!canceled) refreshAsync()
        }
    }

    private fun downloadSingle(entry: DlcRemoteEntry) {
        if (!requireGameDir() || !DlcRemoteService.isMissing(entry)) return
        val key = selectionId(entry)
        operationModel.beginSingle(key)
        updateState()
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    DlcRemoteService.downloadOne(
                        entry,
                        { downloaded, total ->
                            if (total > 0) {
                                val p = (downloaded / total.toFloat()).coerceAtMost(1f)
                                scope.launch {
                                    operationModel.setProgress(key, p)
                                    shellState.refreshRows()
                                }
                            }
                        },
                        { operationModel.isSingleCancelRequested(key) },
                    )
                }
            }
            operationModel.finishSingle(key)
            outcome.onSuccess {
                shellState.statusText = I18n.tr("dlc_manager.server.has_missing")
            }.onFailure { err ->
                shellState.statusText = if (err is DlcSharedService.DownloadCanceledException) {
                    I18n.tr("dlc_manager.status.download_canceled")
                } else {
                    I18n.tr("dlc_manager.status.load_failed", safeMessage(err))
                }
            }
            updateState()
        }
    }

    private fun cancelSingle(key: String) {
        operationModel.requestSingleCancel(key)
        shellState.refreshRows()
    }

    private fun updateEntry(entry: DlcRemoteEntry, progress: Float, total: Int) {
        operationModel.setProgress(selectionId(entry), progress)
        shellState.totalProgress = if (total <= 0) null else operationModel.batchProgress().coerceIn(0f, 1f)
        shellState.refreshRows()
    }

    private fun updateState() {
        shellState.available = gameDirSelected
        shellState.busy = loading || downloading || operationModel.hasAnyActive()
        shellState.cancelVisible = downloading
        shellState.refreshRows()
    }

    private fun requireGameDir(): Boolean {
        if (!gameDirSelected) {
            shellState.statusText = I18n.tr("dlc_manager.status.select_game_dir")
            updateState()
            return false
        }
        return true
    }

    private fun selectionId(entry: DlcRemoteEntry): String =
        entry.getUniqueKey().takeIf { it.isNotBlank() }
            ?: entry.fileNameHint?.takeIf { it.isNotBlank() }
            ?: System.identityHashCode(entry).toString()

    private fun resolveGroupLabel(entry: DlcRemoteEntry): String = runCatching {
        val remoteRoot = entry.dlcRoot?.resolve("remote")
        val config = entry.configPath
        val relative = when {
            config != null && remoteRoot != null && config.startsWith(remoteRoot) ->
                remoteRoot.relativize(config).toString().replace('\\', '/')
            else -> {
                val baseDir = entry.baseDir
                if (baseDir != null && remoteRoot != null && baseDir.startsWith(remoteRoot)) {
                    return remoteRoot.relativize(baseDir).toString().replace('\\', '/').ifBlank { RemoteDownloadListModel.ROOT_GROUP }
                }
                null
            }
        } ?: return RemoteDownloadListModel.ROOT_GROUP
        val slash = relative.lastIndexOf('/')
        if (slash <= 0) RemoteDownloadListModel.ROOT_GROUP else relative.substring(0, slash)
    }.getOrDefault(RemoteDownloadListModel.ROOT_GROUP)

    private fun safeMessage(t: Throwable): String = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName

    private inner class LocalActions : ResourceDownloadActionFlow.Actions<DlcRemoteEntry> {
        override fun requireAvailable() = requireGameDir()
        override fun missingItems() = DlcRemoteService.collectMissing(allEntries)
        override fun selectedItems() = shellState.selectedItems()
        override fun startDownload(items: List<DlcRemoteEntry>) {
            if (items.size == 1 && DlcRemoteService.isMissing(items.first())) {
                downloadSingle(items.first())
            } else {
                downloadAll(items)
            }
        }
        override fun showNoMissingDownloads() {
            shellState.statusText = I18n.tr("dlc_manager.status.no_missing_downloads")
        }
        override fun showSelectListItem() {
            shellState.statusText = I18n.tr("dlc_manager.status.select_list_item")
        }
    }

    private inner class LocalAdapter : RemoteDownloadShellState.Adapter<DlcRemoteEntry> {
        override fun id(item: DlcRemoteEntry) = selectionId(item)
        override fun title(item: DlcRemoteEntry) =
            item.resolveDisplayName().takeIf { it.isNotBlank() }
                ?: item.fileNameHint?.takeIf { it.isNotBlank() }
                ?: item.dlcIdentifier?.takeIf { it.isNotBlank() }
                ?: I18n.tr("dlc_manager.status.unnamed")
        override fun type(item: DlcRemoteEntry) = item.type
        override fun folder(item: DlcRemoteEntry) = resolveGroupLabel(item)
        override fun missing(item: DlcRemoteEntry) = DlcRemoteService.isMissing(item)
        override fun hidden(item: DlcRemoteEntry) = item.isHidden && item.type != DlcType.DLC_PACK
        override fun tooltip(item: DlcRemoteEntry) = TooltipText.resolveLocalized(item.getTips())
        override fun itemActionVisible(item: DlcRemoteEntry) =
            DlcRemoteService.isMissing(item) && !operationModel.isBatchActive(selectionId(item))
        override fun itemActionDisabled(item: DlcRemoteEntry) = loading
        override fun itemActionDanger(item: DlcRemoteEntry) = operationModel.isSingleActive(selectionId(item))
        override fun itemActionText(item: DlcRemoteEntry) =
            I18n.tr(if (operationModel.isSingleActive(selectionId(item))) "dlc_manager.common.cancel" else "dlc_manager.server.download")
        override fun progress(item: DlcRemoteEntry) = operationModel.progress(selectionId(item))
        override fun progressText(item: DlcRemoteEntry): String {
            val p = operationModel.progress(selectionId(item))
            return if (p.isNaN()) "" else "${(p.coerceIn(0f, 1f) * 100f).roundToInt()}%"
        }
    }
}

@Composable
fun LocalRemoteDownloadTabView(tab: LocalRemoteDownloadTab) {
    RemoteDownloadShellView(state = tab.shellState)
}
