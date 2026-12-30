package com.cozooo.dlc_manager.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.author.AuthorToolsView
import com.cozooo.dlc_manager.author.update.AuthorUpdateScreen
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.LocalLanguage
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.ui.components.DlcTabStrip

@Composable
fun AuthorWorkspaceScreen(
    controller: AppController,
    active: Boolean = true,
    overlayActive: Boolean = !controller.workspaceNavigationAllowed,
) {
    Column(modifier = Modifier.fillMaxSize().background(DlcColors.Bg)) {
        val language = LocalLanguage.current
        DlcTabStrip(
            tabs = AuthorTab.entries,
            selected = controller.authorTab,
            label = { I18n.trFor(language, it.labelKey) },
            onSelect = controller::selectAuthorTab,
        )
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            // 切换标签时销毁 WebView 会丢失未保存的编辑内容。
            val editing = active && controller.authorTab == AuthorTab.DC_EDITOR
            Box(if (editing) Modifier.fillMaxSize() else Modifier.size(0.dp)) {
                AuthorToolsView(
                    controller = controller.authorTools,
                    hidden = !editing || overlayActive,
                )
            }
            if (active && controller.authorTab == AuthorTab.UPDATE_PACK) {
                AuthorUpdateScreen(controller)
            }
        }
    }
}
