package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.core.DlcFilePicker
import com.cozooo.dlc_manager.client.screen.DlcServerFileList.Companion.child
import com.cozooo.dlc_manager.client.server.DlcServerConnection
import com.cozooo.dlc_manager.client.server.DlcServerEntry
import com.cozooo.dlc_manager.core.DlcFileSize
import com.cozooo.dlc_manager.platform.DlcTextCompat
import kotlinx.coroutines.launch
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import java.nio.file.Path
import kotlin.io.path.*

class DlcServerFileManagerScreen(parent: Screen?, private val entry: DlcServerEntry?) :
    DlcFilePageScreen(DlcUiPage.SERVER_FILES, parent, DlcTextCompat.translatable("dlc_manager.server.files_title")) {
    private val scope by lazy { serverPageScope() }
    private var listing = DlcServerFileList("", emptyList())
    private var path = ""
    private var started = false
    private var dirty = false
    private var loading = false
    private lateinit var saveButton: DlcUiButton
    private lateinit var deleteButton: DlcUiButton

    private fun refresh() {
        if (loading) return
        val directory = path.trim()
        loading = true
        dirty = true
        scope.launch {
            val entries = serverRequest { DlcServerConnection.listFiles(entry, 10000, directory) }
            if (entries != null) listing = DlcServerFileList(directory, entries)
            else notify("files_load_failed")
            loading = false
            dirty = true
        }
    }

    private fun transfer(failure: String, success: String? = null, request: () -> Boolean) {
        if (loading) return
        loading = true
        dirty = true
        scope.launch {
            val ok = serverRequest(request) == true
            loading = false
            dirty = true
            when {
                !ok -> notify(failure)
                success != null -> notify(success)
                else -> refresh()
            }
        }
    }

    private fun notify(key: String) {
        DlcScreenCompat.addOrUpdatePeriodicNotification(
            DlcScreenCompat.toastManager(Minecraft.getInstance()),
            DlcTextCompat.translatable("dlc_manager.server.$key"),
            DlcTextCompat.empty(),
        )
    }

    private fun goUp() {
        if (loading || path.isBlank()) return
        path = path.trim().replace('\\', '/').removeSuffix("/").substringBeforeLast('/', "")
        refresh()
    }

    private fun openDirectory(name: String?) {
        if (loading || !listing.matches(path) || name.isNullOrBlank()) return
        val next = child(path.trim(), name)
        if (next.length > 512) return
        path = next
        refresh()
    }

    private fun uploadFile() {
        if (loading) return
        val file = DlcFilePicker.pickAnyFile(tr("dlc_manager.server.files_upload")) ?: return
        val target = child(path.trim(), file.name)
        transfer("files_upload_failed") {
            when {
                !file.exists() -> false
                !file.isDirectory() -> DlcServerConnection.uploadFile(entry, 20000, target, file)
                else -> uploadDirectory(target, file)
            }
        }
    }

    @OptIn(ExperimentalPathApi::class)
    private fun uploadDirectory(target: String, source: Path) =
        source.walk().filter { it.isRegularFile() }.all { file ->
            val relative = file.relativeTo(source).invariantSeparatorsPathString
            DlcServerConnection.uploadFile(entry, 20000, child(target, relative), file)
        }

    private fun saveSelected() {
        if (loading) return
        val file = listing.selection(path) ?: return
        val remote = listing.target(path) ?: return
        val name = file.name ?: return
        val fileName = if (file.dir) "$name.zip" else name
        val chosen = DlcFilePicker.pickSaveFile(tr("dlc_manager.server.files_save"), fileName) ?: return
        val target = when {
            chosen.isDirectory() -> chosen.resolve(fileName)
            file.dir && !chosen.name.endsWith(".zip") -> chosen.resolveSibling(chosen.name + ".zip")
            else -> chosen
        }
        transfer("files_save_failed", "files_save_success") {
            DlcServerConnection.downloadFile(entry, 20000, remote, target)
        }
    }

    private fun confirmDelete() {
        if (loading) return
        val target = listing.target(path) ?: return
        val client = Minecraft.getInstance()
        fun confirm(again: Boolean) {
            val key = if (again) "files_delete_confirm_again" else "files_delete_confirm"
            client.setScreen(DlcConfirmScreen({ accepted ->
                when {
                    !accepted -> client.setScreen(this)
                    !again -> confirm(true)
                    else -> {
                        client.setScreen(this)
                        transfer("files_delete_failed") { DlcServerConnection.deleteFile(entry, 15000, target) }
                    }
                }
            }, DlcTextCompat.translatable("dlc_manager.server.files_delete"),
                DlcTextCompat.translatable("dlc_manager.server.$key", target), DlcConfirmUtil.confirmYes(), DlcConfirmUtil.confirmNo()))
        }
        confirm(false)
    }

    private fun updateSelectionState() {
        val enabled = !loading && listing.selection(path) != null
        saveButton.setEnabled(enabled)
        deleteButton.setEnabled(enabled)
    }

    override fun buildPage() {
        if (!started) {
            started = true
            refresh()
        }
        dirty = false
        action(toolbar, tr("dlc_manager.server.files_up"), ::goUp).setEnabled(!loading)
        action(toolbar, tr("dlc_manager.server.files_refresh"), ::refresh).setEnabled(!loading)
        action(toolbar, tr("dlc_manager.server.files_upload"), ::uploadFile).setEnabled(!loading)
        val field = input(content, tr("dlc_manager.server.files_path"), path, "text") {
            path = it.take(512)
            updateSelectionState()
            syncSelections()
        }
        field.setAttribute("maxlength", "512")
        if (loading) field.setAttribute("disabled", "")
        if (listing.entries.isEmpty() && !loading) text(content, tr("dlc_manager.ui.empty_files"), "page-description")
        val list = fileList(null)
        for ((index, file) in listing.entries.withIndex()) {
            fileRow(list, file.name.orEmpty() + if (file.dir) "/" else "", if (file.dir) null else DlcFileSize.format(file.size),
                { listing.selected(index).toString() }, { !loading && listing.matches(path) },
                { listing.toggle(index); updateSelectionState() },
                if (file.dir) ({ openDirectory(file.name) }) else null)
        }
        deleteButton = action(footer, tr("dlc_manager.server.files_delete"), ::confirmDelete)
        deleteButton.getElement().setAttribute("class", "button danger")
        saveButton = action(footer, tr("dlc_manager.server.files_save"), ::saveSelected)
        updateSelectionState()
        status(if (loading) tr("dlc_manager.server.files_loading") else "")
    }

    override fun updatePage() {
        if (dirty) refreshPage()
    }

    override fun shouldCloseOnEsc() = !loading
}
