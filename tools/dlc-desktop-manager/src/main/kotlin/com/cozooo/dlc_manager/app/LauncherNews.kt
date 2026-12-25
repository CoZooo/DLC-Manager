package com.cozooo.dlc_manager.app

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.LocalLanguage
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.platform.PlatformDesktop
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.ChevronIcon
import com.cozooo.dlc_manager.ui.components.DlcFormattedText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Path

private enum class NewsTab(val label: String, val empty: String) {
    EVENTS("activity", "no_activity"),
    NOTICES("announcement", "no_notice"),
    NEWS("news", "no_news"),
}

@Composable
internal fun LauncherNews(controller: AppController, modifier: Modifier = Modifier, expanded: Boolean = false) {
    val path = controller.launcher.selected?.takeIf { it.available }?.path
    val language = LocalLanguage.current
    val shape = DlcColors.shapes.panel
    BoxWithConstraints(
        modifier.background(DlcColors.Panel.copy(alpha = 0.94f), shape)
            .border(1.dp, DlcColors.Border, shape).padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        val compact = maxHeight < 180.dp
        key(path, language) {
            PackNews(controller, path, language, compact, expanded)
        }
    }
}

@Composable
private fun PackNews(controller: AppController, path: Path?, language: String, compact: Boolean, expanded: Boolean) {
    if (path == null) {
        Text(tr("dlc_manager.launcher.no_pack"), style = LocalDlcTextStyles.current.muted)
        return
    }
    val result by produceState<Result<LauncherOverview>?>(null) {
        value = withContext(Dispatchers.IO) { runCatching { readLauncherOverview(path, language) } }
    }
    val overview = result?.getOrNull()
    if (overview == null) {
        val error = result?.exceptionOrNull()
        Text(
            if (error == null) tr("dlc_manager.status.loading")
            else tr("dlc_manager.status.load_failed", error.message.orEmpty()),
            style = LocalDlcTextStyles.current.muted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        return
    }
    if (expanded) {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(if (compact) 16.dp else 28.dp)) {
            Column(Modifier.weight(1.1f).fillMaxHeight().padding(vertical = if (compact) 6.dp else 12.dp)) {
                Text(launcherText("overview"), style = LocalDlcTextStyles.current.sectionTitle)
                Spacer(Modifier.height(if (compact) 10.dp else 16.dp))
                OverviewActions(controller, overview, true)
            }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                NewsFeed(controller, overview, compact)
            }
        }
    } else {
        Column(Modifier.fillMaxWidth()) {
            if (!compact) {
                Text(
                    launcherText("overview"),
                    style = LocalDlcTextStyles.current.sectionTitle,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
            }
            OverviewActions(controller, overview, false)
            NewsFeed(controller, overview, compact)
        }
    }
}

@Composable
private fun OverviewActions(controller: AppController, overview: LauncherOverview, expanded: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (expanded) 8.dp else 0.dp)) {
        val tile = if (expanded) Modifier.weight(1f).fillMaxHeight()
            .clip(DlcColors.shapes.row).background(DlcColors.RowHover) else Modifier.weight(1f)
        Stat(tr("dlc_manager.launcher.enabled"), overview.enabled, tile, expanded) {
            controller.openLocal(LocalTab.DLC)
        }
        Stat(tr(LocalTab.PRESET.labelKey), overview.presets, tile, expanded) {
            controller.openLocal(LocalTab.PRESET)
        }
        Stat(tr(LocalTab.PACK.labelKey), overview.packs, tile, expanded) {
            controller.openLocal(LocalTab.PACK)
        }
        Stat(tr("dlc_manager.launcher.updates"), overview.updates.size, tile, expanded) {
            controller.openLocal(LocalTab.UPDATE)
        }
    }
}

@Composable
private fun ColumnScope.NewsFeed(
    controller: AppController, overview: LauncherOverview, compact: Boolean,
) {
    var current by remember { mutableStateOf(NewsTab.EVENTS) }
    Row(
        Modifier.fillMaxWidth().selectableGroup().padding(top = if (compact) 2.dp else 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        for (tab in NewsTab.entries) {
            val active = current == tab
            Column(
                Modifier.selectable(active, role = Role.Tab) { current = tab },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    tr("dlc_manager.launcher." + tab.label),
                    style = LocalDlcTextStyles.current.bodyStrong,
                    color = if (active) DlcColors.Text else DlcColors.TextMuted,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                )
                Spacer(Modifier.width(38.dp).height(2.dp).background(if (active) DlcColors.Accent else Color.Transparent))
            }
        }
    }
    HorizontalDivider(color = DlcColors.Border)
    key(current) {
        val scroll = rememberScrollState()
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(end = 10.dp)) {
                Headlines(controller, overview, current)
            }
            VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
}

@Composable
private fun Stat(label: String, count: Int?, modifier: Modifier, expanded: Boolean, onClick: () -> Unit) {
    Column(
        modifier.pointerHoverIcon(PointerIcon.Hand).clickable(role = Role.Button, onClick = onClick).padding(vertical = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(count?.toString() ?: "–", style = LocalDlcTextStyles.current.title.copy(fontSize = if (expanded) 28.sp else 20.sp))
        if (expanded) Spacer(Modifier.height(4.dp))
        Text(label, style = LocalDlcTextStyles.current.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Headlines(controller: AppController, overview: LauncherOverview, tab: NewsTab) {
    val items = when (tab) {
        NewsTab.EVENTS -> if (overview.packs > 0) {
            overview.events + LauncherHeadline(tr(LocalTab.PACK.labelKey), tr("dlc_manager.common.count_items", overview.packs))
        } else {
            overview.events
        }
        NewsTab.NOTICES -> listOfNotNull(overview.notice)
        NewsTab.NEWS -> buildList {
            if (overview.version != null || overview.dlcVersion != null) {
                add(LauncherHeadline(tr("dlc_manager.update.current_version", overview.version ?: "-", overview.dlcVersion ?: "-"), ""))
            }
            addAll(overview.updates)
        }
    }
    if (items.isEmpty()) {
        Text(
            tr("dlc_manager.launcher." + tab.empty),
            style = LocalDlcTextStyles.current.muted,
            modifier = Modifier.padding(vertical = 10.dp),
        )
    }
    for (item in items) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) {
                when (tab) {
                    NewsTab.EVENTS -> if (item.url == null) controller.openLocal(LocalTab.PACK) else controller.openEvent(item)
                    NewsTab.NOTICES -> controller.openLauncherNotice()
                    NewsTab.NEWS -> controller.openLocal(LocalTab.UPDATE)
                }
            }.padding(vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Column(Modifier.weight(1f)) {
                DlcFormattedText(
                    item.title.ifBlank { tr("dlc_manager.launcher." + tab.label) },
                    style = LocalDlcTextStyles.current.bodyStrong,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.detail.isNotBlank()) {
                    DlcFormattedText(
                        item.detail, style = LocalDlcTextStyles.current.caption,
                        maxLines = if (tab == NewsTab.NOTICES) 3 else 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            ChevronIcon(Modifier.width(14.dp).height(14.dp).rotate(-90f))
        }
    }
}

private fun AppController.openEvent(item: LauncherHeadline) {
    val url = item.url ?: return
    modalController.openLink(
        title = item.title,
        message = buildString {
            append(I18n.tr("dlc_manager.redirect.prompt")).append('\n').append(url)
            if (item.prompt.isNotBlank()) append("\n\n").append(item.prompt)
        },
        onCopy = { copyToClipboard(url) },
        onOpen = {
            scope.launch {
                PlatformDesktop.openUrl(url).onFailure {
                    modalController.alert(item.title, I18n.tr("dlc_manager.status.open_failed", it.message.orEmpty()))
                }
            }
        },
    )
}
