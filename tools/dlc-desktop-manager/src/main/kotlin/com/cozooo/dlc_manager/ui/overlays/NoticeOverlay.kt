package com.cozooo.dlc_manager.ui.overlays

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.client.notice.DlcNoticeConfig
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.ButtonVariant
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.DlcCheckbox
import com.cozooo.dlc_manager.ui.components.DlcMarkdownText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun NoticeOverlay(
    config: DlcNoticeConfig,
    allowNeverShow: Boolean = true,
    onClosed: () -> Unit = {},
) {
    val lang by I18n.language.collectAsState()
    val title = remember(config, lang) { config.title.resolve(lang) }
    val subheadText = remember(config, lang) { config.subhead.text.resolve(lang) }
    val showSubhead = config.subhead.enabled && subheadText.isNotBlank()
    val fallback = remember(config, lang) { config.contents.resolve(lang) }
    val url = remember(config, lang) { config.getContentUrl(lang) }
    var markdown by remember(config, lang) {
        mutableStateOf(if (url.isNullOrBlank()) fallback else I18n.tr("dlc_manager.notice.loading"))
    }
    var neverShow by remember(config) { mutableStateOf(config.isNeverShow()) }
    val showNever = allowNeverShow && config.showFrequency != DlcNoticeConfig.ShowFrequency.ONCE

    LaunchedEffect(config, lang) {
        if (url.isNullOrBlank()) {
            markdown = fallback
        } else {
            markdown = I18n.tr("dlc_manager.notice.loading")
            val remote = withContext(Dispatchers.IO) {
                runCatching { config.resolveContents(lang) }.getOrNull()
            }
            markdown = if (remote.isNullOrBlank()) fallback else remote
        }
    }

    val shape = RoundedCornerShape(10.dp)
    val swallow = remember { MutableInteractionSource() }
    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(min = 600.dp, max = 920.dp)
            .heightIn(min = 420.dp, max = 640.dp)
            .border(BorderStroke(1.dp, Color(0x1A0F172A)), shape)
            .background(DlcColors.Panel, shape)
            .border(BorderStroke(1.dp, DlcColors.BorderStrong), shape)
            .clickable(interactionSource = swallow, indication = null) {},
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 16.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Text(
                text = title,
                style = LocalDlcTextStyles.current.title,
                modifier = Modifier.weight(1f),
            )
            if (showSubhead) {
                Text(
                    text = subheadText,
                    style = LocalDlcTextStyles.current.muted,
                )
            }
        }
        HorizontalDivider(color = DlcColors.Border)

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(horizontal = 22.dp, vertical = 16.dp),
            ) {
                DlcMarkdownText(text = markdown)
            }
            VerticalScrollbar(
                adapter = rememberScrollbarAdapter(scrollState),
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
            )
        }

        HorizontalDivider(color = DlcColors.Border)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(DlcColors.PanelMuted)
                .padding(horizontal = 22.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showNever) {
                DlcCheckbox(
                    checked = neverShow,
                    onCheckedChange = { checked ->
                        neverShow = checked
                        if (!config.persistNeverShow(checked)) {
                            neverShow = config.isNeverShow()
                        }
                    },
                    label = tr("dlc_manager.notice.never_show"),
                )
            }
            Spacer(Modifier.weight(1f))
            DlcButton(
                text = tr("dlc_manager.notice.read"),
                variant = ButtonVariant.PRIMARY,
                onClick = onClosed,
            )
        }
    }
}
