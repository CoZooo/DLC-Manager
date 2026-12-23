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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.ButtonVariant
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.DlcTextField
import com.cozooo.dlc_manager.ui.components.DlcToolbar
import java.util.prefs.Preferences

@Stable
class ServerConnectionTab(
    val store: ServerConnectionStore,
) {
    private val prefs: Preferences = Preferences.userNodeForPackage(ServerConnectionTab::class.java)
    private var loadingState = true

    var name by mutableStateOf("Server")
        private set
    var host by mutableStateOf("127.0.0.1")
        private set
    var port by mutableStateOf("25565")
        private set
    var password by mutableStateOf("")
        private set

    init {
        name = prefs.get(PREF_NAME, "")
        host = prefs.get(PREF_HOST, "127.0.0.1")
        port = prefs.get(PREF_PORT, "25565")
        password = prefs.get(PREF_PASSWORD, "")
        loadingState = false
    }

    fun updateName(value: String) {
        name = value
        save()
    }

    fun updateHost(value: String) {
        host = value
        save()
    }

    fun updatePort(value: String) {
        port = value
        save()
    }

    fun updatePassword(value: String) {
        password = value
        save()
    }

    fun connectCurrent() {
        val trimmedHost = host.trim()
        val parsedPort = port.trim().toIntOrNull()?.takeIf { it > 0 } ?: 25565
        save()
        store.connectAsync(trimmedHost, parsedPort, password, timeoutMs = 10000)
    }

    fun disconnect() {
        store.disconnect()
    }

    private fun save() {
        if (loadingState) return
        runCatching {
            prefs.put(PREF_NAME, name)
            prefs.put(PREF_HOST, host)
            prefs.put(PREF_PORT, port)
            prefs.put(PREF_PASSWORD, password)
            prefs.flush()
        }
    }

    companion object {
        private const val PREF_NAME = "remote.server.name"
        private const val PREF_HOST = "remote.server.host"
        private const val PREF_PORT = "remote.server.port"
        private const val PREF_PASSWORD = "remote.server.password"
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
                .background(DlcColors.Panel, RoundedCornerShape(8.dp))
                .border(BorderStroke(1.dp, DlcColors.Border), RoundedCornerShape(8.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(tr("dlc_manager.server.server_info"), style = LocalDlcTextStyles.current.title)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = serverInfo.ifBlank { tr("dlc_manager.status.disconnected") },
                    style = LocalDlcTextStyles.current.muted,
                )
            }
        }
    }
}
