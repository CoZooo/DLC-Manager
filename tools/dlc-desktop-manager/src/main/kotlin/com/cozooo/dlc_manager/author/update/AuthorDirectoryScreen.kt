package com.cozooo.dlc_manager.author.update

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.app.AppController
import com.cozooo.dlc_manager.core.DlcFileSize
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.ButtonVariant
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.DlcCheckbox
import com.cozooo.dlc_manager.ui.components.DlcPlainTooltipBox
import com.cozooo.dlc_manager.ui.components.DlcTextField
import com.cozooo.dlc_manager.ui.components.DocumentFileIcon
import com.cozooo.dlc_manager.ui.components.FolderFileIcon

@Composable
internal fun AuthorDirectoryScreen(app: AppController, state: AuthorDirectoryController) {
    val styles = LocalDlcTextStyles.current
    Column(Modifier.fillMaxSize().authorPanel()) {
        DirectoryRow {
            DlcButton(tr("dlc_manager.workspace.back"), state::back, enabled = !state.busy)
            val title = if (state.release != null) authorText("release_files", state.release.version.label())
                else authorText("directory")
            Text(title, style = styles.modalTitle)
            Text(app.authorUpdates.project?.name.orEmpty(), style = styles.muted, modifier = Modifier.weight(1f),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (state.page == DirectoryPage.FILES) {
                if (state.release == null) {
                    DlcButton(authorText("mkdir"), state::newFolder, enabled = !state.busy)
                    DlcButton(authorText("operations"), state::showOperations, enabled = !state.busy)
                }
                DlcButton(tr("dlc_manager.files.refresh"), { state.open(state.folder) }, enabled = !state.busy)
            }
        }
        HorizontalDivider(color = DlcColors.Border)
        when (state.page) {
            DirectoryPage.FILES -> DirectoryFiles(state)
            DirectoryPage.NEW_FOLDER -> {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(authorText("mkdir_in", "/" + state.folder), style = styles.bodyStrong)
                    DlcTextField(state.name, { state.name = it }, Modifier.fillMaxWidth(),
                        placeholder = authorText("directory_name"), enabled = !state.busy)
                }
            }
            DirectoryPage.OPERATIONS -> OperationList(state)
            DirectoryPage.REVIEW -> ReviewFiles(state)
        }
    }
}

@Composable
internal fun DirectoryActions(app: AppController, state: AuthorDirectoryController) {
    when (state.page) {
        DirectoryPage.FILES -> {
            if (state.release == null) {
                DlcButton(authorText("import_files"), { state.importItems(app.windowProvider(), directory = false) })
                DlcButton(authorText("import_folder"), { state.importItems(app.windowProvider(), directory = true) })
                DlcButton(authorText("archive"), state::reviewSelection, enabled = state.selected.isNotEmpty())
            } else {
                DlcButton(authorText("restore"), state::reviewSelection,
                    enabled = state.selected.isNotEmpty(), variant = ButtonVariant.PRIMARY)
            }
        }
        DirectoryPage.NEW_FOLDER -> DlcButton(authorText("mkdir"), state::createFolder,
            enabled = state.name.isNotBlank(), variant = ButtonVariant.PRIMARY)
        DirectoryPage.REVIEW -> {
            DlcButton(tr("dlc_manager.common.cancel"), state::back)
            DlcButton(authorText("apply", state.selected.size), state::apply, enabled = state.selected.isNotEmpty(),
                variant = if (state.changes.any { it.after == null && it.path in state.selected }) {
                    ButtonVariant.DANGER
                } else ButtonVariant.PRIMARY)
        }
        DirectoryPage.OPERATIONS -> Unit
    }
}

@Composable
private fun DirectoryFiles(state: AuthorDirectoryController) {
    val styles = LocalDlcTextStyles.current
    val search = state.query.trim()
    val visible = remember(search, state.entries) {
        state.entries.filter { it.path.substringAfterLast('/').contains(search, ignoreCase = true) }
    }
    DirectoryRow {
        val count = remember(visible, state.selected) { visible.count { it.path in state.selected } }
        DlcCheckbox(checked = visible.isNotEmpty() && count == visible.size,
            onCheckedChange = { state.select(visible.map { it.path }, it) },
            enabled = !state.busy && visible.isNotEmpty(),
            indeterminate = count > 0 && count < visible.size)
        DlcButton(tr("dlc_manager.files.up"), { state.open(state.folder.substringBeforeLast('/', "")) },
            enabled = !state.busy && state.folder.isNotEmpty())
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            DlcButton(authorText("root"), { state.open("") }, enabled = !state.busy, variant = ButtonVariant.GHOST)
            val parts = state.folder.split('/').filter { it.isNotEmpty() }
            parts.forEachIndexed { index, segment ->
                Text("/", style = styles.muted)
                DlcButton(segment, { state.open(parts.take(index + 1).joinToString("/")) },
                    enabled = !state.busy, variant = ButtonVariant.GHOST)
            }
        }
        DlcTextField(state.query, { state.query = it }, Modifier.width(210.dp),
            placeholder = tr("dlc_manager.files.search_prompt"))
    }
    key(state.folder) {
        FileTable(visible.isEmpty(), authorText(if (search.isEmpty()) "empty" else "no_matches")) {
            items(visible, key = { it.path }) { item ->
                val selected = item.path in state.selected
                DirectoryRow(selected) {
                    DlcCheckbox(selected, { state.select(listOf(item.path), it) }, enabled = !state.busy)
                    if (item.directory) FolderFileIcon() else DocumentFileIcon()
                    Text(item.path.substringAfterLast('/'), style = styles.bodyStrong, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).clickable(enabled = !state.busy) {
                            if (item.directory) state.open(item.path) else state.select(listOf(item.path), !selected)
                        }.pointerHoverIcon(PointerIcon.Hand))
                    Text(if (item.directory) tr("dlc_manager.files.type_directory") else DlcFileSize.format(item.size),
                        style = styles.caption)
                }
            }
        }
    }
}

@Composable
private fun ReviewFiles(state: AuthorDirectoryController) {
    val styles = LocalDlcTextStyles.current
    val paths = remember(state.changes) { state.changes.map { it.path } }
    DirectoryRow {
        DlcCheckbox(paths.isNotEmpty() && state.selected.size == paths.size, { state.select(paths, it) },
            enabled = !state.busy && paths.isNotEmpty(),
            indeterminate = state.selected.isNotEmpty() && state.selected.size < paths.size)
        Text(authorText("action." + state.action), style = styles.modalTitle)
        Text(authorText(if (state.action == "archive") "archive_note" else "review_note"),
            style = styles.muted, modifier = Modifier.weight(1f))
    }
    FileTable(paths.isEmpty(), authorText("unchanged_files")) {
        items(state.changes, key = { it.path }) { change ->
            val selected = change.path in state.selected
            val (label, color) = when {
                change.after == null -> "removed" to DlcColors.Error
                change.before == null -> "added" to DlcColors.Ok
                else -> "overwrite" to DlcColors.Warn
            }
            DirectoryRow(selected) {
                DlcCheckbox(selected, { state.select(listOf(change.path), it) }, enabled = !state.busy)
                Text(authorText(label), style = styles.sectionTitle, color = color, modifier = Modifier.width(86.dp))
                DlcPlainTooltipBox(change.path, Modifier.weight(1f)) {
                    Text(change.path, style = styles.body, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                val from = change.before?.size?.let(DlcFileSize::format)
                val to = change.after?.size?.let(DlcFileSize::format)
                Text(listOfNotNull(from, to).joinToString(" → "), style = styles.muted)
            }
        }
    }
}

@Composable
private fun OperationList(state: AuthorDirectoryController) {
    val styles = LocalDlcTextStyles.current
    FileTable(state.operations.isEmpty(), authorText("no_operations")) {
        items(state.operations, key = { it.id }) { operation ->
            DirectoryRow {
                Text(authorText("action." + operation.kind), style = styles.sectionTitle,
                    modifier = Modifier.width(115.dp))
                Column(Modifier.weight(1f)) {
                    Text(operation.createdAt, style = styles.body)
                    Text(operation.paths.joinToString(limit = 4), style = styles.muted,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Text(tr("dlc_manager.common.count_items", operation.paths.size), style = styles.caption)
                DlcButton(authorText("undo"), { state.undo(operation) }, enabled = !state.busy)
            }
        }
    }
}

@Composable
private fun DirectoryRow(selected: Boolean = false, content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().background(if (selected) DlcColors.FileRowSelected else DlcColors.Panel)
        .padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp), content = content)
}

@Composable
private fun FileTable(empty: Boolean, hint: String, content: LazyListScope.() -> Unit) {
    val scroll = rememberLazyListState()
    HorizontalDivider(color = DlcColors.Border)
    Box(Modifier.fillMaxSize()) {
        if (empty) Text(hint, style = LocalDlcTextStyles.current.muted, modifier = Modifier.align(Alignment.Center))
        LazyColumn(Modifier.fillMaxSize().padding(end = 12.dp), state = scroll, content = content)
        VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}
