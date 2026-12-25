package com.cozooo.dlc_manager.server

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.platform.DesktopConfig
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.ButtonVariant
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.DlcTextField
import com.cozooo.dlc_manager.ui.components.DlcToolbar

@Stable
class ServerConnectionTab internal constructor(
    val store: ServerConnectionStore,
    private val config: DesktopConfig = DesktopConfig(),
) {
    var name by mutableStateOf("")
        private set
    var host by mutableStateOf("127.0.0.1")
        private set
    var port by mutableStateOf("25565")
        private set
    var password by mutableStateOf("")
        private set
    var saveFailed by mutableStateOf(false)
        private set

    init {
        runCatching { config.read() }.onSuccess {
            name = it.getString("server", "name").orEmpty()
            host = it.getString("server", "host") ?: host
            port = it.get("server", "port")?.asInt()?.toString() ?: port
        }.onFailure { saveFailed = true }
    }

    fun updateName(value: String) {
        name = value
    }

    fun updateHost(value: String) {
        host = value
    }

    fun updatePort(value: String) {
        port = value
    }

    fun updatePassword(value: String) {
        password = value
    }

    fun connectCurrent() {
        val trimmedHost = host.trim()
        val parsedPort = port.trim().toIntOrNull()?.takeIf { it in 1..65535 } ?: 25565
        saveFailed = runCatching {
            config.update {
                set("server", "name", name)
                set("server", "host", trimmedHost)
                set("server", "port", parsedPort)
            }
        }.isFailure
        store.connectAsync(trimmedHost, parsedPort, password, timeoutMs = 10000)
    }

    fun disconnect() {
        store.disconnect()
    }

}

@Composable
fun ServerConnectionTabView(tab: ServerConnectionTab) {
    val connected by tab.store.connected.collectAsState()
    val state by tab.store.connectionState.collectAsState()
    val serverInfo by tab.store.serverInfoText.collectAsState()

    Column(modifier = Modifier.fillMaxSize().background(DlcColors.Bg)) {
        DlcToolbar {
            Text(tr("dlc_manager.server.name"), style = LocalDlcTextStyles.current.bodyStrong)
            DlcTextField(
                value = tab.name,
                onValueChange = tab::updateName,
                placeholder = tr("dlc_manager.server.name"),
                modifier = Modifier.widthIn(min = 120.dp, max = 220.dp).weight(1f, fill = false),
            )
            Text(tr("dlc_manager.server.host"), style = LocalDlcTextStyles.current.bodyStrong)
            DlcTextField(
                value = tab.host,
                onValueChange = tab::updateHost,
                placeholder = "127.0.0.1",
                modifier = Modifier.widthIn(min = 160.dp, max = 280.dp).weight(1f, fill = false),
            )
            Text(tr("dlc_manager.server.port"), style = LocalDlcTextStyles.current.bodyStrong)
            DlcTextField(
                value = tab.port,
                onValueChange = tab::updatePort,
                placeholder = "25565",
                modifier = Modifier.width(88.dp),
            )
        }
        DlcToolbar {
            Text(tr("dlc_manager.server.password"), style = LocalDlcTextStyles.current.bodyStrong)
            DlcTextField(
                value = tab.password,
                onValueChange = tab::updatePassword,
                placeholder = tr("dlc_manager.server.password"),
                isPassword = true,
                modifier = Modifier.widthIn(min = 200.dp, max = 360.dp).weight(1f, fill = false),
            )
            Spacer(Modifier.weight(1f))
            DlcButton(
                text = tr("dlc_manager.server.connect"),
                variant = ButtonVariant.PRIMARY,
                enabled = state != ServerConnectionState.CONNECTING,
                onClick = tab::connectCurrent,
            )
            DlcButton(
                text = tr("dlc_manager.server.disconnect"),
                enabled = connected,
                onClick = tab::disconnect,
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
                .background(DlcColors.Panel, DlcColors.shapes.panel)
                .border(BorderStroke(1.dp, DlcColors.Border), DlcColors.shapes.panel)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(tr("dlc_manager.server.server_info"), style = LocalDlcTextStyles.current.title)
            if (tab.saveFailed) Text(tr("dlc_manager.launcher.library_error"), color = DlcColors.Error)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = serverInfo.ifBlank { tr("dlc_manager.status.disconnected") },
                    style = LocalDlcTextStyles.current.muted,
                )
            }
        }
    }
}
