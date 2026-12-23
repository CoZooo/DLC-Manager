package com.cozooo.dlc_manager.local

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.client.download.DlcDownloadService
import com.cozooo.dlc_manager.client.download.DlcDownloadUtil
import com.cozooo.dlc_manager.client.pack.DlcPackUpdateCoordinator
import com.cozooo.dlc_manager.client.pack.DlcPackUpdateGuard
import com.cozooo.dlc_manager.client.remote.DlcRemoteRuntime
import com.cozooo.dlc_manager.client.selfupdate.DlcSelfUpdateService
import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService
import com.cozooo.dlc_manager.client.update.DlcUpdatePackage
import com.cozooo.dlc_manager.client.update.DlcUpdateRowPlanner
import com.cozooo.dlc_manager.client.update.DlcUpdateRuntime
import com.cozooo.dlc_manager.client.update.DlcUpdateService
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcPaths
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.model.UpdateActionFlow
import com.cozooo.dlc_manager.model.UpdateToolbarFlow
import com.cozooo.dlc_manager.platform.PlatformDesktop
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.ButtonVariant
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.DlcMarkdownText
import com.cozooo.dlc_manager.ui.components.DlcProgressBar
import com.cozooo.dlc_manager.ui.components.ModalAction
import com.cozooo.dlc_manager.ui.components.ModalContent
import com.cozooo.dlc_manager.ui.components.ModalController
import com.cozooo.dlc_manager.ui.shells.UpdateRowFormatting
import com.cozooo.dlc_manager.ui.shells.UpdateShellView
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import dev.nucleusframework.application.NucleusWindow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlin.math.roundToInt

@Stable
class LocalUpdateTab(
    private val scope: CoroutineScope,
    private val modalController: ModalController,
    private val windowProvider: () -> NucleusWindow?,
    private val ensureRequiredResources: () -> Unit,
) {
    private val actionFlow = UpdateActionFlow(LocalUpdateActions())
    private val toolbarFlow = UpdateToolbarFlow(LocalUpdateToolbarActions())

    val rows = mutableStateListOf<DlcUpdateRowPlanner.UpdateRow>()
    private var lastApplyChain: List<DlcUpdatePackage> = emptyList()
    @Volatile private var downloadCanceled = false
    private var gameDirSelected = false
    private var loadedForCurrentGameDir = false
    private var baseVersion = ""
    private var currentVersion = ""
    private var rollbackFrom = ""
    private var rolledBackMode = false

    var versionText by mutableStateOf(I18n.tr("dlc_manager.update.version_empty"))
        private set
    var rollbackInfo by mutableStateOf("")
        private set
    var updateHint by mutableStateOf("")
        private set
    var statusText by mutableStateOf(I18n.tr("dlc_manager.status.select_game_dir"))
        private set
    var available by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var progressVisible by mutableStateOf(false)
        private set
    var progressValue by mutableStateOf<Float?>(null)
        private set

    fun onGameDirChanged() {
        gameDirSelected = true
        available = true
        loadedForCurrentGameDir = false
        rows.clear()
        versionText = I18n.tr("dlc_manager.update.version_empty")
        rollbackInfo = ""
        updateHint = ""
        lastApplyChain = emptyList()
        setBusyState(false, null)
        checkLocalAsync()
    }

    fun onTabSelected() {
        if (!gameDirSelected || loadedForCurrentGameDir) return
        checkLocalAsync()
    }

    fun hasPackUpdateRepoConfigured(): Boolean = !DlcConfig.getUpdateGitRepoUrl().isNullOrBlank()
    fun refresh() = toolbarFlow.refresh()
    fun importPackage() = toolbarFlow.importPackage()
    fun importUrl() = toolbarFlow.importUrl()
    fun checkPackUpdate() = toolbarFlow.extraAction()
    fun performAction(row: DlcUpdateRowPlanner.UpdateRow) = actionFlow.perform(row)

    private fun checkLocalAsync() {
        if (!requireGameDir()) return
        loadedForCurrentGameDir = true
        setBusyState(true, I18n.tr("dlc_manager.update.scanning_local"))
        progressValue = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val snapshot = DlcUpdateRuntime.loadClientSnapshot(DlcPaths.dlcRoot())
                    val selfHistory = DlcSelfUpdateService.loadHistory()
                    val plan = DlcUpdateRowPlanner.planClientRows(
                        snapshot.history,
                        selfHistory,
                        snapshot.updateCheck,
                        snapshot.rolledBackMode,
                        snapshot.baseVersion,
                        snapshot.currentVersion,
                    )
                    snapshot to plan
                }
            }
            setBusyState(false, null)
            res.onSuccess { (snapshot, plan) ->
                baseVersion = snapshot.baseVersion.orEmpty()
                currentVersion = snapshot.currentVersion.orEmpty()
                rollbackFrom = snapshot.rollbackFrom.orEmpty()
                rolledBackMode = snapshot.rolledBackMode
                rows.clear()
                rows.addAll(plan.rows)
                renderVersionHeader(plan.hasVisibleUpdates)
                val availableCount = plan.rows.count { it.action == DlcUpdateRowPlanner.Action.UPDATE }
                statusText = if (plan.hasVisibleUpdates) {
                    I18n.tr("dlc_manager.update.available_count", availableCount)
                } else {
                    I18n.tr("dlc_manager.update.local_latest")
                }
            }.onFailure { err ->
                statusText = I18n.tr("dlc_manager.status.check_failed", safeMessage(err))
            }
        }
    }

    private fun runImportPackage() {
        if (!requireGameDir()) return
        scope.launch {
            val file = PlatformDesktop.pickSingleFile(
                window = windowProvider(),
                title = I18n.tr("dlc_manager.update.choose_package"),
                extensions = setOf("zip"),
            ) ?: return@launch
            importPackageAsync(file)
        }
    }

    private fun importPackageAsync(zipPath: Path) {
        val validation = DlcUpdateService.validateImportPackage(zipPath)
        if (!validation.isValid) {
            statusText = I18n.tr("dlc_manager.update.import_validation_failed", DlcUpdateService.toImportValidationMessage(validation))
            return
        }
        setBusyState(true, I18n.tr("dlc_manager.update.importing"))
        progressValue = null
        scope.launch {
            val res = withContext(Dispatchers.IO) { runCatching { DlcUpdateService.importUpdatePackage(zipPath) } }
            setBusyState(false, null)
            res.onSuccess { ok ->
                if (!ok) statusText = I18n.tr("dlc_manager.update.import_invalid")
                else checkLocalAsync()
            }.onFailure { err ->
                statusText = I18n.tr("dlc_manager.update.import_failed", safeMessage(err))
            }
        }
    }

    private fun showImportUrlDialog(prompt: UpdateToolbarFlow.UrlImportPrompt) {
        modalController.show(
            ModalContent.UrlInput(
                title = I18n.tr("dlc_manager.update.import_url_title"),
                urlLabel = I18n.tr("dlc_manager.update.url_prompt"),
                urlPlaceholder = I18n.tr("dlc_manager.common.url"),
                fileNameLabel = "",
                fileNamePlaceholder = "",
                confirmLabel = I18n.tr("dlc_manager.update.url_download"),
                cancelLabel = I18n.tr("dlc_manager.update.cancel"),
                onSubmit = { url, fileName -> prompt.submit(url, fileName) },
            ),
        )
    }

    private fun showUrlDownloadProgress(url: String) {
        downloadCanceled = false
        var pct by mutableStateOf(0f)
        modalController.showReplace(
            ModalContent.Custom {
                val shape = RoundedCornerShape(8.dp)
                Column(
                    modifier = Modifier
                        .widthIn(min = 380.dp, max = 500.dp)
                        .background(DlcColors.Panel, shape)
                        .border(BorderStroke(1.dp, DlcColors.Border), shape)
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(tr("dlc_manager.update.import_url_title"), style = LocalDlcTextStyles.current.modalTitle)
                    Text("${(pct.coerceIn(0f, 1f) * 100f).roundToInt()}%  ${tr("dlc_manager.update.url_downloading")}", style = LocalDlcTextStyles.current.muted)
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
        scope.launch {
            var downloaded: Path? = null
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val updateDir = DlcUpdateService.updateDir ?: throw IOException("missing dlc root")
                    Files.createDirectories(updateDir)
                    var fileName = DlcDownloadService.suggestFileName(url)?.takeIf { it.isNotBlank() }
                        ?: DlcDownloadUtil.sanitizeFileName(DlcDownloadUtil.extractFileNameFromUrl(url))
                    if (fileName.isNullOrBlank()) fileName = "update.zip"
                    else if (!fileName.lowercase(Locale.ROOT).endsWith(".zip")) fileName += ".zip"
                    DlcDownloadService.download(
                        url,
                        updateDir,
                        fileName,
                        { done, total ->
                            if (total > 0) scope.launch { pct = (done / total.toFloat()).coerceIn(0f, 1f) }
                        },
                        { downloadCanceled },
                    ).also { downloaded = it }
                }
            }
            modalController.dismiss()
            res.onSuccess(::importPackageAsync).onFailure { err ->
                withContext(Dispatchers.IO) { downloaded?.let { runCatching { Files.deleteIfExists(it) } } }
                statusText = I18n.tr("dlc_manager.update.url_failed", safeMessage(err))
            }
        }
    }

    private fun runCheckPackUpdateAsync() {
        if (!requireGameDir()) return
        val repoUrl = DlcConfig.getUpdateGitRepoUrl()
        if (repoUrl.isNullOrBlank()) {
            statusText = I18n.tr("dlc_manager.update.remote_repo_missing")
            return
        }
        setBusyState(true, I18n.tr("dlc_manager.update.checking_remote"))
        progressValue = null
        val base = normalizeVersion(baseVersion)
        val dlc = nullableVersion(currentVersion)
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    DlcPackReleaseUpdateService.checkForUpdates(
                        DlcConfig.getModpackUrl(),
                        repoUrl,
                        base,
                        dlc,
                        DlcPackReleaseUpdateService.Side.CLIENT,
                    )
                }.getOrElse { err ->
                    DlcPackReleaseUpdateService.CheckResult(
                        modpackUrl = DlcConfig.getModpackUrl().orEmpty(),
                        repoUrl = repoUrl,
                        currentBase = base,
                        currentDlc = dlc.orEmpty(),
                        currentDlcPresent = !dlc.isNullOrBlank(),
                        error = safeMessage(err),
                    )
                }
            }
            setBusyState(false, null)
            when {
                !result.error.isNullOrBlank() ->
                    statusText = I18n.tr("dlc_manager.update.remote_check_failed", DlcPackReleaseUpdateService.toCheckFailureUpdateMessage(result.error).asPlainString())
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
                val shape = RoundedCornerShape(10.dp)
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
                            .background(DlcColors.PanelMuted, RoundedCornerShape(6.dp))
                            .border(BorderStroke(1.dp, DlcColors.Border), RoundedCornerShape(6.dp))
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
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, androidx.compose.ui.Alignment.End)) {
                        DlcButton(text = tr("dlc_manager.update.cancel"), onClick = { downloadCanceled = true; dismiss() })
                        DlcButton(
                            text = tr(if (result.hasLatestGap) "dlc_manager.pack_update.download_reachable" else "dlc_manager.pack_update.download"),
                            variant = ButtonVariant.PRIMARY,
                            enabled = result.canDownload,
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
        downloadCanceled = false
        var pct by mutableStateOf(0f)
        var text by mutableStateOf(I18n.tr("dlc_manager.pack_update.downloading"))
        modalController.showReplace(
            ModalContent.Custom {
                val shape = RoundedCornerShape(8.dp)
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
                        DlcButton(text = tr("dlc_manager.common.cancel_download"), variant = ButtonVariant.DANGER, onClick = { downloadCanceled = true })
                    }
                }
            },
        )
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    DlcPackReleaseUpdateService.downloadPackages(
                        result = result,
                        side = DlcPackReleaseUpdateService.Side.CLIENT,
                        progress = { stepIndex, stepCount, fileName, overall ->
                            val value = if (overall < 0f) 0f else overall.coerceIn(0f, 1f)
                            scope.launch {
                                pct = value
                                text = "${(value * 100f).roundToInt()}%  ${I18n.tr("dlc_manager.pack_update.downloading_file", stepIndex + 1, stepCount, fileName)}"
                            }
                        },
                        canceled = { downloadCanceled },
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
                        checkLocalAsync()
                    }
                }
            }.onFailure { err ->
                statusText = I18n.tr("dlc_manager.pack_update.download_failed", safeMessage(err))
            }
        }
    }

    private fun resolvePackGuardAndApply(row: DlcUpdateRowPlanner.UpdateRow, reapply: Boolean) {
        val chain = resolveChain(row)
        if (chain.isEmpty()) {
            statusText = I18n.tr("dlc_manager.update.chain_missing")
            return
        }
        val target = resolveTargetVersion(chain)
        val check = DlcPackUpdateGuard.check(DlcPaths.dlcRoot(), target.first, target.second)
        if (!check.hasInstalledPacks() || !check.hasIncompatiblePacks()) {
            startApply(chain, reapply, null, false)
            return
        }
        val desc = check.incompatiblePacks.joinToString("\n") { status ->
            buildString {
                append(status.identifier())
                if (status.reasons.isNotEmpty()) append(" (${status.reasons.joinToString("; ")})")
            }
        }
        modalController.confirm(
            title = I18n.tr("dlc_manager.pack.manager_title"),
            message = I18n.tr("dlc_manager.pack.update_incompatible_confirm", desc),
            onConfirm = { startApply(chain, reapply, check, true) },
        )
    }

    private fun startApply(
        chain: List<DlcUpdatePackage>,
        reapply: Boolean,
        packCheck: DlcPackUpdateGuard.CheckResult?,
        uninstallIncompatible: Boolean,
    ) {
        val unknown = DlcUpdateService.unknownParameters(chain)
        if (unknown.isNotEmpty()) {
            modalController.show(
                ModalContent.Dialog(
                    title = I18n.tr("dlc_manager.update.unknown_title"),
                    message = "${I18n.tr("dlc_manager.update.unknown_description")}\n\n${unknown.joinToString("\n")}",
                    richText = false,
                    actions = listOf(
                        ModalAction(I18n.tr("dlc_manager.update.cancel"), ButtonVariant.DEFAULT) {},
                        ModalAction(I18n.tr("dlc_manager.update.ignore_unknown"), ButtonVariant.DEFAULT) {
                            chain.forEach { it.compatibilityAction = DlcUpdatePackage.CompatibilityAction.IGNORE }
                            startApply(chain, reapply, packCheck, uninstallIncompatible)
                        },
                        ModalAction(I18n.tr("dlc_manager.update.update_manager_retry"), ButtonVariant.PRIMARY) {
                            chain.forEach { it.compatibilityAction = DlcUpdatePackage.CompatibilityAction.UPDATE_MANAGER }
                            startApply(chain, reapply, packCheck, uninstallIncompatible)
                        },
                    ),
                ),
            )
            return
        }
        chain.forEach { it.isAllowUninstallPacks = uninstallIncompatible }
        lastApplyChain = chain.toList()
        setBusyState(true, I18n.tr(if (reapply) "dlc_manager.update.reapplying" else "dlc_manager.update.applying"))
        progressValue = null
        scope.launch {
            var packSession: DlcPackUpdateCoordinator.UpdateSession? = null
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val coordinator = DlcPackUpdateCoordinator(DlcPaths.gameDir(), DlcPaths.dlcRoot())
                    if (!DlcUpdateService.willDefer(chain)) packSession = coordinator.prepareForUpdate(packCheck, uninstallIncompatible)
                    val applyResult = DlcUpdateService.applyUpdates(chain, false) { status, progress ->
                        scope.launch {
                            if (!status.isNullOrBlank()) {
                                statusText = if (status.startsWith("dlc_manager.")) I18n.tr(status) else status
                            }
                            progressValue = if (progress < 0f) null else progress
                        }
                    }
                    if (applyResult.isSuccess) packSession?.finishAfterSuccessfulUpdate()
                    else packSession?.restoreAfterFailedUpdate()
                    applyResult
                }.onFailure {
                    runCatching { packSession?.restoreAfterFailedUpdate() }
                }
            }
            setBusyState(false, null)
            res.onSuccess(::handleApplyResult).onFailure { err ->
                statusText = I18n.tr("dlc_manager.status.apply_failed", safeMessage(err))
            }
        }
    }

    private fun handleApplyResult(result: DlcUpdateService.UpdateApplyResult) {
        if (result.isMissing) {
            val missing = result.missingPaths.orEmpty()
            if (missing.isEmpty()) {
                statusText = I18n.tr("dlc_manager.update.result_failed", DlcUpdateService.toFailureMessage(result))
                return
            }
            val msg = buildString {
                append(I18n.tr("dlc_manager.update.missing_desc")).append("\n\n")
                missing.filterNotNull().filter { it.isNotBlank() }.forEach { append("- ").append(it).append('\n') }
            }.trim()
            modalController.confirm(
                title = I18n.tr("dlc_manager.update.missing_title"),
                message = msg,
                confirmText = I18n.tr("dlc_manager.update.force"),
                cancelText = I18n.tr("dlc_manager.update.cancel"),
                onCancel = { statusText = I18n.tr("dlc_manager.update.missing_cancelled") },
                onConfirm = ::startForceApply,
            )
            return
        }
        statusText = describeApply(result)
        if (result.isSuccess && !result.isPendingUpdate) {
            checkLocalAsync()
            ensureRequiredResources()
        }
    }

    private fun startForceApply() {
        val chain = lastApplyChain
        if (!requireGameDir() || chain.isEmpty()) {
            statusText = I18n.tr("dlc_manager.update.chain_missing")
            return
        }
        setBusyState(true, I18n.tr("dlc_manager.update.applying"))
        progressValue = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    DlcUpdateService.applyUpdates(chain, true) { status, progress ->
                        scope.launch {
                            if (!status.isNullOrBlank()) statusText = if (status.startsWith("dlc_manager.")) I18n.tr(status) else status
                            progressValue = if (progress < 0f) null else progress
                        }
                    }
                }
            }
            setBusyState(false, null)
            res.onSuccess { forced ->
                statusText = describeApply(forced)
                if (forced.isSuccess && !forced.isPendingUpdate) {
                    checkLocalAsync()
                    ensureRequiredResources()
                }
            }.onFailure { err ->
                statusText = I18n.tr("dlc_manager.status.apply_failed", safeMessage(err))
            }
        }
    }

    private fun startRollback(target: String) {
        setBusyState(true, I18n.tr("dlc_manager.update.rolling_back"))
        progressValue = null
        scope.launch {
            val res = withContext(Dispatchers.IO) { runCatching { DlcUpdateService.rollbackTo(target) } }
            setBusyState(false, null)
            res.onSuccess { r ->
                statusText = if (r.isSuccess) {
                    I18n.tr("dlc_manager.update.rollback_done", r.version.orEmpty())
                } else {
                    I18n.tr("dlc_manager.update.rollback_failed", r.message.orEmpty())
                }
                if (r.isSuccess) {
                    checkLocalAsync()
                    ensureRequiredResources()
                }
            }.onFailure { err ->
                statusText = I18n.tr("dlc_manager.update.rollback_failed", safeMessage(err))
            }
        }
    }

    private fun startManagerRollback() {
        setBusyState(true, I18n.tr("dlc_manager.update.rolling_back"))
        progressValue = null
        scope.launch {
            val ok = withContext(Dispatchers.IO) { DlcSelfUpdateService.rollbackToPrevious() }
            setBusyState(false, null)
            statusText = if (ok) I18n.tr("dlc_manager.update.rollback_success")
            else I18n.tr("dlc_manager.update.rollback_failed", I18n.tr("dlc_manager.update.failed"))
            if (ok) checkLocalAsync()
        }
    }

    private fun renderVersionHeader(hasVisibleUpdates: Boolean) {
        val base = normalizeVersion(baseVersion)
        val dlc = nullableVersion(currentVersion)
        versionText = if (dlc == null) {
            I18n.tr("dlc_manager.update.current_version_single", base)
        } else {
            I18n.tr("dlc_manager.update.current_version", base, dlc)
        }
        rollbackInfo = if (rolledBackMode) {
            I18n.tr("dlc_manager.update.rollback_info", rollbackFrom, dlc?.let { "$base+$it" } ?: base)
        } else {
            ""
        }
        updateHint = if (hasVisibleUpdates) I18n.tr("dlc_manager.update.desc") else ""
    }

    private fun describeApply(result: DlcUpdateService.UpdateApplyResult): String {
        if (result.isPendingUpdate) return I18n.tr("dlc_manager.update.pending_restart")
        if (!result.isSuccess) return I18n.tr("dlc_manager.update.result_failed", DlcUpdateService.toFailureMessage(result))
        return buildString {
            append(I18n.tr("dlc_manager.update.result_success"))
            if (result.hasRequiredAdd()) append(I18n.tr("dlc_manager.update.result_required_added"))
            if (result.hasRemoteAdd()) {
                append(I18n.tr("dlc_manager.update.result_remote_added"))
                val missing = DlcRemoteRuntime.collectMissing()
                if (missing.isNotEmpty()) append(I18n.tr("dlc_manager.update.result_remote_missing", missing.size))
            }
            if (result.isHelperScheduled) append(I18n.tr("dlc_manager.apply.helper_scheduled"))
            if (result.isDlcManagerUpdated) append(I18n.tr("dlc_manager.update.manager_updated"))
        }
    }

    private fun buildPackUpdateChangelog(result: DlcPackReleaseUpdateService.CheckResult): String {
        val sb = StringBuilder()
        val steps = result.steps.orEmpty()
        val lang = currentLang()
        appendSteps(sb, steps, lang, result.currentDlcPresent, result.currentDlc)
        val full = result.fullSteps.orEmpty()
        if (result.hasLatestGap && full.size > steps.size) {
            if (sb.isNotEmpty()) sb.append("\n\n")
            sb.append(I18n.tr("dlc_manager.pack_update.unreachable_changelog")).append("\n\n")
            appendSteps(sb, full.drop(steps.size), lang, result.currentDlcPresent, result.currentDlc)
        }
        return sb.toString()
    }

    private fun appendSteps(
        sb: StringBuilder,
        steps: List<DlcPackReleaseUpdateService.ReleaseStep>,
        lang: String,
        hasLegacyDlc: Boolean,
        currentDlc: String?,
    ) {
        for (step in steps) {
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

    private fun resolveChain(row: DlcUpdateRowPlanner.UpdateRow): List<DlcUpdatePackage> {
        val meta = row.meta
        return DlcUpdateService.resolveUpdateChainTo(meta.baseOld, meta.dlcOld, meta.baseNew, meta.dlcNew, true).filterNotNull()
    }

    private fun resolveTargetVersion(packages: List<DlcUpdatePackage>): Pair<String, String> {
        var targetBase: String? = null
        var targetDlc: String? = null
        packages.forEach { pkg ->
            val v = pkg.manifest.version ?: return@forEach
            targetBase = v.baseNew?.takeIf { it.isNotBlank() } ?: v.base?.takeIf { it.isNotBlank() }
            targetDlc = v.dlcNew?.takeIf { it.isNotBlank() } ?: v.dlcOld?.takeIf { it.isNotBlank() }
        }
        return normalizeVersion(targetBase) to normalizeVersion(targetDlc)
    }

    private fun setBusyState(value: Boolean, status: String?) {
        busy = value
        progressVisible = value
        if (value && status != null) statusText = status
    }

    private fun requireGameDir(): Boolean {
        if (!gameDirSelected) {
            statusText = I18n.tr("dlc_manager.status.select_game_dir")
            setBusyState(false, null)
            return false
        }
        return true
    }

    private fun currentLang(): String = DlcPlatformServices.languageCode().ifBlank { "en_us" }
    private fun normalizeVersion(v: String?): String = if (v.isNullOrBlank()) "1.0.0" else v.trim()
    private fun nullableVersion(v: String?): String? = v?.trim()?.takeIf { it.isNotEmpty() && it != "-" }
    private fun safeMessage(t: Throwable): String = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName

    private inner class LocalUpdateActions : UpdateActionFlow.Actions {
        override fun targetMissing() { statusText = I18n.tr("dlc_manager.update.rollback_target_missing") }
        override fun managerRollback(targetVersion: String) {
            modalController.confirm(I18n.tr("dlc_manager.update.manager_title"), I18n.tr("dlc_manager.update.confirm_rollback", targetVersion), onConfirm = ::startManagerRollback)
        }
        override fun rollback(targetVersion: String) {
            modalController.confirm(I18n.tr("dlc_manager.update.manager_title"), I18n.tr("dlc_manager.update.confirm_rollback", targetVersion), onConfirm = { startRollback(targetVersion) })
        }
        override fun reapply(row: DlcUpdateRowPlanner.UpdateRow) {
            val changelog = DlcUpdateService.buildChangelogText(resolveChain(row).toMutableList(), currentLang())
            val msg = buildString {
                append(I18n.tr("dlc_manager.update.confirm_reapply", row.displayOldVersion.orEmpty(), row.displayNewVersion.orEmpty()))
                if (!changelog.isNullOrBlank()) append("\n\n").append(I18n.tr("dlc_manager.update.changelog_header")).append('\n').append(changelog)
            }
            modalController.confirm(I18n.tr("dlc_manager.update.manager_title"), msg, onConfirm = { resolvePackGuardAndApply(row, true) })
        }
        override fun apply(row: DlcUpdateRowPlanner.UpdateRow) {
            modalController.confirm(I18n.tr("dlc_manager.update.manager_title"), I18n.tr("dlc_manager.update.confirm_apply"), onConfirm = { resolvePackGuardAndApply(row, false) })
        }
    }

    private inner class LocalUpdateToolbarActions : UpdateToolbarFlow.Actions {
        override fun enabled() = requireGameDir()
        override fun disabled() { statusText = I18n.tr("dlc_manager.status.select_game_dir") }
        override fun refresh() = checkLocalAsync()
        override fun importPackage() = runImportPackage()
        override fun promptUrlImport(prompt: UpdateToolbarFlow.UrlImportPrompt) = showImportUrlDialog(prompt)
        override fun emptyUrl() { statusText = I18n.tr("dlc_manager.update.url_empty") }
        override fun importUrl(url: String, fileName: String) = showUrlDownloadProgress(url)
        override fun extraAction() = runCheckPackUpdateAsync()
    }
}

@Composable
fun LocalUpdateTabView(tab: LocalUpdateTab) {
    UpdateShellView(
        versionText = tab.versionText,
        rollbackInfo = tab.rollbackInfo,
        updateHint = tab.updateHint,
        rows = tab.rows,
        transitionText = UpdateRowFormatting::describeTransition,
        changelogOf = { row -> row.meta.resolveChangelog(I18n.currentLanguage) },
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
    )
}
