package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.server.DlcServerEntry
import com.sighs.apricityui.event.KeyEvent
import com.sighs.apricityui.init.Element
import net.minecraft.client.gui.screens.Screen

class DlcServerRconConsoleScreen(
    parent: Screen?,
    entry: DlcServerEntry?,
    port: Int,
    password: String?,
) : DlcRconPageScreen(DlcUiPage.SERVER_RCON_CONSOLE, parent, "dlc_manager.server.rcon_console", entry, port, password) {
    private val lines = mutableListOf<String>()
    private var commandField: Element? = null
    private lateinit var output: Element
    private var renderedLines = 0
    private var scrollToEnd = false

    private fun sendCommand() {
        val field = commandField ?: return
        val command = field.getValue().take(256).trim()
        if (command.isEmpty()) return
        field.setValue("")
        lines += "> $command"
        execute(command) { reply ->
            if (reply.isBlank()) lines += tr("dlc_manager.server.rcon_response", "")
            else lines += reply.replace("\r\n", "\n").trimEnd('\n').split('\n')
        }
    }

    override fun buildPage() {
        content.setAttribute("class", "console-content")
        output = node(content, "div", "console-output")
        renderedLines = 0
        val command = node(content, "div", "console-command")
        commandField = input(command, tr("dlc_manager.server.rcon_command"), commandField?.getValue(), "text") {}.apply {
            setAttribute("maxlength", "256")
            addEventListener("keydown") { event ->
                if (event is KeyEvent && event.key == "Enter") {
                    event.preventDefault()
                    sendCommand()
                }
            }
        }
        action(command, tr("dlc_manager.server.rcon_send"), ::sendCommand).getElement().setAttribute("class", "button primary")
    }

    override fun updatePage() {
        if (scrollToEnd) {
            DlcUiScroll.scrollToEnd(output)
            scrollToEnd = false
        }
        if (renderedLines == lines.size) return
        scrollToEnd = renderedLines == 0 || DlcUiScroll.isAtEnd(output, 24.0)
        while (renderedLines < lines.size) text(output, lines[renderedLines++], "console-line")
    }
}
