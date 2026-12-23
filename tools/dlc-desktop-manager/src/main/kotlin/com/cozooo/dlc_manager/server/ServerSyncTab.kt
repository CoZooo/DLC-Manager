package com.cozooo.dlc_manager.server

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.client.server.DlcServerEntry
import com.cozooo.dlc_manager.client.server.DlcServerSession
import com.cozooo.dlc_manager.client.sync.DlcSyncAdapter
import com.cozooo.dlc_manager.core.DlcFileSize
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.ButtonVariant
import com.cozooo.dlc_manager.ui.components.DlcActionPanel
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.DlcCheckbox
import com.cozooo.dlc_manager.ui.components.DlcDropdown
import com.cozooo.dlc_manager.ui.components.DlcProgressBar
import com.cozooo.dlc_manager.ui.components.DlcToolbar
import com.cozooo.dlc_manager.ui.components.DlcTooltipBox
import com.cozooo.dlc_manager.ui.components.ModalAction
import com.cozooo.dlc_manager.ui.components.ModalContent
import com.cozooo.dlc_manager.ui.components.ModalController
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import com.cozooo.dlc_manager.sync.DlcSyncClient
import com.cozooo.dlc_manager.sync.DlcSyncEndpoint
import com.cozooo.dlc_manager.sync.DlcSyncFailure
import com.cozooo.dlc_manager.sync.DlcSyncModel
import com.cozooo.dlc_manager.sync.DlcSyncModel.Category
import com.cozooo.dlc_manager.sync.DlcSyncModel.Direction
import com.cozooo.dlc_manager.sync.DlcSyncModel.Item
import com.cozooo.dlc_manager.sync.DlcSyncModel.Mode
import com.cozooo.dlc_manager.sync.DlcSyncModel.Peer
import com.google.gson.JsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.SocketException
import java.util.Locale

@Stable
class ServerSyncTab(
    val store: ServerConnectionStore,
    private val modalController: ModalController,
    private val gameDirTextProvider: () -> String,
    private val gameDirSelectedProvider: () -> Boolean,
    private val onChooseGameDir: () -> Unit,
    private val onReadLocalFiles: () -> Unit,
) {
    private var localItems: List<Item> = emptyList()
    private var remoteItems: List<Item> = emptyList()
    private var allRows: List<DlcSyncModel.Row> = emptyList()
    private val selectedKeys = LinkedHashSet<String>()

    var visibleRows = mutableStateListOf<DlcSyncModel.Row>()
        private set
    var selectionRevision by mutableStateOf(0)
        private set
    var mode by mutableStateOf(Mode.CONFIG)
        private set
    var direction by mutableStateOf(Direction.PUSH)
        private set
    var category by mutableStateOf(Category.ALL)
        private set
    var syncStates by mutableStateOf(true)
        private set
    var includeSettings by mutableStateOf(false)
        private set
    var statusText by mutableStateOf("")
        private set
    var busy by mutableStateOf(false)
        private set
    var syncing by mutableStateOf(false)
        private set
    var loaded by mutableStateOf(false)
        private set
    var progressValue by mutableStateOf<Float?>(null)
        private set
    var canRollback by mutableStateOf(false)
        private set

    @Volatile private var activeClient: DlcSyncClient? = null
    @Volatile private var rollbackClient: DlcSyncClient? = null
    @Volatile private var rollbackEntry: DlcServerEntry? = null
    @Volatile private var connectingSocket: AutoCloseable? = null
    @Volatile private var cancelRequested = false

    val isBusy: Boolean get() = busy
    val gameDirText: String get() = gameDirTextProvider()
    val isReady: Boolean get() = gameDirSelectedProvider() && store.isConnected
    val hasStateDifferences: Boolean get() = DlcSyncModel.hasStateDifferences(localItems, remoteItems)
    val hasSettingsRow: Boolean get() = settingsRow() != null
    val hasSelectionToExecute: Boolean get() = selectedRows().isNotEmpty()
    val cancelRequestedState: Boolean get() = cancelRequested

    fun onTabSelected() {
        refreshVisibleRows()
    }

    fun onStorageContextChanged() {
        if (busy) {
            cancel()
        } else {
            rollbackClient = null
            rollbackEntry = null
            canRollback = false
            loaded = false
            localItems = emptyList()
            remoteItems = emptyList()
            replan()
        }
    }

    fun chooseGameDirectory() {
        if (!busy) onChooseGameDir()
    }

    fun readLocalFiles() {
        if (!busy) onReadLocalFiles()
    }

    fun selectMode(next: Mode) {
        if (busy) return
        mode = next
        replan()
    }

    fun selectDirection(next: Direction) {
        if (busy) return
        direction = next
        replan()
    }

    fun toggleSyncStates(checked: Boolean) {
        if (busy) return
        syncStates = checked
        replan()
    }

    fun toggleIncludeSettings(checked: Boolean) {
        if (busy) return
        includeSettings = checked
        selectionRevision++
    }

    fun selectCategory(next: Category) {
        if (busy) return
        category = next
        refreshVisibleRows()
    }

    fun isRowSelected(row: DlcSyncModel.Row): Boolean = row.key in selectedKeys

    fun toggleRow(row: DlcSyncModel.Row) {
        if (busy) return
        if (!selectedKeys.add(row.key)) selectedKeys.remove(row.key)
        selectionRevision++
    }

    fun toggleSelectAllVisible() {
        if (busy) return
        val shown = visibleRows.toList()
        val allSelected = shown.isNotEmpty() && shown.all { it.key in selectedKeys }
        if (allSelected) shown.forEach { selectedKeys.remove(it.key) }
        else shown.forEach { selectedKeys.add(it.key) }
        selectionRevision++
    }

    fun allVisibleSelected(): Boolean = visibleRows.isNotEmpty() && visibleRows.all { it.key in selectedKeys }
    fun someVisibleSelected(): Boolean = visibleRows.any { it.key in selectedKeys } && !allVisibleSelected()

    fun compare() {
        if (busy || !isReady) return
        loaded = false
        localItems = emptyList()
        remoteItems = emptyList()
        allRows = emptyList()
        selectedKeys.clear()
        refreshVisibleRows()
        val entry = store.currentEntry() ?: return
        runWork(synchronizing = false) {
            DlcSyncEndpoint(DlcSyncAdapter()).use { endpoint ->
                connect(entry).use { session ->
                    val left = DlcSyncClient.manifest(endpoint) { cancelRequested }
                    val right = DlcSyncClient.manifest(peer(session)) { cancelRequested }
                    withContext(Dispatchers.Main) {
                        localItems = left
                        remoteItems = right
                        loaded = true
                        statusText = ""
                        replan()
                    }
                }
            }
        }
    }

    fun onExecuteOrCancel() {
        if (syncing) {
            cancel()
            return
        }
        if (busy || !isReady) return
        val chosen = selectedRows()
        if (chosen.isEmpty()) return
        modalController.confirm(
            title = trSync("title"),
            message = trSync("confirm", chosen.size),
            confirmText = I18n.tr("dlc_manager.confirm_yes"),
            cancelText = I18n.tr("dlc_manager.confirm_no"),
            onConfirm = { execute(chosen) },
        )
    }

    private fun execute(chosen: List<DlcSyncModel.Row>) {
        val entry = store.currentEntry() ?: return
        val selectedMode = mode
        val withStates = syncStates
        runWork(synchronizing = true) {
            rollbackClient = null
            withContext(Dispatchers.Main) { canRollback = false }
            DlcSyncEndpoint(DlcSyncAdapter()).use { endpoint ->
                connect(entry).use { session ->
                    val client = DlcSyncClient(endpoint, peer(session), control(entry))
                    activeClient = client
                    rollbackClient = client
                    rollbackEntry = entry
                    if (cancelRequested) client.cancel()
                    try {
                        val result = client.execute(chosen, selectedMode, withStates) { phase, resource, done, total ->
                            store.scope.launch {
                                progressValue = if (total > 0 && phase != "restoring") (done / total.toFloat()).coerceIn(0f, 1f) else null
                                val amount = if (phase == "transferring" || phase == "downloading") {
                                    DlcFileSize.formatProgress(done, total)
                                } else {
                                    "$done${if (total >= 0) "/$total" else ""}"
                                }
                                statusText = "${trSync(phase)} ${resource.substringAfterLast('/')} $amount"
                            }
                        }
                        val message = buildString {
                            append(trSync(if (result.canceled) "canceled" else "finished", result.completed, result.errors.size))
                            if (result.requiresRestart) append(' ').append(trSync("restart"))
                            if (result.succeeded.isNotEmpty()) {
                                append('\n').append(result.succeeded.joinToString("\n") { trSync("succeeded_item", it) })
                            }
                            if (result.errors.isNotEmpty()) {
                                append('\n').append(result.errors.joinToString("\n"))
                            }
                        }
                        val updatesReady = chosen.any {
                            DlcSyncModel.category(it.source) == Category.UPDATE && it.key in result.succeeded
                        }
                        if (result.canceled) {
                            withContext(Dispatchers.Main) { statusText = message }
                            return@use
                        }
                        val left = DlcSyncClient.manifest(endpoint) { cancelRequested }
                        val right = DlcSyncClient.manifest(peer(session)) { cancelRequested }
                        withContext(Dispatchers.Main) {
                            statusText = message + if (updatesReady) "\n${trSync("updates_ready")}" else ""
                            localItems = left
                            remoteItems = right
                            replan()
                        }
                        if (result.errors.isNotEmpty()) {
                            throw SyncCollectedFailure(result.errors.joinToString("\n"))
                        }
                    } finally {
                        activeClient = null
                    }
                }
            }
        }
    }

    fun rollback() {
        val client = rollbackClient ?: return
        val entry = rollbackEntry ?: return
        if (busy || !client.canRollback()) return
        runWork(synchronizing = false) {
            withContext(Dispatchers.Main) { statusText = trSync("restoring") }
            DlcSyncEndpoint(DlcSyncAdapter()).use { endpoint ->
                connect(entry).use { session ->
                    client.rollback(endpoint, peer(session))
                    val left = DlcSyncClient.manifest(endpoint)
                    val right = DlcSyncClient.manifest(peer(session))
                    withContext(Dispatchers.Main) {
                        localItems = left
                        remoteItems = right
                        statusText = trSync("restored")
                        replan()
                    }
                }
            }
        }
    }

    fun cancel() {
        if (!busy || cancelRequested) return
        cancelRequested = true
        val client = activeClient
        if (client != null) {
            if (!client.cancel()) {
                cancelRequested = false
                return
            }
            statusText = trSync("restoring")
            progressValue = null
        } else {
            runCatching { connectingSocket?.close() }
        }
        selectionRevision++
    }

    private fun runWork(synchronizing: Boolean, work: suspend () -> Unit) {
        if (busy) return
        var failureReason: String? = null
        cancelRequested = false
        syncing = synchronizing
        busy = true
        progressValue = null
        statusText = trSync("working")
        selectionRevision++
        store.scope.launch {
            try {
                withContext(Dispatchers.IO) { work() }
            } catch (err: Exception) {
                val reason = err.message?.takeIf { it.isNotBlank() } ?: err.javaClass.simpleName
                if (synchronizing && !cancelRequested) {
                    failureReason = if (failureReason == null) reason else "$failureReason\n$reason"
                }
                if (err !is SyncCollectedFailure) {
                    statusText = if (cancelRequested && (err is SocketException || DlcSyncFailure.`is`(err, "canceled"))) {
                        trSync("canceled")
                    } else {
                        reason
                    }
                }
            } finally {
                busy = false
                syncing = false
                connectingSocket = null
                canRollback = rollbackClient?.canRollback() == true
                selectionRevision++
                failureReason?.let(::showFailureModal)
            }
        }
    }

    private fun showFailureModal(reason: String) {
        modalController.show(
            ModalContent.Dialog(
                title = trSync("failed"),
                message = trSync("failure_choice", reason),
                richText = false,
                actions = listOf(
                    ModalAction(trSync("rollback"), ButtonVariant.DANGER, onClick = ::rollback),
                    ModalAction(trSync("keep"), ButtonVariant.PRIMARY) {},
                ),
            ),
        )
    }

    private fun replan() {
        allRows = DlcSyncModel.plan(localItems, remoteItems, direction, syncStates, mode)
        selectedKeys.clear()
        includeSettings = false
        refreshVisibleRows()
    }

    private fun refreshVisibleRows() {
        val next = allRows.filter {
            DlcSyncModel.category(it.source) != Category.MANAGER_CONFIG &&
                (category == Category.ALL || DlcSyncModel.category(it.source) == category)
        }
        visibleRows.clear()
        visibleRows.addAll(next)
        selectionRevision++
    }

    private fun settingsRow(): DlcSyncModel.Row? =
        allRows.firstOrNull { DlcSyncModel.category(it.source) == Category.MANAGER_CONFIG }

    private fun selectedRows(): List<DlcSyncModel.Row> = buildList {
        visibleRows.forEach { if (it.key in selectedKeys) add(it) }
        if (includeSettings) settingsRow()?.let(::add)
    }

    private fun peer(session: DlcServerSession): Peer = object : Peer {
        override fun call(request: JsonObject): JsonObject = try {
            session.syncRequest(request)
        } catch (err: IOException) {
            session.close()
            throw err
        }
        override fun close() = session.close()
    }

    private fun control(entry: DlcServerEntry): Peer = Peer { request ->
        DlcServerSession.connect(entry, 10000).use { session -> peer(session).call(request) }
    }

    private fun connect(entry: DlcServerEntry): DlcServerSession =
        DlcServerSession.connect(entry, 120000) { socket ->
            connectingSocket = socket
            if (cancelRequested) runCatching { socket.close() }
        }

    fun trSync(key: String, vararg args: Any?): String = I18n.tr("dlc_manager.sync.$key", *args)

    private class SyncCollectedFailure(message: String) : Exception(message)
}

@Composable
fun ServerSyncTabView(tab: ServerSyncTab) {
    val connected by tab.store.connected.collectAsState()
    val rev = tab.selectionRevision
    val ready = connected && tab.isReady
    val lang = DlcPlatformServices.languageCode()
    val listState = rememberLazyListState()

    Column(modifier = Modifier.fillMaxSize().background(DlcColors.Bg)) {
        DlcToolbar {
            Text(
                text = tab.gameDirText,
                style = LocalDlcTextStyles.current.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            DlcButton(text = tr("dlc_manager.local.choose_game_dir"), enabled = !tab.busy, onClick = tab::chooseGameDirectory)
            DlcButton(text = tr("dlc_manager.server.read_local_files"), enabled = !tab.busy, onClick = tab::readLocalFiles)
        }
        DlcToolbar {
            DlcDropdown(
                selected = tab.direction,
                options = listOf(Direction.PUSH, Direction.PULL),
                onSelect = tab::selectDirection,
                label = { tab.trSync(if (it == Direction.PUSH) "push" else "pull") },
                enabled = !tab.busy,
                modifier = Modifier.width(150.dp),
            )
            Spacer(Modifier.weight(1f))
            DlcButton(
                text = tab.trSync("compare"),
                variant = ButtonVariant.PRIMARY,
                enabled = !tab.busy && ready,
                onClick = tab::compare,
            )
        }

        Row(modifier = Modifier.weight(1f).fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(
                modifier = Modifier
                    .width(172.dp)
                    .fillMaxHeight()
                    .background(DlcColors.Panel, RoundedCornerShape(8.dp))
                    .border(BorderStroke(1.dp, DlcColors.Border), RoundedCornerShape(8.dp))
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Category.entries.filter { it != Category.MANAGER_CONFIG }.forEach { cat ->
                    val selected = tab.category == cat
                    val catInteraction = remember(cat) { MutableInteractionSource() }
                    val catHovered by catInteraction.collectIsHoveredAsState()
                    val catBg = when {
                        selected -> DlcColors.AccentSoft
                        !tab.busy && catHovered -> DlcColors.RowHover
                        else -> DlcColors.Panel
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(catBg, RoundedCornerShape(6.dp))
                            .hoverable(catInteraction, enabled = !tab.busy)
                            .clickable(
                                interactionSource = catInteraction,
                                indication = null,
                                enabled = !tab.busy,
                            ) { tab.selectCategory(cat) }
                            .then(if (!tab.busy) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = tab.trSync("type_${cat.name.lowercase(Locale.ROOT)}"),
                            style = if (selected) LocalDlcTextStyles.current.bodyStrong.copy(color = DlcColors.AccentDark, fontWeight = FontWeight.SemiBold)
                            else LocalDlcTextStyles.current.body,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(DlcColors.Panel, RoundedCornerShape(8.dp))
                    .border(BorderStroke(1.dp, DlcColors.Border), RoundedCornerShape(8.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val showHeader = (!tab.busy || tab.syncing) && tab.visibleRows.isNotEmpty()
                if (showHeader && rev >= 0) {
                    DlcCheckbox(
                        checked = tab.allVisibleSelected(),
                        indeterminate = tab.someVisibleSelected(),
                        enabled = !tab.busy,
                        label = tab.trSync("select_all"),
                        onCheckedChange = { tab.toggleSelectAllVisible() },
                    )
                }

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (!tab.busy || tab.syncing) {
                        if (tab.visibleRows.isEmpty()) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(tab.trSync(if (tab.loaded) "empty" else "differences"), style = LocalDlcTextStyles.current.muted)
                            }
                        } else {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize().padding(end = 10.dp),
                                contentPadding = PaddingValues(vertical = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                items(tab.visibleRows, key = { it.key }) { row ->
                                    val checked = rev >= 0 && tab.isRowSelected(row)
                                    val name = DlcSyncModel.displayName(row.source, lang)
                                    val diffText = tab.trSync(DlcSyncModel.status(row, tab.mode))
                                    val tip = "$name\n${DlcSyncModel.tooltip(row.source, lang)}\n$diffText"
                                    val rowInteraction = remember(row.key) { MutableInteractionSource() }
                                    val rowHovered by rowInteraction.collectIsHoveredAsState()
                                    val rowBg = if (!tab.busy && rowHovered) DlcColors.RowHover else DlcColors.PanelMuted
                                    DlcTooltipBox(tooltip = tip) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(rowBg, RoundedCornerShape(6.dp))
                                                .border(BorderStroke(1.dp, DlcColors.Border), RoundedCornerShape(6.dp))
                                                .hoverable(rowInteraction, enabled = !tab.busy)
                                                .clickable(
                                                    interactionSource = rowInteraction,
                                                    indication = null,
                                                    enabled = !tab.busy,
                                                ) { tab.toggleRow(row) }
                                                .then(if (!tab.busy) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                                                .padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            DlcCheckbox(
                                                checked = checked,
                                                enabled = !tab.busy,
                                                label = name,
                                                onCheckedChange = { tab.toggleRow(row) },
                                                modifier = Modifier.weight(1f),
                                            )
                                            Text(diffText, style = LocalDlcTextStyles.current.muted)
                                        }
                                    }
                                }
                            }
                            VerticalScrollbar(
                                adapter = rememberScrollbarAdapter(listState),
                                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                            )
                        }
                    }
                }

                if (tab.statusText.isNotBlank()) {
                    Text(tab.statusText, style = LocalDlcTextStyles.current.muted)
                }
                if (tab.busy) {
                    DlcProgressBar(progress = tab.progressValue, modifier = Modifier.fillMaxWidth())
                }
            }
        }

        DlcActionPanel {
            DlcDropdown(
                selected = tab.mode,
                options = listOf(Mode.CONFIG, Mode.FILES),
                onSelect = tab::selectMode,
                label = { tab.trSync(if (it == Mode.CONFIG) "mode_config" else "mode_files") },
                enabled = !tab.busy,
                modifier = Modifier.width(160.dp),
            )
            if (tab.hasStateDifferences) {
                DlcCheckbox(
                    checked = tab.syncStates,
                    enabled = !tab.busy,
                    label = tab.trSync("states"),
                    onCheckedChange = tab::toggleSyncStates,
                )
            }
            if (tab.hasSettingsRow) {
                DlcCheckbox(
                    checked = tab.includeSettings,
                    enabled = !tab.busy,
                    label = tab.trSync("manager_config"),
                    onCheckedChange = tab::toggleIncludeSettings,
                )
            }
            Spacer(Modifier.weight(1f))
            if (tab.canRollback) {
                DlcButton(
                    text = tab.trSync("rollback"),
                    variant = ButtonVariant.DANGER,
                    enabled = !tab.busy,
                    onClick = tab::rollback,
                )
            }
            DlcButton(
                text = tab.trSync(if (tab.syncing) "cancel" else "execute"),
                variant = if (tab.syncing) ButtonVariant.DANGER else ButtonVariant.PRIMARY,
                enabled = if (tab.busy) tab.syncing && !tab.cancelRequestedState else ready && tab.hasSelectionToExecute,
                onClick = tab::onExecuteOrCancel,
            )
        }
    }
}
