package com.cozooo.dlc_manager.server

import com.cozooo.dlc_manager.client.download.DlcDownloadCandidate
import com.cozooo.dlc_manager.client.download.DlcDownloadService
import com.cozooo.dlc_manager.client.download.DlcDownloadUtil
import com.cozooo.dlc_manager.client.remote.DlcRemoteEntry
import com.cozooo.dlc_manager.client.remote.DlcRemoteLoader
import com.cozooo.dlc_manager.client.required.DlcRequiredDependency
import com.cozooo.dlc_manager.client.required.DlcRequiredEntry
import com.cozooo.dlc_manager.client.required.DlcRequiredLoader
import com.cozooo.dlc_manager.client.required.DlcRequiredService
import com.cozooo.dlc_manager.client.required.DlcRequiredRuntime
import com.cozooo.dlc_manager.client.server.DlcServerRemoteItem
import com.cozooo.dlc_manager.client.server.DlcServerRemoteStatus
import com.cozooo.dlc_manager.client.server.DlcServerRequiredItem
import com.cozooo.dlc_manager.client.server.DlcServerRequiredProgressItem
import com.cozooo.dlc_manager.client.server.DlcServerRequiredStatus
import com.cozooo.dclanguage.DcArray
import com.cozooo.dclanguage.DcBoolean
import com.cozooo.dclanguage.DcObject
import com.cozooo.dclanguage.DcString
import com.cozooo.dclanguage.DcValue
import com.cozooo.dlc_manager.core.DlcDcConfigIO
import com.cozooo.dlc_manager.core.DlcDcFormatUtil
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcType
import com.cozooo.dlc_manager.core.ensureParentDirectories
import com.cozooo.dlc_manager.core.listDirectoryEntriesOrEmpty
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.fileSize
import kotlin.io.path.isRegularFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

object DlcServerDownloadService {
    class DownloadResult {
        @JvmField var success: Boolean = false
        @JvmField var downloadedCount: Int = 0
        @JvmField var appliedCount: Int = 0
        @JvmField var error: String? = null

        fun didWork(): Boolean = downloadedCount > 0 || appliedCount > 0
    }

    private fun interface ProgressListener {
        fun onProgress(downloadedBytes: Long, totalBytes: Long)
        fun onStatusKey(statusKey: String) {}
    }

    private val REMOTE_LOCK = Any()
    private val activeRemote = MutableStateFlow<RemoteDownloadSession?>(null)
    private val REQUIRED_LOCK = Any()
    private val activeRequired = MutableStateFlow<RequiredDownloadSession?>(null)

    private fun consoleInfo(message: String?) {
        println(message)
    }

    private fun consoleWarn(message: String?) {
        println(message)
    }

    private val downloads = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private sealed interface Phase {
        object Running : Phase
        object Canceling : Phase
        data class Finished(val canceled: Boolean) : Phase
    }

    private class Item<T>(val entry: T) {
        var downloaded = 0L
        var total = -1L
        var result: Result<Unit>? = null
    }

    private abstract class DownloadSession<T>(entries: List<T>) {
        protected val items = entries.map(::Item)
        private val phase = MutableStateFlow<Phase>(Phase.Running)
        protected val canceled get() = when (val state = phase.value) {
            Phase.Running -> false
            Phase.Canceling -> true
            is Phase.Finished -> state.canceled
        }
        val running get() = phase.value !is Phase.Finished
        protected var error: String? = null
            private set
        private var next = 0

        fun start() {
            val limit = minOf(DlcConfig.getMaxConcurrentDownloads(), items.size)
            downloads.launch {
                try {
                    coroutineScope { repeat(limit) { launch { work() } } }
                } finally {
                    synchronized(this@DownloadSession) { phase.value = Phase.Finished(canceled) }
                }
            }
        }

        private fun work() {
            while (true) {
                val item = synchronized(this) {
                    if (canceled) null else items.getOrNull(next++)
                } ?: return
                val result = try {
                    download(item)
                    Result.success(Unit)
                } catch (ex: Exception) {
                    Result.failure(failure(item.entry, ex))
                }
                synchronized(this) {
                    item.result = result
                    result.exceptionOrNull()?.let { error = if (canceled) "canceled" else it.message }
                }
                onDone(item.entry, result)
            }
        }

        fun requestCancel(): Boolean = synchronized(this) {
            if (!running) return false
            phase.value = Phase.Canceling
            error = "canceled"
            true
        }

        suspend fun awaitFinished() {
            phase.first { it is Phase.Finished }
        }

        protected abstract fun download(item: Item<T>)
        protected open fun failure(entry: T, error: Exception): Exception = error
        protected open fun onDone(entry: T, result: Result<Unit>) {}

        protected fun progress(item: Item<T>, current: Long, total: Long) = synchronized(this) {
            item.downloaded = current
            if (total > 0) item.total = total
        }

        protected val successful get() = !canceled && items.all { it.result?.isSuccess ?: running }
    }

    private class RemoteDownloadSession(entries: List<DlcRemoteEntry>) : DownloadSession<DlcRemoteEntry>(entries) {
        private var statusKey: String? = null

        override fun download(item: Item<DlcRemoteEntry>) {
            val listener = object : ProgressListener {
                override fun onProgress(downloadedBytes: Long, totalBytes: Long) {
                    synchronized(this@RemoteDownloadSession) {
                        statusKey = null
                        progress(item, downloadedBytes, totalBytes)
                    }
                }

                override fun onStatusKey(statusKey: String) {
                    synchronized(this@RemoteDownloadSession) { this@RemoteDownloadSession.statusKey = statusKey }
                }
            }
            val fileName = downloadRemoteEntry(item.entry, listener) { canceled }
            if (fileName != null) updateRemoteFileNameKey(item.entry, fileName)
        }

        fun toStatus(lang: String?): DlcServerRemoteStatus {
            val baseViews = items.map { toRemoteItem(it.entry, lang) }
            return synchronized(this) {
                var completed = 0
                var totalBytes = 0L
                var downloadedBytes = 0L
                items.forEachIndexed { index, item ->
                    val view = baseViews[index]
                    view.totalBytes = item.total
                    view.downloadedBytes = item.downloaded
                    view.done = item.result != null
                    view.success = item.result?.isSuccess == true
                    view.error = item.result?.exceptionOrNull()?.message
                    if (view.done) completed++
                    totalBytes += item.total.coerceAtLeast(0L)
                    downloadedBytes += item.downloaded
                }
                DlcServerRemoteStatus(
                    running = running,
                    finished = !running,
                    success = successful,
                    totalCount = items.size,
                    completedCount = completed,
                    totalBytes = totalBytes,
                    downloadedBytes = downloadedBytes,
                    statusKey = statusKey,
                    items = baseViews,
                    error = error,
                )
            }
        }
    }

    private class RequiredDownloadSession(entries: List<DlcRequiredEntry>) : DownloadSession<DlcRequiredEntry>(entries) {
        override fun download(item: Item<DlcRequiredEntry>) {
            val entry = item.entry
            val id = safeId(entry)
            val name = resolveRequiredDisplayName(entry)
            consoleInfo("[dlc-manager] server required download start: $name ($id)")
            val existing = resolveExistingFileName(entry)?.takeUnless { it.isBlank() || isTempFileName(it) }
            if (existing != null) {
                entry.resolvedFileName = existing
            } else {
                val log = RequiredProgressLog(entry, name, id)
                val fileName = DlcRequiredService.downloadOne(entry, { current, total ->
                    progress(item, current, total)
                    log.update(current, total)
                }, { canceled })
                if (fileName.isBlank()) throw IOException("download_failed:$id")
                entry.resolvedFileName = fileName
                updateRequiredFileNameKey(entry, fileName)
            }
            DlcRequiredService.installOne(entry)
            if (entryNeedsApply(entry)) throw IOException("apply_failed:$id")
            if (existing != null) progress(item, 1L, 1L)
        }

        override fun failure(entry: DlcRequiredEntry, error: Exception): Exception =
            if (error.message.isNullOrBlank()) IOException("error:${safeId(entry)}", error) else error

        override fun onDone(entry: DlcRequiredEntry, result: Result<Unit>) {
            val label = "${resolveRequiredDisplayName(entry)} (${safeId(entry)})"
            result.fold(
                { consoleInfo("[dlc-manager] server required download done: $label") },
                { consoleWarn("[dlc-manager] server required download failed: $label ${it.message.orEmpty()}") },
            )
        }

        fun toStatus(): DlcServerRequiredStatus = synchronized(this) {
            var completed = 0
            var totalBytes = 0L
            var downloadedBytes = 0L
            val progressItems = items.map { item ->
                val done = item.result != null
                if (done) completed++
                totalBytes += item.total.coerceAtLeast(0L)
                downloadedBytes += item.downloaded
                DlcServerRequiredProgressItem(
                    id = safeId(item.entry),
                    name = resolveRequiredDisplayName(item.entry),
                    totalBytes = item.total,
                    downloadedBytes = item.downloaded,
                    done = done,
                    success = item.result?.isSuccess == true,
                    error = item.result?.exceptionOrNull()?.message,
                )
            }
            DlcServerRequiredStatus(
                running = running,
                finished = !running,
                success = successful,
                totalCount = items.size,
                completedCount = completed,
                totalBytes = totalBytes,
                downloadedBytes = downloadedBytes,
                items = progressItems,
                error = error,
            )
        }
    }

    private class RequiredProgressLog(val entry: DlcRequiredEntry, val name: String, val id: String) {
        private var lastPercent = -1
        private var lastLogAt = 0L

        @Synchronized
        fun update(current: Long, total: Long) {
            if (total <= 0) return
            val percent = minOf(100L, current * 100L / total).toInt()
            val now = System.currentTimeMillis()
            if (percent < 0 || percent - lastPercent < 10 && now - lastLogAt < 5000) return
            lastLogAt = now
            lastPercent = percent
            val label = entry.resolvedFileName?.takeIf { it.isNotBlank() }
                ?: entry.requiredFileName?.takeIf { it.isNotBlank() } ?: id
            consoleInfo("[dlc-manager] server required downloading: $name ($label) $percent%")
        }
    }

    @JvmStatic
    fun collectMissingRemoteItems(dlcRoot: Path?): List<DlcServerRemoteItem> = collectMissingRemoteItems(dlcRoot, null)

    @JvmStatic
    fun collectMissingRemoteItems(dlcRoot: Path?, lang: String?): List<DlcServerRemoteItem> {
        val list = ArrayList<DlcServerRemoteItem>()
        for (entry in collectMissingRemote(dlcRoot)) {
            list.add(toRemoteItem(entry, lang))
        }
        return list
    }

    @JvmStatic
    fun collectRemoteItems(dlcRoot: Path?): List<DlcServerRemoteItem> = collectRemoteItems(dlcRoot, null)

    @JvmStatic
    fun collectRemoteItems(dlcRoot: Path?, lang: String?): List<DlcServerRemoteItem> {
        val list = ArrayList<DlcServerRemoteItem>()
        if (dlcRoot == null) {
            return list
        }
        for (entry in DlcRemoteLoader.load(dlcRoot)) {
            if (entry.isHidden && entry.type != DlcType.DLC_PACK) continue
            val item = toRemoteItem(entry, lang)
            val missing = isRemoteMissing(entry)
            item.done = !missing
            item.success = !missing
            list.add(item)
        }
        return list
    }

    @JvmStatic
    fun collectRequiredItems(dlcRoot: Path?): List<DlcServerRequiredItem> = collectRequiredItems(dlcRoot, null)

    @JvmStatic
    fun collectRequiredItems(dlcRoot: Path?, lang: String?): List<DlcServerRequiredItem> {
        val items = ArrayList<DlcServerRequiredItem>()
        val entries = loadAllRequiredEntries(dlcRoot)
        reconcileRequiredEntries(dlcRoot, entries)
        for (entry in entries) {
            val fileName = resolveExistingFileName(entry)
            entry.resolvedFileName = fileName
            val hasFile = fileName != null &&
                entry.resolveRequiredPath(fileName)?.exists() == true &&
                !isTempFileName(fileName)
            val needsApply = entryNeedsApply(entry)
            val item = DlcServerRequiredItem(
                id = safeId(entry),
                identifier = entry.getIdentifier(),
                name = resolveRequiredDisplayName(entry),
                dependencies = entry.getDependencies().mapNotNull { dep ->
                    dep.getIdentifier()?.takeIf { it.isNotBlank() }
                },
                hasFile = hasFile,
                needsApply = needsApply,
                applied = hasFile && !needsApply,
                fileName = fileName,
            )
            items.add(item)
        }
        return items
    }

    @JvmStatic
    fun startRemoteDownload(dlcRoot: Path?, keys: List<String>?): DlcServerRemoteStatus = startRemoteDownload(dlcRoot, keys, null)

    @JvmStatic
    fun startRemoteDownload(dlcRoot: Path?, keys: List<String>?, lang: String?): DlcServerRemoteStatus {
        synchronized(REMOTE_LOCK) {
            if (com.cozooo.dlc_manager.sync.DlcSyncEndpoint.busy(DlcConfig.getDlcRoot().resolve("tmp/sync"))) {
                return DlcServerRemoteStatus(finished = true, error = "DLC synchronization is in progress")
            }
            val current = activeRemote.value
            if (current != null && current.running) {
                return current.toStatus(lang)
            }
            val missing = if (!keys.isNullOrEmpty()) collectMissingRemoteByKeys(dlcRoot, keys) else collectMissingRemote(dlcRoot)
            val session = RemoteDownloadSession(missing)
            activeRemote.value = session
            session.start()
            return session.toStatus(lang)
        }
    }

    private fun collectMissingRemoteByKeys(dlcRoot: Path?, keys: List<String>?): List<DlcRemoteEntry> {
        val missing = ArrayList<DlcRemoteEntry>()
        if (dlcRoot == null || keys.isNullOrEmpty()) {
            return missing
        }
        val selected = keys.toHashSet()
        val seen = HashSet<String>()
        for (entry in DlcRemoteLoader.load(dlcRoot)) {
            if (selectionKey(entry) in selected) {
                addMissingRemote(entry, missing, seen)
            }
        }
        return missing
    }

    @JvmStatic
    fun startRequiredDownload(dlcRoot: Path?, ids: List<String>?): DlcServerRequiredStatus = startRequiredDownload(dlcRoot, ids, null)

    @JvmStatic
    fun startRequiredDownload(dlcRoot: Path?, ids: List<String>?, lang: String?): DlcServerRequiredStatus {
        synchronized(REQUIRED_LOCK) {
            if (com.cozooo.dlc_manager.sync.DlcSyncEndpoint.busy(DlcConfig.getDlcRoot().resolve("tmp/sync"))) {
                return DlcServerRequiredStatus(finished = true, error = "DLC synchronization is in progress")
            }
            val current = activeRequired.value
            if (current != null && current.running) {
                return current.toStatus()
            }
            val entries = loadAllRequiredEntries(dlcRoot)
            reconcileRequiredEntries(dlcRoot, entries)
            val index = buildRequiredIndex(entries)
            val targets = if (!ids.isNullOrEmpty()) collectRequiredDependencies(ids, index) else entries
            val session = RequiredDownloadSession(targets)
            activeRequired.value = session
            session.start()
            return session.toStatus()
        }
    }

    @JvmStatic
    fun cancelRequiredDownload(): Boolean {
        synchronized(REQUIRED_LOCK) {
            return activeRequired.value?.requestCancel() == true
        }
    }

    @JvmStatic
    fun getRequiredDownloadStatus(): DlcServerRequiredStatus = getRequiredDownloadStatus(null)

    @JvmStatic
    fun getRequiredDownloadStatus(lang: String?): DlcServerRequiredStatus {
        synchronized(REQUIRED_LOCK) {
            return activeRequired.value?.toStatus() ?: DlcServerRequiredStatus(
                running = false,
                finished = true,
                success = true,
            )
        }
    }

    @JvmStatic
    fun getRemoteDownloadStatus(): DlcServerRemoteStatus = getRemoteDownloadStatus(null)

    @JvmStatic
    fun getRemoteDownloadStatus(lang: String?): DlcServerRemoteStatus {
        synchronized(REMOTE_LOCK) {
            return activeRemote.value?.toStatus(lang) ?: DlcServerRemoteStatus(
                running = false,
                finished = true,
                success = true,
            )
        }
    }

    @JvmStatic
    fun cancelRemoteDownload(): Boolean {
        synchronized(REMOTE_LOCK) {
            return activeRemote.value?.requestCancel() == true
        }
    }

    internal fun awaitAllStopped(timeoutMillis: Long, canceled: () -> Boolean): Boolean = runBlocking {
        val deadline = System.currentTimeMillis() + timeoutMillis
        var timedOutOrCanceled = false
        while (true) {
            val running = activeRemote.value?.takeIf { it.running }
                ?: activeRequired.value?.takeIf { it.running }
                ?: break
            if (canceled() || System.currentTimeMillis() >= deadline) {
                timedOutOrCanceled = true
                break
            }
            val remaining = (deadline - System.currentTimeMillis()).coerceIn(1L, 50L)
            withTimeoutOrNull(remaining) { running.awaitFinished() }
        }
        !timedOutOrCanceled
    }

    @JvmStatic
    fun collectMissingRemote(dlcRoot: Path?): List<DlcRemoteEntry> {
        val missing = ArrayList<DlcRemoteEntry>()
        if (dlcRoot == null) {
            return missing
        }
        val entries = DlcRemoteLoader.load(dlcRoot)
        val seen = HashSet<String>()
        for (entry in entries) {
            addMissingRemote(entry, missing, seen)
        }
        return missing
    }

    private fun addMissingRemote(entry: DlcRemoteEntry?, missing: MutableList<DlcRemoteEntry>, seen: MutableSet<String>) {
        if (entry == null) return
        val key = selectionKey(entry)
        if (!seen.add(key)) return
        if (isRemoteMissing(entry)) {
            missing.add(entry)
        }
        val deps = entry.getRemoteDependencies()
        if (deps.isNotEmpty()) {
            for (dep in deps) {
                addMissingRemote(dep, missing, seen)
            }
        }
    }

    private fun isRemoteMissing(entry: DlcRemoteEntry?): Boolean {
        val target = entry?.getTargetPath() ?: return false
        return !target.exists()
    }

    private fun selectionKey(entry: DlcRemoteEntry?): String {
        if (entry == null) return "unknown"
        var key = entry.dlcIdentifier
        if (key.isNullOrBlank()) {
            val configPath = entry.configPath
            if (configPath?.fileName != null) {
                key = configPath.fileName.toString()
            }
        }
        if (key.isNullOrBlank()) {
            key = entry.fileNameHint
        }
        return if (key.isNullOrBlank()) "unknown" else key
    }

    private fun resolveRemoteType(entry: DlcRemoteEntry?): String {
        val type = entry?.type ?: return ""
        return type.name
    }

    private fun resolveRemoteFolder(entry: DlcRemoteEntry?): String {
        if (entry == null) return "__root__"
        return try {
            val config = entry.configPath
            val remoteRoot = entry.dlcRoot?.resolve("remote")
            var relative: String? = null
            if (config != null && remoteRoot != null && config.startsWith(remoteRoot)) {
                relative = remoteRoot.relativize(config).toString().replace('\\', '/')
            }
            if (relative == null) {
                val baseDir = entry.baseDir
                if (baseDir != null && remoteRoot != null && baseDir.startsWith(remoteRoot)) {
                    relative = remoteRoot.relativize(baseDir).toString().replace('\\', '/')
                    return if (relative.isBlank()) "__root__" else relative
                }
            }
            if (relative.isNullOrBlank()) {
                return "__root__"
            }
            val lastSlash = relative.lastIndexOf('/')
            if (lastSlash <= 0) "__root__" else relative.substring(0, lastSlash)
        } catch (_: Exception) {
            "__root__"
        }
    }

    private fun toRemoteItem(entry: DlcRemoteEntry?, lang: String?): DlcServerRemoteItem {
        val item = DlcServerRemoteItem()
        item.key = selectionKey(entry)
        item.name = resolveDisplayName(entry, lang)
        item.type = resolveRemoteType(entry)
        item.folder = resolveRemoteFolder(entry)
        item.hidden = entry?.isHidden == true
        item.displayNames = resolveDisplayNames(entry, item.name)
        item.tips = resolveTips(entry)
        return item
    }

    private fun resolveDisplayName(entry: DlcRemoteEntry?): String = resolveDisplayName(entry, null)

    private fun resolveDisplayName(entry: DlcRemoteEntry?, langOverride: String?): String {
        if (entry == null) return ""
        val fallback = selectionKey(entry)
        val displayNames = resolveDisplayNames(entry, fallback)
        if (displayNames.isEmpty()) {
            return fallback
        }
        val lang = normalizeLang(langOverride)
        var name = displayNames[lang]
        if (name.isNullOrBlank()) {
            name = displayNames["en_us"]
        }
        if (name.isNullOrBlank()) {
            name = displayNames.values.firstOrNull() ?: fallback
        }
        return name
    }

    private fun resolveRequiredDisplayName(entry: DlcRequiredEntry?): String = entry?.resolveDisplayName() ?: ""

    private fun normalizeLang(langOverride: String?): String? {
        var lang = langOverride
        if (lang.isNullOrBlank()) {
            lang = DlcPlatformServices.languageCode()
        }
        return DlcDcConfigIO.normalizeLangKey(lang)
    }

    @JvmStatic
    fun collectMissingRequired(dlcRoot: Path?): List<DlcRequiredEntry> {
        val missing = ArrayList<DlcRequiredEntry>()
        if (dlcRoot == null) {
            return missing
        }
        val entries = loadAllRequiredEntries(dlcRoot)
        for (entry in entries) {
            val fileName = resolveExistingFileName(entry)
            entry.resolvedFileName = fileName
            val hasFile = fileName != null &&
                entry.resolveRequiredPath(fileName)?.exists() == true &&
                !isTempFileName(fileName)
            if (!hasFile || entryNeedsApply(entry)) {
                missing.add(entry)
            }
        }
        return missing
    }

    @JvmStatic
    fun hasRequiredEntries(dlcRoot: Path?): Boolean {
        if (dlcRoot == null) {
            return false
        }
        return loadRequiredEntries(dlcRoot).isNotEmpty()
    }

    @JvmStatic
    fun downloadMissingRemote(dlcRoot: Path?): DownloadResult {
        val result = DownloadResult()
        val missing = collectMissingRemote(dlcRoot)
        if (missing.isEmpty()) {
            result.success = true
            return result
        }
        for (entry in missing) {
            try {
                val fileName = downloadRemoteEntry(entry)
                if (fileName != null) {
                    result.downloadedCount++
                    updateRemoteFileNameKey(entry, fileName)
                }
            } catch (ex: Exception) {
                result.success = false
                result.error = ex.message
                consoleWarn("[dlc-manager] server remote download failed: ${ex.message}")
                return result
            }
        }
        result.success = true
        return result
    }

    @JvmStatic
    fun downloadAndApplyRequired(dlcRoot: Path?): DownloadResult? {
        val result = DownloadResult()
        if (dlcRoot == null) {
            result.success = true
            return result
        }
        try {
            dlcRoot.createDirectories()
        } catch (_: IOException) {
        }
        val entries = loadAllRequiredEntries(dlcRoot)
        if (entries.isEmpty()) {
            result.success = true
            return result
        }
        for (entry in entries) {
            var fileName = resolveExistingFileName(entry)
            if (fileName.isNullOrBlank() || isTempFileName(fileName)) {
                try {
                    val id = safeId(entry)
                    val name = entry.resolveDisplayName()
                    consoleInfo("[dlc-manager] server required download start: $name ($id)")
                    val log = RequiredProgressLog(entry, name, id)
                    fileName = DlcRequiredService.downloadOne(entry, log::update, null)
                    if (!fileName.isNullOrBlank()) {
                        entry.resolvedFileName = fileName
                        result.downloadedCount++
                        updateRequiredFileNameKey(entry, fileName)
                        consoleInfo("[dlc-manager] server required download done: $name ($id)")
                    }
                } catch (ex: Exception) {
                    result.success = false
                    result.error = ex.message
                    consoleWarn("[dlc-manager] server required download failed: ${ex.message}")
                    return result
                }
            } else {
                entry.resolvedFileName = fileName
            }
        }
        result.appliedCount = applyRequired(entries)
        if (collectMissingRequired(dlcRoot).isNotEmpty()) {
            result.success = false
            result.error = "required installation incomplete"
            return result
        }
        result.success = true
        return result
    }

    @JvmStatic
    fun uninstallRequired(dlcRoot: Path?, ids: List<String>?): Int {
        if (dlcRoot == null || ids.isNullOrEmpty()) {
            return 0
        }
        val entries = loadAllRequiredEntries(dlcRoot)
        val index = buildRequiredIndex(entries)
        var removed = 0
        for (id in ids) {
            if (id.isNullOrBlank()) continue
            val entry = index[id] ?: continue
            removeEntryFiles(entry)
            removed++
        }
        return removed
    }

    @JvmStatic
    fun applyRequiredByIds(dlcRoot: Path?, ids: List<String>?): Int {
        if (dlcRoot == null || ids.isNullOrEmpty()) {
            return 0
        }
        val entries = loadAllRequiredEntries(dlcRoot)
        val index = buildRequiredIndex(entries)
        var applied = 0
        for (id in ids) {
            if (id.isNullOrBlank()) continue
            val entry = index[id] ?: continue
            val fileName = resolveExistingFileName(entry)
            if (fileName != null) {
                entry.resolvedFileName = fileName
            }
            if (applyRequiredEntry(entry)) {
                applied++
            }
        }
        return applied
    }

    private fun safeId(entry: DlcRequiredEntry?): String {
        if (entry == null) return "unknown"
        var id = entry.getIdentifier()
        if (id.isBlank()) {
            id = entry.resolveDisplayName()
        }
        if (id.isBlank()) {
            id = "required"
        }
        return id
    }

    private fun applyRequired(entries: List<DlcRequiredEntry>?): Int {
        return entries?.count { applyRequiredEntry(it) } ?: 0
    }

    private fun applyRequiredEntry(entry: DlcRequiredEntry?): Boolean {
        return try { DlcRequiredService.installOne(entry) }
        catch (exception: IOException) { consoleWarn("[dlc-manager] required installation failed: ${exception.message}"); false }
    }

    private fun entryNeedsApply(entry: DlcRequiredEntry?): Boolean {
        return DlcRequiredRuntime.entryNeedsApply(entry)
    }

    private fun reconcileRequiredEntries(root: Path?, entries: List<DlcRequiredEntry>) {
        synchronized(REQUIRED_LOCK) {
            if (root == null || activeRequired.value?.running == true) return
            try {
                if (root.toAbsolutePath().normalize() == DlcConfig.getDlcRoot().toAbsolutePath().normalize()) DlcRequiredService.reconcileEntries(entries)
                else DlcRequiredService.reconcileRoot(root, entries)
            } catch (exception: IOException) { throw IllegalStateException("Required resource recovery failed", exception) }
        }
    }

    private fun loadAllRequiredEntries(dlcRoot: Path?): MutableList<DlcRequiredEntry> {
        if (dlcRoot != null && dlcRoot.toAbsolutePath().normalize() == DlcConfig.getDlcRoot().toAbsolutePath().normalize()) return ArrayList(DlcRequiredRuntime.loadAllEntries())
        val entries = ArrayList(loadRequiredEntries(dlcRoot))
        val index = buildRequiredIndex(entries)
        val queue = ArrayDeque(entries)
        while (queue.isNotEmpty()) {
            val entry = queue.removeFirst()
            for (dep in entry.getDependencies()) {
                val id = dep.getIdentifier()
                if (id.isNullOrBlank()) continue
                if (index.containsKey(id)) continue
                val depEntry = dep.getEntry()
                if (depEntry != null) {
                    depEntry.setIdentifier(id)
                    index[id] = depEntry
                    entries.add(depEntry)
                    queue.add(depEntry)
                }
            }
        }
        return entries
    }

    private fun buildRequiredIndex(entries: List<DlcRequiredEntry>?): MutableMap<String, DlcRequiredEntry> {
        val map = HashMap<String, DlcRequiredEntry>()
        if (entries == null) return map
        for (entry in entries) {
            val id = entry.getIdentifier()
            if (id.isBlank()) {
                val safe = safeId(entry)
                if (safe.isNotBlank()) {
                    map.putIfAbsent(safe, entry)
                }
                continue
            }
            map.putIfAbsent(id, entry)
            val safe = safeId(entry)
            if (safe.isNotBlank()) {
                map.putIfAbsent(safe, entry)
            }
        }
        return map
    }

    private fun collectRequiredDependencies(ids: List<String>?, index: Map<String, DlcRequiredEntry>): List<DlcRequiredEntry> {
        val result = ArrayList<DlcRequiredEntry>()
        if (ids.isNullOrEmpty()) {
            return result
        }
        val queue = ArrayDeque(ids)
        val seen = HashSet<String>()
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            if (id.isNullOrBlank()) continue
            if (!seen.add(id)) continue
            val entry = index[id] ?: continue
            result.add(entry)
            for (dep in entry.getDependencies()) {
                val depId = dep.getIdentifier()
                if (depId.isNullOrBlank()) continue
                queue.add(depId)
            }
        }
        return result
    }

    private fun removeEntryFiles(entry: DlcRequiredEntry?) {
        if (entry == null) return
        try {
            if (com.cozooo.dlc_manager.core.DlcResourceHistory.restore(entry.dlcRoot!!, "required", entry.historyKey, true)) return
            for (target in com.cozooo.dlc_manager.client.required.DlcRequiredInstaller.paths(entry)) if (target.isRegularFile()) target.deleteIfExists()
        } catch (exception: IOException) { throw java.io.UncheckedIOException("Required resource recovery failed", exception) }
    }

    private fun loadRequiredEntries(dlcRoot: Path?): List<DlcRequiredEntry> {
        val entries = DlcRequiredLoader.load(dlcRoot)
        if (entries.isNotEmpty()) return entries
        if (dlcRoot == null) return emptyList()
        val requiredDir = dlcRoot.resolve("required")
        return try {
            requiredDir.listDirectoryEntriesOrEmpty().mapNotNull { path ->
                val fileName = path.fileName?.toString() ?: return@mapNotNull null
                if (!DlcDcFormatUtil.isDcName(fileName) || isNoticeConfig(fileName)) return@mapNotNull null
                DlcRequiredLoader.loadSingle(path, dlcRoot)
            }
        } catch (_: IOException) {
            emptyList()
        }
    }

    private fun normalizeFileName(name: String?): String? {
        val trimmed = name?.trim()
        return if (trimmed.isNullOrEmpty()) null else trimmed
    }

    private fun guessFileName(entry: DlcRequiredEntry?): String? {
        if (entry == null) return null
        val directUrl = entry.directUrl
        if (!directUrl.isNullOrBlank()) {
            val name = DlcDownloadUtil.extractFileNameFromUrl(directUrl)
            if (DlcDownloadUtil.isLikelyFileName(name)) {
                return name
            }
        }
        return null
    }

    private fun resolveExistingFileName(entry: DlcRequiredEntry?): String? {
        return DlcRequiredService.resolveExistingFileName(entry)
    }

    private fun isConfigFileName(fileName: String?): Boolean = fileName != null && DlcDcFormatUtil.isDcName(fileName)

    private fun isTempFileName(fileName: String?): Boolean = fileName != null && fileName.endsWith(".part")

    private fun isConfigFile(entry: DlcRequiredEntry?, file: Path?): Boolean {
        if (entry == null || file == null) return false
        val config = entry.configPath ?: return false
        return try {
            Files.isSameFile(config, file)
        } catch (_: IOException) {
            false
        }
    }

    @Throws(IOException::class, InterruptedException::class)
    private fun downloadRemoteEntry(
        entry: DlcRemoteEntry?,
        listener: ProgressListener? = null,
        cancelChecker: DlcDownloadService.CancelChecker? = null,
    ): String? {
        if (entry == null) return null
        val resolver = DlcDownloadCandidate.resolver(entry)
        DlcDownloadService.checkCanceled(cancelChecker)
        var lastError: IOException? = null
        while (true) {
            val candidates = resolver.next()
            if (candidates.isEmpty()) break
            for (candidate in candidates) {
                for (attempt in 1..DlcConfig.getMaxRetryCount()) {
                    try {
                        DlcDownloadService.checkCanceled(cancelChecker)
                        var fileName = candidate.fileNameOverride
                        val fileNameExplicit = entry.isFileNameExplicit && !fileName.isNullOrBlank()
                        if (fileName.isNullOrBlank()) {
                            fileName = entry.fileNameHint
                        }
                        var suggestedName: String? = null
                        if (candidate.direct || !DlcDownloadUtil.isLikelyFileName(fileName)) {
                            try {
                                suggestedName = DlcDownloadService.suggestFileName(candidate.url)
                            } catch (_: IOException) {
                            }
                        }
                        if (!fileNameExplicit) {
                            if (candidate.direct && !suggestedName.isNullOrBlank()) {
                                fileName = suggestedName
                            }
                            if (!DlcDownloadUtil.isLikelyFileName(fileName) && !suggestedName.isNullOrBlank()) {
                                fileName = suggestedName
                            }
                        }
                        fileName = finalizeFileName(fileName, entry, candidate.url)
                        val target = entry.resolveTargetPath(fileName) ?: throw IOException("invalid target path")
                        target.ensureParentDirectories()
                        if (target.exists()) {
                            return fileName
                        }
                        val downloadListener = progressListener(listener)
                        val downloaded = if (candidate.direct) {
                            DlcDownloadService.download(candidate.url, target.parent, fileName, downloadListener, cancelChecker)
                        } else {
                            DlcDownloadService.downloadKnown(candidate.url, target.parent, fileName, candidate.expectedSize, downloadListener, cancelChecker)
                        }
                        verifyDownloadedFile(downloaded, candidate)
                        val actualName = downloaded.fileName?.toString() ?: fileName
                        entry.fileNameHint = actualName
                        return actualName
                    } catch (ex: IOException) {
                        lastError = ex
                        if (attempt >= DlcConfig.getMaxRetryCount()) {
                            break
                        }
                    }
                }
            }
        }
        if (lastError == null) {
            lastError = resolver.lastError()
        }
        if (lastError != null) {
            throw lastError
        }
        throw IOException("missing download url")
    }

    private fun progressListener(listener: ProgressListener?): DlcDownloadService.ProgressListener? {
        if (listener == null) return null
        return object : DlcDownloadService.StatusProgressListener {
            override fun onProgress(downloadedBytes: Long, totalBytes: Long) {
                listener.onProgress(downloadedBytes, totalBytes)
            }

            override fun onStatusKey(statusKey: String) {
                listener.onStatusKey(statusKey)
            }
        }
    }

    @Throws(IOException::class)
    private fun verifyDownloadedFile(tempFile: Path?, candidate: DlcDownloadCandidate?) {
        val hashType = candidate?.hashType
        val hashValue = candidate?.hashValue
        if (hashType != null && hashValue != null && hashValue.isNotBlank()) {
            val algorithm = mapHashAlgorithm(hashType)
            val actual = DlcDownloadUtil.computeHashHex(tempFile, algorithm)
            if (actual == null || !actual.equals(DlcDownloadUtil.normalizeHash(hashValue), ignoreCase = true)) {
                tempFile?.deleteIfExists()
                throw IOException("hash mismatch")
            }
            return
        }
        val expectedSize = candidate?.expectedSize ?: -1L
        if (expectedSize > 0) {
            val size = tempFile?.fileSize() ?: -1L
            if (size != expectedSize) {
                tempFile?.deleteIfExists()
                throw IOException("size mismatch")
            }
        }
    }

    private fun mapHashAlgorithm(hashType: String?): String? {
        if (hashType == null) return null
        return when (hashType.lowercase(Locale.ROOT)) {
            "sha1", "sha-1" -> "SHA-1"
            "sha256", "sha-256" -> "SHA-256"
            "sha512", "sha-512" -> "SHA-512"
            "md5" -> "MD5"
            else -> hashType
        }
    }

    private fun finalizeFileName(fileName: String?, entry: DlcRemoteEntry?, url: String?): String {
        var cleaned = DlcDownloadUtil.sanitizeFileName(fileName)
        if (!cleaned.isNullOrBlank()) return cleaned
        val urlName = DlcDownloadUtil.extractFileNameFromUrl(url)
        cleaned = DlcDownloadUtil.sanitizeFileName(urlName)
        if (!cleaned.isNullOrBlank()) return cleaned
        val fallback = entry?.fileNameHint
        cleaned = DlcDownloadUtil.sanitizeFileName(fallback)
        if (!cleaned.isNullOrBlank()) return cleaned
        return if (entry != null) {
            when (entry.type) {
                DlcType.MOD -> "download.jar"
                DlcType.RESOURCE_PACK, DlcType.DATA_PACK, DlcType.TACZ_PACK, DlcType.DLC_PACK, DlcType.COLLECTION, DlcType.UNKNOWN, null -> "download.zip"
            }
        } else {
            "download.zip"
        }
    }

    private fun updateRemoteFileNameKey(entry: DlcRemoteEntry?, fileName: String?) {
        if (entry == null) return
        val normalized = DlcDownloadUtil.sanitizeFileName(fileName) ?: return
        val config = entry.configPath
        if (config == null || !config.exists()) return
        val obj = DlcDcConfigIO.read(config, DlcDcConfigIO.Layout.DLC_STRUCTURED) ?: return
        val reordered = reorderRemoteObject(obj, normalized)
        DlcDcConfigIO.write(config, reordered, DlcDcConfigIO.Layout.DLC_STRUCTURED)
        entry.fileNameHint = normalized
    }

    private fun reorderRemoteObject(obj: DcObject, fileNameOverride: String?): DcObject {
        val ordered = DcObject()
        ordered.put("curseforge_projectid", getString(obj, "curseforge_projectid"))
        ordered.put("curseforge_fileid", getString(obj, "curseforge_fileid"))
        ordered.put("modrinth_projectid", getString(obj, "modrinth_projectid"))
        ordered.put("modrinth_versionid", getString(obj, "modrinth_versionid"))
        val directUrl = obj.get("directUrl")
        if (directUrl == null || directUrl.isNull) {
            ordered.put("directUrl", "")
        } else {
            ordered.put("directUrl", directUrl.deepCopy())
        }
        ordered.put("priority", DlcDownloadCandidate.readPriority(obj))
        ordered.put("identifier", getIdentifier(obj))
        ordered.put("type", getString(obj, "type"))
        val fileName = if (fileNameOverride.isNullOrBlank()) getString(obj, "source") else fileNameOverride
        ordered.put("source", fileName)
        ordered.put("hidden", getBoolean(obj, "hidden", false))
        ordered.put("AllowEnableByAll", getBoolean(obj, "AllowEnableByAll", true))
        val deps = DlcDcConfigIO.getIgnoreCase(obj, "dependencies")
        if (deps == null || deps.isNull) {
            ordered.put("dependencies", "")
        } else {
            ordered.put("dependencies", normalizeRelationElement(deps))
        }
        val conflicts = DlcDcConfigIO.getIgnoreCase(obj, "conflicts")
        if (conflicts == null || conflicts.isNull) {
            ordered.put("conflicts", "")
        } else {
            ordered.put("conflicts", normalizeRelationElement(conflicts))
        }
        val display = DcObject()
        val displayObj = DlcDcConfigIO.getIgnoreCase(obj, "DisplayName")
        if (displayObj is DcObject) {
            for ((key, value) in displayObj.entrySet()) {
                if (value != null && value.isScalar) {
                    display.put(key, value.asString())
                }
            }
        } else if (displayObj != null && displayObj.isScalar) {
            display.put("en_us", displayObj.asString())
        }
        ordered.put("DisplayName", display)
        ordered.put("alarm", getBoolean(obj, "alarm", false))
        val tipObj = DcObject()
        val tip = DlcDcConfigIO.getIgnoreCase(obj, "tip")
        if (tip is DcObject) {
            for ((key, value) in tip.entrySet()) {
                if (value != null && value.isScalar) {
                    tipObj.put(key, value.asString())
                }
            }
        } else if (tip != null && tip.isScalar) {
            tipObj.put("en_us", tip.asString())
        }
        ordered.put("tip", tipObj)
        return ordered
    }

    private fun updateRequiredFileNameKey(entry: DlcRequiredEntry?, fileName: String?) {
        if (entry == null) return
        val normalized = DlcDownloadUtil.sanitizeFileName(fileName) ?: return
        val config = entry.configPath
        if (config == null || !config.exists()) return
        val obj = DlcDcConfigIO.read(config, DlcDcConfigIO.Layout.DLC_STRUCTURED) ?: return
        val ordered = reorderRequiredObject(obj, normalized)
        DlcDcConfigIO.write(config, ordered, DlcDcConfigIO.Layout.DLC_STRUCTURED)
    }

    private fun reorderRequiredObject(obj: DcObject, fileNameOverride: String?): DcObject {
        val ordered = DcObject()
        ordered.put("curseforge_projectid", getString(obj, "curseforge_projectid"))
        ordered.put("curseforge_fileid", getString(obj, "curseforge_fileid"))
        ordered.put("modrinth_projectid", getString(obj, "modrinth_projectid"))
        ordered.put("modrinth_versionid", getString(obj, "modrinth_versionid"))
        val directUrl = obj.get("directUrl")
        if (directUrl == null || directUrl.isNull) {
            ordered.put("directUrl", "")
        } else {
            ordered.put("directUrl", directUrl.deepCopy())
        }
        ordered.put("priority", DlcDownloadCandidate.readPriority(obj))
        ordered.put("identifier", getString(obj, "identifier"))
        val fileName = if (fileNameOverride.isNullOrBlank()) getString(obj, "source") else fileNameOverride
        ordered.put("source", fileName)
        ordered.put("target", getString(obj, "target"))
        val dependencies = DlcDcConfigIO.getIgnoreCase(obj, "dependencies")
        ordered.put("dependencies", if (dependencies == null || dependencies.isNull) DcString.of("") else dependencies.deepCopy())
        for ((key, value) in obj.entrySet()) {
            if (key != null && !ordered.has(key)) {
                ordered.put(key, value?.deepCopy() ?: DcValue.nullValue())
            }
        }
        return ordered
    }

    private fun getString(obj: DcObject?, key: String?): String {
        if (obj == null || key == null) return ""
        val element = obj.get(key)
        if (element == null || element.isNull || !element.isScalar) return ""
        return element.asString() ?: ""
    }

    private fun getIdentifier(obj: DcObject): String {
        return getString(obj, "identifier")
    }

    private fun normalizeRelationElement(element: DcValue?): DcValue {
        if (element == null || element.isNull) {
            return DcString.of("")
        }
        if (element.isScalar) {
            return element.deepCopy()
        }
        if (element is DcArray) {
            val array = DcArray()
            for (child in element) {
                array.add(normalizeRelationElement(child))
            }
            return array
        }
        if (element is DcObject) {
            val normalized = DcObject()
            for ((key, value) in element.entrySet()) {
                val targetKey = key ?: continue
                if (normalized.has(targetKey)) {
                    continue
                }
                normalized.put(targetKey, normalizeRelationElement(value))
            }
            return normalized
        }
        return DcString.of("")
    }

    private fun getBoolean(obj: DcObject?, key: String?, fallback: Boolean): Boolean {
        if (obj == null || key == null) return fallback
        return when (val element = obj.get(key)) {
            is DcBoolean -> element.value()
            is DcString -> element.value().toBoolean()
            else -> fallback
        }
    }

    private fun readConfigObject(path: Path?): DcObject? =
        DlcDcConfigIO.read(path, DlcDcConfigIO.Layout.DLC_STRUCTURED)

    private fun readLocalizedMap(obj: DcObject?): MutableMap<String, String> {
        val values = HashMap<String, String>()
        if (obj == null) return values
        for ((key, value) in obj.entrySet()) {
            if (value != null && value.isScalar) {
                val normalizedKey = DlcDcConfigIO.normalizeLangKey(key)
                val text = value.asString()
                if (normalizedKey != null && text != null) {
                    values[normalizedKey] = text
                }
            }
        }
        return values
    }

    private fun resolveDisplayNames(entry: DlcRemoteEntry?, fallbackName: String?): MutableMap<String, String> {
        val values = HashMap<String, String>()
        if (entry != null) {
            values.putAll(entry.getDisplayNames())
        }
        if (values.isNotEmpty()) {
            return values
        }
        val obj = readConfigObject(entry?.configPath)
        if (obj != null) {
            val displayObj = DlcDcConfigIO.getObjectIgnoreCase(obj, "DisplayName")
            values.putAll(readLocalizedMap(displayObj))
            if (values.isEmpty()) {
                val display = DlcDcConfigIO.getStringIgnoreCase(obj, "DisplayName")
                if (!display.isNullOrBlank()) {
                    values["en_us"] = display
                }
            }
        }
        if (values.isEmpty() && !fallbackName.isNullOrBlank()) {
            values["en_us"] = fallbackName
        }
        return values
    }

    private fun resolveTips(entry: DlcRemoteEntry?): MutableMap<String, String> {
        val values = HashMap<String, String>()
        if (entry != null) {
            values.putAll(entry.getTips())
        }
        if (values.isNotEmpty()) {
            return values
        }
        val obj = readConfigObject(entry?.configPath)
        if (obj != null) {
            val tipObj = DlcDcConfigIO.getObjectIgnoreCase(obj, "tip")
            values.putAll(readLocalizedMap(tipObj))
            if (values.isEmpty()) {
                val tip = DlcDcConfigIO.getStringIgnoreCase(obj, "tip")
                if (!tip.isNullOrBlank()) {
                    values["en_us"] = tip
                }
            }
        }
        return values
    }

    private fun isNoticeConfig(fileName: String?): Boolean {
        if (fileName.isNullOrBlank()) {
            return false
        }
        return "notice".equals(DlcDcFormatUtil.stripConfigExtension(fileName), ignoreCase = true)
    }
}
