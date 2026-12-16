package com.cozooo.dlc_manager.client.remote

import com.cozooo.dlc_manager.client.download.DlcDownloadService
import com.cozooo.dlc_manager.client.download.DlcDownloadUtil
import com.cozooo.dlc_manager.client.download.DlcSharedService
import com.cozooo.dlc_manager.core.DlcType
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.copyTo
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.moveTo

object DlcRemoteService {
    @JvmStatic
    fun isMissing(entry: DlcRemoteEntry?): Boolean {
        if (entry == null) {
            return false
        }
        val target = entry.getTargetPath()
        return target == null || !target.exists()
    }

    @JvmStatic
    fun countMissing(entries: List<DlcRemoteEntry>?): Int {
        return entries?.count { isMissing(it) } ?: 0
    }

    @JvmStatic
    fun collectMissing(entries: List<DlcRemoteEntry>?): List<DlcRemoteEntry> {
        return entries?.filter { isMissing(it) } ?: emptyList()
    }

    @JvmStatic
    fun expandMissingWithDependencies(roots: List<DlcRemoteEntry>?): List<DlcRemoteEntry> {
        return expandWithDependencies(roots).filter { isMissing(it) }
    }

    @JvmStatic
    fun expandWithDependencies(roots: List<DlcRemoteEntry>?): List<DlcRemoteEntry> {
        val seen = mutableSetOf<String>()
        val queue = ArrayDeque(roots.orEmpty())
        return buildList {
            while (queue.isNotEmpty()) {
                val entry = queue.removeFirst()
                val key = entry.getUniqueKey()
                if (key.isBlank() || !seen.add(key)) continue
                add(entry)
                queue.addAll(entry.getRemoteDependencies())
            }
        }
    }

    @JvmStatic
    @JvmOverloads
    @Throws(IOException::class, InterruptedException::class)
    fun downloadOne(
        entry: DlcRemoteEntry?,
        listener: DlcSharedService.ProgressListener?,
        cancelChecker: DlcSharedService.CancelChecker?,
        switchChecker: DlcSharedService.SourceSwitchChecker<DlcRemoteEntry>? = null,
    ): String {
        if (entry == null) throw IOException("missing remote entry")
        DlcSharedService.checkCanceled(cancelChecker)
        return DlcSharedService.downloadWithRetry(entry, listener, cancelChecker, switchChecker) { candidate, stop ->
            val info = DlcSharedService.probe(candidate, candidate.fileNameOverride)
            val header = DlcDownloadUtil.sanitizeFileName(info?.fileName)
            val explicit = entry.isFileNameExplicit && !candidate.fileNameOverride.isNullOrBlank()
            var name = candidate.fileNameOverride?.takeIf(String::isNotBlank) ?: entry.fileNameHint
            if (!explicit) {
                if (header != null && (candidate.direct || !DlcDownloadUtil.isLikelyFileName(name))) name = header
                if (!DlcDownloadUtil.isLikelyFileName(name)) name = DlcDownloadService.suggestFileName(candidate.url)
            }
            val fileName = entry.finalizeFileName(name)
            val target = entry.resolveTargetPath(fileName) ?: throw IOException("invalid target path")
            target.parent.createDirectories()
            val existing = entry.resolveExistingTargetPath(fileName)
            if (existing != null && existing.exists()) {
                migrateExistingTarget(existing, target)
            } else {
                val resolved = DlcSharedService.downloadCandidate(candidate, target, fileName, info != null, listener, stop)
                DlcSharedService.verifyDownloadedFile(resolved, candidate, info, cancelChecker)
            }
            entry.fileNameHint = fileName
            DlcRemoteRuntime.updateFileNameKey(entry, fileName)
            fileName
        }
    }

    private fun migrateExistingTarget(existing: Path, target: Path) {
        if (existing.toAbsolutePath().normalize() == target.toAbsolutePath().normalize()) return
        try {
            existing.moveTo(target, overwrite = true)
        } catch (_: IOException) {
            existing.copyTo(target, overwrite = true)
            existing.deleteIfExists()
        }
    }

    private fun DlcRemoteEntry.finalizeFileName(fileName: String?): String {
        val name = fileName?.takeIf(String::isNotBlank) ?: fileNameHint?.takeIf(String::isNotBlank)
            ?: dlcIdentifier?.takeIf(String::isNotBlank) ?: "dlc-download"
        return if ('.' in name) name else name + guessExtension(this).orEmpty()
    }

    private fun guessExtension(entry: DlcRemoteEntry?): String? {
        if (entry?.type == null) {
            return null
        }
        return when (entry.type) {
            DlcType.MOD -> ".jar"
            DlcType.RESOURCE_PACK, DlcType.DATA_PACK, DlcType.TACZ_PACK, DlcType.DLC_PACK, DlcType.COLLECTION, DlcType.UNKNOWN -> ".zip"
            null -> null
        }
    }
}
