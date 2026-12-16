package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.platform.DlcTextCompat
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen

class DlcUpdateChangelogScreen(
    parent: Screen?,
    private val changelog: String,
    private val onDone: () -> Unit,
) : DlcPageScreen(DlcUiPage.UPDATE_CHANGELOG, parent, DlcTextCompat.translatable("dlc_manager.update.changelog_title")) {
    override fun buildPage() {
        markdown(node(content, "div", "page-prose"), changelog)
        primary(tr("dlc_manager.update.changelog_button")) { onClose() }
    }

    override fun onClose() {
        onDone()
        if (Minecraft.getInstance().screen === this) super.onClose()
    }
}
