package com.cozooo.dlc_manager.app

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.server.ServerConnectionState
import com.cozooo.dlc_manager.server.ServerConnectionTabView
import com.cozooo.dlc_manager.server.ServerDlcManagementTabView
import com.cozooo.dlc_manager.server.ServerDownloadTabView
import com.cozooo.dlc_manager.server.ServerFileManagerTabView
import com.cozooo.dlc_manager.server.ServerPackTabView
import com.cozooo.dlc_manager.server.ServerPresetTabView
import com.cozooo.dlc_manager.server.ServerSyncTabView
import com.cozooo.dlc_manager.server.ServerUpdateTabView
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.DlcMotion
import com.cozooo.dlc_manager.ui.components.ChipTone
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.DlcStatusChip
import com.cozooo.dlc_manager.ui.components.DlcTabStrip

@Composable
internal fun RemoteStatus(controller: AppController) {
    val connState by controller.serverStore.connectionState.collectAsState()
    val connStatusText by controller.serverStore.statusText.collectAsState()
    val chipTone = when (connState) {
        ServerConnectionState.CONNECTED -> ChipTone.OK
        ServerConnectionState.CONNECTING -> ChipTone.WARN
        ServerConnectionState.FAILED -> ChipTone.ERROR
        ServerConnectionState.DISCONNECTED -> ChipTone.NEUTRAL
    }

    DlcStatusChip(text = connStatusText, tone = chipTone, modifier = Modifier.widthIn(max = 220.dp))
}

@Composable
fun RemoteWorkspaceScreen(controller: AppController) {
    val connState by controller.serverStore.connectionState.collectAsState()
    val connected = connState == ServerConnectionState.CONNECTED
    Column(modifier = Modifier.fillMaxSize().background(DlcColors.Bg)) {
        if (controller.launcher.originalLayout) WorkspaceHeader(
            title = tr("dlc_manager.workspace.remote_title"),
            onBack = controller::showHome,
            onOpenSettings = controller::openManagerSettings,
            extraRight = {
                RemoteStatus(controller)
            },
        )
        DlcTabStrip(
            tabs = RemoteTab.entries,
            selected = controller.remoteTab,
            label = { I18n.tr(it.labelKey) },
            onSelect = { controller.selectRemoteTab(it) },
            trailing = {
                DlcButton(
                    text = tr("dlc_manager.notice"),
                    enabled = connected,
                    onClick = controller::showServerNoticeOverlay,
                )
                DlcButton(
                    text = tr("dlc_manager.config"),
                    enabled = connected,
                    onClick = controller::showServerConfigOverlay,
                )
            },
        )
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            Crossfade(
                targetState = controller.remoteTab,
                animationSpec = tween(150, easing = DlcMotion.StandardEasing),
                label = "remoteTabContent",
            ) { tab ->
                when (tab) {
                    RemoteTab.CONNECTION -> ServerConnectionTabView(controller.serverConnectionTab)
                    RemoteTab.DLC -> ServerDlcManagementTabView(controller.serverDlcTab)
                    RemoteTab.DOWNLOAD -> ServerDownloadTabView(controller.serverDownloadTab)
                    RemoteTab.PRESET -> ServerPresetTabView(controller.serverPresetTab)
                    RemoteTab.PACK -> ServerPackTabView(controller.serverPackTab)
                    RemoteTab.UPDATE -> ServerUpdateTabView(controller.serverUpdateTab)
                    RemoteTab.FILES -> ServerFileManagerTabView(controller.serverFileManagerTab)
                    RemoteTab.SYNC -> ServerSyncTabView(controller.serverSyncTab)
                }
            }
        }
    }
}
