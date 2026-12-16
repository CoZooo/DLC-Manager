package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.server.DlcServerEntry
import com.sighs.apricityui.init.Element
import kotlinx.coroutines.Job
import net.minecraft.client.gui.screens.Screen

class DlcServerRconPlayersScreen(
    parent: Screen?,
    entry: DlcServerEntry?,
    port: Int,
    password: String?,
) : DlcRconPageScreen(DlcUiPage.SERVER_RCON_PLAYERS, parent, "dlc_manager.server.rcon_players", entry, port, password) {
    private var players = emptyList<String>()
    private var selected: String? = null
    private var selection: Element? = null
    private val commands = mutableListOf<DlcUiButton>()
    private var refresh: Job? = null
    private var message = ""

    private fun refreshPlayers() {
        refresh?.cancel()
        refresh = execute("list", 8000, failed = {
            message = tr("dlc_manager.server.rcon_connect_failed")
            serverNotification("dlc_manager.server.rcon_connect_failed")
        }) { response ->
            message = ""
            players = response.substringAfter(':', "").splitToSequence(',')
                .map(String::trim).filter(String::isNotEmpty).toList()
            selected = null
            refreshPage()
        }
    }

    override fun buildPage() {
        if (refresh == null) refreshPlayers()
        action(toolbar, tr("dlc_manager.server.rcon_refresh"), ::refreshPlayers)
        commands.clear()
        selection = null
        for (command in listOf("op", "deop", "kick", "ban")) {
            commands += action(footer, tr("dlc_manager.server.rcon_$command")) {
                val player = selected ?: return@action
                execute("$command $player") { refreshPlayers() }
            }.apply {
                setEnabled(selected != null)
                if (command == "kick" || command == "ban") getElement().setAttribute("class", "button danger")
            }
        }
        for (player in players) {
            val line = row(content, player, "")
            line.setAttribute("role", "option")
            line.highlight(player == selected)
            if (player == selected) selection = line
            line.addEventListener("click") {
                selection?.highlight(false)
                selected = player
                selection = line
                line.highlight(true)
                commands.forEach { it.setEnabled(true) }
            }
        }
        if (players.isEmpty()) text(content, tr("dlc_manager.ui.no_players"), "empty-state")
    }

    private fun Element.highlight(selected: Boolean) {
        setAttribute("class", "page-row server-row" + if (selected) " selected" else "")
        setAttribute("aria-selected", selected.toString())
    }

    override fun updatePage() = status(message)

    override fun removed() {
        refresh = null
        super.removed()
    }
}
