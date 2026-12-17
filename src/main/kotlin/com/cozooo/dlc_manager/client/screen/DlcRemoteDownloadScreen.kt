package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.DlcClientRuntime
import com.cozooo.dlc_manager.client.remote.DlcRemoteEntry
import com.cozooo.dlc_manager.client.remote.DlcRemoteMarker
import com.cozooo.dlc_manager.client.remote.DlcRemoteService
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.platform.DlcTextCompat
import com.sighs.apricityui.init.Element
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component

class DlcRemoteDownloadScreen(
    parent: Screen?,
    missing: List<DlcRemoteEntry>?,
    private val partMarkerKey: String = DlcRemoteMarker.PART_DLC,
    title: Component = DlcTextCompat.translatable("dlc_manager.remote.title"),
) : DlcRemotePageScreen(
    if (partMarkerKey == DlcRemoteMarker.PART_DLC_PACK) DlcUiPage.REMOTE_PACK_DOWNLOAD else DlcUiPage.REMOTE_DOWNLOAD,
    parent, title,
) {
    private val missing = missing.orEmpty()
    private var preview: Job? = null
    private var entries: List<DlcRemoteEntry>? = null
    private var detecting = true
    private val excluded = mutableSetOf<String>()
    private var batch: DlcDownloadBatch<DlcRemoteEntry>? = null
    private var error: String? = null
    private val selectable get() = entries != null && batch == null

    private fun shouldPersistSkipMarker(): Boolean =
        partMarkerKey != DlcRemoteMarker.PART_DLC || DlcConfig.isComplementSkipPersisted()

    private fun prepare() {
        if (missing.isEmpty() || (partMarkerKey == DlcRemoteMarker.PART_DLC && !DlcConfig.isComplementPageEnabled())) {
            Minecraft.getInstance().setScreen(pageParent)
            return
        }
        preview = DlcClientRuntime.clientTasks.launch {
            updateIO { DlcRemoteService.expandWithDependencies(missing) }.fold(
                { entries = it.ifEmpty { missing } },
                { error = tr("dlc_manager.remote.error", it.message.orEmpty()) },
            )
            detecting = false
            refreshPage()
        }
    }

    private fun DlcRemoteEntry.selectionKey() =
        configPath?.toString() ?: dlcIdentifier?.takeIf(String::isNotBlank) ?: getUniqueKey()

    private fun toggleAll() {
        if (excluded.isEmpty()) entries.orEmpty().mapTo(excluded) { it.selectionKey() } else excluded.clear()
    }

    private fun skip() {
        if (batch != null) return
        if (shouldPersistSkipMarker()) {
            DlcRemoteMarker.writePartMarker(DlcConfig.getDlcRoots().firstOrNull(), partMarkerKey)
        }
        Minecraft.getInstance().setScreen(pageParent)
    }

    private fun start() {
        if (batch != null || detecting) return
        val entries = entries ?: run {
            error = null
            detecting = true
            preview = null
            refreshPage()
            return
        }
        val all = excluded.isEmpty()
        val targets = if (all) entries else entries.filterNot { it.selectionKey() in excluded }
        val root = DlcConfig.getDlcRoots().firstOrNull()
        if (!all && shouldPersistSkipMarker()) DlcRemoteMarker.writePartMarker(root, partMarkerKey)
        val transfer = DlcDownloadBatch(targets, "dlc_manager.remote", DlcRemoteEntry::resolveDisplayName)
        error = null
        batch = transfer
        refreshPage()
        DlcClientRuntime.clientTasks.launch {
            val success = transfer.run(DlcRemoteService::downloadOne)
            batch = null
            if (success) {
                if (all && shouldPersistSkipMarker()) DlcRemoteMarker.clearPartMarker(root, partMarkerKey)
                Minecraft.getInstance().setScreen(pageParent)
            } else {
                error = transfer.error
                refreshPage()
            }
        }
    }

    override fun buildPage() {
        if (detecting && preview == null) {
            prepare()
            if (preview == null) return
        }
        val transfer = batch
        val list = remoteList({ excluded.isEmpty() }, { selectable }, ::toggleAll)
        for (entry in entries ?: missing) {
            val name = entry.resolveDisplayName()
            val key = entry.selectionKey()
            val line = remoteRow(list, name, { key !in excluded }, { selectable }) {
                if (key.isNotBlank() && !excluded.add(key)) excluded.remove(key)
            }
            remoteTip(line, name, entry.getTips())
            if (transfer != null && transfer.parallel && entry in transfer) {
                val controls = node(line, "div", "remote-row-progress")
                sourceSwitch(controls, transfer) { entry }
                remoteProgress(controls) { transfer.progress(entry) }
            }
        }
        val summary = remoteStatus()
        val description = when {
            detecting -> tr("dlc_manager.remote.detecting")
            transfer?.isCanceled() == true -> tr("dlc_manager.remote.canceling")
            else -> null
        }
        live(summary, { description ?: transfer?.status.orEmpty() }, "remote-download-status")
        live(summary, { error ?: transfer?.error }, "page-error")
        if (detecting) progress(summary) { -1.0 }
        if (transfer != null) {
            val meter = node(summary, "div", "remote-total-progress")
            if (transfer.parallel) {
                remoteProgress(meter) { transfer.progress }
            } else {
                sourceSwitch(meter, transfer) { transfer.current }
                remoteProgress(meter) { transfer.progress(transfer.current) }
            }
        }
        action(footer, tr("dlc_manager.remote.skip"), ::skip).setEnabled(transfer == null)
        if (detecting) return
        val label = if (transfer == null) "dlc_manager.remote.download" else "dlc_manager.remote.cancel"
        action(footer, tr(label)) {
            if (transfer == null) start() else {
                transfer.requestCancel()
                refreshPage()
            }
        }.apply {
            getElement().setAttribute("class", "button primary")
            setEnabled(transfer?.isCanceled() != true)
        }
    }

    private fun sourceSwitch(parent: Element, transfer: DlcDownloadBatch<DlcRemoteEntry>, entry: () -> DlcRemoteEntry?) {
        val button = action(parent, tr("dlc_manager.remote.switch_source")) {
            entry()?.takeIf(transfer::canSwitch)?.let(transfer::requestSwitch)
        }
        button.getElement().setAttribute("class", "button remote-source-switch")
        showWhen(button.getElement()) { transfer.canSwitch(entry()) }
    }

    override fun removed() {
        preview?.cancel()
        preview = null
        super.removed()
    }

    override fun updatePage() = updateRemoteSelections()
    override fun shouldCloseOnEsc() = !detecting && batch == null
    override fun onClose() {
        if (shouldCloseOnEsc()) skip()
    }
}
