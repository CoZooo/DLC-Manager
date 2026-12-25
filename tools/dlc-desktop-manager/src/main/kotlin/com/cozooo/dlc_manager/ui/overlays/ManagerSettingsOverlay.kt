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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.platform.DesktopPlatformProvider
import com.cozooo.dlc_manager.platform.DownloadProxyMode
import com.cozooo.dlc_manager.platform.DownloadProxyProtocol
import com.cozooo.dlc_manager.platform.DownloadProxySettings
import com.cozooo.dlc_manager.platform.LauncherSnapshot
import com.cozooo.dlc_manager.platform.LocalDownloadProxy
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.ButtonVariant
import com.cozooo.dlc_manager.ui.components.DlcButton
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
    onAuthorShortcutChanged: (Boolean) -> Unit,
) {
    val shape = DlcColors.shapes.compactDialog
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
                            LauncherSetting("background", launcher.backdropMode, listOf("auto", "none"), onBackdropChanged)
                        }
                    }
                }
                if (!launcher.originalLayout) {
                    HorizontalDivider(color = DlcColors.Border)
                    SettingsGroup(Glyph.FileCode2, tr("dlc_manager.launcher.author")) {
                        AuthorShortcutSettings(launcher.authorShortcutEnabled, onAuthorShortcutChanged)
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
    var saveFailed by remember { mutableStateOf(false) }
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(tr("dlc_manager.language.label"), style = LocalDlcTextStyles.current.muted)
        DlcDropdown(
            selected = options.firstOrNull { it.code == currentCode } ?: options.first(),
            options = options,
            onSelect = { next ->
                if (next.code != currentCode) {
                    saveFailed = runCatching { provider.languageOverride = next.code }
                        .onSuccess { onLanguageChanged(next.code) }.isFailure
                }
            },
            label = { I18n.tr(it.labelKey) },
        )
        if (saveFailed) {
            Text(tr("dlc_manager.launcher.library_error"), style = LocalDlcTextStyles.current.caption, color = DlcColors.Error)
        }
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
private fun AuthorShortcutSettings(enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.heightIn(min = 44.dp).clip(DlcColors.shapes.control)
            .pointerHoverIcon(PointerIcon.Hand)
            .toggleable(enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Switch(checked = enabled, onCheckedChange = null)
        Text(tr("dlc_manager.manager_settings.author_shortcut"), style = LocalDlcTextStyles.current.body)
    }
}

@Composable
private fun DownloadProxySettingsSection() {
    var saved by remember { mutableStateOf(LocalDownloadProxy.current) }
    var mode by remember { mutableStateOf(saved.mode) }
    var protocol by remember { mutableStateOf(saved.protocol) }
    var address by remember { mutableStateOf(saved.address.substringAfter("://")) }
    var message by remember { mutableStateOf<String?>(null) }
    val settings = remember(mode, protocol, address, saved) {
        val custom = mode == DownloadProxyMode.CUSTOM
        DownloadProxySettings(mode, if (custom) "${protocol.name.lowercase()}://${address.trim()}" else saved.address)
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DlcDropdown(
                selected = mode, options = DownloadProxyMode.entries,
                onSelect = { mode = it; message = null },
                label = { I18n.tr("dlc_manager.manager_settings.proxy.${it.name.lowercase()}") },
                modifier = Modifier.width(156.dp),
            )
            if (mode == DownloadProxyMode.CUSTOM) {
                DlcDropdown(
                    selected = protocol, options = DownloadProxyProtocol.entries,
                    onSelect = { protocol = it; message = null },
                    label = { it.name }, modifier = Modifier.width(118.dp),
                )
                DlcTextField(
                    value = address,
                    onValueChange = { input ->
                        val scheme = DownloadProxyProtocol.entries.firstOrNull {
                            input.trim().startsWith("${it.name}://", ignoreCase = true)
                        }
                        if (scheme != null) protocol = scheme
                        address = if (scheme == null) input else input.trim().substringAfter("://")
                        message = null
                    },
                    placeholder = "127.0.0.1:7890",
                    modifier = Modifier.weight(1f),
                )
            } else Spacer(Modifier.weight(1f))
            DlcButton(
                text = tr("dlc_manager.manager_settings.proxy.save"),
                variant = ButtonVariant.PRIMARY,
                enabled = saved != settings,
                onClick = {
                    if (LocalDownloadProxy.save(settings)) {
                        saved = LocalDownloadProxy.current
                        address = saved.address.substringAfter("://")
                        message = "dlc_manager.config.saved_local"
                    } else {
                        message = if (settings.valid) "dlc_manager.manager_settings.proxy.failed"
                        else "dlc_manager.manager_settings.proxy.invalid"
                    }
                },
            )
        }
        Text(tr("dlc_manager.manager_settings.proxy.scope"), style = LocalDlcTextStyles.current.caption)
        val status = message ?: if (!settings.valid && (address.isNotBlank() || !saved.valid))
            "dlc_manager.manager_settings.proxy.invalid" else null
        if (status != null) {
            Text(
                text = tr(status),
                style = LocalDlcTextStyles.current.caption,
                color = if (status == "dlc_manager.config.saved_local") DlcColors.Ok else DlcColors.Error,
            )
        }
    }
}
