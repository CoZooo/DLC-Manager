package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.update.DlcUpdateService.UpdateCheckResult
import net.minecraft.client.gui.screens.Screen

class DlcUpdateMissingScreen(
    parent: Screen?,
    result: UpdateCheckResult,
    private val missingPaths: List<String?>,
) : DlcUpdateApplyScreen(DlcUiPage.UPDATE_MISSING, parent, "dlc_manager.update.missing_title", result, forceMissing = true) {
    override fun buildPrompt(base: String, dlc: String?) {
        text(content, "", "page-description")
        val list = section("", tr("dlc_manager.update.missing_desc"))
        for (path in missingPaths) row(list, path, "")
        action(footer, tr("dlc_manager.update.cancel"), ::onClose)
        action(footer, tr("dlc_manager.update.force"), ::confirmPacks).getElement().setAttribute("class", "button primary")
    }
}
