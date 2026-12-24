package com.cozooo.dlc_manager.app

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.LocalLanguage
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.platform.LauncherPack
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun PackLibraryOverlay(controller: AppController) {
    val library = controller.launcher
    val shape = DlcColors.shapes.compactDialog
    val styles = LocalDlcTextStyles.current
    val summary = controller.lastImport
    val imported = summary?.directories.orEmpty()
    val packs = remember(library.packs, imported) { library.packs.sortedBy { it.path !in imported } }
    val state = rememberLazyListState()
    var path by remember { mutableStateOf("") }
    var managing by remember { mutableStateOf<LauncherPack?>(null) }
    LaunchedEffect(summary) {
        if (summary != null) {
            managing = null
            path = ""
            state.scrollToItem(0)
        }
    }
    Column(
        Modifier.width(720.dp).height(460.dp).background(DlcColors.Panel, shape)
            .border(1.dp, DlcColors.BorderStrong, shape)
            .clickable(remember { MutableInteractionSource() }, indication = null) {}
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        managing?.let { pack ->
            PluginList(controller, pack) { managing = null }
            return@Column
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            LauncherGlyph(Glyph.LayoutGrid, DlcColors.Text, Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Text(launcherText("library"), style = styles.title, modifier = Modifier.weight(1f))
            DlcButton(onClick = controller::chooseLocalGameDirectory, variant = ButtonVariant.PRIMARY) {
                LauncherGlyph(Glyph.Plus, LocalContentColor.current, Modifier.size(17.dp))
                Text(launcherText("add"), style = styles.bodyStrong, color = LocalContentColor.current)
            }
            Spacer(Modifier.width(10.dp))
            ToolIcon(Glyph.X, tr("dlc_manager.close"), 34.dp, onClick = controller::dismissOverlay)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DlcTextField(path, { path = it }, modifier = Modifier.weight(1f).onPreviewKeyEvent { event ->
                if (event.key != Key.Enter || path.isBlank()) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyDown) controller.importPath(path)
                true
            }, placeholder = launcherText("path_hint"))
            DlcButton(launcherText("import"), { controller.importPath(path) }, enabled = path.isNotBlank())
        }
        Text(
            if (summary == null) launcherText("import_hint")
            else tr("dlc_manager.launcher.import_result", imported.size, summary.added),
            style = styles.muted,
        )
        HorizontalDivider(color = DlcColors.Border)
        Box(Modifier.fillMaxSize(), Alignment.Center) {
            if (library.packs.isEmpty()) Text(launcherText("no_pack"), style = styles.muted)
            LazyColumn(
                Modifier.fillMaxSize().padding(end = 12.dp), state = state,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(packs, key = { it.path.toString() }) { pack ->
                    val selected = pack == library.selected
                    val select = { controller.selectPack(pack.path); Unit }
                    Row(
                        Modifier.fillMaxWidth().background(if (selected) DlcColors.AccentHover else DlcColors.PanelMuted, DlcColors.shapes.row)
                            .border(1.dp, DlcColors.Border, DlcColors.shapes.row).padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        PackIcon(pack, selected, select)
                        Column(Modifier.weight(1f).clickable(onClick = select)) {
                            Text(pack.name, style = styles.bodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            DlcPlainTooltipBox(pack.path.toString()) {
                                Text(pack.path.toString(), style = styles.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (!pack.available) Text(launcherText("offline"), color = DlcColors.Error, style = styles.caption)
                        else pack.version?.let { Text(it, style = styles.caption) }
                        if (pack.available) DlcButton(
                            text = launcherText("plugins"), onClick = { managing = pack }, variant = ButtonVariant.GHOST,
                        )
                        ToolIcon(Glyph.Trash2, launcherText("remove"), 34.dp, danger = true) {
                            controller.modalController.confirm(
                                I18n.tr("dlc_manager.launcher.remove"), I18n.tr("dlc_manager.launcher.remove_confirm", pack.name),
                                richText = false, onConfirm = { controller.removePack(pack.path) },
                            )
                        }
                    }
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
}

@Composable
private fun PluginList(controller: AppController, pack: LauncherPack, back: () -> Unit) {
    val language = LocalLanguage.current
    val disabled = controller.launcher.disabledPlugins
    val result by produceState<Result<PluginCatalog>?>(null, pack.path, language, disabled) {
        value = withContext(Dispatchers.IO) { runCatching { PluginCatalog.load(pack.path, language, disabled) } }
    }
    val styles = LocalDlcTextStyles.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        ToolIcon(Glyph.ArrowLeft, tr("dlc_manager.workspace.back"), onClick = back)
        Text(launcherText("plugins") + " · " + pack.name, style = styles.title, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 10.dp))
        ToolIcon(Glyph.X, tr("dlc_manager.close"), 34.dp, onClick = controller::dismissOverlay)
    }
    val entries = result?.getOrNull()?.entries
    if (entries.isNullOrEmpty()) {
        val label = when {
            result == null -> tr("dlc_manager.status.loading")
            result?.isFailure == true -> launcherText("plugin_failed")
            else -> launcherText("no_plugins")
        }
        Box(Modifier.fillMaxSize(), Alignment.Center) { Text(label, style = styles.muted) }
        return
    }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(entries, key = { it.key }) { entry ->
            Row(Modifier.fillMaxWidth().background(DlcColors.PanelMuted, DlcColors.shapes.row).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LauncherGlyph(Glyph.Layers, DlcColors.TextMuted, Modifier.size(22.dp))
                Column(Modifier.weight(1f)) {
                    val plugin = entry.plugin
                    Text(entry.name.ifEmpty { launcherText("home_extension") } + (plugin?.let { " · " + it.version } ?: ""),
                        style = styles.bodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (entry.invalid) Text(launcherText("plugin_failed"), color = DlcColors.Error, style = styles.caption)
                    else {
                        val features = plugin?.capabilities.orEmpty().map { launcherText("plugin_" + it) }
                        Text(features.joinToString(" · ").ifEmpty { launcherText("plugin_controls") }, style = styles.caption)
                    }
                }
                DlcCheckbox(entry.key !in disabled, { controller.setPluginEnabled(entry.key, it) },
                    label = launcherText("plugin_enable"))
            }
        }
    }
}
