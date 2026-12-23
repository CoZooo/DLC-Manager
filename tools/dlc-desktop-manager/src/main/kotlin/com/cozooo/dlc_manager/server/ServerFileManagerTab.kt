package com.cozooo.dlc_manager.server

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cozooo.dlc_manager.client.server.DlcServerFileEntry
import com.cozooo.dlc_manager.core.DlcFileSize
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.model.ServerFileSearchModel
import com.cozooo.dlc_manager.platform.PlatformDesktop
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.ButtonVariant
import com.cozooo.dlc_manager.ui.components.DlcActionPanel
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.DlcCheckbox
import com.cozooo.dlc_manager.ui.components.DlcTextField
import com.cozooo.dlc_manager.ui.components.DlcToolbar
import com.cozooo.dlc_manager.ui.components.DocumentFileIcon
import com.cozooo.dlc_manager.ui.components.FolderFileIcon
import com.cozooo.dlc_manager.ui.components.ModalController
import dev.nucleusframework.application.NucleusWindow
import kotlinx.coroutines.launch
import java.nio.file.Path
import java.util.Locale

data class ServerFileRow(
    val name: String,
    val directory: Boolean,
    val size: Long,
)

@Stable
class ServerFileManagerTab(
    val store: ServerConnectionStore,
    private val modalController: ModalController,
    private val windowProvider: () -> NucleusWindow?,
) {
    private val allEntries = mutableListOf<ServerFileRow>()
    val entries = mutableStateListOf<ServerFileRow>()
    private val selectedNames = LinkedHashSet<String>()

    var selectionRevision by mutableStateOf(0)
        private set
    var currentPath by mutableStateOf("")
        private set
    var pathLabel by mutableStateOf("/")
        private set
    var countText by mutableStateOf(I18n.tr("dlc_manager.common.count_items", 0))
        private set
    var statusText by mutableStateOf(I18n.tr("dlc_manager.status.disconnected"))
        private set
    var searchText by mutableStateOf("")
        private set

    private var selectionAnchor = -1
    private var loadedForCurrentConnection = false

    init {
        store.scope.launch {
            store.connected.collect { connected -> clearConnectionState(connected) }
        }
    }

    fun onTabSelected() {
        if (!loadedForCurrentConnection && store.isConnected) {
            loadedForCurrentConnection = true
            listPath(currentPath)
        }
    }

    fun updateSearch(value: String) {
        searchText = value
        applySearchFilter(value)
    }

    fun goUp() = listPath(parentPath(currentPath))
    fun refresh() = listPath(currentPath)

    fun enterDirectory(row: ServerFileRow) {
        if (row.directory) listPath(childPath(currentPath, row.name))
    }

    fun isSelected(row: ServerFileRow): Boolean = row.name in selectedNames

    fun toggleRowSelection(row: ServerFileRow) {
        if (!selectedNames.add(row.name)) selectedNames.remove(row.name)
        selectionRevision++
    }

    fun selectAt(index: Int, toggle: Boolean, range: Boolean) {
        val row = entries.getOrNull(index) ?: return
        when {
            range && selectionAnchor in entries.indices -> {
                if (!toggle) selectedNames.clear()
                val start = minOf(selectionAnchor, index)
                val end = maxOf(selectionAnchor, index)
                for (i in start..end) entries.getOrNull(i)?.let { selectedNames.add(it.name) }
            }
            toggle -> {
                if (!selectedNames.add(row.name)) selectedNames.remove(row.name)
                selectionAnchor = index
            }
            else -> {
                selectedNames.clear()
                selectedNames.add(row.name)
                selectionAnchor = index
            }
        }
        selectionRevision++
    }

    fun selectAll() {
        selectedNames.clear()
        entries.forEach { selectedNames.add(it.name) }
        selectionAnchor = if (entries.isEmpty()) -1 else 0
        selectionRevision++
    }

    fun selectNone() {
        selectedNames.clear()
        selectionAnchor = -1
        selectionRevision++
    }

    fun invertSelection() {
        val next = entries.map { it.name }.filter { it !in selectedNames }
        selectedNames.clear()
        selectedNames.addAll(next)
        selectionAnchor = if (entries.isEmpty()) -1 else 0
        selectionRevision++
    }

    fun uploadFiles() {
        if (!store.isConnected) return
        store.scope.launch {
            val files = PlatformDesktop.pickMultipleFiles(
                window = windowProvider(),
                title = I18n.tr("dlc_manager.files.choose_upload"),
            )
            if (files.isEmpty()) return@launch
            val remotePaths = files.map { childPath(currentPath, it.fileName.toString()) }
            statusText = I18n.tr("dlc_manager.files.uploading")
            store.runAsync(
                action = { session ->
                    files.forEachIndexed { idx, file -> store.uploadFile(session, remotePaths[idx], file) }
                },
                onSuccess = {
                    reloadAfterOp(I18n.tr("dlc_manager.files.upload_done", summarizeRemotePaths(remotePaths)))
                },
                onError = { err ->
                    statusText = I18n.tr("dlc_manager.files.upload_failed", ServerConnectionStore.safeMessage(err))
                },
            )
        }
    }

    fun downloadSelected() {
        if (!store.isConnected) return
        val selected = selectedRows()
        if (selected.any { it.directory }) {
            statusText = I18n.tr("dlc_manager.files.download_folder_unsupported")
            return
        }
        val remotePaths = selected.map { childPath(currentPath, it.name) }
        if (remotePaths.isEmpty()) {
            statusText = I18n.tr("dlc_manager.files.select_or_enter_path")
            return
        }
        store.scope.launch {
            val dir = PlatformDesktop.pickDirectory(
                window = windowProvider(),
                title = I18n.tr("dlc_manager.files.choose_save_dir"),
            ) ?: return@launch
            statusText = I18n.tr("dlc_manager.status.downloading_short")
            store.runAsync(
                action = { session -> remotePaths.map { store.downloadFile(session, it, dir) } },
                onSuccess = { saved ->
                    statusText = I18n.tr("dlc_manager.files.download_done", summarizePaths(saved))
                },
                onError = { err ->
                    statusText = I18n.tr("dlc_manager.status.download_failed", ServerConnectionStore.safeMessage(err))
                },
            )
        }
    }

    fun confirmDeleteSelected() {
        val remotePaths = selectedRows().map { childPath(currentPath, it.name) }
        if (remotePaths.isEmpty()) {
            statusText = I18n.tr("dlc_manager.files.select_or_enter_path")
            return
        }
        modalController.confirm(
            title = I18n.tr("dlc_manager.files.delete_title"),
            message = I18n.tr("dlc_manager.files.delete_confirm", summarizeRemotePaths(remotePaths)),
            confirmText = I18n.tr("dlc_manager.common.confirm"),
            cancelText = I18n.tr("dlc_manager.common.cancel"),
            confirmVariant = ButtonVariant.DANGER,
            onConfirm = {
                statusText = I18n.tr("dlc_manager.status.deleting")
                store.runAsync(
                    action = { session -> remotePaths.forEach { store.deleteFile(session, it) } },
                    onSuccess = {
                        reloadAfterOp(I18n.tr("dlc_manager.files.deleted", summarizeRemotePaths(remotePaths)))
                    },
                    onError = { err ->
                        statusText = I18n.tr("dlc_manager.pack.delete_failed", ServerConnectionStore.safeMessage(err))
                    },
                )
            },
        )
    }

    private fun clearConnectionState(connected: Boolean) {
        loadedForCurrentConnection = false
        selectedNames.clear()
        selectionAnchor = -1
        allEntries.clear()
        entries.clear()
        searchText = ""
        currentPath = ""
        pathLabel = "/"
        countText = I18n.tr("dlc_manager.common.count_items", 0)
        statusText = I18n.tr(if (connected) "dlc_manager.status.no_data" else "dlc_manager.status.disconnected")
        selectionRevision++
    }

    private fun listPath(path: String) {
        if (!store.isConnected) {
            statusText = I18n.tr("dlc_manager.status.disconnected")
            return
        }
        val normalized = normalizePath(path)
        val pathChanged = normalizePath(currentPath) != normalized
        currentPath = normalized
        pathLabel = if (normalized.isBlank()) "/" else "/$normalized"
        statusText = I18n.tr("dlc_manager.status.loading")
        store.runAsync(
            action = { store.listFiles(it, normalized) },
            onSuccess = { list ->
                selectedNames.clear()
                selectionAnchor = -1
                allEntries.clear()
                allEntries.addAll(formatEntries(list))
                if (pathChanged) {
                    searchText = ""
                    applySearchFilter("")
                } else {
                    applySearchFilter(searchText)
                }
                statusText = I18n.tr("dlc_manager.status.loaded")
            },
            onError = { err ->
                statusText = I18n.tr("dlc_manager.status.failed", ServerConnectionStore.safeMessage(err))
            },
        )
    }

    private fun reloadAfterOp(completionMessage: String) {
        store.runAsync(
            action = { store.listFiles(it, currentPath) },
            onSuccess = { list ->
                selectedNames.clear()
                selectionAnchor = -1
                allEntries.clear()
                allEntries.addAll(formatEntries(list))
                applySearchFilter(searchText)
                statusText = completionMessage
            },
            onError = { statusText = completionMessage },
        )
    }

    private fun applySearchFilter(query: String) {
        val filtered = ServerFileSearchModel.filter(allEntries, query, ServerFileRow::name)
        entries.clear()
        entries.addAll(filtered)
        val visible = entries.map { it.name }.toSet()
        selectedNames.retainAll(visible)
        if (entries.isEmpty()) selectionAnchor = -1
        else if (selectionAnchor >= entries.size) selectionAnchor = entries.size - 1
        countText = I18n.tr("dlc_manager.common.count_items", entries.size)
        selectionRevision++
    }

    private fun selectedRows(): List<ServerFileRow> = entries.filter { it.name in selectedNames }

    private fun formatEntries(list: List<DlcServerFileEntry>): List<ServerFileRow> =
        list.mapNotNull { entry ->
            val name = entry.name ?: return@mapNotNull null
            ServerFileRow(name, entry.dir, entry.size)
        }.sortedWith(compareByDescending<ServerFileRow> { it.directory }.thenBy { it.name.lowercase(Locale.ROOT) })

    private fun normalizePath(path: String): String =
        path.trim().replace('\\', '/').trim('/').let { if (it == "/") "" else it }

    private fun childPath(parent: String, child: String): String {
        val p = normalizePath(parent)
        val c = normalizePath(child)
        return when {
            p.isBlank() -> c
            c.isBlank() -> p
            else -> "$p/$c"
        }
    }

    private fun parentPath(path: String): String {
        val n = normalizePath(path)
        val slash = n.lastIndexOf('/')
        return if (slash <= 0) "" else n.substring(0, slash)
    }

    private fun summarizeRemotePaths(paths: List<String>): String =
        if (paths.size == 1) paths.first() else paths.joinToString("\n")

    private fun summarizePaths(paths: List<Path>): String =
        if (paths.size == 1) paths.first().toString() else I18n.tr("dlc_manager.common.count_items", paths.size)
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun ServerFileManagerTabView(tab: ServerFileManagerTab) {
    val connected by tab.store.connected.collectAsState()
    val listState = rememberLazyListState()
    val rev = tab.selectionRevision

    Column(modifier = Modifier.fillMaxSize().background(DlcColors.Bg)) {
        DlcToolbar {
            DlcButton(text = tr("dlc_manager.files.up"), enabled = connected, onClick = tab::goUp)
            DlcButton(text = tr("dlc_manager.files.refresh"), variant = ButtonVariant.PRIMARY, enabled = connected, onClick = tab::refresh)
            Text(tr("dlc_manager.files.current_path"), style = LocalDlcTextStyles.current.muted)
            Text(tab.pathLabel, style = LocalDlcTextStyles.current.bodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(tab.countText, style = LocalDlcTextStyles.current.muted)
            Text(
                text = tab.statusText,
                style = LocalDlcTextStyles.current.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            DlcTextField(
                value = tab.searchText,
                onValueChange = tab::updateSearch,
                placeholder = tr("dlc_manager.files.search_prompt"),
                enabled = connected,
                modifier = Modifier.width(180.dp),
            )
            DlcButton(text = tr("dlc_manager.local.select_all"), enabled = connected, onClick = tab::selectAll)
            DlcButton(text = tr("dlc_manager.local.select_none"), enabled = connected, onClick = tab::selectNone)
            DlcButton(text = tr("dlc_manager.local.invert"), enabled = connected, onClick = tab::invertSelection)
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .background(DlcColors.Panel, RoundedCornerShape(8.dp))
                .border(BorderStroke(1.dp, DlcColors.Border), RoundedCornerShape(8.dp)),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(end = 10.dp),
                contentPadding = PaddingValues(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                itemsIndexed(
                    items = tab.entries,
                    key = { _, item -> "${item.directory}:${item.name}" },
                ) { index, row ->
                    val selected = rev >= 0 && tab.isSelected(row)
                    val rowInteraction = remember(row.name, index) { MutableInteractionSource() }
                    val hovered by rowInteraction.collectIsHoveredAsState()
                    val rowBg = when {
                        selected && hovered -> DlcColors.FileRowHover
                        selected -> DlcColors.FileRowSelected
                        hovered -> DlcColors.FileRowHover
                        else -> DlcColors.Panel
                    }
                    val rowBorder = if (selected) Color(0xFFB8C9E8) else Color(0xFFB8C9E8).copy(alpha = 0f)
                    val rowShape = RoundedCornerShape(5.dp)
                    var lastToggle by remember(row.name, index) { mutableStateOf(false) }
                    var lastRange by remember(row.name, index) { mutableStateOf(false) }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(rowBg, rowShape)
                            .border(BorderStroke(1.dp, rowBorder), rowShape)
                            .hoverable(rowInteraction)
                            .onPointerEvent(PointerEventType.Press) { event ->
                                lastToggle = event.keyboardModifiers.isCtrlPressed || event.keyboardModifiers.isMetaPressed
                                lastRange = event.keyboardModifiers.isShiftPressed
                            }
                            .pointerInput(row.name, index) {
                                detectTapGestures(
                                    onDoubleTap = { if (row.directory) tab.enterDirectory(row) },
                                    onTap = { tab.selectAt(index, toggle = lastToggle, range = lastRange) },
                                )
                            }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        DlcCheckbox(
                            checked = selected,
                            onCheckedChange = { tab.toggleRowSelection(row) },
                        )
                        if (row.directory) {
                            FolderFileIcon()
                        } else {
                            DocumentFileIcon()
                        }
                        Text(
                            text = row.name,
                            style = LocalDlcTextStyles.current.bodyStrong,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            modifier = Modifier.width(92.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            val pillShape = RoundedCornerShape(999.dp)
                            val pillBg = if (row.directory) DlcColors.AccentHover else Color(0xFFF2F4F7)
                            val pillBorder = if (row.directory) Color(0xFFB8C9E8) else Color(0xFFC7CED8)
                            val pillFg = if (row.directory) Color(0xFF315A9C) else DlcColors.Neutral
                            Box(
                                modifier = Modifier
                                    .background(pillBg, pillShape)
                                    .border(BorderStroke(1.dp, pillBorder), pillShape)
                                    .padding(horizontal = 10.dp, vertical = 3.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = tr(if (row.directory) "dlc_manager.files.type_directory" else "dlc_manager.files.type_file"),
                                    style = LocalDlcTextStyles.current.caption.copy(
                                        color = pillFg,
                                        fontSize = 12.sp,
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Text(
                            text = if (row.directory) "" else DlcFileSize.format(row.size),
                            style = LocalDlcTextStyles.current.muted,
                            textAlign = TextAlign.End,
                            modifier = Modifier.width(88.dp),
                        )
                    }
                }
            }
            VerticalScrollbar(
                adapter = rememberScrollbarAdapter(listState),
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp),
            )
        }

        DlcActionPanel {
            DlcButton(text = tr("dlc_manager.files.upload_file"), enabled = connected, onClick = tab::uploadFiles)
            DlcButton(text = tr("dlc_manager.files.download_file"), enabled = connected, onClick = tab::downloadSelected)
            DlcButton(
                text = tr("dlc_manager.server.files_delete"),
                variant = ButtonVariant.DANGER,
                enabled = connected,
                onClick = tab::confirmDeleteSelected,
            )
            Spacer(Modifier.weight(1f))
        }
    }
}
