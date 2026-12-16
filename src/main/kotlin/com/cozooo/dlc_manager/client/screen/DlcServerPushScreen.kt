package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.server.*
import com.cozooo.dlc_manager.client.sync.DlcSyncAdapter
import com.cozooo.dlc_manager.client.core.DlcTextFormatter
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcFileSize
import com.sighs.apricityui.init.Element
import com.cozooo.dlc_manager.sync.*
import com.cozooo.dlc_manager.sync.DlcSyncModel.*
import com.cozooo.dlc_manager.platform.DlcTextCompat
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import com.cozooo.dlc_manager.client.download.DlcSharedService
import com.cozooo.dlc_manager.client.remote.DlcRemoteEntry
import com.cozooo.dlc_manager.client.remote.DlcRemoteLoader
import com.cozooo.dlc_manager.client.remote.DlcRemoteService
import com.cozooo.dlc_manager.client.required.DlcRequiredEntry
import com.cozooo.dlc_manager.client.required.DlcRequiredLoader
import com.cozooo.dlc_manager.client.required.DlcRequiredService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Path

class DlcServerPushScreen(parent: Screen, private val entry: DlcServerEntry?) :
    DlcFilePageScreen(DlcUiPage.SERVER_PUSH, parent, DlcTextCompat.translatable("dlc_manager.sync.title")) {
    private val scope by lazy { serverPageScope() }
    private val progressMode get() = progressParent != null
    private var progressParent: DlcServerPushScreen? = null
    private var progressChosen: List<Row> = emptyList()
    private var progressStarted = false
    private var completionMode = false
    private var targets = emptyMap<Path, Direction>()
    private var completionDlc = emptyList<DlcRemoteEntry>()
    private var completionRequired = emptyList<DlcRequiredEntry>()
    private var completeDlcSelected = true
    private var installRequiredSelected = true
    private var local = emptyList<Item>()
    private var remote = emptyList<Item>()
    private var rows = emptyList<Row>()
    private var filteredRows = emptyList<Row>()
    private var comparison = Comparison(emptyList(), emptyMap())
    private val selected = mutableSetOf<String>()
    private var mode = Mode.CONFIG
    private var category = Category.ALL
    private var direction = Direction.PUSH
    private var settingsSelected = false
    private var states = true
    private var loaded = false
    private sealed interface Task {
        data object Idle : Task
        data object Comparing : Task
        data class Connecting(val socket: AutoCloseable? = null) : Task
        data class Transferring(val client: DlcSyncClient) : Task
        data object Canceling : Task
        data object Completing : Task
    }

    private data class Display(val message: String = "", val fraction: Double = -1.0)

    private val task = MutableStateFlow<Task>(Task.Idle)
    private val display = MutableStateFlow(Display())
    private val message get() = display.value.message
    private val fraction get() = display.value.fraction
    private val busy get() = task.value != Task.Idle
    private val cancelRequested get() = task.value == Task.Canceling
    private var rollbackClient: DlcSyncClient? = null
    private var results: Element? = null
    private var renderedCategory = Category.ALL
    private val scrolls = mutableMapOf<Category, DlcUiScroll.State>()
    private var executeButton: DlcUiButton? = null
    private var progressScrollLocked = false

    private constructor(parent: DlcServerPushScreen, entry: DlcServerEntry?, chosen: List<Row>, mode: Mode, states: Boolean, direction: Direction) : this(parent, entry) {
        progressParent = parent
        progressChosen = chosen.toList()
        this.mode = mode
        this.states = states
        this.direction = direction
    }

    override fun init() {
        super.init()
        if (progressMode && !progressStarted) {
            progressStarted = true
            execute(progressChosen)
        }
    }

    override fun buildPage() {
        if (progressMode) {
            buildProgressPage()
            return
        }
        footerLeading.setAttribute("style", "display:flex")
        action(footerLeading, tr("dlc_manager.sync.mode_" + mode.name.lowercase())) { mode = if (mode == Mode.FILES) Mode.CONFIG else Mode.FILES; replan() }.setEnabled(!busy)
        action(toolbar, tr("dlc_manager.sync." + direction.name.lowercase())) { direction = if (direction == Direction.PUSH) Direction.PULL else Direction.PUSH; replan() }.setEnabled(!busy)
        if (DlcSyncModel.hasStateDifferences(local, remote)) toggle(footerLeading, tr("dlc_manager.sync.states"), states) { states = it; replan() }.setEnabled(!busy)
        if (settingsRow() != null) toggle(footerLeading, tr("dlc_manager.sync.manager_config"), settingsSelected) { settingsSelected = it; refreshPage() }.setEnabled(!busy)
        action(toolbar, tr("dlc_manager.sync.compare"), ::compare).setEnabled(!busy)
        content.parentElement.setAttribute("class", "page-shell sync-page")
        val layout = node(content, "div", "sync-layout")
        val types = node(layout, "aside", "sync-types")
        for (type in Category.values()) {
            if (type == Category.MANAGER_CONFIG) continue
            val button = action(types, tr("dlc_manager.sync.type_" + type.name.lowercase())) { category = type; refilter(); refreshPage() }
            button.getElement().setAttribute("class", "button filter" + if (category == type) " active" else "")
            button.setEnabled(!busy)
        }
        results?.let { scrolls[renderedCategory] = DlcUiScroll.capture(it) }
        val results = node(layout, "div", "sync-results")
        this.results = results
        renderedCategory = category
        val shown = visibleRows()
        val list = fileList(if (loaded && shown.isEmpty()) tr("dlc_manager.sync.empty") else tr("dlc_manager.sync.differences"))
        results.appendChild(list)
        showWhen(list) { !busy }
        if (shown.isNotEmpty()) selectionRow(list, tr("dlc_manager.sync.select_all"), ::selectionState, ::selectVisible)
        val language = com.cozooo.dlc_manager.platform.DlcPlatformServices.languageCode()
        for (row in shown) {
            val name = DlcSyncModel.displayName(row.source, language)
            val status = tr("dlc_manager.sync." + comparison.status(row))
            val tooltip = DlcUiTooltip.Content(name, DlcSyncModel.tooltip(row.source, language), emptyList(), status)
            val line = selectionRow(list, name, { selected.contains(row.key).toString() }) { if (!selected.add(row.key)) selected.remove(row.key) }
            tip(line) { tooltip }
            text(line, status, "row-description")
        }
        live(results, { message }, "page-description")
        showWhen(progress(results) { fraction }) { busy }
        if (rollbackClient?.canRollback() == true) {
            val undo = action(footer, tr("dlc_manager.sync.rollback"), ::rollback)
            undo.getElement().setAttribute("class", "button danger"); undo.setEnabled(!busy)
        }
        executeButton = primary(tr("dlc_manager.sync.execute")) { confirm() }
        executeButton?.getElement()?.setAttribute("class", "button primary")
        updateExecuteButton()
        scrolls[category]?.let { DlcUiScroll.restore(results, it) }
    }

    private fun buildProgressPage() {
        content.parentElement.setAttribute("class", "page-shell sync-page sync-progress-page")
        if (!progressScrollLocked) {
            progressScrollLocked = true
            content.addEventListener("wheel") { event ->
                if (progressMode) {
                    event.preventDefault()
                    content.setScrollTop(0.0)
                }
            }
        }
        content.setAttribute("style", "overflow-y:hidden;overflow-x:hidden")
        content.setScrollTop(0.0)
        val body = node(content, "div", "page-dialog")
        if (completionMode) {
            text(body, tr("dlc_manager.sync.complete_prompt"), "section-title")
            if (busy) {
                live(body, { message }, "page-description")
                progress(body) { fraction }
                action(footer, tr("dlc_manager.sync.cancel")) { cancelCompletion() }.getElement().setAttribute("class", "button danger")
            } else {
                if (message.isNotBlank()) live(body, { message }, "page-description")
                val options = node(body, "div", "completion-options")
                if (completionDlc.isNotEmpty()) {
                    val option = node(options, "div", "completion-option")
                    text(option, tr("dlc_manager.sync.complete_dlc_info", completionDlc.size), "completion-info")
                    toggle(option, tr("dlc_manager.sync.complete_dlc"), completeDlcSelected) { completeDlcSelected = it; refreshPage() }
                        .also { it.getElement().setAttribute("class", "button choice completion-choice" + if (completeDlcSelected) " selected" else "") }
                }
                if (completionRequired.isNotEmpty()) {
                    val option = node(options, "div", "completion-option")
                    text(option, tr("dlc_manager.sync.install_required_info", completionRequired.size), "completion-info")
                    toggle(option, tr("dlc_manager.sync.install_required"), installRequiredSelected) { installRequiredSelected = it; refreshPage() }
                        .also { it.getElement().setAttribute("class", "button choice completion-choice" + if (installRequiredSelected) " selected" else "") }
                }
                action(footer, tr("dlc_manager.sync.done"), ::startCompletion)
                    .also { it.getElement().setAttribute("class", "button primary") }
            }
            return
        }
        text(body, tr("dlc_manager.sync.progress_title"), "section-title")
        live(body, { message }, "page-description")
        progress(body) { fraction }
        if (busy) {
            action(footer, tr("dlc_manager.sync.cancel")) { cancel() }.getElement().setAttribute("class", "button danger")
        }
    }
    private fun selectionRow(list: Element, name: String, checked: () -> String, change: () -> Unit): Element {
        val line = managerRowLine(list, name, checked, { !busy }, change)
        line.setAttribute("class", "dlc-row sync-row")
        val checkbox = line.getChildren()[0]
        val document = pageDocument
        val generation = document.getRefreshGeneration()
        line.addEventListener("mousedown") { event ->
            val target = event.target
            if (event is com.sighs.apricityui.event.MouseEvent && event.button == 0 && !busy && Minecraft.getInstance().screen === this && document === getLinkedDocument() && document.isCurrentGeneration(generation) && !(target is Element && checkbox.contains(target))) {
                event.preventDefault(); change(); syncSelections(); updatePage()
            }
        }
        return line
    }
    private fun settingsRow() = rows.firstOrNull { DlcSyncModel.category(it.source) == Category.MANAGER_CONFIG }
    private fun refilter() { filteredRows = rows.filter { DlcSyncModel.category(it.source) != Category.MANAGER_CONFIG && (category == Category.ALL || DlcSyncModel.category(it.source) == category) } }
    private fun visibleRows(): List<Row> = filteredRows
    private fun selectedRows(): List<Row> = visibleRows().filter { it.key in selected } + if (settingsSelected) listOfNotNull(settingsRow()) else emptyList()
    private fun selectionState(): String {
        val shown = visibleRows()
        val count = shown.count { selected.contains(it.key) }
        return if (count == 0) "false" else if (count == shown.size) "true" else "mixed"
    }
    private fun selectVisible() {
        val shown = visibleRows()
        val all = shown.all { selected.contains(it.key) }
        shown.forEach { if (all) selected.remove(it.key) else selected.add(it.key) }
    }
    private fun updateExecuteButton() {
        executeButton?.setEnabled(!busy && (settingsSelected && settingsRow() != null || selected.isNotEmpty() && visibleRows().any { it.key in selected }))
    }
    private fun peer(session: DlcServerSession) = object : Peer {
        override fun call(request: com.google.gson.JsonObject): com.google.gson.JsonObject = try { session.syncRequest(request) }
            catch (error: java.io.IOException) { session.close(); throw error }
        override fun close() = session.close()
    }
    private fun control() = Peer { request -> DlcServerSession.connect(entry, 10000).use { peer(it).call(request) } }
    private fun compare() {
        if (busy) return
        loaded = false
        local = emptyList()
        remote = emptyList()
        rows = emptyList()
        filteredRows = emptyList()
        settingsSelected = false
        selected.clear()
        loadManifests()
    }

    private fun rollback() {
        val client = rollbackClient ?: return
        if (!busy && client.canRollback()) loadManifests(client)
    }

    private fun loadManifests(restore: DlcSyncClient? = null) {
        task.value = Task.Comparing
        display.value = Display(tr(if (restore == null) "dlc_manager.sync.working" else "dlc_manager.sync.restoring"))
        refreshPage()
        scope.launch {
            try {
                val manifests = withContext(Dispatchers.IO) {
                    DlcSyncEndpoint(DlcSyncAdapter()).use { endpoint ->
                        DlcServerSession.connect(entry, 120000).use { session ->
                            val server = peer(session)
                            restore?.awaitRollback(endpoint, server)
                            DlcSyncClient.awaitManifest(endpoint) to DlcSyncClient.awaitManifest(server)
                        }
                    }
                }
                local = manifests.first
                remote = manifests.second
                loaded = true
                display.value = Display(if (restore == null) "" else tr("dlc_manager.sync.restored"))
                replan(refresh = false)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                display.value = Display(error.message ?: error.javaClass.simpleName)
            } finally {
                task.value = Task.Idle
                if (Minecraft.getInstance().screen === this@DlcServerPushScreen) refreshPage()
            }
        }
    }

    private fun replan(refresh: Boolean = true) {
        comparison = DlcSyncModel.compare(local, remote, direction, states, mode)
        rows = comparison.rows
        selected.clear(); settingsSelected = false; refilter()
        if (refresh) refreshPage()
    }
    private fun confirm() {
        if (busy) return
        val chosen = selectedRows()
        if (chosen.isEmpty()) return
        val language = com.cozooo.dlc_manager.platform.DlcPlatformServices.languageCode()
        val message = DlcTextCompat.translatable("dlc_manager.sync.confirm", chosen.size)
        chosen.forEach { row ->
            message.append(DlcTextCompat.literal("\n"))
            message.append(DlcTextFormatter.parse(DlcSyncModel.displayName(row.source, language)))
        }
        Minecraft.getInstance().setScreen(DlcConfirmScreen({ accepted ->
            Minecraft.getInstance().setScreen(this)
            if (accepted) Minecraft.getInstance().setScreen(DlcServerPushScreen(this, entry, chosen, mode, states, direction))
        }, DlcTextCompat.translatable("dlc_manager.sync.title"), message, DlcConfirmUtil.confirmYes(), DlcConfirmUtil.confirmNo()))
    }
    private fun execute(chosen: List<Row>) {
        if (!task.compareAndSet(Task.Idle, Task.Connecting())) return
        display.value = Display(tr("dlc_manager.sync.working"))
        refreshPage()
        scope.launch {
            var client: DlcSyncClient? = null
            var result: Result? = null
            var failure: String? = null
            try {
                withContext(Dispatchers.IO) {
                    DlcSyncEndpoint(DlcSyncAdapter()).use { endpoint ->
                        connect().use { session ->
                            val transfer = DlcSyncClient(endpoint, peer(session), control())
                            client = transfer
                            task.update { if (it is Task.Connecting) Task.Transferring(transfer) else it }
                            if (cancelRequested) transfer.cancel()
                            val outcome = transfer.execute(chosen, mode, states, ::reportTransfer)
                            result = outcome
                            if (!outcome.canceled && outcome.errors.isNotEmpty()) failure = outcome.errors.joinToString("\n")
                        }
                    }
                    if (failure == null && !cancelRequested) result?.let { prepareCompletion(it) }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (!cancelRequested || client?.needsRecovery() == true) {
                    failure = listOfNotNull(failure, error.message ?: error.javaClass.simpleName).joinToString("\n")
                }
            } finally {
                task.value = Task.Idle
            }
            if (Minecraft.getInstance().screen === this@DlcServerPushScreen) finishProgress(result, client, failure)
        }
    }

    private fun reportTransfer(phase: String, resource: String, done: Long, total: Long) {
        if (task.value !is Task.Transferring) return
        val fraction = if (total > 0 && phase != "restoring") done.toDouble() / total else -1.0
        val amount = when {
            phase == "transferring" || phase == "downloading" -> DlcFileSize.formatProgress(done, total)
            total >= 0 -> "$done/$total"
            else -> done.toString()
        }
        val label = tr("dlc_manager.sync.$phase")
        val next = Display("$label " + resource.substringAfterLast('/') + " $amount", fraction)
        display.update { if (task.value is Task.Transferring) next else it }
    }

    private fun connect(): DlcServerSession = DlcServerSession.connect(entry, 120000) { socket ->
        if (!task.compareAndSet(Task.Connecting(), Task.Connecting(socket))) socket.close()
    }

    private fun cancel() {
        while (true) {
            when (val current = task.value) {
                is Task.Connecting -> {
                    if (!task.compareAndSet(current, Task.Canceling)) continue
                    try { current.socket?.close() } catch (_: Exception) {}
                }
                is Task.Transferring -> {
                    if (!current.client.cancel()) return
                    task.value = Task.Canceling
                }
                else -> return
            }
            display.value = Display(tr("dlc_manager.sync.restoring"))
            refreshPage()
            return
        }
    }

    private fun prepareCompletion(result: Result) {
        if (mode != Mode.CONFIG || result.canceled || result.succeeded.isEmpty()) return
        targets = DlcSyncAdapter().completionTargets(progressChosen, result.succeeded.toSet(), mode)
        if (targets.isEmpty()) return
        val roots = DlcConfig.getDlcRoots()
        completionDlc = roots.flatMap(DlcRemoteLoader::load).filter { destination(it.configPath) != null }
        completionRequired = roots.flatMap(DlcRequiredLoader::load).filter { destination(it.configPath) != null }
    }

    private fun destination(path: Path?) = path?.let { targets[it.toAbsolutePath().normalize()] }

    private fun finishProgress(result: Result?, client: DlcSyncClient?, failure: String?) {
        val target = progressParent ?: return
        target.applyResult(result, client)
        if (failure != null) {
            Minecraft.getInstance().setScreen(DlcSyncFailureScreen({ restore ->
                Minecraft.getInstance().setScreen(target)
                if (restore) target.rollback()
            }, failure))
        } else {
            if (completionDlc.isNotEmpty() || completionRequired.isNotEmpty()) {
                completionMode = true
                completeDlcSelected = completionDlc.isNotEmpty()
                installRequiredSelected = completionRequired.isNotEmpty()
                display.value = Display()
                refreshPage()
            } else Minecraft.getInstance().setScreen(target)
        }
    }

    private fun startCompletion() {
        val completeDlc = completeDlcSelected
        val installRequired = installRequiredSelected
        if (busy) return
        if (!completeDlc && !installRequired) {
            completionMode = false
            progressParent?.let { Minecraft.getInstance().setScreen(it) }
            return
        }
        task.value = Task.Completing
        display.value = Display(tr("dlc_manager.sync.completing"), 0.0)
        refreshPage()
        val total = (if (completeDlc) completionDlc.size else 0) + (if (installRequired) completionRequired.size else 0)
        scope.launch {
            var errors = 0
            try {
                withContext(Dispatchers.IO) {
                    var done = 0
                    for (direction in listOf(Direction.PUSH, Direction.PULL)) {
                        if (cancelRequested) break
                        if (completeDlc) {
                            val batch = completionDlc.filter { destination(it.configPath) == direction }
                            val remaining = completeDlcBatch(batch, direction) { report(done + it, total) }
                            if (cancelRequested) break
                            completionDlc = (completionDlc - batch.toSet()) + remaining
                            errors += remaining.size
                            done += batch.size
                        }
                        if (cancelRequested) break
                        if (installRequired) {
                            val batch = completionRequired.filter { destination(it.configPath) == direction }
                            val remaining = completeRequiredBatch(batch, direction) { report(done + it, total) }
                            if (cancelRequested) break
                            completionRequired = (completionRequired - batch.toSet()) + remaining
                            errors += remaining.size
                            done += batch.size
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (!cancelRequested) errors++
            } finally {
                display.value = when {
                    cancelRequested -> Display(tr("dlc_manager.sync.canceled"))
                    errors > 0 -> Display(tr("dlc_manager.sync.completion_failed", errors))
                    else -> Display()
                }
                task.value = Task.Idle
            }
            if (Minecraft.getInstance().screen !== this@DlcServerPushScreen) return@launch
            if (completionDlc.isEmpty() && completionRequired.isEmpty() && message.isEmpty()) {
                completionMode = false
                Minecraft.getInstance().setScreen(progressParent)
            } else refreshPage()
        }
    }

    private fun report(done: Int, total: Int) {
        display.update { it.copy(fraction = if (total == 0) 1.0 else (done.toDouble() / total).coerceIn(0.0, 1.0)) }
    }

    private fun cancelCompletion() {
        task.compareAndSet(Task.Completing, Task.Canceling)
    }

    private fun <T> completionProgress(existing: Int, progress: (Int) -> Unit) =
        object : DlcSharedService.BatchProgressListener<T> {
            override fun onEntryStatus(entry: T?, statusKey: String?, completed: Int, total: Int) {
                progress(existing + completed)
            }
        }

    private suspend fun completeDlcBatch(
        batch: List<DlcRemoteEntry>, direction: Direction, progress: (Int) -> Unit,
    ): List<DlcRemoteEntry> {
        if (batch.isEmpty()) return emptyList()
        if (direction == Direction.PUSH) {
            val ids = batch.mapNotNull { it.dlcIdentifier?.takeIf(String::isNotBlank) ?: it.configPath?.fileName?.toString() }.distinct()
            if (ids.isEmpty()) throw IOException("Missing resource identifier")
            awaitDownload(
                DlcServerConnection.startRemoteDownload(entry, 8000, ids)?.snapshot(), progress,
                { DlcServerConnection.cancelRemoteDownload(entry, 3000) },
                { DlcServerConnection.fetchRemoteDownloadStatus(entry, 3000)?.snapshot() },
            )
            return emptyList()
        }
        val missing = DlcRemoteService.collectMissing(batch)
        DlcSharedService.downloadBatch(
            missing, completionProgress(batch.size - missing.size, progress), { cancelRequested }, null, DlcRemoteService::downloadOne,
        )
        return DlcRemoteService.collectMissing(batch)
    }

    private suspend fun completeRequiredBatch(
        batch: List<DlcRequiredEntry>, direction: Direction, progress: (Int) -> Unit,
    ): List<DlcRequiredEntry> {
        if (batch.isEmpty()) return emptyList()
        if (direction == Direction.PUSH) {
            val ids = batch.map { it.getIdentifier() }.filter(String::isNotBlank).distinct()
            if (ids.isEmpty()) throw IOException("Missing resource identifier")
            awaitDownload(
                DlcServerConnection.startRequiredDownload(entry, 8000, ids)?.snapshot(), progress,
                { DlcServerConnection.cancelRequiredDownload(entry, 3000) },
                { DlcServerConnection.fetchRequiredDownloadStatus(entry, 3000)?.snapshot() },
            )
            return emptyList()
        }
        val missing = DlcRequiredService.collectMissingDownloads(batch)
        DlcSharedService.downloadBatch(
            missing, completionProgress(batch.size - missing.size, progress), { cancelRequested }, null, DlcRequiredService::downloadOne,
        )
        val failed = mutableSetOf<DlcRequiredEntry>()
        for (item in DlcRequiredService.collectNeedsApply(batch)) {
            if (cancelRequested) break
            try {
                DlcRequiredService.installOne(item)
            } catch (_: Exception) {
                failed += item
            }
        }
        return (DlcRequiredService.collectMissingOrApply(batch) + failed).distinct()
    }

    private data class Download(val finished: Boolean, val success: Boolean, val completed: Int, val error: String?)

    private fun DlcServerRemoteStatus.snapshot() = Download(finished, success, completedCount, error)
    private fun DlcServerRequiredStatus.snapshot() = Download(finished, success, completedCount, error)

    private suspend fun awaitDownload(
        initial: Download?, progress: (Int) -> Unit, cancel: () -> Unit, fetch: () -> Download?,
    ) {
        var cancelSent = false
        val start = initial ?: throw IOException("server download unavailable")
        val result = pollServer(start, Download::finished, progress = { progress(it.completed) }) {
            if (cancelRequested && !cancelSent) {
                cancelSent = true
                cancel()
            }
            fetch()
        } ?: throw IOException("server download status unavailable")
        if (!result.success && !cancelRequested) throw IOException(result.error ?: "server download failed")
    }

    private fun applyResult(result: Result?, client: DlcSyncClient?) {
        rollbackClient = client
        result?.succeeded?.toSet()?.let { succeeded ->
            rows = rows.filterNot { it.key in succeeded }
            selected.removeAll(succeeded)
            settingsSelected = false
            refilter()
        }
        refreshPage()
    }
    override fun updatePage() { updateExecuteButton() }
    override fun shouldCloseOnEsc() = !busy
}
