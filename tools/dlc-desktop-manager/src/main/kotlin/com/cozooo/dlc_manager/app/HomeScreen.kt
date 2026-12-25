package com.cozooo.dlc_manager.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.LocalLanguage
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.platform.LauncherPack
import com.cozooo.dlc_manager.platform.PlatformDesktop
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.ChevronIcon
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.DlcPlainTooltipBox
import com.cozooo.dlc_manager.ui.components.Glyph
import com.cozooo.dlc_manager.ui.components.LauncherGlyph
import com.cozooo.dlc_manager.ui.components.ToolIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path

@Composable
internal fun LauncherBackdrop(image: Painter) {
    Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    val base = DlcColors.Bg
    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
        0f to base, 0.31f to base.copy(alpha = 0.76f), 0.67f to Color.Transparent, 1f to base.copy(alpha = 0.6f),
    )).background(Brush.verticalGradient(
        0f to base.copy(alpha = 0.64f), 0.16f to Color.Transparent, 0.7f to Color.Transparent, 1f to base.copy(alpha = 0.78f),
    )))
}

@Composable
fun HomeScreen(controller: AppController, hasArtwork: Boolean) {
    if (controller.launcher.originalLayout) {
        OriginalHomeScreen(controller)
        return
    }
    val pack = controller.launcher.selected
    val language = LocalLanguage.current
    val disabled = controller.launcher.disabledPlugins
    val layout by key(pack, language, disabled) {
        produceState(PackLayout().available(pack?.wikiUrl.orEmpty())) {
            if (pack?.available == true) {
                value = withContext(Dispatchers.IO) {
                    runCatching { PluginCatalog.load(pack.path, language, disabled).layout }
                        .getOrElse { PackLayout() }.available(pack.wikiUrl.orEmpty())
                }
            }
        }
    }
    Row(Modifier.fillMaxSize()) {
        PackRail(controller)
        if (!hasArtwork) {
            Dashboard(controller, pack, layout)
            return@Row
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
            val compact = maxHeight < 565.dp || maxWidth < 940.dp
            val inset = if (compact) 28.dp else 52.dp
            val newsWidth = if (compact) 384.dp else 404.dp
            val newsHeight = (maxHeight - if (compact) 295.dp else 370.dp).coerceIn(150.dp, 232.dp)
            Column(
                Modifier.fillMaxSize().padding(start = inset, end = 22.dp, bottom = 18.dp),
            ) {
                Spacer(Modifier.weight(0.85f))
                PackHeading(controller, pack, compact, layout)
                Spacer(Modifier.weight(1f))
                if (layout.showOverview) LauncherNews(controller, Modifier.width(newsWidth).height(newsHeight))
                Spacer(Modifier.height(if (compact) 16.dp else 34.dp))
                LauncherActions(controller, pack, layout)
            }
            if (layout.showLinks) Links(controller, Modifier.align(Alignment.CenterEnd).padding(end = 14.dp, bottom = 100.dp))
        }
    }
}

@Composable
private fun Dashboard(controller: AppController, pack: LauncherPack?, layout: PackLayout) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxHeight < 555.dp || maxWidth < 940.dp
        val gap = if (compact) 16.dp else 26.dp
        val inset = if (compact) 24.dp else 44.dp
        val available = pack?.available == true
        val overview = available && layout.showOverview
        val newsHeight = (maxHeight * 0.31f).coerceIn(148.dp, 252.dp)
        Column(Modifier.fillMaxSize().padding(start = inset, end = inset, bottom = gap)) {
            Row(
                Modifier.weight(1f).fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                Column(Modifier.weight(1.15f)) {
                    if (available) {
                        PackHeading(controller, pack, compact, layout, fullWidth = true)
                    } else {
                        Text(tr("dlc_manager.window_title"), color = DlcColors.Accent,
                            fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                        Spacer(Modifier.height(12.dp))
                        Text(if (pack == null) launcherText("get_started") else pack.name,
                            style = LocalDlcTextStyles.current.hero, fontSize = if (compact) 32.sp else 44.sp,
                            fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(12.dp))
                        Text(if (pack == null) launcherText("drop_hint") else launcherText("offline") + " · " + pack.path,
                            style = LocalDlcTextStyles.current.muted, fontSize = if (compact) 14.sp else 16.sp,
                            lineHeight = 24.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(if (compact) 22.dp else 32.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            ActionButton(launcherText("add"), Glyph.Plus, true, controller::chooseLocalGameDirectory)
                            if (pack == null && !compact) ActionButton(launcherText("remote"), Glyph.Server,
                                false, controller::showRemoteWorkspace)
                        }
                    }
                }
                LauncherLandscape(Modifier.weight(1f).fillMaxHeight().padding(vertical = 8.dp))
                if (layout.showLinks) Links(controller, Modifier)
            }
            if (overview) LauncherNews(controller, Modifier.fillMaxWidth().height(newsHeight), expanded = true)
            Spacer(Modifier.height(gap))
            if (available) {
                LauncherActions(controller, pack, layout)
            } else if (pack != null || compact) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ToolIcon(Glyph.LayoutGrid, launcherText("library"), framed = true, onClick = controller::openLibrary)
                    Text(if (pack == null) launcherText("library") else launcherText("open_library"),
                        modifier = Modifier.weight(1f).clickable(onClick = controller::openLibrary),
                        style = LocalDlcTextStyles.current.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    ActionButton(launcherText("remote"), Glyph.Server, false, controller::showRemoteWorkspace)
                }
            }
        }
    }
}

@Composable
private fun PackRail(controller: AppController) {
    val library = controller.launcher
    val state = rememberLazyListState()
    LaunchedEffect(library.selected?.path) {
        val index = library.packs.indexOf(library.selected)
        if (index >= 0 && state.layoutInfo.visibleItemsInfo.none { it.index == index }) state.scrollToItem(index)
    }
    Column(
        Modifier.fillMaxHeight().width(railWidth).background(DlcColors.StatusBg).padding(bottom = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        LazyColumn(
            Modifier.weight(1f), state = state,
            contentPadding = PaddingValues(vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.Bottom),
        ) {
            items(library.packs, key = { it.path.toString() }) { pack ->
                PackIcon(pack, library.selected == pack) { controller.selectPack(pack.path) }
            }
        }
        ToolIcon(Glyph.LayoutGrid, launcherText("library"), 44.dp, framed = true, onClick = controller::openLibrary)
        ToolIcon(Glyph.Settings2, tr("dlc_manager.manager_settings.title"), 44.dp, framed = true, onClick = controller::openManagerSettings)
    }
}

@Composable
private fun PackHeading(controller: AppController, pack: LauncherPack?, compact: Boolean, layout: PackLayout, fullWidth: Boolean = false) {
    val style = DlcColors.style
    val title = layout.title ?: pack?.name ?: tr("dlc_manager.home.title")
    Column(Modifier.fillMaxWidth(if (fullWidth) 1f else 0.83f)) {
        Text("MINECRAFT", style = LocalDlcTextStyles.current.caption, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(if (compact) 6.dp else 12.dp))
        DlcPlainTooltipBox(title) {
            Text(
                title, color = DlcColors.Text,
                fontSize = if (compact || title.length > 20) 35.sp else 50.sp,
                fontWeight = if (style == "classic") FontWeight.Normal else FontWeight.Bold,
                fontFamily = when (style) {
                    "industrial" -> FontFamily.Monospace
                    "arcade" -> FontFamily.SansSerif
                    else -> FontFamily.Serif
                },
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(6.dp))
        if (layout.showVersion) Text(
            when {
                pack == null -> launcherText("no_pack")
                !pack.available -> launcherText("offline")
                else -> pack.version?.let { "Minecraft $it" } ?: "Minecraft"
            }, style = LocalDlcTextStyles.current.muted, maxLines = 1,
        )
        if (pack == null || layout.header.isNotEmpty()) Row(
            Modifier.padding(top = if (compact) 12.dp else 22.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            for (control in if (pack == null) listOf(PackControl(PackAction.LOCAL)) else layout.header) {
                val label = if (pack == null) launcherText("add") else control.caption()
                Row(
                    Modifier.weight(1f, fill = false).widthIn(max = 240.dp).height(if (compact) 38.dp else 44.dp).clip(actionShape())
                        .background(DlcColors.Text).pointerHoverIcon(PointerIcon.Hand)
                        .clickable(role = Role.Button) {
                            if (pack == null) controller.chooseLocalGameDirectory() else controller.runControl(control, pack, label)
                        }.padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(label, color = DlcColors.Bg, modifier = Modifier.weight(1f, fill = false),
                        fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    LauncherGlyph(if (pack == null) Glyph.Plus else control.icon(), DlcColors.Bg, Modifier.size(17.dp))
                }
            }
        }
    }
}

@Composable
private fun actionShape() = DlcColors.shapes.action

@Composable
private fun LauncherActions(controller: AppController, pack: LauncherPack?, layout: PackLayout) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (layout.showDirectory) {
            ToolIcon(Glyph.FolderOpen, launcherText("folder"), framed = true) {
                if (pack?.available == true) controller.browse(pack.path) else controller.openLibrary()
            }
            Column(Modifier.weight(1f).clickable(onClick = controller::openLibrary).padding(end = 14.dp)) {
                Text(launcherText("current"), style = LocalDlcTextStyles.current.bodyStrong, maxLines = 1)
                DlcPlainTooltipBox(pack?.path?.toString()) {
                    Text(pack?.path?.toString() ?: launcherText("no_pack"), style = LocalDlcTextStyles.current.caption,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        } else Spacer(Modifier.weight(1f))
        layout.actions.forEachIndexed { index, control ->
            val label = control.caption()
            ActionButton(label, control.icon(), index == 0) { controller.runControl(control, pack, label) }
        }
        if (pack?.available == true && layout.shortcuts.isNotEmpty()) LauncherMenu(controller, pack, layout.shortcuts)
    }
}

@Composable
private fun PackControl.caption(): String = label ?: tr(action.labelKey())

internal fun PackAction.labelKey(): String = when (this) {
    PackAction.PRESETS -> LocalTab.PRESET.labelKey
    PackAction.PACKS -> LocalTab.PACK.labelKey
    PackAction.UPDATES -> LocalTab.UPDATE.labelKey
    PackAction.NOTICE -> "dlc_manager.notice"
    PackAction.CONFIG -> "dlc_manager.local.config"
    PackAction.PAGE -> "dlc_manager.launcher.extension"
    else -> "dlc_manager.launcher." + name.lowercase()
}

private fun PackControl.icon() = when (action) {
    PackAction.WIKI -> Glyph.ArrowUpRight
    PackAction.PAGE -> Glyph.Globe
    PackAction.REMOTE -> Glyph.Server
    PackAction.MODS, PackAction.FOLDER -> Glyph.FolderOpen
    PackAction.CONFIG -> Glyph.Settings2
    else -> Glyph.Layers
}

private fun AppController.runControl(control: PackControl, pack: LauncherPack?, label: String) {
    if (launcher.selected?.path != pack?.path || !workspaceNavigationAllowed) return
    when (control.action) {
        PackAction.MODS -> if (pack != null) browse(pack.path.resolve("mods"))
        PackAction.FOLDER -> if (pack != null) browse(pack.path)
        PackAction.DIAGNOSTICS -> if (pack != null) diagnose(pack)
        PackAction.WIKI -> pack?.wikiUrl?.takeIf { it.isNotBlank() }?.let { visit(it) }
        PackAction.PAGE -> if (pack != null && control.entry != null) {
            openPackPage(PackExtension(pack.path, label, control.entry, control.plugin, pack.name, pack.version,
                launcher.activeTheme))
        }
        else -> openDestination(control.action)
    }
}

@Composable
private fun ActionButton(text: String, icon: Glyph, primary: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val ink = Color(0xFF191A1C)
    val fill = if (primary) {
        lerp(DlcColors.LauncherAccent, if (pressed) ink else Color.White, if (hovered || pressed) 0.16f else 0f)
    } else when {
        pressed -> DlcColors.RowSelectedNeutral
        hovered -> DlcColors.RowHover
        else -> DlcColors.Panel
    }
    val shape = actionShape()
    Row(
        Modifier.widthIn(max = 214.dp).height(52.dp).clip(shape).background(fill)
            .then(if (primary) Modifier else Modifier.border(1.dp, DlcColors.BorderStrong, shape))
            .hoverable(interaction).pointerHoverIcon(PointerIcon.Hand)
            .clickable(interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(start = 5.dp, end = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(42.dp).background(ink, shape), Alignment.Center) {
            LauncherGlyph(icon, DlcColors.LauncherAccent, Modifier.size(20.dp))
        }
        Text(text, color = if (primary) ink else DlcColors.Text, fontSize = 16.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun LauncherMenu(controller: AppController, pack: LauncherPack, shortcuts: List<PackControl>) {
    var expanded by remember(pack.path) { mutableStateOf(false) }
    Box {
        DlcButton(onClick = { expanded = !expanded }, modifier = Modifier.height(44.dp)) {
            Text(launcherText("more"), style = LocalDlcTextStyles.current.bodyStrong, maxLines = 1)
            ChevronIcon(Modifier.size(14.dp).rotate(if (expanded) 0f else 180f))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, containerColor = DlcColors.Panel,
            shape = DlcColors.shapes.menu) {
            for (control in shortcuts) {
                val label = control.caption()
                DropdownMenuItem(
                    text = { Text(label, style = LocalDlcTextStyles.current.body, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    onClick = { expanded = false; controller.runControl(control, pack, label) },
                )
            }
        }
    }
}

@Composable
private fun Links(controller: AppController, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ToolIcon(Glyph.Globe, launcherText("website")) { controller.visit("https://dlcm.cozooo.com/") }
        ToolIcon(Glyph.QQ, launcherText("qq")) { controller.visit("https://qm.qq.com/q/z8ihWjUWoq") }
        ToolIcon(null, launcherText("manager_wiki")) { controller.visit("https://www.mcmod.cn/class/24146.html") }
        controller.launcher.selected?.takeIf { it.available }?.let { pack ->
            ToolIcon(Glyph.Headphones, launcherText("diagnostics")) { controller.diagnose(pack) }
            ToolIcon(Glyph.Gift, launcherText("presets")) { controller.openLocal(LocalTab.PRESET) }
        }
    }
}

private fun AppController.diagnose(pack: LauncherPack) {
    val report = buildString {
        appendLine(pack.name)
        appendLine(pack.path)
        for (folder in listOf("mods", "config", "DLC")) {
            val path = pack.path.resolve(folder)
            val status = when {
                !Files.isDirectory(path) -> "missing"
                Files.isWritable(path) -> "writable"
                else -> "readonly"
            }
            appendLine("$folder: " + I18n.tr("dlc_manager.launcher.$status"))
        }
    }
    modalController.confirm(
        I18n.tr("dlc_manager.launcher.diagnostics"), report, I18n.tr("dlc_manager.redirect.copy"),
        I18n.tr("dlc_manager.close"), richText = false,
    ) { copyToClipboard(report) }
}

private fun AppController.visit(url: String) {
    scope.launch { PlatformDesktop.openUrl(url).onFailure(::openFailed) }
}

private fun AppController.browse(path: Path) {
    scope.launch { PlatformDesktop.openDirectory(path).onFailure(::openFailed) }
}

private fun AppController.openFailed(error: Throwable) {
    modalController.alert(I18n.tr("dlc_manager.window_title"), I18n.tr("dlc_manager.status.open_failed", error.message.orEmpty()))
}
