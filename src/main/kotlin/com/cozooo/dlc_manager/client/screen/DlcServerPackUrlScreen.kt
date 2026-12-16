package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.server.DlcServerConnection
import com.cozooo.dlc_manager.client.server.DlcServerEntry
import net.minecraft.client.Minecraft

class DlcServerPackUrlScreen(
    private val parent: DlcServerPackManagerScreen,
    private val entry: DlcServerEntry,
) : DlcUrlPageScreen<Boolean>(DlcUiPage.SERVER_PACK_URL, parent, "dlc_manager.pack", showProgress = false) {
    override fun fetch(url: String) = DlcServerConnection.importPackPackageFromUrl(entry, 8000, url, null)

    override fun onDownloaded(result: Boolean) {
        if (!result) return fail(tr("dlc_manager.pack.import_failed", "download failed"))
        Minecraft.getInstance().setScreen(parent)
        parent.refresh()
    }
}
