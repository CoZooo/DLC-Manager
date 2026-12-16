package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.server.DlcServerConnection
import com.cozooo.dlc_manager.client.server.DlcServerEntry
import com.cozooo.dlc_manager.client.server.DlcServerList
import com.cozooo.dlc_manager.platform.DlcTextCompat
import com.cozooo.dlc_manager.server.DlcRconClient
import com.sighs.apricityui.init.Element
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen

class DlcServerRconScreen(
    parent: Screen?,
    private val entry: DlcServerEntry?,
) : DlcPageScreen(DlcUiPage.SERVER_RCON, parent, DlcTextCompat.translatable("dlc_manager.server.rcon_title")) {
    private sealed interface State {
        data object Ready : State
        data object Connecting : State
        class Connected(val port: Int, val password: String) : State
    }

    private var state: State = State.Ready
    private var port = (entry?.rconPort?.takeIf { it > 0 } ?: 25575).toString()
    private var password = entry?.rconPassword.orEmpty().take(256)
    private var portEdited = false
    private var portInput: Element? = null
    private var connectButton: DlcUiButton? = null
    private var info: Job? = null
    private var autoConnectAttempted = false
    private var message: String? = null

    override fun buildPage() {
        val body = node(content, "div", "page-dialog")
        text(body, tr("dlc_manager.server.rcon_host") + "  " + entry?.host.orEmpty(), "page-description")
        live(body, { message }, "page-message")
        val session = state as? State.Connected
        if (session != null) {
            fun tool(key: String, screen: () -> Screen) {
                val label = tr("dlc_manager.server.rcon_$key")
                action(row(body, label, ""), label) { Minecraft.getInstance().setScreen(screen()) }
            }
            tool("players") { DlcServerRconPlayersScreen(this, entry, session.port, session.password) }
            tool("console") { DlcServerRconConsoleScreen(this, entry, session.port, session.password) }
            tool("common") { DlcServerRconQuickScreen(this, entry, session.port, session.password) }
            return
        }
        portInput = input(body, tr("dlc_manager.server.rcon_port"), port, "text") {
            portEdited = true
            port = it.take(16)
        }.apply { setAttribute("maxlength", "16") }
        input(body, tr("dlc_manager.server.rcon_password"), password, "password") {
            password = it.take(256)
        }.setAttribute("maxlength", "256")
        connectButton = action(footer, tr("dlc_manager.server.rcon_connect"), ::connect).apply {
            getElement().setAttribute("class", "button primary")
            setEnabled(state == State.Ready)
        }
        if (info == null) loadInfo()
        if (!autoConnectAttempted && password.isNotBlank()) {
            autoConnectAttempted = true
            connect()
        }
    }

    private fun loadInfo() {
        info = pageTasks.launch {
            val result = serverRequest { DlcServerConnection.fetchRconInfo(entry, 8000) }
            if (result != null && !portEdited && state !is State.Connected) {
                port = result.port.toString()
                portInput?.setValue(port)
            }
            if (message == null) {
                message = when {
                    result?.enabled != true -> tr("dlc_manager.server.rcon_disabled")
                    !result.passwordSet -> tr("dlc_manager.server.rcon_password_missing")
                    else -> tr("dlc_manager.server.rcon_disconnected")
                }
            }
        }
    }

    private fun connect() {
        val server = entry ?: return
        val host = server.host?.takeIf(String::isNotBlank) ?: return
        if (state != State.Ready) return
        val number = (portInput?.getValue() ?: port).take(16).trim().toIntOrNull()?.takeIf { it in 1..65535 } ?: 25575
        val secret = password
        state = State.Connecting
        connectButton?.setEnabled(false)
        pageTasks.launch {
            val response = serverRequest { DlcRconClient.execute(host, number, secret, "list", 8000) }
            if (response == null) {
                state = State.Ready
                connectButton?.setEnabled(true)
                message = tr("dlc_manager.server.rcon_connect_failed")
                serverNotification("dlc_manager.server.rcon_connect_failed")
                return@launch
            }
            state = State.Connected(number, secret)
            message = tr("dlc_manager.server.rcon_connected")
            server.rconPort = number
            server.rconPassword = secret
            DlcServerList.rememberRcon(server)
            refreshPage()
        }
    }

    override fun removed() {
        info = null
        if (state == State.Connecting) state = State.Ready
        super.removed()
    }
}

abstract class DlcRconPageScreen(
    page: DlcUiPage,
    parent: Screen?,
    titleKey: String,
    private val entry: DlcServerEntry?,
    private val port: Int,
    password: String?,
) : DlcPageScreen(page, parent, DlcTextCompat.translatable(titleKey)) {
    private val password = password.orEmpty()

    protected fun execute(
        command: String,
        timeout: Int = 15000,
        failed: () -> Unit = { serverNotification("dlc_manager.server.rcon_exec_failed") },
        success: (String) -> Unit,
    ) = pageTasks.launch {
        val reply = serverRequest { DlcRconClient.execute(entry?.host.orEmpty(), port, password, command, timeout) }
        if (reply == null) failed() else success(reply)
    }
}
