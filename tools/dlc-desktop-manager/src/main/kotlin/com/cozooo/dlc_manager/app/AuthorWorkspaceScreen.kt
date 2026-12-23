package com.cozooo.dlc_manager.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.cozooo.dlc_manager.author.AuthorToolsView
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.ui.components.DlcTabStrip

@Composable
fun AuthorWorkspaceScreen(
    controller: AppController,
    active: Boolean = true,
    overlayActive: Boolean = controller.activeOverlay != ActiveOverlay.None ||
        controller.modalController.isVisibleOrAnimating ||
        controller.requiredInstaller.isBlocking,
) {
    Column(modifier = Modifier.fillMaxSize().background(DlcColors.Bg)) {
        WorkspaceHeader(
            title = tr("dlc_manager.home.author_title"),
            onBack = controller::showHome,
            onOpenSettings = controller::openManagerSettings,
        )
        DlcTabStrip(
            tabs = AuthorTab.entries,
            selected = controller.authorTab,
            label = { I18n.tr(it.labelKey) },
            onSelect = controller::selectAuthorTab,
        )
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (controller.authorTab) {
                AuthorTab.DC_EDITOR -> AuthorToolsView(
                    controller = controller.authorTools,
                    hidden = !active || overlayActive,
                )
            }
        }
    }
}
