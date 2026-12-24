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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.*
import java.nio.file.Path

@Composable
internal fun PackLibraryOverlay(controller: AppController) {
    val library = controller.launcher
    val shape = RoundedCornerShape(8.dp)
    val styles = LocalDlcTextStyles.current
    var editing by remember { mutableStateOf<Path?>(null) }
    val state = rememberLazyListState()
    Column(
        Modifier.width(720.dp).height(460.dp).background(DlcColors.Panel, shape)
            .border(1.dp, DlcColors.BorderStrong, shape)
            .clickable(remember { MutableInteractionSource() }, indication = null) {}
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(launcherText("library"), style = styles.title, modifier = Modifier.weight(1f))
            DlcButton(launcherText("add"), controller::chooseLocalGameDirectory, variant = ButtonVariant.PRIMARY)
            Spacer(Modifier.width(10.dp))
            ToolIcon(Glyph.X, tr("dlc_manager.close"), 34.dp, onClick = controller::dismissOverlay)
        }
        HorizontalDivider(color = DlcColors.Border)
        Box(Modifier.fillMaxSize(), Alignment.Center) {
            if (library.packs.isEmpty()) Text(launcherText("no_pack"), style = styles.muted)
            LazyColumn(
                Modifier.fillMaxSize().padding(end = 12.dp), state = state,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(library.packs, key = { it.path.toString() }) { pack ->
                    val selected = pack == library.selected
                    val select = { controller.selectPack(pack.path); Unit }
                    Column(
                        Modifier.fillMaxWidth().background(if (selected) DlcColors.AccentHover else DlcColors.PanelMuted, shape)
                            .border(1.dp, if (selected) DlcColors.Accent else DlcColors.Border, shape).padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            PackIcon(pack, selected, select)
                            Column(Modifier.weight(1f).clickable(onClick = select)) {
                                Text(pack.name, style = styles.bodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                DlcPlainTooltipBox(pack.path.toString()) {
                                    Text(pack.path.toString(), style = styles.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (!pack.available) Text(launcherText("offline"), color = DlcColors.Error, style = styles.caption)
                            else pack.version?.let { Text(it, style = styles.caption) }
                            ToolIcon(Glyph.Pencil, launcherText("edit_wiki"), 34.dp) {
                                editing = if (editing == pack.path) null else pack.path
                            }
                            ToolIcon(Glyph.Trash2, launcherText("remove"), 34.dp, danger = true) {
                                controller.modalController.confirm(
                                    I18n.tr("dlc_manager.launcher.remove"), I18n.tr("dlc_manager.launcher.remove_confirm", pack.name),
                                    richText = false, onConfirm = { controller.removePack(pack.path) },
                                )
                            }
                        }
                        if (editing == pack.path) {
                            var value by remember(pack.wikiUrl) { mutableStateOf(pack.wikiUrl) }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                DlcTextField(value, { value = it }, Modifier.weight(1f), placeholder = "https://www.mcmod.cn/modpack/...")
                                DlcButton(tr("dlc_manager.apply"), { if (controller.setWiki(pack.path, value)) editing = null })
                                DlcButton(tr("dlc_manager.common.cancel"), { editing = null })
                            }
                        }
                    }
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
}
