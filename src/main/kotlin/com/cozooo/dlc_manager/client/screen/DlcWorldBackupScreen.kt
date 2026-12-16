package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.DlcClientRuntime
import com.cozooo.dlc_manager.client.update.DlcUpdatePackage
import com.cozooo.dlc_manager.client.update.DlcUpdateService
import com.cozooo.dlc_manager.client.update.DlcUpdateWorldBackup
import com.cozooo.dlc_manager.client.update.DlcUpdateWorldBackup.Snapshot
import com.cozooo.dlc_manager.client.update.DlcUpdateWorldBackup.World
import com.cozooo.dlc_manager.core.DlcPaths
import com.cozooo.dlc_manager.platform.DlcTextCompat
import com.sighs.apricityui.init.Element
import kotlinx.coroutines.launch
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import java.nio.file.Path
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class DlcWorldBackupScreen private constructor(
    private val parent: Screen,
    private val request: Request,
) : DlcPageScreen(DlcUiPage.PAGE, parent, DlcTextCompat.translatable("dlc_manager.update.world_title")) {
    constructor(parent: Screen, packages: List<DlcUpdatePackage>, proceed: () -> Unit) : this(parent, Choose(packages, proceed))
    constructor(parent: Screen, backupRoot: Path) : this(parent, Manage(backupRoot))

    private sealed class Request(val reading: String) {
        abstract fun load(): Request
    }

    private data class Choose(
        val packages: List<DlcUpdatePackage>,
        val proceed: () -> Unit,
        val worlds: List<World> = emptyList(),
        val canRestoreAfter: Boolean = false,
    ) : Request("dlc_manager.update.world_reading_saves") {
        override fun load(): Choose {
            val saves = DlcUpdateWorldBackup.listWorlds(DlcPaths.gameDir())
            val root = DlcPaths.dlcRoot()
            val available = packages.any { pkg ->
                val target = DlcUpdatePackGuard.targetVersion(pkg.manifest.version)
                val backup = checkNotNull(DlcUpdateService.resolveMetaRootByPair(root, target.base, target.dlc))
                DlcUpdateWorldBackup.pointer(backup, "after") != null
            }
            return copy(worlds = saves, canRestoreAfter = available)
        }
    }

    private data class Manage(
        val root: Path,
        val snapshots: List<Snapshot> = emptyList(),
        val returnTargets: Map<String, String> = emptyMap(),
    ) : Request("dlc_manager.update.world_reading_backups") {
        override fun load() = copy(
            snapshots = DlcUpdateWorldBackup.list(root),
            returnTargets = DlcUpdateWorldBackup.returnTargets(root),
        )
    }

    private sealed interface State {
        data object Initial : State
        class Working(val label: String) : State
        class Ready(val data: Request, val error: String = "", val notice: String = "") : State
    }

    private val selected = linkedSetOf<String>()
    private val icons = DlcUiSaveIcons()
    private val dates = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())
    private var state: State = State.Initial
    private var restoreAfter = false
    private var answered = false

    override fun showHeaderBackButton() = request is Manage

    override fun buildPage() {
        if (state === State.Initial) {
            state = State.Working(request.reading)
            DlcClientRuntime.clientTasks.launch { reload() }
        }
        when (val current = state) {
            State.Initial -> Unit
            is State.Working -> text(content, tr(current.label), "page-description")
            is State.Ready -> {
                if (current.error.isNotBlank()) text(content, current.error, "page-warning")
                if (current.notice.isNotBlank()) text(content, current.notice, "page-description")
                when (val data = current.data) {
                    is Choose -> renderChoices(data, current.error.isBlank())
                    is Manage -> renderBackups(data, current.error.isNotBlank())
                }
            }
        }
    }

    private fun renderChoices(data: Choose, canContinue: Boolean) {
        text(content, tr("dlc_manager.update.world_choose"), "page-description")
        if (data.worlds.isEmpty()) text(content, tr("dlc_manager.update.world_empty"), "empty-state")
        val saves = DlcPaths.gameDir().resolve("saves")
        for ((name, modified) in data.worlds) {
            val checked = name in selected
            val timestamp = date(modified)
            val row = toggle(content, "", checked) { value ->
                if (value) selected.add(name) else selected.remove(name)
                refreshPage()
            }.getElement()
            row.setAttribute("class", "button choice save-choice" + if (checked) " selected" else "")
            row.setAttribute("aria-label", "$name · $timestamp")
            saveIcon(row, saves, Path.of(name))
            val copy = node(row, "div", "save-choice-copy")
            text(copy, name, "row-title")
            text(copy, timestamp, "row-description")
        }
        if (data.canRestoreAfter) {
            val label = tr(if (restoreAfter) "dlc_manager.confirm_yes" else "dlc_manager.confirm_no")
            toggle(content, tr("dlc_manager.update.world_reapply") + " · " + label, restoreAfter) {
                restoreAfter = it
                refreshPage()
            }
        }
        action(footer, tr("dlc_manager.update.world_cancel"), ::onClose).getElement().setAttribute("class", "button danger")
        if (canContinue) primary(tr("dlc_manager.update.world_continue")) {
            if (answered) return@primary
            answered = true
            val names = selected.toList()
            data.packages.forEach {
                it.backupWorlds = names
                it.isRestoreWorldsAfterReapply = restoreAfter
            }
            Minecraft.getInstance().setScreen(parent)
            data.proceed()
        }
    }

    private fun renderBackups(data: Manage, hasError: Boolean) {
        if (data.snapshots.isEmpty()) text(content, tr("dlc_manager.update.world_no_backups"), "empty-state")
        val directory = data.root.resolve("worlds/data")
        for (snapshot in data.snapshots) {
            val timestamp = date(snapshot.timestamp)
            text(content, timestamp + " · " + tr("dlc_manager.update.world_kind_" + snapshot.kind), "section-title")
            for (name in snapshot.worlds) {
                val row = node(content, "div", "update-row")
                saveIcon(row, directory, Path.of(snapshot.id, name))
                text(row, name, "update-row-copy")
                val controls = node(row, "div", "row-controls")
                action(controls, tr("dlc_manager.update.world_delete")) {
                    confirm(data, Operation.DELETE, "$name · $timestamp") {
                        DlcUpdateWorldBackup.delete(data.root, snapshot.id, listOf(name))
                    }
                }.getElement().setAttribute("class", "button danger")
                action(controls, tr("dlc_manager.update.world_restore")) {
                    if (snapshot.id == data.returnTargets[name]) {
                        confirm(data, Operation.RETURN, name) {
                            DlcUpdateWorldBackup.returnBeforeRestore(DlcPaths.gameDir(), data.root, name)
                        }
                    } else {
                        confirm(data, Operation.RESTORE, name) {
                            DlcUpdateWorldBackup.restore(DlcPaths.gameDir(), data.root, snapshot.id, listOf(name))
                        }
                    }
                }
            }
        }
        if (data.snapshots.isNotEmpty() || hasError) {
            action(toolbar, tr("dlc_manager.update.world_delete_all")) {
                confirm(data, Operation.DELETE_ALL, "") { DlcUpdateWorldBackup.deleteAll(data.root) }
            }.getElement().setAttribute("class", "button danger")
        }
    }

    private fun saveIcon(row: Element, root: Path, relative: Path) {
        val icon = node(row, "texture", "save-icon")
        icon.setAttribute("aria-hidden", "true")
        icons.bind(icon, root, relative)
    }

    override fun removed() {
        icons.clear()
        super.removed()
    }

    private enum class Operation(val message: String, val working: String, val success: String) {
        RESTORE("dlc_manager.update.world_confirm_restore", "dlc_manager.update.world_restoring", "dlc_manager.update.world_restored"),
        RETURN("dlc_manager.update.world_confirm_return", "dlc_manager.update.world_returning", "dlc_manager.update.world_returned"),
        DELETE("dlc_manager.update.world_confirm_delete", "dlc_manager.update.world_deleting", "dlc_manager.update.world_deleted"),
        DELETE_ALL("dlc_manager.update.world_confirm_delete_all", "dlc_manager.update.world_deleting_all", "dlc_manager.update.world_deleted_all"),
    }

    private fun confirm(data: Manage, operation: Operation, label: String, work: () -> Unit) {
        val client = Minecraft.getInstance()
        val message = DlcTextCompat.translatable(operation.message, label)
        client.setScreen(DlcConfirmScreen({ accepted ->
            client.setScreen(this)
            if (accepted) {
                state = State.Working(operation.working)
                refreshPage()
                DlcClientRuntime.clientTasks.launch {
                    val failure = updateIO(work).exceptionOrNull()
                    val notice = if (failure == null) tr(operation.success, label) else ""
                    state = State.Working(request.reading)
                    refreshPage()
                    reload(data, failure, notice)
                }
            }
        }, title, message, DlcConfirmUtil.confirmYes(), DlcConfirmUtil.confirmNo()))
    }

    private suspend fun reload(previous: Request = request, failure: Throwable? = null, notice: String = "") {
        val loaded = updateIO(request::load)
        val error = loaded.exceptionOrNull() ?: failure
        val message = if (error == null) "" else tr("dlc_manager.update.world_error", error.message ?: error.toString())
        state = State.Ready(loaded.getOrDefault(previous), message, notice)
        refreshPage()
    }

    private fun date(time: Long) = dates.format(Instant.ofEpochMilli(time))

    override fun onClose() {
        if (state is State.Ready) Minecraft.getInstance().setScreen(parent)
    }
}
