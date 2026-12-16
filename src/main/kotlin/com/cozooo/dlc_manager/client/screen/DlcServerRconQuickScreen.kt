package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.rcon.DlcRconQuickCommandCatalog
import com.cozooo.dlc_manager.client.server.DlcServerEntry
import net.minecraft.client.gui.screens.Screen

class DlcServerRconQuickScreen(
    parent: Screen?,
    entry: DlcServerEntry?,
    port: Int,
    password: String?,
) : DlcRconPageScreen(DlcUiPage.SERVER_RCON_QUICK, parent, "dlc_manager.server.rcon_common", entry, port, password) {
    private var message: String? = null

    override fun buildPage() {
        var group = section("", "")
        val label = tr("dlc_manager.server.rcon_exec")
        for (item in DlcRconQuickCommandCatalog.commandItems()) {
            if (item.separator) {
                group = section(tr(item.labelKey), "")
            } else {
                action(row(group, tr(item.labelKey), item.command), label) {
                    execute(item.command) { message = tr("dlc_manager.server.rcon_response", it) }
                }
            }
        }
    }

    override fun updatePage() = status(message)
}
