package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.core.DlcMessageAdapter
import com.cozooo.dlc_manager.platform.DlcTextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import net.minecraft.client.gui.screens.Screen

class DlcPendingUpdateScreen(parent: Screen?) : DlcPageScreen(DlcUiPage.UPDATE_RESULT, parent, DlcTextCompat.translatable("dlc_manager.update.title")) {
    private val status = MutableStateFlow("dlc_manager.update.pending_applying")

    fun setStatus(value: String) { status.value = value }

    override fun buildPage() {
        live(content, { DlcMessageAdapter.toProgressText(status.value) }, "page-description")
    }

    override fun shouldCloseOnEsc(): Boolean = false
    override fun onClose() { }
}
