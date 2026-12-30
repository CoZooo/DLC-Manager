package com.cozooo.dlc_manager.author.update

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.platform.PlatformDesktop
import dev.nucleusframework.application.NucleusWindow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

internal enum class DirectoryPage { FILES, NEW_FOLDER, OPERATIONS, REVIEW }

@Stable
internal class AuthorDirectoryController(
    private val author: AuthorUpdateController,
    private val service: AuthorDirectory,
    val release: PackRelease?,
) {
    var folder by mutableStateOf("")
        private set
    var entries by mutableStateOf<List<DirectoryItem>>(emptyList())
        private set
    var query by mutableStateOf("")
    var name by mutableStateOf("")
    var selected by mutableStateOf<Set<String>>(emptySet())
        private set
    var page by mutableStateOf(DirectoryPage.FILES)
        private set
    var changes by mutableStateOf<List<PackChange>>(emptyList())
        private set
    var operations by mutableStateOf<List<FileOperation>>(emptyList())
        private set
    var action by mutableStateOf("")
        private set
    var modified = false
        private set

    private var pending: FileReview? = null
    private var beforeReview = DirectoryPage.FILES
    private var previousSelection = emptySet<String>()
    val busy: Boolean get() = author.busy

    fun open(path: String) {
        author.runTask("loading", allowCancel = true) { load(path) }
    }

    suspend fun load(path: String) {
        val rows = runInterruptible(Dispatchers.IO) { service.list(path, release) }
        folder = path
        entries = rows
        selected = emptySet()
        query = ""
        page = DirectoryPage.FILES
    }

    fun select(paths: Collection<String>, include: Boolean) {
        if (busy) return
        selected = if (include) selected + paths else selected - paths.toSet()
    }

    fun back() {
        if (busy) return
        when (page) {
            DirectoryPage.FILES -> author.closeDirectory()
            DirectoryPage.NEW_FOLDER, DirectoryPage.OPERATIONS -> page = DirectoryPage.FILES
            DirectoryPage.REVIEW -> {
                pending = null
                selected = previousSelection
                changes = emptyList()
                page = beforeReview
            }
        }
    }

    fun newFolder() {
        if (busy || release != null) return
        name = ""
        page = DirectoryPage.NEW_FOLDER
    }

    fun createFolder() {
        val child = name.trim()
        val parent = folder
        author.runTask("saving_files") {
            runInterruptible(Dispatchers.IO) { service.mkdir(parent, child) }
            markModified()
            page = DirectoryPage.FILES
            load(parent)
        }
    }

    fun importItems(window: NucleusWindow?, directory: Boolean) {
        if (release != null) return
        val destination = folder
        author.runTask("importing", allowCancel = true) {
            val inputs = if (directory) {
                listOfNotNull(PlatformDesktop.pickDirectory(window, I18n.tr("dlc_manager.author.update.import_folder"),
                    onFailure = { throw it }))
            } else {
                PlatformDesktop.pickMultipleFiles(window, I18n.tr("dlc_manager.author.update.import_files"))
            }
            if (inputs.isNotEmpty()) {
                val review = runInterruptible(Dispatchers.IO) { service.importFiles(destination, inputs) }
                showReview("import", review)
            }
        }
    }

    fun reviewSelection() {
        val paths = selected
        if (paths.isEmpty()) return
        author.runTask("reviewing", allowCancel = true) {
            val review = runInterruptible(Dispatchers.IO) {
                if (release == null) service.archive(paths) else service.restore(release, paths)
            }
            showReview(if (release == null) "archive" else "restore", review)
        }
    }

    fun showOperations() {
        author.runTask("loading", allowCancel = true) {
            operations = runInterruptible(Dispatchers.IO) { service.operations() }
            page = DirectoryPage.OPERATIONS
        }
    }

    fun undo(operation: FileOperation) {
        author.runTask("reviewing", allowCancel = true) {
            showReview("undo", runInterruptible(Dispatchers.IO) { service.undo(operation) })
        }
    }

    private fun showReview(kind: String, review: FileReview) {
        pending = review
        changes = review.changes
        action = kind
        previousSelection = selected
        selected = changes.filter { it.before == null || kind == "archive" }.mapTo(linkedSetOf()) { it.path }
        beforeReview = page
        page = DirectoryPage.REVIEW
    }

    fun apply() {
        val review = pending ?: return
        val paths = selected
        if (paths.isEmpty()) return
        author.runTask("saving_files") {
            markModified()
            try {
                runInterruptible(Dispatchers.IO) { service.apply(review, paths) }
            } finally {
                pending = null
                changes = emptyList()
                selected = emptySet()
                page = DirectoryPage.FILES
            }
            load(folder)
        }
    }

    private fun markModified() {
        modified = true
        author.sourceEdited()
    }
}
