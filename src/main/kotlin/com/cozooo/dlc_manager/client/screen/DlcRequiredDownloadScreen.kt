package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.DlcClientRuntime
import com.cozooo.dlc_manager.client.required.DlcRequiredEntry
import com.cozooo.dlc_manager.client.required.DlcRequiredRuntime
import com.cozooo.dlc_manager.client.required.DlcRequiredRuntimeState
import com.cozooo.dlc_manager.client.required.DlcRequiredService
import com.cozooo.dlc_manager.client.update.DlcUpdateService
import com.cozooo.dlc_manager.client.update.DlcUpdateService.UpdateApplyResult
import com.cozooo.dlc_manager.core.DlcPaths
import com.cozooo.dlc_manager.platform.DlcTextCompat
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import java.io.IOException
import kotlin.io.path.exists

class DlcRequiredDownloadScreen(
    parent: Screen?,
    entries: List<DlcRequiredEntry>?,
    private val postUpdateResult: UpdateApplyResult? = null,
) : DlcPageScreen(DlcUiPage.REQUIRED_DOWNLOAD, parent, DlcTextCompat.translatable("dlc_manager.required.title")) {
    private sealed interface Phase {
        data object Preparing : Phase
        data object Ready : Phase
        data object Downloading : Phase
        data object Applying : Phase
        class Failed(val reason: String) : Phase
    }

    private val entries = entries.orEmpty()
    private var phase: Phase = Phase.Preparing
    private var detection: Job? = null
    private var plan: DlcRequiredService.Plan? = null
    private var batch: DlcDownloadBatch<DlcRequiredEntry>? = null

    private fun prepare() {
        detection = DlcClientRuntime.clientTasks.launch {
            if (entries.isEmpty()) {
                if (postUpdateResult == null) continueStartup()
                else updateIO { postUpdateResult.nextDestination() }.fold({ show(it.screen(pageParent)) }, ::fail)
                return@launch
            }
            updateIO { DlcRequiredService.plan(entries) }.fold({
                plan = it
                phase = Phase.Ready
                refreshPage()
            }, ::fail)
        }
    }

    private fun start() {
        if (phase is Phase.Failed && plan == null) {
            phase = Phase.Preparing
            detection = null
            refreshPage()
            return
        }
        val prepared = plan ?: return
        if (phase !is Phase.Failed && phase != Phase.Ready) return
        val transfer = DlcDownloadBatch(prepared.missing, "dlc_manager.required", DlcRequiredEntry::resolveDisplayName)
        batch = transfer
        phase = if (prepared.missing.isEmpty()) Phase.Applying else Phase.Downloading
        refreshPage()
        DlcClientRuntime.clientTasks.launch {
            if (prepared.missing.isNotEmpty()) {
                if (!transfer.run(DlcRequiredService::downloadOne)) {
                    phase = Phase.Ready
                    refreshPage()
                    return@launch
                }
                phase = Phase.Applying
                refreshPage()
            }
            updateIO { applyAll(prepared) }.fold({ next -> next() }, ::fail)
        }
    }

    private fun fail(error: Throwable) {
        phase = Phase.Failed(tr("dlc_manager.required.error", error.message.orEmpty()))
        refreshPage()
    }

    private fun applyAll(prepared: DlcRequiredService.Plan): () -> Unit {
        for (entry in prepared.entries) {
            val name = DlcRequiredService.resolveExistingFileName(entry)
            if (name.isNullOrBlank() || entry.resolveRequiredPath(name)?.exists() != true) {
                throw IOException("download incomplete")
            }
            entry.resolvedFileName = name
        }
        for (entry in prepared.entries) {
            val id = entry.getIdentifier()
            if (id.isNotBlank()) DlcRequiredRuntimeState.getBaseline(id, !DlcRequiredRuntime.entryNeedsApply(entry))
        }
        val updateRoot = DlcPaths.dlcRoot().resolve("update").normalize()
        val hasUpdateTarget = prepared.entries.any { entry -> entry.resolveAppliedTargets().any { it.normalize().startsWith(updateRoot) } }
        var changed = prepared.missing.isNotEmpty()
        for (entry in prepared.entries) {
            if (DlcRequiredService.installOne(entry)) changed = true
        }
        if (DlcRequiredService.collectNeedsApply(prepared.entries).isNotEmpty()) {
            throw IOException("required installation incomplete")
        }
        if (hasUpdateTarget) {
            val check = DlcUpdateService.checkForUpdates(true)
            if (check.updates.isNotEmpty()) return { show(DlcUpdatePromptScreen(pageParent, check)) }
        }
        if (postUpdateResult != null) {
            val destination = postUpdateResult.nextDestination()
            return { show(destination.screen(pageParent)) }
        }
        return if (changed) ::promptRestart else ::continueStartup
    }

    private fun show(screen: Screen?) = Minecraft.getInstance().setScreen(screen)

    private fun continueStartup() {
        if (!DlcClientRuntime.tryContinueFirstRun(pageParent)) show(pageParent)
    }

    private fun promptRestart() {
        show(DlcConfirmScreen(
            { accepted -> if (accepted) Minecraft.getInstance().stop() else continueStartup() },
            DlcTextCompat.translatable("dlc_manager.title"),
            DlcTextCompat.translatable("dlc_manager.required.restart_prompt"),
            DlcTextCompat.translatable("dlc_manager.restart_now"),
            DlcTextCompat.translatable("dlc_manager.restart_later"),
        ))
    }

    override fun buildPage() {
        if (phase == Phase.Preparing && detection == null) prepare()
        val list = section(null, tr("dlc_manager.required.desc"))
        val transfer = batch
        for (entry in plan?.pending.orEmpty()) {
            val line = row(list, entry.resolveDisplayName(), null)
            val controls = node(line, "div", "row-controls")
            progress(controls) { transfer?.progress(entry) ?: 0.0 }
            action(controls, tr("dlc_manager.remote.switch_source")) {
                transfer?.requestSwitch(entry)
            }.setEnabled(entry.hasMultipleSources)
        }
        val downloading = phase == Phase.Downloading
        val preparing = phase == Phase.Preparing
        val fallback = tr(if (preparing) "dlc_manager.required.preparing" else "dlc_manager.required.ready")
        val canceling = tr("dlc_manager.required.canceling")
        live(content, {
            if (downloading && transfer?.isCanceled() == true) canceling else transfer?.status ?: fallback
        }, "page-description")
        live(content, { (phase as? Phase.Failed)?.reason ?: transfer?.error }, "page-error")
        progress(content) {
            when (phase) {
                Phase.Preparing -> -1.0
                Phase.Downloading, Phase.Applying -> transfer?.progress ?: 0.0
                else -> 0.0
            }
        }
        if (preparing) return
        val label = if (downloading) "dlc_manager.required.cancel" else "dlc_manager.required.download"
        action(footer, tr(label)) {
            if (downloading) {
                transfer?.requestCancel()
                refreshPage()
            } else start()
        }.apply {
            getElement().setAttribute("class", "button primary")
            setEnabled(phase != Phase.Applying && !(downloading && transfer?.isCanceled() == true))
        }
    }

    override fun removed() {
        detection?.cancel()
        detection = null
        super.removed()
    }

    override fun shouldCloseOnEsc() = false
    override fun showHeaderBackButton() = false
    override fun onClose() {}
}
