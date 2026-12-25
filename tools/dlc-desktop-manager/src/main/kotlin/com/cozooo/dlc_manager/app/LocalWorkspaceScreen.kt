package com.cozooo.dlc_manager.app

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.local.LocalDlcManagementTabView
import com.cozooo.dlc_manager.local.LocalPackTabView
import com.cozooo.dlc_manager.local.LocalPresetTabView
import com.cozooo.dlc_manager.local.LocalRemoteDownloadTabView
import com.cozooo.dlc_manager.local.LocalUpdateTabView
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.DlcMotion
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.ButtonVariant
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.DlcSettingsButton
import com.cozooo.dlc_manager.ui.components.DlcTabStrip
import com.cozooo.dlc_manager.ui.components.DlcToolbar

@Composable
fun WorkspaceHeader(
    title: String,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    extraRight: (@Composable RowScope.() -> Unit)? = null,
) {
    DlcToolbar {
        DlcButton(
            text = tr("dlc_manager.workspace.back"),
            variant = ButtonVariant.PRIMARY,
            onClick = onBack,
        )
        Text(title, style = LocalDlcTextStyles.current.title)
        Spacer(Modifier.weight(1f))
        extraRight?.invoke(this)
        DlcSettingsButton(onClick = onOpenSettings)
    }
}

@Composable
fun LocalWorkspaceScreen(controller: AppController) {
    Column(modifier = Modifier.fillMaxSize().background(DlcColors.Bg)) {
        if (controller.launcher.originalLayout) WorkspaceHeader(
            title = tr("dlc_manager.workspace.local_title"),
            onBack = controller::showHome,
            onOpenSettings = controller::openManagerSettings,
        )
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(DlcColors.PanelMuted)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(tr("dlc_manager.local.game_dir"), style = LocalDlcTextStyles.current.bodyStrong)
                Text(
                    text = if (controller.localGameDirSelected) controller.localGameDirText else tr("dlc_manager.local.no_game_dir"),
                    style = LocalDlcTextStyles.current.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (controller.localGameDirSelected && controller.localNoticeVisible) {
                    DlcButton(
                        text = tr("dlc_manager.notice"),
                        onClick = controller::forceShowLocalNotice,
                    )
                }
                DlcButton(
                    text = tr("dlc_manager.local.config"),
                    enabled = controller.localGameDirSelected,
                    onClick = controller::openLocalConfigOverlay,
                )
                DlcButton(
                    text = tr("dlc_manager.local.choose_game_dir"),
                    variant = ButtonVariant.PRIMARY,
                    onClick = controller::chooseLocalGameDirectory,
                )
            }
            HorizontalDivider(color = DlcColors.Border)
        }
        if (controller.localGameDirSelected) {
            LocalWorkspaceTabs(controller)
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(tr("dlc_manager.status.select_game_dir"), style = LocalDlcTextStyles.current.muted)
            }
        }
    }
}

@Composable
private fun LocalWorkspaceTabs(controller: AppController) {
    Column(Modifier.fillMaxSize()) {
        DlcTabStrip(
            tabs = LocalTab.entries,
            selected = controller.localTab,
            label = { I18n.tr(it.labelKey) },
            onSelect = { controller.selectLocalTab(it) },
        )
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            Crossfade(
                targetState = controller.localTab,
                animationSpec = tween(150, easing = DlcMotion.StandardEasing),
                label = "localTabContent",
            ) { tab ->
                when (tab) {
                    LocalTab.DLC -> LocalDlcManagementTabView(controller.localDlcTab)
                    LocalTab.REMOTE -> LocalRemoteDownloadTabView(controller.localRemoteTab)
                    LocalTab.PRESET -> LocalPresetTabView(controller.localPresetTab)
                    LocalTab.PACK -> LocalPackTabView(controller.localPackTab)
                    LocalTab.UPDATE -> LocalUpdateTabView(controller.localUpdateTab)
                }
            }
        }
    }
}
