package com.cozooo.dlc_manager.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.AuthorModeIcon
import com.cozooo.dlc_manager.ui.components.ButtonVariant
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.DlcSettingsButton
import com.cozooo.dlc_manager.ui.components.LocalModeIcon
import com.cozooo.dlc_manager.ui.components.ServerModeIcon

@Composable
internal fun OriginalHomeScreen(controller: AppController) {
    BoxWithConstraints(Modifier.fillMaxSize().background(DlcColors.Bg)) {
        val compact = maxHeight < 590.dp
        OriginalWorkspaceList(controller, compact)
    }
}

@Composable
private fun OriginalWorkspaceList(controller: AppController, compact: Boolean) {
    Column(
        modifier = Modifier.fillMaxSize().padding(
            horizontal = if (compact) 20.dp else 28.dp,
            vertical = if (compact) 16.dp else 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 18.dp),
    ) {
        if (!compact) {
            DlcSettingsButton(controller::openManagerSettings, Modifier.align(Alignment.End))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(tr("dlc_manager.home.title"), style = LocalDlcTextStyles.current.hero)
                Text(tr("dlc_manager.home.subtitle"), style = LocalDlcTextStyles.current.muted)
            }
            if (compact) DlcSettingsButton(controller::openManagerSettings)
        }
        Column(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp),
        ) {
            ModeChoiceCard(
                title = tr("dlc_manager.home.local_title"),
                description = tr("dlc_manager.home.local_desc"),
                actionText = tr("dlc_manager.home.enter_local"),
                icon = { LocalModeIcon() },
                onEnter = controller::showLocalWorkspace,
                modifier = Modifier.weight(1f),
            )
            ModeChoiceCard(
                title = tr("dlc_manager.home.remote_title"),
                description = tr("dlc_manager.home.remote_desc"),
                actionText = tr("dlc_manager.home.enter_remote"),
                icon = { ServerModeIcon() },
                onEnter = controller::showRemoteWorkspace,
                modifier = Modifier.weight(1f),
            )
            ModeChoiceCard(
                title = tr("dlc_manager.home.author_title"),
                description = tr("dlc_manager.home.author_desc"),
                actionText = tr("dlc_manager.home.enter_author"),
                icon = { AuthorModeIcon() },
                onEnter = controller::showAuthorWorkspace,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

private val ModeCardShape = RoundedCornerShape(8.dp)

@Composable
private fun ModeChoiceCard(
    title: String,
    description: String,
    actionText: String,
    icon: @Composable () -> Unit,
    onEnter: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val borderColor = if (hovered) DlcColors.BorderStrong else DlcColors.Border
    val bgColor = if (hovered) DlcColors.RowHover else DlcColors.Panel
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(bgColor, ModeCardShape)
            .border(BorderStroke(1.dp, borderColor), ModeCardShape)
            .hoverable(interactionSource)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        icon()
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = title,
                style = LocalDlcTextStyles.current.title,
            )
            Text(
                text = description,
                style = LocalDlcTextStyles.current.muted,
            )
        }
        DlcButton(
            text = actionText,
            variant = ButtonVariant.PRIMARY,
            onClick = onEnter,
            modifier = Modifier.width(180.dp).height(64.dp),
        )
    }
}
