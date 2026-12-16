package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.DlcClientRuntime
import com.cozooo.dlc_manager.client.core.DlcMessageAdapter
import com.cozooo.dlc_manager.client.update.DlcUpdateRowPlanner.normalizeVersion
import com.cozooo.dlc_manager.client.update.DlcUpdateService.UpdateCheckResult
import com.cozooo.dlc_manager.platform.DlcTextCompat
import com.sighs.apricityui.init.Element
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component

abstract class DlcUpdatePageScreen(page: DlcUiPage, parent: Screen?, title: Component) : DlcPageScreen(page, parent, title) {
    protected constructor(parent: Screen?, title: Component) : this(DlcUiPage.PAGE, parent, title)
    protected fun renderExecution(status: () -> String?, baseVersion: String, currentVersion: String,
                                  fraction: () -> Double = { -1.0 }) {
        renderExecution(status, "dlc_manager.update.base", baseVersion, "dlc_manager.update.current", currentVersion, fraction)
    }

    protected fun renderExecution(
        status: () -> String?,
        firstKey: String,
        firstVersion: String,
        secondKey: String?,
        secondVersion: String?,
        fraction: () -> Double = { -1.0 },
    ) {
        content.parentElement.setAttribute("class", "page-shell update-page update-running-page")
        content.setAttribute("class", "update-running-content")
        val execution = node(content, "section", "update-execution")
        text(execution, tr("dlc_manager.update.execution_label"), "update-execution-label")
        val message = live(execution, { status()?.takeIf { it.isNotBlank() } ?: tr("dlc_manager.update.applying") }, "update-execution-status")
        message.setAttribute("role", "status")
        message.setAttribute("aria-live", "polite")
        progress(execution) { fraction() }
        text(execution, tr("dlc_manager.update.execution_hint"), "update-execution-hint")
        val versions = node(execution, "div", "update-execution-versions")
        text(versions, tr(firstKey, firstVersion), "update-version")
        if (!secondKey.isNullOrBlank()) {
            text(versions, tr(secondKey, secondVersion.orEmpty()), "update-version")
        }
    }

    protected fun updateSection(baseVersion: String?, currentVersion: String?): Element {
        return updateSection("dlc_manager.update.base", baseVersion, "dlc_manager.update.current", currentVersion)
    }

    protected fun updateSection(
        firstKey: String,
        firstVersion: String?,
        secondKey: String?,
        secondVersion: String?,
    ): Element {
        content.parentElement.setAttribute("class", "page-shell update-page")
        content.setAttribute("class", "update-content")
        val panel = node(content, "section", "update-panel")
        val versions = node(panel, "div", "update-versions")
        text(versions, tr(firstKey, firstVersion.orEmpty()), "update-version")
        if (!secondKey.isNullOrBlank()) {
            text(versions, tr(secondKey, secondVersion.orEmpty()), "update-version")
        }
        return panel
    }
}

abstract class DlcUpdateApplyScreen(
    page: DlcUiPage,
    parent: Screen?,
    titleKey: String,
    protected val result: UpdateCheckResult,
    private val forceMissing: Boolean,
) : DlcUpdatePageScreen(page, parent, DlcTextCompat.translatable(titleKey)) {
    private data class Progress(val status: String?, val fraction: Float)
    private val progress = MutableStateFlow<Progress?>(null)

    override fun shouldCloseOnEsc() = progress.value == null

    protected fun confirmPacks() {
        if (progress.value != null) return
        DlcUpdatePackGuard.confirmBeforeUpdate(this, result.updates) { check, uninstall ->
            if (!progress.compareAndSet(null, Progress("dlc_manager.update.applying", -1f))) return@confirmBeforeUpdate
            refreshPage()
            DlcClientRuntime.clientTasks.launch {
                val outcome = updateIO {
                    applyClientUpdates(result.updates, check, uninstall, result, forceMissing) { status, fraction ->
                        progress.value = Progress(status, fraction)
                    }
                }
                val client = Minecraft.getInstance()
                progress.value = null
                if (client.screen === this@DlcUpdateApplyScreen) client.setScreen(outcome.resultScreen(pageParent))
            }
        }
    }

    final override fun buildPage() {
        val current = result.current
        val base = if (forceMissing) current?.base?.ifBlank { null } ?: "1.0.0" else normalizeVersion(current?.base)
        val dlc = current?.dlc?.takeIf { it.isNotBlank() }?.let { if (forceMissing) it else normalizeVersion(it) }
        if (progress.value == null) {
            buildPrompt(base, dlc)
            return
        }
        val firstKey = when {
            dlc != null -> "dlc_manager.update.base"
            forceMissing -> "dlc_manager.update.current_version_single"
            else -> "dlc_manager.update.version"
        }
        renderExecution(
            { DlcMessageAdapter.toProgressText(progress.value?.status) },
            firstKey, base,
            if (dlc == null) null else "dlc_manager.update.current", dlc,
        ) { if (forceMissing) -1.0 else progress.value?.fraction?.toDouble() ?: -1.0 }
    }

    protected abstract fun buildPrompt(base: String, dlc: String?)
}
