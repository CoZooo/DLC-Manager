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
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.platform.DesktopPlatformProvider
import com.cozooo.dlc_manager.platform.DownloadProxySettings
import com.cozooo.dlc_manager.platform.LauncherSnapshot
import com.cozooo.dlc_manager.platform.LocalDownloadProxy
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.ButtonVariant
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.DlcCheckbox
import com.cozooo.dlc_manager.ui.components.DlcDropdown
import com.cozooo.dlc_manager.ui.components.DlcTextField
import com.cozooo.dlc_manager.ui.components.Glyph
import com.cozooo.dlc_manager.ui.components.LauncherGlyph
import com.cozooo.dlc_manager.ui.components.ToolIcon

private data class LanguageOption(val code: String, val labelKey: String)

@Composable
fun ManagerSettingsOverlay(
    provider: DesktopPlatformProvider,
    onLanguageChanged: (String) -> Unit,
    onDismiss: () -> Unit,
    launcher: LauncherSnapshot,
    onThemeChanged: (String) -> Unit,
    onStyleChanged: (String) -> Unit,
    onBackdropChanged: (String) -> Unit,
    onAuthorShortcutChanged: (Boolean, Boolean) -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    val scroll = rememberScrollState()
    Column(
        Modifier.width(704.dp).heightIn(max = 520.dp).clip(shape)
            .background(DlcColors.Panel)
            .border(BorderStroke(1.dp, DlcColors.BorderStrong), shape)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
    ) {
        Row(
            Modifier.fillMaxWidth().background(DlcColors.PanelMuted).padding(start = 24.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(tr("dlc_manager.manager_settings.title"), style = LocalDlcTextStyles.current.title, modifier = Modifier.weight(1f))
            ToolIcon(Glyph.X, tr("dlc_manager.close"), 36.dp, onClick = onDismiss)
        }
        HorizontalDivider(color = DlcColors.Border)
        Box(Modifier.weight(1f, fill = false).fillMaxWidth()) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(scroll).padding(horizontal = 24.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                SettingsGroup(Glyph.Settings2, tr("dlc_manager.manager_settings.general")) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        LanguageSetting(provider, onLanguageChanged)
                        LauncherSetting("color_mode", launcher.activeTheme, listOf("light", "dark"), onThemeChanged)
                        if (!launcher.originalLayout) {
                            LauncherSetting("style", launcher.themeStyle, listOf("classic", "industrial", "arcade"), onStyleChanged)
                            LauncherSetting("background", launcher.backdropMode, listOf("auto", "none", "starfall"), onBackdropChanged)
                        }
                    }
                }
                if (!launcher.originalLayout) {
                    HorizontalDivider(color = DlcColors.Border)
                    SettingsGroup(Glyph.FileCode2, tr("dlc_manager.launcher.author")) {
                        AuthorShortcutSettings(launcher.authorShortcutEnabled, launcher.authorShortcutShowLabel, onAuthorShortcutChanged)
                    }
                }
                HorizontalDivider(color = DlcColors.Border)
                SettingsGroup(Glyph.Server, tr("dlc_manager.manager_settings.proxy.title")) {
                    DownloadProxySettingsSection()
                }
            }
            Box(Modifier.matchParentSize()) {
                VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
        }
    }
}

@Composable
private fun SettingsGroup(icon: Glyph, title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LauncherGlyph(icon, DlcColors.Accent, Modifier.size(18.dp))
            Text(title, style = LocalDlcTextStyles.current.modalTitle)
        }
        content()
    }
}

@Composable
private fun RowScope.LanguageSetting(provider: DesktopPlatformProvider, onLanguageChanged: (String) -> Unit) {
    val options = remember {
        listOf(
            LanguageOption(I18n.FALLBACK_LANG, "dlc_manager.language.en_us"),
            LanguageOption(I18n.CHINESE_LANG, "dlc_manager.language.zh_cn"),
        )
    }
    val currentCode = I18n.normalizeLanguage(provider.languageCode()) ?: I18n.FALLBACK_LANG
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(tr("dlc_manager.language.label"), style = LocalDlcTextStyles.current.muted)
        DlcDropdown(
            selected = options.firstOrNull { it.code == currentCode } ?: options.first(),
            options = options,
            onSelect = { next ->
                if (next.code != currentCode) {
                    provider.languageOverride = next.code
                    onLanguageChanged(next.code)
                }
            },
            label = { I18n.tr(it.labelKey) },
        )
    }
}

@Composable
private fun RowScope.LauncherSetting(key: String, selected: String, choices: List<String>, onSelect: (String) -> Unit) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(tr("dlc_manager.launcher.$key"), style = LocalDlcTextStyles.current.muted)
        DlcDropdown(selected, choices, onSelect, label = { I18n.tr("dlc_manager.launcher.$it") })
    }
}

@Composable
private fun AuthorShortcutSettings(enabled: Boolean, showLabel: Boolean, onChange: (Boolean, Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(6.dp))
                .pointerHoverIcon(PointerIcon.Hand)
                .toggleable(enabled, role = Role.Switch) { onChange(it, showLabel) },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Switch(checked = enabled, onCheckedChange = null)
            Text(tr("dlc_manager.manager_settings.author_shortcut"), style = LocalDlcTextStyles.current.body)
        }
        val label = tr("dlc_manager.manager_settings.author_display")
        SingleChoiceSegmentedButtonRow(Modifier.width(266.dp).semantics { contentDescription = label }) {
            for (withText in listOf(false, true)) {
                SegmentedButton(
                    selected = showLabel == withText,
                    enabled = enabled,
                    shape = SegmentedButtonDefaults.itemShape(if (withText) 1 else 0, 2, RoundedCornerShape(6.dp)),
                    onClick = { if (showLabel != withText) onChange(true, withText) },
                    modifier = if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier,
                    colors = SegmentedButtonDefaults.colors(
                        activeContainerColor = DlcColors.AccentSoft,
                        activeContentColor = DlcColors.Accent,
                        activeBorderColor = DlcColors.Accent,
                        inactiveContainerColor = DlcColors.PanelMuted,
                        inactiveContentColor = DlcColors.Text,
                        inactiveBorderColor = DlcColors.BorderStrong,
                        disabledActiveContainerColor = DlcColors.TrackBg,
                        disabledInactiveContainerColor = DlcColors.PanelMuted,
                        disabledActiveBorderColor = DlcColors.Border,
                        disabledInactiveBorderColor = DlcColors.Border,
                        disabledActiveContentColor = DlcColors.TextMuted,
                        disabledInactiveContentColor = DlcColors.TextMuted,
                    ),
                ) {
                    Text(
                        tr(if (withText) "dlc_manager.manager_settings.icon_label" else "dlc_manager.manager_settings.icon_only"),
                        color = if (!enabled) DlcColors.TextMuted else if (showLabel == withText) DlcColors.Accent else DlcColors.Text,
                    )
                }
            }
        }
    }
}

@Composable
private fun DownloadProxySettingsSection() {
    var saved by remember { mutableStateOf(LocalDownloadProxy.current) }
    var enabled by remember { mutableStateOf(saved.enabled) }
    var address by remember { mutableStateOf(saved.address) }
    var message by remember { mutableStateOf<String?>(null) }
    val settings = remember(enabled, address) { DownloadProxySettings(enabled, address) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DlcCheckbox(
            checked = enabled,
            onCheckedChange = {
                enabled = it
                if (!it && !settings.valid) address = ""
                message = null
            },
            label = tr("dlc_manager.manager_settings.proxy.enabled"),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DlcTextField(
                value = address,
                onValueChange = { address = it; message = null },
                enabled = enabled,
                placeholder = "192.168.1.10:7890",
                modifier = Modifier.weight(1f),
            )
            DlcButton(
                text = tr("dlc_manager.manager_settings.proxy.save"),
                variant = ButtonVariant.PRIMARY,
                enabled = saved != settings,
                onClick = {
                    if (LocalDownloadProxy.save(settings)) {
                        saved = LocalDownloadProxy.current
                        address = saved.address
                        message = "dlc_manager.config.saved_local"
                    } else {
                        message = if (settings.valid) "dlc_manager.manager_settings.proxy.failed"
                        else "dlc_manager.manager_settings.proxy.invalid"
                    }
                },
            )
        }
        Text(tr("dlc_manager.manager_settings.proxy.scope"), style = LocalDlcTextStyles.current.caption)
        val status = message ?: if (!saved.valid) "dlc_manager.manager_settings.proxy.invalid" else null
        if (status != null) {
            Text(
                text = tr(status),
                style = LocalDlcTextStyles.current.caption,
                color = if (status == "dlc_manager.config.saved_local") DlcColors.Ok else DlcColors.Error,
            )
        }
    }
}
