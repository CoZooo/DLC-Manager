package com.cozooo.dlc_manager.server

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.client.server.DlcServerPackApplyStatus
import com.cozooo.dlc_manager.client.server.DlcServerPackInfo
import com.cozooo.dlc_manager.core.arrOrNull
import com.cozooo.dlc_manager.core.objOrNull
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.model.PackActionState
import com.cozooo.dlc_manager.model.PackApplyFlow
import com.cozooo.dlc_manager.model.PackDeleteFlow
import com.cozooo.dlc_manager.model.PackDeletePlan
import com.cozooo.dlc_manager.model.PackImportFlow
import com.cozooo.dlc_manager.model.PackOrderFlow
import com.cozooo.dlc_manager.model.PackOrderModel
import com.cozooo.dlc_manager.model.PackPendingActionModel
import com.cozooo.dlc_manager.model.PackReplacementConfirmModel
import com.cozooo.dlc_manager.model.PackRowState
import com.cozooo.dlc_manager.model.PackToggleFlow
import com.cozooo.dlc_manager.model.PackVersionFlow
import com.cozooo.dlc_manager.model.PackVersionSelectionModel
import com.cozooo.dlc_manager.model.ServerPackListModel
import com.cozooo.dlc_manager.platform.PlatformDesktop
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.ButtonVariant
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.DlcTextField
import com.cozooo.dlc_manager.ui.components.ModalAction
import com.cozooo.dlc_manager.ui.components.ModalContent
import com.cozooo.dlc_manager.ui.components.ModalController
import com.cozooo.dlc_manager.ui.components.decodeImageBitmap
import com.cozooo.dlc_manager.ui.shells.PackRowCard
import com.cozooo.dlc_manager.ui.shells.PackShellView
import com.cozooo.dlc_manager.ui.shells.PackVersionOption
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.io.encoding.Base64

@Stable
class ServerPackTab(
    private val store: ServerConnectionStore,
    private val modalController: ModalController,
    private val ensureServerRequiredResources: () -> Unit,
) {
    private val selectedVersionByIdentifier = LinkedHashMap<String, String>()
    private val iconCache = HashMap<String, ImageBitmap?>()

    private val pendingModel = PackPendingActionModel<ServerPackListModel.Entry>(
        identifierResolver = ServerPackListModel.Entry::identifier,
        versionResolver = ServerPackListModel.Entry::version,
    )
    private val versionSelectionModel = PackVersionSelectionModel(
        selectedVersionByIdentifier = selectedVersionByIdentifier,
        pendingModel = pendingModel,
        identifierResolver = ServerPackListModel.Entry::identifier,
        versionKeyResolver = ServerPackListModel.Entry::orderKey,
    )
    private val orderModel = PackOrderModel(ServerPackListModel.Group::orderKey)

    private val applyFlow = PackApplyFlow(RemotePackApplyActions())
    private val deleteFlow = PackDeleteFlow(RemotePackDeleteActions())
    private val toggleFlow = PackToggleFlow(RemotePackToggleActions())
    private val versionFlow = PackVersionFlow(RemotePackVersionActions())
    private val orderFlow = PackOrderFlow(RemotePackOrderActions())
    private val importFlow = PackImportFlow(RemotePackImportActions())

    val groups = mutableStateListOf<ServerPackListModel.Group>()
    var countText by mutableStateOf("")
        private set
    var statusText by mutableStateOf(I18n.tr("dlc_manager.status.disconnected"))
        private set
    var operationStatus by mutableStateOf("")
        private set
    var busy by mutableStateOf(false)
        private set
    var progressVisible by mutableStateOf(false)
        private set
    var progressValue by mutableStateOf<Float?>(null)
        private set
    var actionState by mutableStateOf(PackActionState.compute(store.isConnected, false, false, false))
        private set

    private var cancelRequested = false
    private var paused = false
    private var loadedForCurrentConnection = false
    private var pollJob: Job? = null

    init {
        store.scope.launch {
            store.connected.collect { connected -> clearConnectionState(connected) }
        }
    }

    fun onTabSelected() {
        if (!loadedForCurrentConnection && store.isConnected) refreshList()
    }

    fun refresh() = importFlow.refresh()
    fun importArchive() = importFlow.importArchive()
    fun importUrl() = importFlow.importUrl()
    fun onApplyClick() {
        when {
            busy && paused -> resumeApply()
            busy -> pauseApply()
            else -> applyFlow.start()
        }
    }
    fun onCancelClick() {
        if (busy) {
            cancelRequested = true
            store.runAsync(
                action = { store.packApplyCancel(it) },
                onSuccess = ::applyStatusResponse,
                onError = { statusText = I18n.tr("dlc_manager.status.failed", ServerConnectionStore.safeMessage(it)) },
            )
            updateButtons()
            return
        }
        if (hasPendingChanges()) {
            pendingModel.clear()
            orderModel.cancel()
            val sorted = sortByCurrentOrder(groups.toList())
            groups.clear()
            groups.addAll(sorted)
            statusText = I18n.tr("dlc_manager.pack.changes_cancelled")
            updateButtons()
        }
    }

    fun moveGroup(group: ServerPackListModel.Group, delta: Int) = orderFlow.move(group, delta)
    fun selectVersion(group: ServerPackListModel.Group, entry: ServerPackListModel.Entry) = versionFlow.select(group, entry)
    fun toggleInstall(group: ServerPackListModel.Group) = toggleFlow.toggle(group)
    fun confirmDelete(group: ServerPackListModel.Group) = deleteFlow.confirmDelete(group)

    fun rowState(index: Int, total: Int, group: ServerPackListModel.Group, entry: ServerPackListModel.Entry): PackRowState =
        PackRowState.of(index, total, group.versions.size, entry.info?.links, entry.installed)

    fun displayName(entry: ServerPackListModel.Entry?): String =
        entry?.info?.displayName?.takeIf { it.isNotBlank() }
            ?: entry?.identifier?.takeIf { it.isNotBlank() }
            ?: I18n.tr("dlc_manager.status.unnamed")

    fun authorText(entry: ServerPackListModel.Entry?): String {
        val authors = entry?.info?.authors.orEmpty().filter { it.isNotBlank() }
        val text = if (authors.isEmpty()) I18n.tr("dlc_manager.pack.unknown_author") else authors.joinToString(", ")
        return I18n.tr("dlc_manager.pack.author_prefix", text)
    }

    fun descriptionText(entry: ServerPackListModel.Entry): String =
        entry.info?.description?.takeIf { it.isNotBlank() } ?: entry.identifier

    fun versionOptionText(entry: ServerPackListModel.Entry): String =
        if (entry.installed) I18n.tr("dlc_manager.pack.version_current_short", entry.version) else entry.version

    fun actionText(group: ServerPackListModel.Group): String {
        val action = pendingModel.action(group.displayEntry(), installedEntry(group))
        return I18n.tr(action.translationKey)
    }

    fun iconFor(entry: ServerPackListModel.Entry): ImageBitmap? {
        val b64 = entry.info?.iconBase64?.takeIf { it.isNotBlank() } ?: return null
        return iconCache.getOrPut(b64) {
            runCatching { decodeImageBitmap(Base64.decode(b64)) }.getOrNull()
        }
    }

    fun openLink(entry: ServerPackListModel.Entry, key: String) {
        val url = entry.info?.links?.get(key)?.takeIf { it.isNotBlank() } ?: return
        modalController.confirm(
            title = I18n.tr("dlc_manager.redirect.title"),
            message = "${I18n.tr("dlc_manager.redirect.prompt")}\n$url",
            confirmText = I18n.tr("dlc_manager.redirect.open"),
            cancelText = I18n.tr("dlc_manager.common.cancel"),
            onConfirm = {
                store.scope.launch {
                    PlatformDesktop.openUrl(url).onFailure { err ->
                        statusText = I18n.tr("dlc_manager.status.open_failed", ServerConnectionStore.safeMessage(err))
                    }
                }
            },
        )
    }

    private fun clearConnectionState(connected: Boolean) {
        loadedForCurrentConnection = false
        pollJob?.cancel()
        pollJob = null
        busy = false
        cancelRequested = false
        paused = false
        groups.clear()
        selectedVersionByIdentifier.clear()
        iconCache.clear()
        pendingModel.clear()
        orderModel.reset(emptyList())
        countText = ""
        operationStatus = ""
        progressVisible = false
        progressValue = null
        statusText = I18n.tr(if (connected) "dlc_manager.status.no_data" else "dlc_manager.status.disconnected")
        updateButtons()
    }

    private fun refreshList() {
        if (!store.isConnected) {
            statusText = I18n.tr("dlc_manager.status.disconnected")
            updateButtons()
            return
        }
        setBusy(true, I18n.tr("dlc_manager.status.loading"))
        store.runAsync(
            action = { store.packList(it) },
            onSuccess = { response ->
                rebuildEntries(parsePacks(response), parseOrder(response))
                countText = I18n.tr("dlc_manager.pack.count", groups.size)
                statusText = I18n.tr("dlc_manager.pack.refresh_done")
                setBusy(false, null)
                loadedForCurrentConnection = true
            },
            onError = { err ->
                statusText = I18n.tr("dlc_manager.status.failed", ServerConnectionStore.safeMessage(err))
                setBusy(false, null)
            },
        )
    }

    private fun rebuildEntries(packs: List<DlcServerPackInfo>, order: List<String>) {
        val normalized = ServerPackListModel.groups(packs, order).map(::resolveSelectedVersion)
        orderModel.reset(ServerPackListModel.normalizedOrder(order, normalized))
        groups.clear()
        groups.addAll(sortByCurrentOrder(normalized))
        val validIds = groups.map { it.identifier }.toSet()
        pendingModel.pendingInstalls.keys.filter { it !in validIds }.forEach(pendingModel::remove)
        pendingModel.pendingUninstallIds.filter { it !in validIds }.forEach(pendingModel::remove)
        updateButtons()
    }

    private fun resolveSelectedVersion(group: ServerPackListModel.Group): ServerPackListModel.Group {
        val selected = selectedVersionByIdentifier[group.identifier] ?: return group
        val match = group.versions.firstOrNull { it.orderKey == selected || it.version == selected }
        return if (match != null) group.withSelectedVersionKey(match.orderKey) else group
    }

    private fun sortByCurrentOrder(source: List<ServerPackListModel.Group>): List<ServerPackListModel.Group> =
        source.sortedBy { g -> orderModel.currentOrder.indexOf(g.orderKey).takeIf { it >= 0 } ?: Int.MAX_VALUE }

    private fun startDeleteArchive(entry: ServerPackListModel.Entry, plan: PackDeletePlan) {
        setBusy(true, plan.busyStatus())
        store.runAsync(
            action = { store.packDelete(it, entry.archivePath) },
            onSuccess = {
                statusText = plan.successMessage()
                setBusy(false, null)
                refreshList()
                ensureServerRequiredResources()
            },
            onError = { err ->
                statusText = I18n.tr("dlc_manager.pack.delete_failed", ServerConnectionStore.safeMessage(err))
                setBusy(false, null)
            },
        )
    }

    private fun commitCurrentOrderOnly() {
        setBusy(true, I18n.tr("dlc_manager.pack.applying"))
        store.runAsync(
            action = { store.packOrder(it, orderModel.currentOrder) },
            onSuccess = {
                orderModel.commit()
                statusText = I18n.tr("dlc_manager.pack.apply_success")
                setBusy(false, null)
            },
            onError = { err ->
                statusText = I18n.tr("dlc_manager.pack.apply_failed", ServerConnectionStore.safeMessage(err))
                setBusy(false, null)
            },
        )
    }

    private fun startApplyPendingChanges() {
        val uninstall = pendingModel.pendingUninstallIds.toList()
        val install = pendingModel.pendingInstalls.values.map { it.archivePath }
        setBusy(true, I18n.tr("dlc_manager.pack.applying"))
        store.runAsync(
            action = { store.packApplyStart(it, orderModel.currentOrder, uninstall, install) },
            onSuccess = { response ->
                applyStatus(parseStatus(response))
                startPolling()
            },
            onError = { err ->
                statusText = I18n.tr("dlc_manager.pack.apply_failed", ServerConnectionStore.safeMessage(err))
                setBusy(false, null)
            },
        )
    }

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = store.scope.launch {
            while (isActive && busy && store.isConnected) {
                val res = runCatching { store.withSession { store.packApplyStatus(it) } }
                val response = res.getOrElse { err ->
                    statusText = I18n.tr("dlc_manager.pack.apply_failed", ServerConnectionStore.safeMessage(err))
                    setBusy(false, null)
                    break
                }
                val status = parseStatus(response)
                applyStatus(status)
                if (status.finished || status.canceled) break
                delay(300L)
            }
        }
    }

    private fun applyStatusResponse(response: JsonObject) = applyStatus(parseStatus(response))

    private fun applyStatus(status: DlcServerPackApplyStatus?) {
        if (status == null) return
        progressVisible = true
        progressValue = if (status.progress < 0f) null else status.progress
        if (status.finished || status.canceled) {
            pendingModel.clear()
            setBusy(false, null)
            statusText = when {
                status.canceled -> I18n.tr("dlc_manager.pack.canceled")
                status.success -> I18n.tr("dlc_manager.pack.apply_success")
                else -> I18n.tr("dlc_manager.pack.apply_failed", status.error.orEmpty())
            }
            refreshList()
            ensureServerRequiredResources()
        }
    }

    private fun pauseApply() {
        paused = true
        store.runAsync(
            action = { store.packApplyPause(it) },
            onSuccess = ::applyStatusResponse,
            onError = { statusText = I18n.tr("dlc_manager.status.failed", ServerConnectionStore.safeMessage(it)) },
        )
        updateButtons()
    }

    private fun resumeApply() {
        paused = false
        store.runAsync(
            action = { store.packApplyResume(it) },
            onSuccess = ::applyStatusResponse,
            onError = { statusText = I18n.tr("dlc_manager.status.failed", ServerConnectionStore.safeMessage(it)) },
        )
        updateButtons()
    }

    private fun showImportPathDialog() {
        modalController.show(
            ModalContent.Custom { dismiss ->
                var path by remember { mutableStateOf("") }
                var error by remember { mutableStateOf("") }
                val shape = RoundedCornerShape(10.dp)
                Column(
                    modifier = Modifier
                        .widthIn(min = 420.dp, max = 560.dp)
                        .background(DlcColors.Panel, shape)
                        .border(BorderStroke(1.dp, DlcColors.Border), shape)
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(tr("dlc_manager.pack.import_title"), style = LocalDlcTextStyles.current.modalTitle)
                    DlcTextField(
                        value = path,
                        onValueChange = { path = it; error = "" },
                        placeholder = tr("dlc_manager.common.server_path"),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (error.isNotBlank()) Text(error, style = LocalDlcTextStyles.current.caption.copy(color = DlcColors.Error))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                    ) {
                        DlcButton(text = tr("dlc_manager.common.cancel"), onClick = dismiss)
                        DlcButton(
                            text = tr("dlc_manager.pack.import"),
                            variant = ButtonVariant.PRIMARY,
                            enabled = path.isNotBlank(),
                            onClick = {
                                val trimmed = path.trim()
                                if (trimmed.isBlank()) {
                                    error = I18n.tr("dlc_manager.common.server_path_required")
                                } else {
                                    dismiss()
                                    importPackPath(trimmed)
                                }
                            },
                        )
                    }
                }
            },
        )
    }

    private fun importPackPath(path: String) {
        setBusy(true, I18n.tr("dlc_manager.update.importing"))
        store.runAsync(
            action = { store.packImport(it, path) },
            onSuccess = { response ->
                statusText = I18n.tr("dlc_manager.status.result_value", response.toString())
                setBusy(false, null)
                refreshList()
            },
            onError = { err ->
                statusText = I18n.tr("dlc_manager.status.failed", ServerConnectionStore.safeMessage(err))
                setBusy(false, null)
            },
        )
    }

    private fun showImportUrlDialog(prompt: PackImportFlow.UrlImportPrompt) {
        modalController.show(
            ModalContent.UrlInput(
                title = I18n.tr("dlc_manager.pack.import_url_title"),
                urlLabel = I18n.tr("dlc_manager.common.url"),
                urlPlaceholder = I18n.tr("dlc_manager.common.url"),
                fileNameLabel = I18n.tr("dlc_manager.common.file_name"),
                fileNamePlaceholder = I18n.tr("dlc_manager.common.file_name"),
                confirmLabel = I18n.tr("dlc_manager.update.url_download"),
                cancelLabel = I18n.tr("dlc_manager.common.cancel"),
                onSubmit = { url, name -> prompt.submit(url, name) },
            ),
        )
    }

    private fun importPackUrl(url: String, fileName: String) {
        setBusy(true, I18n.tr("dlc_manager.update.downloading_importing"))
        progressValue = null
        store.runAsync(
            action = { store.packImportUrl(it, url, fileName) },
            onSuccess = { response ->
                statusText = I18n.tr("dlc_manager.status.result_value", response.toString())
                setBusy(false, null)
                refreshList()
            },
            onError = { err ->
                statusText = I18n.tr("dlc_manager.status.failed", ServerConnectionStore.safeMessage(err))
                setBusy(false, null)
            },
        )
    }

    private fun setBusy(value: Boolean, status: String?) {
        busy = value
        if (status != null) statusText = status
        progressVisible = value
        if (value) {
            progressValue = null
        } else {
            cancelRequested = false
            paused = false
            progressValue = null
        }
        updateButtons()
    }

    private fun updateButtons() {
        actionState = if (busy) {
            PackActionState.computeBusy(true, paused, cancelRequested, false, false)
        } else {
            PackActionState.compute(store.isConnected, false, hasPendingChanges(), false)
        }
    }

    private fun hasPendingChanges(): Boolean = pendingModel.hasOperationChanges() || orderModel.hasOrderChanges()
    private fun findGroup(identifier: String): ServerPackListModel.Group? = groups.firstOrNull { it.identifier == identifier }
    private fun installedEntry(group: ServerPackListModel.Group?): ServerPackListModel.Entry? =
        group?.versions?.firstOrNull { it.installed }

    private fun replacementConfirmText(): String? = PackReplacementConfirmModel.message(
        PackReplacementConfirmModel.lines(
            entries = groups.mapNotNull { it.displayEntry() },
            pendingInstallPredicate = { pendingModel.pendingInstalls[it.identifier] == it },
            installedVersionResolver = { installedEntry(findGroup(it.identifier))?.version },
            targetVersionResolver = { it.version },
            displayNameResolver = ::displayName,
        ),
        translator = { key, args -> I18n.tr(key, *args) },
    )

    private fun parsePacks(response: JsonObject): List<DlcServerPackInfo> =
        response.arrOrNull("packs")?.mapNotNull { el ->
            (el as? JsonObject)?.let(DlcServerPackInfo::fromJson)
        }.orEmpty()

    private fun parseOrder(response: JsonObject): List<String> =
        response.arrOrNull("order")?.mapNotNull { el ->
            (el as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        }.orEmpty()

    private fun parseStatus(response: JsonObject): DlcServerPackApplyStatus =
        DlcServerPackApplyStatus.fromJson(response.objOrNull("status") ?: response)

    private inner class RemotePackApplyActions : PackApplyFlow.Actions {
        override fun enabled() = store.isConnected
        override fun busy() = busy
        override fun hasPendingChanges() = this@ServerPackTab.hasPendingChanges()
        override fun hasOperationChanges() = pendingModel.hasOperationChanges()
        override fun replacementConfirmText() =
            if (enabled() && !busy() && hasPendingChanges() && hasOperationChanges()) this@ServerPackTab.replacementConfirmText() else null
        override fun runtimeConfirmText(): String? = null
        override fun disabled() { statusText = I18n.tr("dlc_manager.status.disconnected") }
        override fun commitOrderOnly() = commitCurrentOrderOnly()
        override fun confirmReplacement(message: String, confirm: () -> Unit) {
            modalController.confirm(I18n.tr("dlc_manager.pack.apply_confirm_title"), message, onConfirm = confirm)
        }
        override fun confirmRuntime(message: String, allowRuntimeChanges: Boolean, confirm: () -> Unit) {
            modalController.confirm(I18n.tr("dlc_manager.pack.runtime_confirm_title"), message, onConfirm = confirm)
        }
        override fun startApply(allowRuntimeChanges: Boolean) = startApplyPendingChanges()
    }

    private inner class RemotePackDeleteActions : PackDeleteFlow.Actions<ServerPackListModel.Group> {
        override fun enabled() = store.isConnected
        override fun displayName(item: ServerPackListModel.Group) = this@ServerPackTab.displayName(item.displayEntry())
        override fun installed(item: ServerPackListModel.Group) = item.displayEntry()?.installed == true
        override fun disabled() { statusText = I18n.tr("dlc_manager.status.disconnected") }
        override fun confirm(plan: PackDeletePlan, onConfirm: () -> Unit) {
            modalController.confirm(plan.title(), plan.confirmMessage(), onConfirm = onConfirm)
        }
        override fun delete(item: ServerPackListModel.Group, plan: PackDeletePlan) {
            item.displayEntry()?.let { startDeleteArchive(it, plan) }
        }
    }

    private inner class RemotePackToggleActions : PackToggleFlow.Actions<ServerPackListModel.Group, ServerPackListModel.Entry> {
        override fun enabled() = store.isConnected
        override fun displayEntry(group: ServerPackListModel.Group) = group.displayEntry()
        override fun disabled() { statusText = I18n.tr("dlc_manager.status.disconnected") }
        override fun toggle(group: ServerPackListModel.Group, entry: ServerPackListModel.Entry) {
            pendingModel.toggle(entry, installedEntry(group))
        }
        override fun refresh() = updateButtons()
    }

    private inner class RemotePackVersionActions : PackVersionFlow.Actions<ServerPackListModel.Group, ServerPackListModel.Entry> {
        override fun groupIdentifier(group: ServerPackListModel.Group) = group.identifier
        override fun entryKey(entry: ServerPackListModel.Entry) = entry.orderKey
        override fun select(entry: ServerPackListModel.Entry) = versionSelectionModel.select(entry)
        override fun updateGroup(identifier: String, selectedVersionKey: String) {
            val next = groups.map { if (it.identifier == identifier) it.withSelectedVersionKey(selectedVersionKey) else it }
            groups.clear()
            groups.addAll(next)
        }
        override fun refresh() = updateButtons()
    }

    private inner class RemotePackOrderActions : PackOrderFlow.Actions<ServerPackListModel.Group> {
        override fun items() = groups.toList()
        override fun collectOrder(reordered: List<ServerPackListModel.Group>) = orderModel.collectOrder(reordered)
        override fun apply(reordered: List<ServerPackListModel.Group>, moved: ServerPackListModel.Group, order: List<String>) {
            orderModel.setCurrentOrder(order)
            groups.clear()
            groups.addAll(reordered)
            updateButtons()
        }
    }

    private inner class RemotePackImportActions : PackImportFlow.Actions {
        override fun enabled() = store.isConnected
        override fun disabled() { statusText = I18n.tr("dlc_manager.status.disconnected") }
        override fun refresh() = refreshList()
        override fun importArchive() = showImportPathDialog()
        override fun promptUrlImport(prompt: PackImportFlow.UrlImportPrompt) = showImportUrlDialog(prompt)
        override fun emptyUrl() { statusText = I18n.tr("dlc_manager.common.url_required") }
        override fun importUrl(url: String, fileName: String) = importPackUrl(url, fileName)
    }
}

@Composable
fun ServerPackTabView(tab: ServerPackTab) {
    PackShellView(
        groups = tab.groups,
        keyOf = { it.identifier },
        actionState = tab.actionState,
        countText = tab.countText,
        operationStatus = tab.operationStatus,
        statusText = tab.statusText,
        progressVisible = tab.progressVisible,
        progressValue = tab.progressValue,
        onRefresh = tab::refresh,
        onImport = tab::importArchive,
        onImportUrl = tab::importUrl,
        onApply = tab::onApplyClick,
        onCancel = tab::onCancelClick,
        rowContent = { index, total, group ->
            val entry = group.displayEntry() ?: return@PackShellView
            val options = group.versions.map { opt ->
                PackVersionOption(
                    key = opt.orderKey,
                    text = tab.versionOptionText(opt),
                    selected = opt.orderKey == entry.orderKey,
                )
            }
            PackRowCard(
                state = tab.rowState(index, total, group, entry),
                title = tab.displayName(entry),
                author = tab.authorText(entry),
                description = tab.descriptionText(entry),
                icon = tab.iconFor(entry),
                iconFallback = entry.identifier,
                versionOptions = options,
                selectedVersion = options.firstOrNull { it.selected },
                actionText = tab.actionText(group),
                onSelectVersion = { chosen ->
                    group.versions.firstOrNull { it.orderKey == chosen.key }?.let { tab.selectVersion(group, it) }
                },
                onOpenHomepage = { tab.openLink(entry, "homepage") },
                onMoveUp = { tab.moveGroup(group, -1) },
                onMoveDown = { tab.moveGroup(group, 1) },
                onToggleInstall = { tab.toggleInstall(group) },
                onDelete = { tab.confirmDelete(group) },
                onOpenIssue = { tab.openLink(entry, "issue") },
                onOpenSponsor = { tab.openLink(entry, "sponsor") },
            )
        },
    )
}
