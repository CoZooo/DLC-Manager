package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.server.DlcServerCache
import com.cozooo.dlc_manager.client.server.DlcServerEntry
import com.cozooo.dlc_manager.client.server.DlcServerList
import com.cozooo.dlc_manager.platform.DlcTextCompat
import kotlinx.coroutines.launch
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen

class DlcServerPasswordScreen(
    parent: Screen?,
    private val entry: DlcServerEntry,
    private val autoConnect: Boolean,
    private val openServerManagerOnSuccess: Boolean = false,
) : DlcPageScreen(DlcUiPage.SERVER_PASSWORD, parent, DlcTextCompat.translatable("dlc_manager.server.password_title")) {
    private var port = entry.port.toString()
    private var password = entry.password.orEmpty().take(32)
    private var connecting = false
    private var autoConnectAttempted = false
    private lateinit var connectButton: DlcUiButton

    private fun startConnect() {
        if (connecting) return
        val number = if (port.isBlank()) entry.port else port.trim().toIntOrNull()
        if (number == null || number !in 1..65535) {
            serverNotification("dlc_manager.server.port_invalid")
            return
        }
        connecting = true
        entry.port = number
        entry.password = password.trim()
        connectButton.setEnabled(false)
        pageTasks.launch {
            val info = entry.fetchInfo()
            connecting = false
            connectButton.setEnabled(true)
            if (info == null) {
                serverNotification("dlc_manager.server.connect_failed")
                return@launch
            }
            DlcServerList.rememberConnection(entry)
            DlcServerCache.put(entry.getKey(), info)
            val next = if (openServerManagerOnSuccess) {
                DlcServerManagerScreen(pageParent, entry, info, openedFromIngame = true)
            } else DlcServerScreen(pageParent, entry, info)
            Minecraft.getInstance().setScreen(next)
        }
    }

    override fun buildPage() {
        val form = node(content, "div", "page-dialog")
        text(form, tr("dlc_manager.server.address", entry.host.orEmpty()), "page-description")
        input(form, tr("dlc_manager.server.port"), port, "text") { port = it }.setAttribute("inputmode", "numeric")
        input(form, tr("dlc_manager.server.password"), password, "password") { password = it.take(32) }
            .setAttribute("maxlength", "32")
        connectButton = action(footer, tr("dlc_manager.server.connect"), ::startConnect).apply {
            getElement().setAttribute("class", "button primary")
            setEnabled(!connecting)
        }
        if (autoConnect && !autoConnectAttempted && password.isNotBlank()) {
            autoConnectAttempted = true
            startConnect()
        }
    }

    override fun updatePage() = status(if (connecting) tr("dlc_manager.server.connecting") else "")
    override fun shouldCloseOnEsc() = !connecting

    override fun removed() {
        connecting = false
        super.removed()
    }
}
