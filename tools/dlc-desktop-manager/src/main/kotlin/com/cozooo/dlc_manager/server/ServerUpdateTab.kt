package com.cozooo.dlc_manager.server

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.client.server.DlcServerUpdateInfo
import com.cozooo.dlc_manager.client.server.toReleaseApi
import com.cozooo.dlc_manager.client.server.toServerUpdateInfo
import com.cozooo.dlc_manager.client.server.toUpdateMeta
import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService
import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService.ReleaseApi
import com.cozooo.dlc_manager.client.update.DlcUpdateMeta
import com.cozooo.dlc_manager.client.update.DlcUpdateRowPlanner
import com.cozooo.dlc_manager.core.DlcDcConfigIO
import com.cozooo.dlc_manager.core.arrOrNull
import com.cozooo.dlc_manager.core.stringOrNull
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.model.UpdateActionFlow
import com.cozooo.dlc_manager.model.UpdateToolbarFlow
import com.cozooo.dlc_manager.model.packCheckFailure
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.ButtonVariant
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.DlcMarkdownText
import com.cozooo.dlc_manager.ui.components.DlcProgressBar
import com.cozooo.dlc_manager.ui.components.DlcTextField
import com.cozooo.dlc_manager.ui.components.ModalContent
import com.cozooo.dlc_manager.ui.components.ModalController
import com.cozooo.dlc_manager.ui.shells.UpdateRowFormatting
import com.cozooo.dlc_manager.ui.shells.UpdateShellView
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlin.math.roundToInt

@Stable
class ServerUpdateTab(
    private val store: ServerConnectionStore,
    private val modalController: ModalController,
    private val ensureServerRequiredResources: () -> Unit,
) {
    private val actionFlow = UpdateActionFlow(RemoteUpdateActions())
    private val toolbarFlow = UpdateToolbarFlow(RemoteUpdateToolbarActions())

    val rows = mutableStateListOf<DlcUpdateRowPlanner.UpdateRow>()
    var versionText by mutableStateOf(I18n.tr("dlc_manager.update.version_empty"))
        private set
    var rollbackInfo by mutableStateOf("")
        private set
    var updateHint by mutableStateOf("")
        private set
    var statusText by mutableStateOf(I18n.tr("dlc_manager.status.disconnected"))
        private set
    var available by mutableStateOf(store.isConnected)
        private set
    var busy by mutableStateOf(false)
        private set
    var progressVisible by mutableStateOf(false)
        private set
    var progressValue by mutableStateOf<Float?>(null)
        private set

    private var loadedForCurrentConnection = false
    private var baseVersion = ""
    private var currentVersion = ""
    private var packModpackUrl = ""
    private var packUpdateRepoUrl = ""
    private var packReleaseApi = ReleaseApi()
    @Volatile private var downloadCanceled = false

    init {
        store.scope.launch {
            store.connected.collect { connected -> clearConnectionState(connected) }
        }
    }

    fun onTabSelected() {
        if (!loadedForCurrentConnection && store.isConnected) refreshState()
    }

    fun hasPackUpdateRepoConfigured(): Boolean = packUpdateRepoUrl.isNotBlank()
    fun refresh() = toolbarFlow.refresh()
    fun importPackage() = toolbarFlow.importPackage()
    fun importUrl() = toolbarFlow.importUrl()
    fun checkPackUpdate() = toolbarFlow.extraAction()
    fun performAction(row: DlcUpdateRowPlanner.UpdateRow) = actionFlow.perform(row)

    private fun clearConnectionState(connected: Boolean) {
        loadedForCurrentConnection = false
        downloadCanceled = true
        baseVersion = ""
        currentVersion = ""
        packModpackUrl = ""
        packUpdateRepoUrl = ""
        packReleaseApi = ReleaseApi()
        available = connected
        busy = false
        progressVisible = false
        progressValue = null
        rows.clear()
        versionText = I18n.tr("dlc_manager.update.version_empty")
        rollbackInfo = ""
        updateHint = ""
        statusText = I18n.tr(if (connected) "dlc_manager.status.no_data" else "dlc_manager.status.disconnected")
    }

    private fun refreshState() {
        if (!store.isConnected) {
            statusText = I18n.tr("dlc_manager.status.disconnected")
            return
        }
        setBusyState(true, I18n.tr("dlc_manager.status.querying"))
        store.runAsync(
            action = { store.updateState(it) },
            onSuccess = { response ->
                val base = normalizeVersion(str(response, "base"))
                val dlc = nullableVersion(str(response, "dlc"))
                baseVersion = base
                currentVersion = dlc.orEmpty()
                packModpackUrl = str(response, "modpackUrl")
                packUpdateRepoUrl = str(response, "updateGitRepo").ifBlank { str(response, "updateGithubRepo") }
                packReleaseApi = response.toReleaseApi()
                versionText = if (dlc == null) {
                    I18n.tr("dlc_manager.update.current_version_single", base)
                } else {
                    I18n.tr("dlc_manager.update.current_version", base, dlc)
                }
                val rollbackFrom = str(response, "rollbackFrom")
                rollbackInfo = if (rollbackFrom.isBlank()) {
                    ""
                } else {
                    I18n.tr("dlc_manager.update.rollback_info", rollbackFrom, dlc?.let { "$base+$it" } ?: base)
                }
                val plan = DlcUpdateRowPlanner.planServerRows(
                    parseHistory(response),
                    parseUpdates(response),
                    rollbackFrom.isNotBlank(),
                    str(response, "base"),
                    str(response, "dlc"),
                )
                rows.clear()
                rows.addAll(plan.rows)
                updateHint = if (plan.hasVisibleUpdates) I18n.tr("dlc_manager.update.desc") else ""
                val count = plan.rows.count { it.action == DlcUpdateRowPlanner.Action.UPDATE }
                statusText = I18n.tr("dlc_manager.update.update_count", count)
                loadedForCurrentConnection = true
                setBusyState(false, null)
            },
            onError = { err ->
                statusText = I18n.tr("dlc_manager.status.failed", ServerConnectionStore.safeMessage(err))
                setBusyState(false, null)
            },
        )
    }

    private fun confirmApplyByVersion(row: DlcUpdateRowPlanner.UpdateRow) {
        modalController.confirm(
            title = I18n.tr("dlc_manager.update.apply_by_version_title"),
            message = I18n.tr("dlc_manager.update.apply_by_version_confirm"),
            onConfirm = {
                val meta = row.meta
                setBusyState(true, I18n.tr("dlc_manager.status.applying"))
                store.runAsync(
                    action = { store.updateApply(it, meta.baseOld, meta.dlcOld, meta.baseNew, meta.dlcNew) },
                    onSuccess = { response ->
                        statusText = I18n.tr("dlc_manager.status.result_value", response.toString())
                        setBusyState(false, null)
                        refreshState()
                        ensureServerRequiredResources()
                    },
                    onError = { err ->
                        statusText = I18n.tr("dlc_manager.status.failed", ServerConnectionStore.safeMessage(err))
                        setBusyState(false, null)
                    },
                )
            },
        )
    }

    private fun confirmRollback(target: String) {
        if (target.isBlank()) {
            statusText = I18n.tr("dlc_manager.update.rollback_target_required")
            return
        }
        modalController.confirm(
            title = I18n.tr("dlc_manager.update.server_rollback_title"),
            message = I18n.tr("dlc_manager.update.server_rollback_confirm", target),
            onConfirm = {
                setBusyState(true, I18n.tr("dlc_manager.update.rolling_back"))
                store.runAsync(
                    action = { store.updateRollback(it, target) },
                    onSuccess = { response ->
                        statusText = I18n.tr("dlc_manager.update.rollback_result", response.toString())
                        setBusyState(false, null)
                        refreshState()
                        ensureServerRequiredResources()
                    },
                    onError = { err ->
                        statusText = I18n.tr("dlc_manager.status.failed", ServerConnectionStore.safeMessage(err))
                        setBusyState(false, null)
                    },
                )
            },
        )
    }

    private fun showImportDialog() {
        modalController.show(
            ModalContent.Custom { dismiss ->
                var path by remember { mutableStateOf("") }
                var error by remember { mutableStateOf("") }
                val shape = DlcColors.shapes.dialog
                Column(
                    modifier = Modifier
                        .widthIn(min = 420.dp, max = 560.dp)
                        .background(DlcColors.Panel, shape)
                        .border(BorderStroke(1.dp, DlcColors.Border), shape)
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(tr("dlc_manager.update.import_title"), style = LocalDlcTextStyles.current.modalTitle)
                    DlcTextField(
                        value = path,
                        onValueChange = { path = it; error = "" },
                        placeholder = tr("dlc_manager.update.server_package_path"),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (error.isNotBlank()) Text(error, style = LocalDlcTextStyles.current.caption.copy(color = DlcColors.Error))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                        DlcButton(text = tr("dlc_manager.common.cancel"), onClick = dismiss)
                        DlcButton(
                            text = tr("dlc_manager.pack.import"),
                            variant = ButtonVariant.PRIMARY,
                            enabled = path.isNotBlank(),
                            onClick = {
                                val trimmed = path.trim()
                                if (trimmed.isBlank()) {
                                    error = I18n.tr("dlc_manager.update.server_package_path_required")
                                } else {
                                    dismiss()
                                    runImportPackage(trimmed)
                                }
                            },
                        )
                    }
                }
            },
        )
    }

    private fun runImportPackage(path: String) {
        setBusyState(true, I18n.tr("dlc_manager.update.importing"))
        store.runAsync(
            action = { store.updateImport(it, path) },
            onSuccess = { response ->
                statusText = I18n.tr("dlc_manager.update.import_result", response.toString())
                setBusyState(false, null)
                refreshState()
            },
            onError = { err ->
                statusText = I18n.tr("dlc_manager.status.failed", ServerConnectionStore.safeMessage(err))
                setBusyState(false, null)
            },
        )
    }

    private fun showImportUrlDialog(prompt: UpdateToolbarFlow.UrlImportPrompt) {
        modalController.show(
            ModalContent.UrlInput(
                title = I18n.tr("dlc_manager.update.import_url_server_title"),
                urlLabel = I18n.tr("dlc_manager.common.url"),
                urlPlaceholder = I18n.tr("dlc_manager.common.url"),
                fileNameLabel = I18n.tr("dlc_manager.common.file_name"),
                fileNamePlaceholder = I18n.tr("dlc_manager.common.file_name"),
                confirmLabel = I18n.tr("dlc_manager.update.url_download"),
                cancelLabel = I18n.tr("dlc_manager.common.cancel"),
                onSubmit = { url, name -> prompt.submit(url, name) },
            ),
        )
    }

    private fun runImportUrl(url: String, fileName: String) {
        setBusyState(true, I18n.tr("dlc_manager.update.downloading_importing"))
        progressValue = null
        store.runAsync(
            action = { store.updateImportUrl(it, url, fileName) },
            onSuccess = { response ->
                statusText = I18n.tr("dlc_manager.update.import_result", response.toString())
                setBusyState(false, null)
                refreshState()
            },
            onError = { err ->
                statusText = I18n.tr("dlc_manager.status.failed", ServerConnectionStore.safeMessage(err))
                setBusyState(false, null)
            },
        )
    }

    private fun runCheckPackUpdateAsync() {
        val repoUrl = packUpdateRepoUrl
        val modpackUrl = packModpackUrl
        val api = packReleaseApi
        if (repoUrl.isBlank()) {
            statusText = I18n.tr("dlc_manager.update.remote_repo_missing")
            return
        }
        setBusyState(true, I18n.tr("dlc_manager.update.checking_remote"))
        progressValue = null
        val base = normalizeVersion(baseVersion)
        val dlc = nullableVersion(currentVersion)
        store.scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    DlcPackReleaseUpdateService.checkForUpdates(
                        modpackUrl,
                        repoUrl,
                        base,
                        dlc,
                        DlcPackReleaseUpdateService.Side.SERVER,
                        api,
                    )
                }.getOrElse { err ->
                    DlcPackReleaseUpdateService.CheckResult(
                        modpackUrl = modpackUrl,
                        repoUrl = repoUrl,
                        currentBase = base,
                        currentDlc = dlc.orEmpty(),
                        currentDlcPresent = !dlc.isNullOrBlank(),
                        error = ServerConnectionStore.safeMessage(err),
                    )
                }
            }
            setBusyState(false, null)
            when {
                !result.error.isNullOrBlank() ->
                    statusText = packCheckFailure(result.error)
                !result.hasUpdate ->
                    statusText = I18n.tr("dlc_manager.pack_update.no_updates")
                else -> showPackUpdateDialog(result)
            }
        }
    }

    private fun showPackUpdateDialog(result: DlcPackReleaseUpdateService.CheckResult) {
        val changelogText = buildPackUpdateChangelog(result)
        val warningText = packUpdateWarning(result)
        modalController.show(
            ModalContent.Custom { dismiss ->
                val shape = DlcColors.shapes.dialog
                Column(
                    modifier = Modifier
                        .widthIn(min = 500.dp, max = 640.dp)
                        .background(DlcColors.Panel, shape)
                        .border(BorderStroke(1.dp, DlcColors.Border), shape)
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(tr("dlc_manager.pack_update.title"), style = LocalDlcTextStyles.current.modalTitle)
                    Text(
                        "${tr(if (result.currentDlcPresent) "dlc_manager.pack_update.base" else "dlc_manager.pack_update.version")} ${normalizeVersion(result.currentBase)} -> ${normalizeVersion(result.targetBase)}",
                        style = LocalDlcTextStyles.current.bodyStrong,
                    )
                    if (result.currentDlcPresent) {
                        Text(
                            "${tr("dlc_manager.pack_update.dlc")} ${normalizeVersion(result.currentDlc)} -> ${normalizeVersion(result.targetDlc)}",
                            style = LocalDlcTextStyles.current.bodyStrong,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp, max = 260.dp)
                            .background(DlcColors.PanelMuted, DlcColors.shapes.inset)
                            .border(BorderStroke(1.dp, DlcColors.Border), DlcColors.shapes.inset)
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp),
                    ) {
                        if (changelogText.isBlank()) {
                            Text(tr("dlc_manager.update.changelog_prompt"), style = LocalDlcTextStyles.current.muted)
                        } else {
                            DlcMarkdownText(changelogText)
                        }
                    }
                    if (warningText.isNotBlank()) {
                        Text(warningText, style = LocalDlcTextStyles.current.caption.copy(color = DlcColors.Warn))
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                        DlcButton(text = tr("dlc_manager.update.cancel"), onClick = { downloadCanceled = true; dismiss() })
                        DlcButton(
                            text = tr(if (result.hasLatestGap) "dlc_manager.pack_update.download_reachable" else "dlc_manager.pack_update.download"),
                            variant = ButtonVariant.PRIMARY,
                            enabled = result.canDownload && store.isConnected,
                            onClick = {
                                dismiss()
                                showPackUpdateDownloadProgress(result)
                            },
                        )
                    }
                }
            },
        )
    }

    private fun showPackUpdateDownloadProgress(result: DlcPackReleaseUpdateService.CheckResult) {
        if (!result.canDownload) {
            statusText = I18n.tr("dlc_manager.update.remote_no_assets")
            return
        }
        if (!store.isConnected) {
            statusText = I18n.tr("dlc_manager.status.disconnected")
            return
        }
        downloadCanceled = false
        var pct by mutableStateOf(0f)
        var text by mutableStateOf(I18n.tr("dlc_manager.pack_update.downloading"))
        modalController.showReplace(
            ModalContent.Custom {
                val shape = DlcColors.shapes.compactDialog
                Column(
                    modifier = Modifier
                        .widthIn(min = 380.dp, max = 500.dp)
                        .background(DlcColors.Panel, shape)
                        .border(BorderStroke(1.dp, DlcColors.Border), shape)
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(tr("dlc_manager.pack_update.title"), style = LocalDlcTextStyles.current.modalTitle)
                    Text(text, style = LocalDlcTextStyles.current.muted)
                    DlcProgressBar(progress = pct, modifier = Modifier.fillMaxWidth())
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        DlcButton(
                            text = tr("dlc_manager.common.cancel_download"),
                            variant = ButtonVariant.DANGER,
                            onClick = { downloadCanceled = true },
                        )
                    }
                }
            },
        )
        store.scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    DlcPackReleaseUpdateService.downloadPackages(
                        result = result,
                        side = DlcPackReleaseUpdateService.Side.SERVER,
                        progress = { stepIndex, stepCount, fileName, overall ->
                            val value = if (overall < 0f) 0f else overall.coerceIn(0f, 1f)
                            store.scope.launch {
                                pct = value
                                text = "${(value * 100f).roundToInt()}%  ${I18n.tr("dlc_manager.pack_update.downloading_file", stepIndex + 1, stepCount, fileName)}"
                            }
                        },
                        canceled = { downloadCanceled },
                        importRemote = { url, name -> runBlocking { store.importUpdatePackageFromUrl(url, name) } },
                    )
                }
            }
            modalController.dismiss()
            res.onSuccess { dl ->
                when (dl) {
                    DlcPackReleaseUpdateService.DownloadResult.Canceled ->
                        statusText = I18n.tr("dlc_manager.pack_update.canceled")
                    is DlcPackReleaseUpdateService.DownloadResult.Failed ->
                        statusText = I18n.tr("dlc_manager.pack_update.download_failed", DlcPackReleaseUpdateService.toDownloadFailureUpdateMessage(dl.message).asPlainString())
                    DlcPackReleaseUpdateService.DownloadResult.Success -> {
                        statusText = I18n.tr("dlc_manager.pack_update.download_success")
                        refreshState()
                    }
                }
            }.onFailure { err ->
                statusText = I18n.tr("dlc_manager.pack_update.download_failed", ServerConnectionStore.safeMessage(err))
            }
        }
    }

    private fun buildPackUpdateChangelog(result: DlcPackReleaseUpdateService.CheckResult): String {
        val sb = StringBuilder()
        appendSteps(sb, result.steps, result.currentDlcPresent, result.currentDlc)
        if (result.hasLatestGap && result.fullSteps.size > result.steps.size) {
            if (sb.isNotEmpty()) sb.append("\n\n")
            sb.append(I18n.tr("dlc_manager.pack_update.unreachable_changelog")).append("\n\n")
            appendSteps(sb, result.fullSteps.drop(result.steps.size), result.currentDlcPresent, result.currentDlc)
        }
        return sb.toString()
    }

    private fun appendSteps(
        sb: StringBuilder,
        steps: List<DlcPackReleaseUpdateService.ReleaseStep>,
        hasLegacyDlc: Boolean,
        currentDlc: String?,
    ) {
        steps.forEach { step ->
            if (sb.isNotEmpty()) sb.append("\n\n")
            if (!hasLegacyDlc) {
                sb.append("${normalizeVersion(step.oldBase)} -> ${normalizeVersion(step.newBase)}")
            } else {
                val oldDlc = step.oldDlc?.takeIf { it.isNotBlank() } ?: currentDlc
                val newDlc = step.newDlc?.takeIf { it.isNotBlank() } ?: oldDlc
                sb.append("${normalizeVersion(step.oldBase)}+${normalizeVersion(oldDlc)} -> ${normalizeVersion(step.newBase)}+${normalizeVersion(newDlc)}")
            }
            step.changelog.takeIf { it.isNotBlank() }?.let { sb.append('\n').append(it.trim()) }
        }
    }

    private fun packUpdateWarning(result: DlcPackReleaseUpdateService.CheckResult): String = when {
        result.hasLatestGap && result.canDownload -> {
            val line = if (result.currentDlcPresent) {
                I18n.tr("dlc_manager.pack_update.latest_unreachable", normalizeVersion(result.downloadBase), normalizeVersion(result.downloadDlc))
            } else {
                I18n.tr("dlc_manager.pack_update.latest_unreachable_version", normalizeVersion(result.downloadBase))
            }
            "$line\n${I18n.tr("dlc_manager.pack_update.partial_download_hint")}"
        }
        result.hasLatestGap -> I18n.tr("dlc_manager.pack_update.latest_unreachable_no_download")
        !result.canDownload -> I18n.tr("dlc_manager.pack_update.asset_missing")
        else -> ""
    }

    private fun parseHistory(response: JsonObject): List<DlcUpdateMeta> =
        response.arrOrNull("history")?.mapNotNull { el ->
            (el as? JsonObject)?.toUpdateMeta()
        }.orEmpty()

    private fun parseUpdates(response: JsonObject): List<DlcServerUpdateInfo> =
        response.arrOrNull("updates")?.mapNotNull { el ->
            (el as? JsonObject)?.toServerUpdateInfo()
        }.orEmpty()

    private fun setBusyState(value: Boolean, status: String?) {
        busy = value
        progressVisible = value
        if (value && status != null) statusText = status
    }

    private fun str(obj: JsonObject, key: String): String =
        obj.stringOrNull(key).orEmpty()

    private fun normalizeVersion(v: String?): String = if (v.isNullOrBlank() || v.trim() == "-") "1.0.0" else v.trim()
    private fun nullableVersion(v: String?): String? = v?.trim()?.takeIf { it.isNotEmpty() && it != "-" }

    private inner class RemoteUpdateActions : UpdateActionFlow.Actions {
        override fun targetMissing() { statusText = I18n.tr("dlc_manager.update.rollback_target_required") }
        override fun managerRollback(targetVersion: String) = confirmRollback(targetVersion)
        override fun rollback(targetVersion: String) = confirmRollback(targetVersion)
        override fun reapply(row: DlcUpdateRowPlanner.UpdateRow) = confirmApplyByVersion(row)
        override fun apply(row: DlcUpdateRowPlanner.UpdateRow) = confirmApplyByVersion(row)
    }

    private inner class RemoteUpdateToolbarActions : UpdateToolbarFlow.Actions {
        override fun enabled() = store.isConnected
        override fun disabled() { statusText = I18n.tr("dlc_manager.status.disconnected") }
        override fun refresh() = refreshState()
        override fun importPackage() = showImportDialog()
        override fun promptUrlImport(prompt: UpdateToolbarFlow.UrlImportPrompt) = showImportUrlDialog(prompt)
        override fun emptyUrl() { statusText = I18n.tr("dlc_manager.common.url_required") }
        override fun importUrl(url: String, fileName: String) = runImportUrl(url, fileName)
        override fun extraAction() = runCheckPackUpdateAsync()
    }
}

@Composable
fun ServerUpdateTabView(tab: ServerUpdateTab) {
    UpdateShellView(
        versionText = tab.versionText,
        rollbackInfo = tab.rollbackInfo,
        updateHint = tab.updateHint,
        rows = tab.rows,
        transitionText = UpdateRowFormatting::describeTransition,
        changelogOf = { row -> row.meta.resolveChangelog(DlcDcConfigIO.normalizeLangKey(DlcPlatformServices.languageCode())).orEmpty() },
        tagOf = UpdateRowFormatting::tagFor,
        actionOf = UpdateRowFormatting::actionFor,
        onPerformAction = tab::performAction,
        available = tab.available,
        busy = tab.busy,
        extraActionEnabled = tab.hasPackUpdateRepoConfigured(),
        progressVisible = tab.progressVisible,
        progressValue = tab.progressValue,
        statusText = tab.statusText,
        onRefresh = tab::refresh,
        onImport = tab::importPackage,
        onImportUrl = tab::importUrl,
        onExtraAction = tab::checkPackUpdate,
        refreshText = tr("dlc_manager.update.query_state"),
        importUrlText = tr("dlc_manager.update.import_url_server"),
    )
}
