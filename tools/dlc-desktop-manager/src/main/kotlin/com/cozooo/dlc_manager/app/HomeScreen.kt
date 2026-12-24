package com.cozooo.dlc_manager.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.platform.LauncherPack
import com.cozooo.dlc_manager.platform.PlatformDesktop
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.DlcPlainTooltipBox
import com.cozooo.dlc_manager.ui.components.Glyph
import com.cozooo.dlc_manager.ui.components.LauncherGlyph
import com.cozooo.dlc_manager.ui.components.ToolIcon
import kotlinx.coroutines.launch
import java.nio.file.Files
import java.nio.file.Path

@Composable
internal fun LauncherBackdrop(controller: AppController) {
    val settings = controller.launcher
    if (settings.backdropMode == "none") return
    val starfall = settings.backdropMode == "starfall" || settings.selected?.starfall == true
    val image = rememberPackImage(
        settings.selected?.background,
        if (starfall) "/launcher/starfall-caravan-bg.jpg" else null,
    ) ?: return
    Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    val base = DlcColors.Bg
    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
        0f to base, 0.31f to base.copy(alpha = 0.76f), 0.67f to Color.Transparent, 1f to base.copy(alpha = 0.6f),
    )).background(Brush.verticalGradient(
        0f to base.copy(alpha = 0.64f), 0.16f to Color.Transparent, 0.7f to Color.Transparent, 1f to base.copy(alpha = 0.78f),
    )))
}

@Composable
fun HomeScreen(controller: AppController) {
    if (controller.launcher.originalLayout) {
        OriginalHomeScreen(controller)
        return
    }
    val settings = controller.launcher
    val pack = settings.selected
    Row(Modifier.fillMaxSize()) {
        PackRail(controller)
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
            val compact = maxHeight < 565.dp || maxWidth < 940.dp
            val inset = if (compact) 28.dp else 52.dp
            val newsWidth = if (compact) 384.dp else 404.dp
            val crewWidth = (maxWidth - newsWidth - inset - 100.dp).coerceAtMost(510.dp)
            val newsHeight = (maxHeight - if (compact) 295.dp else 370.dp).coerceIn(150.dp, 232.dp)
            val starfall = settings.backdropMode == "starfall" ||
                (settings.backdropMode == "auto" && pack?.starfall == true)
            Column(
                Modifier.fillMaxSize().padding(start = inset, end = 22.dp, bottom = 18.dp),
            ) {
                Spacer(Modifier.weight(0.85f))
                PackHeading(controller, pack, compact)
                Spacer(Modifier.weight(1f))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                    LauncherNews(controller, Modifier.width(newsWidth).height(newsHeight))
                    if (starfall && crewWidth >= 370.dp) {
                        Spacer(Modifier.weight(1f))
                        StarfallCrew(controller, Modifier.width(crewWidth))
                        Spacer(Modifier.width(48.dp))
                    }
                }
                Spacer(Modifier.height(if (compact) 16.dp else 34.dp))
                LauncherActions(controller, pack)
            }
            Links(controller, Modifier.align(Alignment.CenterEnd).padding(end = 14.dp, bottom = 100.dp))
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
private fun PackHeading(controller: AppController, pack: LauncherPack?, compact: Boolean) {
    val style = DlcColors.style
    val title = pack?.name ?: tr("dlc_manager.home.title")
    val wiki = pack?.wikiUrl.orEmpty()
    val label = when {
        pack == null -> launcherText("add")
        wiki.isBlank() -> launcherText("edit_wiki")
        else -> launcherText("wiki")
    }
    Column(Modifier.fillMaxWidth(0.83f)) {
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
        Text(
            when {
                pack == null -> launcherText("no_pack")
                !pack.available -> launcherText("offline")
                else -> pack.version?.let { "Minecraft $it" } ?: "Minecraft"
            }, style = LocalDlcTextStyles.current.muted, maxLines = 1,
        )
        Spacer(Modifier.height(if (compact) 12.dp else 22.dp))
        Row(
            Modifier.height(if (compact) 38.dp else 44.dp).clip(actionShape())
                .background(DlcColors.Text).pointerHoverIcon(PointerIcon.Hand)
                .clickable(role = Role.Button) {
                    when {
                        pack == null -> controller.chooseLocalGameDirectory()
                        wiki.isBlank() -> controller.openLibrary()
                        else -> controller.visit(wiki)
                    }
                }.padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(label, color = DlcColors.Bg, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            LauncherGlyph(if (pack == null) Glyph.Plus else Glyph.ArrowUpRight, DlcColors.Bg, Modifier.size(17.dp))
        }
    }
}

@Composable
private fun actionShape() = when (DlcColors.style) {
    "industrial" -> RoundedCornerShape(2.dp)
    "arcade" -> RoundedCornerShape(12.dp)
    else -> CircleShape
}

@Composable
private fun LauncherActions(controller: AppController, pack: LauncherPack?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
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
        ActionButton(launcherText("local"), Glyph.Layers, true) { controller.openLocal() }
        ActionButton(launcherText("remote"), Glyph.Server, false, controller::showRemoteWorkspace)
        LauncherMenu(controller, pack)
    }
}

@Composable
private fun ActionButton(text: String, icon: Glyph, primary: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val ink = Color(0xFF191A1C)
    val fill = if (primary) DlcColors.LauncherAccent else DlcColors.Panel
    val shape = actionShape()
    Row(
        Modifier.height(52.dp).clip(shape).background(fill)
            .border(1.dp, if (hovered) DlcColors.Text else if (primary) fill else DlcColors.BorderStrong, shape)
            .hoverable(interaction).pointerHoverIcon(PointerIcon.Hand)
            .clickable(interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(start = 5.dp, end = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(42.dp).background(ink, shape), Alignment.Center) {
            LauncherGlyph(icon, DlcColors.LauncherAccent, Modifier.size(20.dp))
        }
        Text(text, color = if (primary) ink else DlcColors.Text, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun LauncherMenu(controller: AppController, pack: LauncherPack?) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        ToolIcon(Glyph.Menu, launcherText("more"), 44.dp, framed = true) { expanded = true }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, containerColor = DlcColors.Panel) {
            @Composable
            fun item(label: String, run: () -> Unit) {
                DropdownMenuItem(
                    text = { Text(label, style = LocalDlcTextStyles.current.body) },
                    onClick = { expanded = false; run() },
                )
            }
            item(tr("dlc_manager.home.author_title"), controller::showAuthorWorkspace)
            if (pack?.available == true) {
                item(tr("dlc_manager.local.config"), controller::openLauncherConfig)
                item(launcherText("mods")) { controller.browse(pack.path.resolve("mods")) }
                item(launcherText("downloads")) { controller.openLocal(LocalTab.REMOTE) }
                item(tr("dlc_manager.notice"), controller::openLauncherNotice)
                item(launcherText("diagnostics")) { controller.diagnose(pack) }
            }
            item(launcherText("library"), controller::openLibrary)
        }
    }
}

@Composable
private fun Links(controller: AppController, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ToolIcon(Glyph.Globe, launcherText("website")) { controller.visit("https://dlcm.cozooo.com/") }
        ToolIcon(Glyph.QQ, launcherText("qq")) { controller.visit("https://qm.qq.com/q/z8ihWjUWoq") }
        ToolIcon(null, launcherText("manager_wiki")) { controller.visit("https://www.mcmod.cn/class/24146.html") }
        ToolIcon(Glyph.Headphones, launcherText("diagnostics")) {
            controller.launcher.selected?.let(controller::diagnose) ?: controller.openLibrary()
        }
        ToolIcon(Glyph.Gift, launcherText("presets")) { controller.openLocal(LocalTab.PRESET) }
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
