package com.cozooo.dlc_manager.author.update

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.platform.PlatformDesktop
import dev.nucleusframework.application.NucleusWindow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

internal enum class AuthorPage {
    CREATE, CHANGES, CHANGELOG, DIFF, REVIEW, HISTORY, DIRECTORY, AUDIT, POLICY, BACKUP, SETTINGS, RELEASE,
}

internal data class ReleaseDetails(val release: PackRelease, val manifest: String)

internal enum class BaselineStatus { NO_SOURCE, LOADING, INVALID, EMPTY, READY, UNAVAILABLE, FAILED }

internal fun authorFailure(failure: Exception, fallback: String): String {
    if (failure is AuthorInputError) return I18n.tr("dlc_manager.author.update.${failure.key}", *failure.values)
    if (failure is AuthorSourceChanged) return I18n.tr("dlc_manager.author.update.stale")
    System.getLogger("dlc_manager.author").log(System.Logger.Level.WARNING, fallback, failure)
    val key = when (failure) {
        is GitUnavailableException -> "git_unavailable"
        is RehearsalFailure -> "rehearsal_failed"
        is java.nio.file.AccessDeniedException -> "access_denied"
        is java.nio.file.InvalidPathException -> "absolute"
        else -> fallback
    }
    return I18n.tr("dlc_manager.author.update.$key")
}

internal fun PackVersion.label(): String = version

private fun AuthorProject.releaseOptions(): ReleaseOptions {
    draft?.let { return it }
    val version = current.version
    val suffix = version.takeLastWhile { it in '0'..'9' }
    val number = suffix.toLongOrNull()
    val next = if (number == null || number == Long.MAX_VALUE) "" else {
        version.dropLast(suffix.length) + (number + 1).toString().padStart(suffix.length, '0')
    }
    return ReleaseOptions(current.copy(version = next))
}

@Stable
internal class AuthorUpdateController(
    private val scope: CoroutineScope,
    private val workspace: AuthorWorkspace = AuthorWorkspace(),
) {
    var page by mutableStateOf(AuthorPage.CREATE)
        private set
    var projects by mutableStateOf<List<AuthorProject>>(emptyList())
        private set
    var project by mutableStateOf<AuthorProject?>(null)
        private set
    var preview by mutableStateOf<PackPreview?>(null)
        private set
    var review by mutableStateOf<PackReview?>(null)
        private set
    var held by mutableStateOf<Set<String>>(emptySet())
        private set
    var options by mutableStateOf(ReleaseOptions(PackVersion("")))
        private set
    var dirty by mutableStateOf(false)
        private set
    var stale by mutableStateOf(false)
        private set
    var diff by mutableStateOf("" to "")
        private set
    var directory by mutableStateOf<AuthorDirectoryController?>(null)
        private set
    var policy by mutableStateOf<PackRelease?>(null)
        private set
    var details by mutableStateOf<ReleaseDetails?>(null)
        private set
    var settings by mutableStateOf<ProjectSettings?>(null)
    private var historicalId: String? = null
    var query by mutableStateOf("")
    var notesLanguage by mutableStateOf(I18n.currentLanguage)
        private set
    var newName by mutableStateOf("")
    var newSource by mutableStateOf("")
        private set
    var newOutput by mutableStateOf("")
    var baselines by mutableStateOf<List<GitBaseline>>(emptyList())
        private set
    var selectedBaseline by mutableStateOf<GitBaseline?>(null)
        private set
    var baselineStatus by mutableStateOf(BaselineStatus.NO_SOURCE)
        private set
    var gitRoot by mutableStateOf<Path?>(null)
        private set
    var useSourceGit by mutableStateOf(false)
        private set
    private var discovery: Job? = null

    val canCreate: Boolean
        get() = !busy && newName.isNotBlank() && newOutput.isNotBlank() &&
            (baselineStatus == BaselineStatus.EMPTY || baselineStatus == BaselineStatus.READY)

    var task by mutableStateOf<String?>(null)
        private set
    var cancellable by mutableStateOf(false)
        private set
    var message by mutableStateOf("")
        private set
    var backupBusy by mutableStateOf(false)
    var error by mutableStateOf("")
        private set
    val busy: Boolean get() = task != null
    val writing: Boolean
        get() = task == "publishing" || task == "saving_files" || task == "configuring" || task == "rehearsing" || backupBusy
    private val savingDraft: Boolean get() = task == "saving" || task == "autosave"
    val editable: Boolean get() = !busy || savingDraft
    val versionError: String?
        get() {
            val current = project?.current ?: return null
            val target = options.target
            return when {
                !UpdateManifestWriter.validVersion(target.version) -> "invalid_version"
                current == target -> "unchanged_version"
                else -> null
            }
        }
    val ready: Boolean get() = !busy && !stale && preview != null && versionError == null
    private var started = false
    private var worker: Job? = null
    private var saveDelay: Job? = null
    private var watcher: AuthorWatcher? = null
    private var watchGeneration = 0L
    private var backupOrigin = AuthorPage.CREATE

    fun start(defaultSource: Path?) {
        if (started || busy) return
        runTask("loading") {
            projects = runInterruptible(Dispatchers.IO) { workspace.projects() }
            started = true
            val first = projects.firstOrNull()
            if (first != null) activate(first)
            else changeSource(defaultSource?.toString().orEmpty(), debounce = false)
        }
    }

    fun newProject(defaultSource: Path?) {
        if (busy) return
        navigate(AuthorPage.CREATE)
        changeSource(newSource.ifBlank { defaultSource?.toString().orEmpty() }, debounce = false)
    }

    fun changeSource(value: String, debounce: Boolean = true) {
        discovery?.cancel()
        val previous = selectedBaseline.takeIf { value == newSource }
        val previousRoot = gitRoot.takeIf { value == newSource && useSourceGit }
        newSource = value
        gitRoot = null
        useSourceGit = false
        baselines = emptyList()
        selectedBaseline = null
        if (value.isBlank()) {
            baselineStatus = BaselineStatus.NO_SOURCE
            return
        }
        baselineStatus = BaselineStatus.LOADING
        discovery = scope.launch {
            if (debounce) delay(300)
            val source = runCatching { Path.of(value.trim()).takeIf { it.isAbsolute } }.getOrNull()
            val found = try {
                runInterruptible(Dispatchers.IO) {
                    if (source == null || !Files.exists(source, NOFOLLOW_LINKS) || !source.isPlainDirectory()) null
                    else GitBaselines.inspect(source)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                ensureActive()
                baselineStatus = if (e is GitUnavailableException) BaselineStatus.UNAVAILABLE else BaselineStatus.FAILED
                return@launch
            }
            ensureActive()
            gitRoot = found?.repository?.root
            useSourceGit = gitRoot != null && gitRoot == previousRoot
            baselines = found?.baselines.orEmpty()
            selectedBaseline = previous?.takeIf { it in baselines }
            baselineStatus = when {
                found == null -> BaselineStatus.INVALID
                baselines.isEmpty() -> BaselineStatus.EMPTY
                else -> BaselineStatus.READY
            }
        }
    }

    fun selectBaseline(value: GitBaseline?) {
        if (!busy && (value == null || value in baselines)) selectedBaseline = value
    }

    fun selectRepository(useExisting: Boolean) {
        if (!busy) useSourceGit = useExisting && gitRoot != null
    }

    fun showSettings() {
        val current = project ?: return
        if (busy) return
        settings = ProjectSettings(current)
        navigate(AuthorPage.SETTINGS)
    }

    fun saveSettings() {
        val form = settings ?: return
        runTask("configuring") {
            val output = Path.of(form.output.trim())
            if (!output.isAbsolute) throw AuthorInputError("absolute")
            saveIfNeeded()
            val current = project ?: return@runTask
            val updated = runInterruptible(Dispatchers.IO) {
                workspace.configure(current, form.name, output, form.excludes.lines(), form.watch)
            }
            replaceProject(updated)
            activate(updated)
        }
    }

    fun chooseDirectory(source: Boolean, window: NucleusWindow?) {
        runTask("choosing") {
            val form = settings
            val initial = if (source) newSource else form?.output ?: newOutput
            val selected = PlatformDesktop.pickDirectory(
                window,
                I18n.tr(if (source) "dlc_manager.author.update.source" else "dlc_manager.author.update.output"),
                runCatching { Path.of(initial).takeIf { it.isAbsolute } }.getOrNull(),
                onFailure = { throw it },
            ) ?: return@runTask
            if (source) {
                changeSource(selected.toString(), debounce = false)
                if (newName.isBlank()) newName = selected.fileName?.toString().orEmpty()
            } else if (form != null) settings = form.copy(output = selected.toString())
            else newOutput = selected.toString()
        }
    }

    fun create() {
        if (!canCreate) return
        val ref = selectedBaseline?.commit.orEmpty()
        val useExisting = useSourceGit
        runTask("creating", allowCancel = true) {
            saveIfNeeded()
            val source = Path.of(newSource.trim())
            val output = Path.of(newOutput.trim())
            if (!source.isAbsolute || !output.isAbsolute) throw AuthorInputError("absolute")
            val name = newName.trim()
            val initial = runInterruptible(Dispatchers.IO) {
                workspace.createWithPreview(name, source, output, ref, useSourceGit = useExisting)
            }
            newName = ""
            changeSource("")
            newOutput = ""
            projects = listOf(initial.project) + projects
            activate(initial.project, initial = initial)
        }
    }

    fun select(value: AuthorProject) {
        if (project?.id == value.id) return
        runTask("scanning", allowCancel = true) {
            saveIfNeeded()
            activate(value)
        }
    }

    private suspend fun activate(value: AuthorProject, showHistory: Boolean = false, initial: PackPreview? = null) {
        stopWatching()
        project = value
        options = value.releaseOptions()
        notesLanguage = options.changelog.keys.firstOrNull() ?: I18n.currentLanguage
        held = value.held
        dirty = false
        stale = false
        preview = null
        historicalId = value.draftReleaseId
        query = ""
        navigate(if (showHistory) AuthorPage.HISTORY else AuthorPage.CHANGES)
        if (!showHistory) {
            val release = value.releases.firstOrNull { it.id == historicalId }
            if (release == null) scanSource(value, initial)
            else preview = runInterruptible(Dispatchers.IO) { workspace.historical(value, release) }
        }
    }

    fun scan() {
        val current = project ?: return
        runTask("scanning", allowCancel = true) {
            if (historicalId != null) {
                historicalId = null
                held = emptySet()
                options = options.copy(overrides = emptyMap(), advancedDc = "")
                dirty = true
                saveIfNeeded()
            }
            scanSource(project ?: current)
        }
    }

    private suspend fun scanSource(current: AuthorProject, initial: PackPreview? = null) {
        stopWatching()
        navigate(AuthorPage.CHANGES)
        preview = null
        stale = false
        val generation = watchGeneration
        if (current.watch) {
            watcher = AuthorWatcher(current.source, current.excludes) {
                scope.launch {
                    if (generation == watchGeneration) {
                        stale = true
                        if (page == AuthorPage.REVIEW) navigate(AuthorPage.CHANGES)
                    }
                }
            }
        }
        if (initial != null) {
            preview = initial
            return
        }
        task = "scanning"
        cancellable = true
        preview = runInterruptible(Dispatchers.IO) { workspace.scan(current) }
    }

    fun edit(value: ReleaseOptions) {
        if (!editable || page != AuthorPage.CHANGES || value == options) return
        options = value
        markDirty()
    }

    fun showChangelog() {
        if (!editable || project == null || page != AuthorPage.CHANGES) return
        if (notesLanguage !in options.changelog) {
            notesLanguage = options.changelog.keys.firstOrNull() ?: I18n.currentLanguage
        }
        navigate(AuthorPage.CHANGELOG)
    }

    fun editNote(text: String, language: String = notesLanguage) {
        if (!editable || page != AuthorPage.CHANGELOG || notesLanguage != language) return
        if (options.changelog[language] == text) return
        options = options.copy(changelog = options.changelog + (language to text))
        markDirty()
    }

    fun selectNote(language: String) {
        if (page == AuthorPage.CHANGELOG && language in options.changelog) notesLanguage = language
    }

    fun addTranslation(language: String, original: String = notesLanguage) {
        if (!editable || page != AuthorPage.CHANGELOG) return
        val locale = noteLocale(language) ?: return
        val notes = options.changelog
        val source = if (notes.size < 2) {
            val first = noteLocale(original) ?: return
            mapOf(first to notes.values.firstOrNull().orEmpty())
        } else notes
        if (locale in source) return
        options = options.copy(changelog = source + (locale to ""))
        notesLanguage = locale
        markDirty()
    }

    fun removeTranslation(language: String) {
        val notes = options.changelog
        if (!editable || page != AuthorPage.CHANGELOG || notes.size <= 1 || language !in notes) return
        val remaining = notes - language
        options = options.copy(changelog = remaining)
        if (notesLanguage == language) notesLanguage = remaining.keys.first()
        markDirty()
    }

    fun include(paths: Collection<String>, included: Boolean) {
        if (!editable || page != AuthorPage.CHANGES || paths.isEmpty()) return
        held = if (included) held - paths.toSet() else held + paths
        markDirty()
    }

    private fun markDirty() {
        dirty = true
        message = ""
        saveDelay?.cancel()
        saveDelay = scope.launch {
            delay(1_200)
            if (savingDraft) worker?.join()
            if (!busy && dirty && page in listOf(AuthorPage.CHANGES, AuthorPage.CHANGELOG, AuthorPage.DIFF, AuthorPage.HISTORY)) {
                autoSave()
            }
        }
    }

    suspend fun flushDraft(): Boolean {
        saveDelay?.cancel()
        if (savingDraft) worker?.join()
        if (busy) return false
        if (dirty) {
            autoSave()
            worker?.join()
        }
        return !dirty && settings?.let { form -> project?.let { form == ProjectSettings(it) } } != false
    }

    private fun autoSave() = runTask("autosave") { saveIfNeeded() }

    fun save() {
        runTask("saving") {
            saveIfNeeded()
            if (!dirty) message = "saved"
        }
    }

    private suspend fun saveIfNeeded() {
        val current = project ?: return
        if (!dirty) return
        val draft = options
        val deferred = held
        val release = historicalId
        val canCancel = cancellable
        cancellable = false
        try {
            val saved = runInterruptible(Dispatchers.IO) { workspace.saveDraft(current, draft, deferred, release) }
            replaceProject(saved)
            preview = preview?.copy(project = saved)
            dirty = options != draft || held != deferred
        } finally {
            cancellable = canCancel
        }
    }

    private fun replaceProject(value: AuthorProject) {
        project = value
        projects = projects.map { if (it.id == value.id) value else it }
    }

    fun showDiff(path: String) {
        val snapshot = preview ?: return
        runTask("loading", allowCancel = true) {
            val content = runInterruptible(Dispatchers.IO) { workspace.diff(snapshot, path) }
            diff = path to content
            navigate(AuthorPage.DIFF)
        }
    }

    fun reviewChanges() {
        if (!ready || page !in listOf(AuthorPage.CHANGES, AuthorPage.CHANGELOG)) return
        runTask("reviewing", allowCancel = true) {
            saveIfNeeded()
            val snapshot = preview ?: return@runTask
            val draft = options
            val deferred = held
            val checked = runInterruptible(Dispatchers.IO) { workspace.review(snapshot, draft, deferred) }
            if (!stale) {
                review = checked
                navigate(AuthorPage.REVIEW)
            }
        }
    }

    fun publish() {
        val checked = review ?: return
        if (!ready || page != AuthorPage.REVIEW) return
        runTask("publishing") {
            val updated = try {
                runInterruptible(Dispatchers.IO) { workspace.publish(checked) }
            } catch (e: Exception) {
                navigate(AuthorPage.CHANGES)
                stale = true
                throw e
            }
            replaceProject(updated)
            activate(updated, showHistory = true)
            message = "published"
        }
    }

    fun historical(release: PackRelease) {
        if (page != AuthorPage.HISTORY) return
        runTask("loading", allowCancel = true) {
            saveIfNeeded()
            val selected = project ?: return@runTask
            val result = runInterruptible(Dispatchers.IO) { workspace.historical(selected, release) }
            stopWatching()
            preview = result
            historicalId = release.id
            options = selected.releaseOptions().copy(overrides = emptyMap(), advancedDc = "")
            held = emptySet()
            dirty = true
            stale = false
            query = ""
            navigate(AuthorPage.CHANGES)
            saveIfNeeded()
        }
    }

    fun reviewPolicy(release: PackRelease) {
        if (release.options == null || busy) return
        policy = release
        navigate(AuthorPage.POLICY)
    }

    fun applyPolicy() {
        if (busy) return
        val previous = policy?.options ?: return
        navigate(AuthorPage.CHANGES)
        edit(previous.copy(target = options.target, changelog = options.changelog))
    }

    fun verify(release: PackRelease) {
        runTask("verifying", allowCancel = true) {
            if (runInterruptible(Dispatchers.IO) { workspace.verify(release) }) {
                message = "verified"
            } else error = I18n.tr("dlc_manager.author.update.mismatch")
        }
    }

    fun showRelease(release: PackRelease) {
        runTask("loading", allowCancel = true) {
            saveIfNeeded()
            val manifest = runInterruptible(Dispatchers.IO) { workspace.manifest(release) }
            details = ReleaseDetails(release, manifest)
            navigate(AuthorPage.RELEASE)
        }
    }

    fun rehearse() {
        val detail = details ?: return
        val current = project ?: return
        runTask("rehearsing") {
            val updated = runInterruptible(Dispatchers.IO) { workspace.rehearse(current, detail.release) }
            replaceProject(updated)
            preview = preview?.copy(project = updated)
            val release = updated.releases.first { it.id == detail.release.id }
            details = detail.copy(release = release)
            message = release.verification
        }
    }

    fun openDirectory(directory: Path) {
        runTask("opening") { PlatformDesktop.openDirectory(directory).getOrThrow() }
    }

    fun showChanges() = navigate(AuthorPage.CHANGES)
    fun showHistory() = navigate(AuthorPage.HISTORY)
    fun showAudit() {
        runTask("loading") {
            saveIfNeeded()
            navigate(AuthorPage.AUDIT)
        }
    }

    fun showBackup() {
        runTask("saving") {
            saveIfNeeded()
            backupOrigin = page
            navigate(AuthorPage.BACKUP)
        }
    }

    fun exitBackup() {
        if (!busy && !backupBusy) navigate(backupOrigin)
    }

    fun refreshProjects(restored: AuthorProject) {
        runTask("loading") {
            projects = runInterruptible(Dispatchers.IO) { workspace.projects() }
            activate(projects.first { it.id == restored.id })
        }
    }

    fun browse(release: PackRelease? = null) {
        runTask("loading") {
            saveIfNeeded()
            val current = project ?: return@runTask
            val browser = AuthorDirectoryController(this@AuthorUpdateController, AuthorDirectory(current, workspace), release)
            browser.load("")
            directory = browser
            navigate(AuthorPage.DIRECTORY)
        }
    }

    fun closeDirectory() {
        if (busy) return
        val browser = directory ?: return
        directory = null
        when {
            browser.modified -> scan()
            browser.release != null -> showHistory()
            else -> showChanges()
        }
    }

    fun sourceEdited() {
        if (preview?.historical != true) stale = true
    }

    private fun navigate(target: AuthorPage) {
        if (target != AuthorPage.RELEASE) details = null
        if (target != AuthorPage.SETTINGS) settings = null
        if (target != AuthorPage.POLICY) policy = null
        if (target != AuthorPage.REVIEW) review = null
        if (target != AuthorPage.DIFF) diff = "" to ""
        page = target
        message = ""
        error = ""
    }

    fun runTask(name: String, allowCancel: Boolean = false, block: suspend () -> Unit) {
        if (busy) return
        task = name
        message = ""
        error = ""
        worker = scope.launch(start = CoroutineStart.LAZY) {
            cancellable = allowCancel
            try {
                block()
            } catch (cancelled: CancellationException) {
                message = "cancelled"
                throw cancelled
            } catch (e: Exception) {
                val recovery = when (task) {
                    "saving", "autosave" -> "draft_failed"
                    "publishing" -> "export_failed"
                    "creating" -> "create_failed"
                    "configuring" -> "settings_failed"
                    "scanning" -> "scan_failed"
                    "reviewing" -> if (page == AuthorPage.DIRECTORY) "files_failed" else "review_failed"
                    "saving_files", "importing" -> "files_failed"
                    "rehearsing" -> "rehearsal_failed"
                    "verifying" -> "mismatch"
                    else -> "open_failed"
                }
                error = authorFailure(e, recovery)
            } finally {
                task = null
                cancellable = false
            }
        }
        worker?.start()
    }

    fun cancel() {
        if (!cancellable) return
        cancellable = false
        task = "cancelling"
        worker?.cancel()
    }

    private fun stopWatching() {
        watchGeneration++
        runCatching { watcher?.close() }
        watcher = null
    }

    fun shutdown() {
        discovery?.cancel()
        saveDelay?.cancel()
        stopWatching()
        worker?.cancel()
    }
}
