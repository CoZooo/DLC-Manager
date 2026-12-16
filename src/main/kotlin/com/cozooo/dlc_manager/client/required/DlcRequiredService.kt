package com.cozooo.dlc_manager.client.required

import com.cozooo.dlc_manager.client.download.DlcDownloadService
import com.cozooo.dlc_manager.client.download.DlcDownloadUtil
import com.cozooo.dlc_manager.client.download.DlcSharedService
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcFileMatch
import com.cozooo.dlc_manager.core.DlcPaths
import com.cozooo.dlc_manager.core.DlcResourceHistory
import com.cozooo.dlc_manager.core.DlcDcFormatUtil
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.useDirectoryEntries

object DlcRequiredService {
    class Status(
        @JvmField val total: Int,
        @JvmField val missingDownloads: Int,
        @JvmField val needsApply: Int,
    )

    internal class Plan(
        val entries: List<DlcRequiredEntry>,
        val missing: List<DlcRequiredEntry>,
        val pending: List<DlcRequiredEntry>,
    )

    internal fun plan(entries: List<DlcRequiredEntry?>?): Plan {
        val all = entries.orEmpty().filterNotNull()
        val missing = mutableListOf<DlcRequiredEntry>()
        val pending = all.filter { entry ->
            if (isDownloaded(entry)) DlcRequiredRuntime.entryNeedsApply(entry)
            else {
                missing += entry
                true
            }
        }
        return Plan(all, missing, pending)
    }

    @JvmStatic
    fun inspect(entries: List<DlcRequiredEntry>?): Status = with(plan(entries)) {
        Status(this.entries.size, missing.size, pending.size - missing.size)
    }

    @JvmStatic
    fun collectMissingOrApply(entries: List<DlcRequiredEntry>?): List<DlcRequiredEntry> = plan(entries).pending

    @JvmStatic
    fun isDownloaded(entry: DlcRequiredEntry?): Boolean {
        if (entry == null) return false
        val name = entry.resolveDownloadFileName() ?: return false
        if (entry.resolveRequiredPath(name)?.exists() != true) return false
        DlcRequiredRuntime.ensureFileNameKey(entry, name)
        return true
    }

    @JvmStatic
    fun collectMissingDownloads(entries: List<DlcRequiredEntry>?): List<DlcRequiredEntry> =
        entries.orEmpty().filterNotNull().filterNot(::isDownloaded)

    @JvmStatic
    fun collectNeedsApply(entries: List<DlcRequiredEntry>?): List<DlcRequiredEntry> =
        entries.orEmpty().filterNotNull().filter { isDownloaded(it) && DlcRequiredRuntime.entryNeedsApply(it) }

    private fun noteCreatedTargetDirectories(entry: DlcRequiredEntry, createdDirectories: List<Path>) {
        if (createdDirectories.isEmpty()) return
        try {
            DlcResourceHistory.noteCreatedDirectories(entry.dlcRoot!!, "required", entry.historyKey, createdDirectories)
        } catch (ignored: IOException) {
        }
    }

    @JvmStatic
    @JvmOverloads
    @Throws(IOException::class, InterruptedException::class)
    fun downloadOne(
        entry: DlcRequiredEntry?,
        listener: DlcSharedService.ProgressListener?,
        cancelChecker: DlcSharedService.CancelChecker?,
        switchChecker: DlcSharedService.SourceSwitchChecker<DlcRequiredEntry>? = null,
    ): String {
        if (entry == null) throw IOException("missing required entry")
        val directory = entry.downloadDir ?: throw IOException("missing required directory")
        val existing = entry.resolveDownloadFileName()
        if (existing != null && entry.resolveRequiredPath(existing)?.exists() == true) {
            DlcRequiredRuntime.ensureFileNameKey(entry, existing)
            return existing
        }
        directory.createDirectories()
        return DlcSharedService.downloadWithRetry(entry, listener, cancelChecker, switchChecker) { candidate, stop ->
            val name = DlcDownloadUtil.sanitizeFileName(entry.resolvedFileName)
                ?: DlcDownloadUtil.sanitizeFileName(candidate.fileNameOverride)
                ?: DlcDownloadUtil.sanitizeFileName(DlcDownloadUtil.extractFileNameFromUrl(candidate.url))
            val info = DlcSharedService.probe(candidate, name)
            val fileName = name ?: DlcDownloadUtil.sanitizeFileName(info?.fileName)
                ?: DlcDownloadService.suggestFileName(candidate.url)
                ?: DlcDownloadUtil.stripQuery(entry.baseName)
                ?: throw IOException("missing file name")
            val target = entry.resolveDownloadPath(fileName) ?: throw IOException("invalid target path")
            val created = DlcPaths.createMissingDirectories(target.parent)
            if (target.exists()) {
                entry.resolvedFileName = fileName
            } else {
                val resolved = DlcSharedService.downloadCandidate(candidate, target, fileName, info != null, listener, stop)
                DlcSharedService.verifyDownloadedFile(resolved, candidate, info, cancelChecker)
                entry.resolvedFileName = fileName
                DlcRequiredRuntime.updateFileNameKey(entry, fileName)
                DlcResourceHistory.downloaded(entry.dlcRoot!!, entry.historyKey, entry.getIdentifier(), entry.configPath, resolved)
            }
            noteCreatedTargetDirectories(entry, created)
            fileName
        }
    }

    @JvmStatic
    @Throws(IOException::class)
    fun installOne(entry: DlcRequiredEntry?): Boolean {
        if (entry == null) return false
        val applied = DlcRequiredInstaller.install(entry) { }
        val id = entry.getIdentifier()
        if (id.isNotBlank()) DlcRequiredRuntimeState.setOverride(id, true)
        return applied
    }

    @JvmStatic @Throws(IOException::class)
    fun reconcileEntries(entries: List<DlcRequiredEntry>) {
        for (root in DlcConfig.getDlcRoots()) reconcileRoot(root, entries)
    }

    @JvmStatic @Throws(IOException::class)
    fun reconcileRoot(root: Path, entries: List<DlcRequiredEntry>) {
        val keys = HashSet<String>()
        val downloads = HashSet<String>()
        for (entry in entries) {
            if (entry.dlcRoot?.toAbsolutePath()?.normalize() != root.toAbsolutePath().normalize()) continue
            keys.add(entry.historyKey)
            entry.resolveDownloadPath(resolveExistingFileName(entry))?.let { downloads.add(DlcResourceHistory.relativePath(it)) }
        }
        DlcResourceHistory.reconcileRequired(root, keys, downloads)
    }

    @JvmStatic
    fun resolveExistingFileName(entry: DlcRequiredEntry?): String? {
        if (entry == null) return null
        val fileName = entry.resolvedFileName?.takeUnless { DlcDcFormatUtil.isDcName(it) || it.isPartial() }
        if (!fileName.isNullOrBlank()) {
            val target = entry.resolveRequiredPath(fileName)
            if (target != null && target.exists() && !entry.isConfigFile(target)) return fileName
        }
        val base = entry.baseName
        if (entry.requiredDir == null || base.isBlank()) return fileName
        for (directory in listOfNotNull(entry.downloadDir, entry.requiredDir)) {
            if (!directory.isDirectory()) continue
            try {
                val match = directory.useDirectoryEntries("$base.*") { paths ->
                    paths.firstOrNull { !entry.isConfigFile(it) && !it.fileName.toString().isPartial() && it.isRegularFile() }
                }
                if (match != null) return match.fileName.toString()
            } catch (_: IOException) {
            }
        }
        return fileName
    }

    private fun DlcRequiredEntry.resolveDownloadFileName(): String? {
        val name = normalizeFileName(requiredFileName)
            ?: normalizeFileName(candidateName())
            ?: normalizeFileName(resolveExistingFileName(this))
        resolvedFileName = name?.takeUnless { it.isPartial() }
        return resolvedFileName
    }

    private fun DlcRequiredEntry.candidateName(): String? = try {
        resolver().candidates().firstNotNullOfOrNull { candidate ->
            val name = if (candidate.direct && !DlcDownloadUtil.isLikelyFileName(candidate.fileNameOverride)) {
                DlcDownloadUtil.extractFileNameFromUrl(candidate.url)
            } else candidate.fileNameOverride
            DlcDownloadUtil.sanitizeFileName(name)?.takeIf(DlcDownloadUtil::isLikelyFileName)
        }
    } catch (_: IOException) {
        null
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        null
    }

    private fun String.isPartial() = endsWith(".part", ignoreCase = true)

    private fun DlcRequiredEntry.isConfigFile(path: Path) =
        configPath == path || DlcDcFormatUtil.isDcName(path.fileName.toString())

    private fun normalizeFileName(fileName: String?): String? {
        var trimmed = DlcDownloadUtil.stripQuery(fileName) ?: return null
        trimmed = trimmed.trim()
        if (trimmed.isEmpty() || DlcDcFormatUtil.isDcName(trimmed)) {
            return null
        }
        return DlcDownloadUtil.sanitizeFileName(trimmed)
    }
}
