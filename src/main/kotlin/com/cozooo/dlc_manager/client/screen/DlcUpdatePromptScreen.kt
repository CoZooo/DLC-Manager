package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.update.DlcUpdateManifest
import com.cozooo.dlc_manager.client.update.DlcUpdateRowPlanner.normalizeVersion
import com.cozooo.dlc_manager.client.update.DlcUpdateService
import com.cozooo.dlc_manager.client.update.DlcUpdateService.UpdateCheckResult
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen

class DlcUpdatePromptScreen(
    parent: Screen?,
    result: UpdateCheckResult,
    private val allowSkipThisUpdate: Boolean = false,
) : DlcUpdateApplyScreen(DlcUiPage.UPDATE_PROMPT, parent, "dlc_manager.update.title", result, forceMissing = false) {
    private val forceUpdate = result.updates.any { it?.manifest?.isHidden == true }

    override fun shouldCloseOnEsc() = !forceUpdate && super.shouldCloseOnEsc()

    override fun showHeaderBackButton() = false

    private fun confirmApply() {
        val client = Minecraft.getInstance()
        client.setScreen(
            DlcConfirmScreen({ accepted ->
                if (accepted) confirmPacks() else client.setScreen(this)
            }, title, DlcConfirmUtil.buildUpdateConfirmApplyMessage(), DlcConfirmUtil.confirmYes(), DlcConfirmUtil.confirmNo()),
        )
    }

    private fun DlcUpdateManifest.VersionInfo.transition(): String {
        val fromBase = normalizeVersion(base)
        val toBase = baseNew?.takeIf { it.isNotBlank() }?.trim() ?: fromBase
        val fromDlc = normalizeVersion(dlcOld)
        val toDlc = dlcNew?.takeIf { it.isNotBlank() }?.trim() ?: fromDlc
        return when {
            dlcOld.isNullOrBlank() && dlcNew.isNullOrBlank() -> if (fromBase == toBase) fromBase else "$fromBase -> $toBase"
            fromBase == toBase && fromDlc == toDlc -> "$fromBase+$fromDlc"
            fromBase == toBase -> "$fromDlc -> $toDlc"
            fromDlc == toDlc -> "$fromBase -> $toBase"
            else -> "$fromBase+$fromDlc -> $toBase+$toDlc"
        }
    }

    override fun buildPrompt(base: String, dlc: String?) {
        var targetBase = base
        var targetDlc = dlc
        for (pkg in result.updates) {
            val version = pkg?.manifest?.version ?: continue
            version.baseNew?.takeIf { it.isNotBlank() }?.let { targetBase = it.trim() }
            version.dlcNew?.takeIf { it.isNotBlank() }?.let { targetDlc = it.trim() }
        }
        val panel = if (dlc != null) {
            updateSection(
                "dlc_manager.update.base", "$base -> $targetBase",
                "dlc_manager.update.current", "$dlc -> $targetDlc",
            )
        } else {
            updateSection("dlc_manager.update.version", "$base -> $targetBase", null, null)
        }
        content.parentElement.setAttribute("class", "page-shell update-page update-prompt-page")
        text(panel, tr("dlc_manager.update.desc"), "page-description")
        val list = node(panel, "div", "update-history update-prompt-history")
        val language = DlcPlatformServices.languageCode()
        for (pkg in result.updates) {
            val manifest = pkg?.manifest ?: continue
            val part = node(list, "section", "page-section")
            text(part, manifest.version?.transition().orEmpty(), "section-title")
            val changelog = manifest.resolveChangelog(language)
            if (changelog.isNotBlank()) {
                text(part, tr("dlc_manager.update.changelog_tooltip_title"), "update-prompt-changelog-title")
                markdown(part, changelog)
            }
        }
        action(footer, tr("dlc_manager.update.apply"), ::confirmApply).getElement().setAttribute("class", "button primary")
        if (forceUpdate) return
        if (allowSkipThisUpdate) {
            action(footer, tr("dlc_manager.self_update.skip_this_update")) {
                if (result.hasUpdates()) DlcUpdateService.skipPromptForUpdate(result)
                onClose()
            }
        }
        action(footer, tr("dlc_manager.update.cancel"), ::onClose)
    }
}
