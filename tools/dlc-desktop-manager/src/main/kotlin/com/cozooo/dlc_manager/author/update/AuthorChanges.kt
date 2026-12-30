package com.cozooo.dlc_manager.author.update

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.core.DlcFileSize
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.LocalLanguage
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.ButtonVariant
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.DlcCheckbox
import com.cozooo.dlc_manager.ui.components.DlcDropdown
import com.cozooo.dlc_manager.ui.components.DlcPlainTooltipBox
import com.cozooo.dlc_manager.ui.components.DlcTextField

@Composable
internal fun AuthorChanges(state: AuthorUpdateController) {
    val project = state.project ?: return
    key(project.id) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val compact = maxWidth < 930.dp
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight().authorPanel()) {
                    ChangeList(state, compact)
                }
                Box(Modifier.width(if (compact) 278.dp else 324.dp).fillMaxHeight().authorPanel()) {
                    ReleaseForm(state, project)
                }
            }
        }
    }
}

@Composable
private fun ChangeList(state: AuthorUpdateController, compact: Boolean) {
    val snapshot = state.preview
    val changes = snapshot?.changes.orEmpty()
    val query = state.query.trim()
    val visible = remember(changes, query) {
        if (query.isBlank()) changes else changes.filter { it.path.contains(query, ignoreCase = true) }
    }
    val count = remember(visible, state.held) { visible.count { it.path !in state.held } }
    val scroll = rememberLazyListState()
    val styles = LocalDlcTextStyles.current
    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        DlcCheckbox(
            checked = visible.isNotEmpty() && count == visible.size,
            indeterminate = count > 0 && count < visible.size,
            onCheckedChange = { include -> state.include(visible.map { it.path }, include) },
            enabled = !state.busy && visible.isNotEmpty(),
            label = authorText("changes"),
        )
        DlcTextField(state.query, { state.query = it }, Modifier.weight(1f), placeholder = authorText("search"))
        Text("$count / ${visible.size}", style = styles.caption)
    }
    if (snapshot?.historical == true) {
        Text(authorText("historical"), Modifier.fillMaxWidth().background(DlcColors.WarnBg).padding(10.dp),
            color = DlcColors.Warn, style = styles.caption)
    }
    HorizontalDivider(color = DlcColors.Border)
    Box(Modifier.fillMaxSize()) {
        if (visible.isEmpty()) {
            val key = when {
                state.busy -> "loading"
                snapshot == null -> "scan_hint"
                changes.isEmpty() -> "unchanged"
                else -> "no_matches"
            }
            Text(authorText(key), Modifier.align(Alignment.Center).padding(22.dp), style = styles.muted)
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(end = 12.dp), state = scroll) {
                items(visible, key = { it.path }) { change -> ChangeRow(state, change, compact) }
            }
            VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
}

@Composable
private fun ChangeRow(state: AuthorUpdateController, change: PackChange, compact: Boolean) {
    val language = LocalLanguage.current
    val styles = LocalDlcTextStyles.current
    val path = change.path
    val included = path !in state.held
    val (label, color) = when {
        change.after == null -> "removed" to DlcColors.Error
        change.before == null -> "added" to DlcColors.Ok
        else -> "modified" to DlcColors.Accent
    }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val enabled = state.editable
    Row(Modifier.fillMaxWidth().hoverable(interaction)
        .background(if (hovered) DlcColors.FileRowHover else DlcColors.Panel)
        .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        DlcCheckbox(included, { state.include(listOf(path), it) }, enabled = enabled)
        Text(authorText(label), style = styles.caption, color = color, modifier = Modifier.width(55.dp))
        DlcPlainTooltipBox(path + "\n" + authorText("diff"), Modifier.weight(1f)) {
            Column(Modifier.fillMaxWidth().clickable(enabled = enabled) { state.showDiff(path) }
                .pointerHoverIcon(PointerIcon.Hand)) {
                Text(path.substringAfterLast('/'), style = styles.bodyStrong,
                    color = if (included) DlcColors.Text else DlcColors.TextMuted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(path.substringBeforeLast('/', "."), style = styles.caption, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }
        if (!compact) Text(DlcFileSize.format(change.after?.size ?: change.before?.size ?: -1L),
            style = styles.caption)
        if (change.after != null) {
            DlcDropdown(
                selected = state.options.overrides[path] ?: "auto",
                options = listOf("auto", "true", "false", "all", "none"),
                label = { I18n.trFor(language, "dlc_manager.author.update.override.$it") },
                onSelect = { value ->
                    val old = state.options.overrides
                    state.edit(state.options.copy(overrides = if (value == "auto") old - path else old + (path to value)))
                },
                modifier = Modifier.width(120.dp), enabled = included && enabled,
            )
        } else {
            Text(authorText(if (path.startsWith("mods/")) "hash_delete" else "delete"), style = styles.caption,
                modifier = Modifier.width(120.dp))
        }
    }
    HorizontalDivider(color = DlcColors.Border)
}

@Composable
private fun ReleaseForm(state: AuthorUpdateController, project: AuthorProject) {
    val scroll = rememberScrollState()
    val language = LocalLanguage.current
    val styles = LocalDlcTextStyles.current
    val options = state.options
    val enabled = state.editable
    val current = project.current
    var advanced by remember { mutableStateOf(options.advancedDc.isNotBlank() || options.updateManager.isNotBlank()) }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(authorText("release"), style = styles.modalTitle)
            Text(authorText("baseline", current.label()), style = styles.muted)
            Text(authorText("target"), style = styles.sectionTitle)
            DlcTextField(options.target.version, {
                state.edit(options.copy(target = options.target.copy(version = it)))
            }, Modifier.fillMaxWidth(), enabled = enabled)
            state.versionError?.let {
                Text(authorText(it), color = DlcColors.Warn, style = styles.caption)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(authorText("platform"), style = styles.sectionTitle)
                DlcDropdown(options.platform, listOf("universal", "client", "server"),
                    { state.edit(options.copy(platform = it)) },
                    { I18n.trFor(language, "dlc_manager.author.update.$it") }, Modifier.weight(1f), enabled = enabled)
            }
            HorizontalDivider(color = DlcColors.Border)
            val hasNotes = options.changelog.values.any { it.isNotBlank() }
            DlcButton(authorText(if (hasNotes) "notes_edit" else "notes_write"), state::showChangelog,
                Modifier.fillMaxWidth(), enabled = enabled)
            DlcCheckbox(options.rehearse, { state.edit(options.copy(rehearse = it)) },
                enabled = enabled, label = authorText("rehearse"))
            DlcCheckbox(options.semanticDc, { state.edit(options.copy(semanticDc = it)) },
                enabled = enabled, label = authorText("semantic"))
            DlcCheckbox(options.hidden, { state.edit(options.copy(hidden = it)) },
                enabled = enabled, label = authorText("hidden"))
            DlcButton(authorText(if (advanced) "collapse" else "advanced"), { advanced = !advanced },
                variant = ButtonVariant.GHOST)
            if (advanced) {
                Text(authorText("manager"), style = styles.sectionTitle)
                DlcTextField(options.updateManager, { state.edit(options.copy(updateManager = it)) },
                    Modifier.fillMaxWidth(), placeholder = authorText("manager_hint"), enabled = enabled)
                Text(authorText("custom"), style = styles.sectionTitle)
                Text("[update]  [file.move]  [file.modify]", style = styles.mono)
                DlcTextField(options.advancedDc, { state.edit(options.copy(advancedDc = it)) },
                    Modifier.fillMaxWidth().height(152.dp), enabled = enabled, singleLine = false, textStyle = styles.mono)
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}
