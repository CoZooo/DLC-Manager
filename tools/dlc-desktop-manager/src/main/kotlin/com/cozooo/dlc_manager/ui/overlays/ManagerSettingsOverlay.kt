package com.cozooo.dlc_manager.ui.overlays

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.platform.DesktopPlatformProvider
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.DlcDropdown

private data class LanguageOption(val code: String, val labelKey: String)

@Composable
fun ManagerSettingsOverlay(
    provider: DesktopPlatformProvider,
    onLanguageChanged: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val options = remember {
        listOf(
            LanguageOption(I18n.FALLBACK_LANG, "dlc_manager.language.en_us"),
            LanguageOption(I18n.CHINESE_LANG, "dlc_manager.language.zh_cn"),
        )
    }
    val currentCode = I18n.normalizeLanguage(provider.languageCode()) ?: I18n.FALLBACK_LANG
    val selected = options.firstOrNull { it.code == currentCode } ?: options.first()
    val shape = RoundedCornerShape(10.dp)
    val swallow = remember { MutableInteractionSource() }

    Column(
        modifier = Modifier
            .widthIn(min = 540.dp, max = 760.dp)
            .heightIn(min = 340.dp, max = 520.dp)
            .border(BorderStroke(1.dp, Color(0x1A0F172A)), shape)
            .background(DlcColors.Panel, shape)
            .border(BorderStroke(1.dp, DlcColors.BorderStrong), shape)
            .clickable(interactionSource = swallow, indication = null) {},
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(tr("dlc_manager.manager_settings.title"), style = LocalDlcTextStyles.current.title)
        }
        HorizontalDivider(color = DlcColors.Border)

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(tr("dlc_manager.manager_settings.general"), style = LocalDlcTextStyles.current.sectionTitle)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(DlcColors.PanelMuted, RoundedCornerShape(8.dp))
                    .border(BorderStroke(1.dp, DlcColors.Border), RoundedCornerShape(8.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = tr("dlc_manager.language.label"),
                    style = LocalDlcTextStyles.current.bodyStrong,
                )
                Spacer(Modifier.weight(1f))
                DlcDropdown(
                    selected = selected,
                    options = options,
                    onSelect = { next ->
                        if (!next.code.equals(provider.languageCode(), ignoreCase = true)) {
                            provider.languageOverride = next.code
                            onLanguageChanged(next.code)
                        }
                    },
                    label = { opt -> I18n.tr(opt.labelKey) },
                    modifier = Modifier.width(190.dp),
                )
            }
        }

        HorizontalDivider(color = DlcColors.Border)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(DlcColors.PanelMuted)
                .padding(horizontal = 22.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            DlcButton(text = tr("dlc_manager.close"), onClick = onDismiss)
        }
    }
}
