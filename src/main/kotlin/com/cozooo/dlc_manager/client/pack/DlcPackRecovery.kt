package com.cozooo.dlc_manager.client.pack

import com.cozooo.dlc_manager.client.core.DlcZipUtil
import com.cozooo.dlc_manager.client.preset.DlcPresetRuntimeState
import com.cozooo.dlc_manager.core.DlcPathUtil
import com.cozooo.dlc_manager.core.DlcRuntimeState
import com.cozooo.dlc_manager.core.copyTreeTo
import com.cozooo.dlc_manager.core.ensureParentDirectories
import java.io.IOException
import java.nio.file.Path
import java.util.Locale
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.copyTo
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.moveTo
import kotlin.io.path.useDirectoryEntries
import kotlin.io.path.walk

object DlcPackRecovery {
    @JvmStatic
    fun recover(instanceRoot: Path?, dlcRoot: Path?): RecoveryReport {
        val report = RecoveryReport()
        if (instanceRoot == null || dlcRoot == null) {
            return report
        }
        val stagingRoot = dlcRoot.resolve("tmp").resolve("_staging").toAbsolutePath().normalize()
        if (!stagingRoot.isDirectory()) {
            return report
        }
        try {
            stagingRoot.useDirectoryEntries { entries ->
                entries.filter { it.isDirectory() }
                    .mapNotNull { staging ->
                        val txnPath = staging.resolve("txn.dc")
                        if (!txnPath.exists()) {
                            report.unknown++
                            return@mapNotNull null
                        }
                        val txn = DlcPackTransaction.load(txnPath)
                        if (txn == null) {
                            report.unknown++
                            return@mapNotNull null
                        }
                        StagingTxn(staging, txn)
                    }
                    .sortedBy { it.txn.replacement }
                    .forEach { recoverStaging(instanceRoot, dlcRoot, it.staging, it.txn, report) }
            }
        } catch (_: IOException) {
        }
        return report
    }

    private fun recoverStaging(instanceRoot: Path, dlcRoot: Path, staging: Path, txn: DlcPackTransaction, report: RecoveryReport) {
        val txnPath = staging.resolve("txn.dc")
        report.transactions++
        if (txn.status == DlcPackTransaction.Status.RUNNING) {
            val packDir = packDir(dlcRoot, txn.identifier)
            if (packDir.resolve("meta.dc").exists()) {
                report.cleaned++
                DlcZipUtil.deleteRecursive(staging)
                return
            }
            if (txn.replacement) {
                restoreReplacement(instanceRoot, dlcRoot, staging, report)
            } else {
                rollback(instanceRoot, packDir, txn, report)
                DlcZipUtil.deleteRecursive(packDir)
            }
            txn.status = DlcPackTransaction.Status.ROLLED_BACK
            txn.save(txnPath)
            report.rolledBack++
        } else {
            report.cleaned++
        }
        DlcZipUtil.deleteRecursive(staging)
    }

    private fun restoreReplacement(instanceRoot: Path, dlcRoot: Path, staging: Path, report: RecoveryReport) {
        val backupDir = staging.resolve("replacement_backup")
        var backupPackDir = backupDir.resolve("pack_dir")
        var installedSnapshot = backupDir.resolve("installed")
        if (!backupPackDir.isDirectory()) {
            backupPackDir = staging.resolve("pack_dir")
            installedSnapshot = staging.resolve("installed")
        }
        val oldMeta = DlcPackMeta.load(backupPackDir.resolve("meta.dc")) ?: return
        val packDir = packDir(dlcRoot, oldMeta.identifier)
        try {
            deleteArchivedTargetsFromInstance(instanceRoot, backupPackDir)
            DlcZipUtil.deleteRecursive(packDir)
            copyRecursive(backupPackDir, packDir)
            for (relative in oldMeta.installedPaths) {
                val source = DlcPathUtil.resolveInside(installedSnapshot, relative)
                if (!source.exists()) {
                    continue
                }
                val target = DlcPathUtil.resolveInside(instanceRoot, relative)
                copyRecursive(source, target)
                report.restored++
            }
        } catch (_: IOException) {
        }
    }

    private fun rollback(instanceRoot: Path, packDir: Path, txn: DlcPackTransaction, report: RecoveryReport) {
        for (relative in txn.writtenPaths.asReversed()) {
            try {
                val target = DlcPathUtil.resolveInside(instanceRoot, relative)
                if (target.deleteIfExists()) {
                    report.deletedWritten++
                }
                pruneEmptyParents(target.parent, instanceRoot)
            } catch (_: Exception) {
            }
        }
        val archivedPaths = archivedRelativePaths(packDir)
        archivedPaths.addAll(txn.movedPaths)
        val toRestore = archivedPaths.toMutableList()
        toRestore.sortBy { it.length }
        for (relative in toRestore) {
            try {
                val archived = DlcPathUtil.resolveInside(packDir, relative)
                if (!archived.exists()) {
                    continue
                }
                val target = DlcPathUtil.resolveInside(instanceRoot, relative)
                target.ensureParentDirectories()
                archived.moveTo(target, overwrite = true)
                report.restored++
            } catch (_: Exception) {
            }
        }
        restoreRuntimeChanges(txn)
    }

    @OptIn(ExperimentalPathApi::class)
    private fun archivedRelativePaths(packDir: Path): MutableSet<String> {
        val paths = LinkedHashSet<String>()
        if (!packDir.isDirectory()) {
            return paths
        }
        try {
            packDir.walk()
                .filter { it.isRegularFile() }
                .sortedDescending()
                .forEach { archived ->
                    val relative = DlcPathUtil.normalizeRelativePath(packDir.relativize(archived).toString())
                    if (relative != null && !isPackRecordPath(relative)) {
                        paths.add(relative)
                    }
                }
        } catch (_: IOException) {
        }
        return paths
    }

    @OptIn(ExperimentalPathApi::class)
    private fun deleteArchivedTargetsFromInstance(instanceRoot: Path, backupPackDir: Path) {
        if (!backupPackDir.isDirectory()) {
            return
        }
        backupPackDir.walk()
            .filter { it.isRegularFile() }
            .sortedDescending()
            .forEach { archived ->
                val relative = DlcPathUtil.normalizeRelativePath(backupPackDir.relativize(archived).toString())
                if (relative == null || isPackRecordPath(relative)) {
                    return@forEach
                }
                val target = DlcPathUtil.resolveInside(instanceRoot, relative)
                target.deleteIfExists()
                pruneEmptyParents(target.parent, instanceRoot)
            }
    }

    private fun copyRecursive(source: Path?, target: Path?) {
        if (source == null || target == null || !source.exists()) {
            return
        }
        if (source.isRegularFile()) {
            target.ensureParentDirectories()
            source.copyTo(target, overwrite = true)
            return
        }
        source.copyTreeTo(target, replaceExisting = true)
    }

    private fun restoreRuntimeChanges(txn: DlcPackTransaction) {
        for (id in txn.enabledDlc) {
            try {
                DlcRuntimeState.getItemByIdentifier(id)?.setEnabled(false)
            } catch (_: Exception) {
            }
        }
        for (id in txn.disabledDlc) {
            try {
                DlcRuntimeState.getItemByIdentifier(id)?.setEnabled(true)
            } catch (_: Exception) {
            }
        }
        for (id in txn.enabledPresets) {
            try {
                DlcPresetRuntimeState.setPresetEnabled(id, false)
            } catch (_: Exception) {
            }
        }
        for (id in txn.disabledPresets) {
            try {
                DlcPresetRuntimeState.setPresetEnabled(id, true)
            } catch (_: Exception) {
            }
        }
    }

    private fun packDir(dlcRoot: Path, identifier: String): Path {
        return dlcRoot.resolve("tmp").resolve("pack").resolve(identifier).toAbsolutePath().normalize()
    }

    private fun isPackRecordPath(relative: String): Boolean {
        val normalized = relative.lowercase(Locale.ROOT)
        return normalized == "meta.dc" ||
            normalized.startsWith("metadata/") ||
            normalized.startsWith("cf_cache/")
    }

    private fun pruneEmptyParents(start: Path?, stop: Path) {
        var dir = start
        val normalizedStop = stop.toAbsolutePath().normalize()
        while (dir != null) {
            val current = dir.toAbsolutePath().normalize()
            if (current == normalizedStop || !current.startsWith(normalizedStop)) {
                break
            }
            try {
                current.useDirectoryEntries { entries ->
                    if (entries.any()) {
                        return
                    }
                }
                current.deleteIfExists()
            } catch (_: IOException) {
                break
            }
            dir = current.parent
        }
    }

    class RecoveryReport {
        @JvmField var transactions = 0
        @JvmField var rolledBack = 0
        @JvmField var cleaned = 0
        @JvmField var deletedWritten = 0
        @JvmField var restored = 0
        @JvmField var unknown = 0
    }

    private data class StagingTxn(val staging: Path, val txn: DlcPackTransaction)
}
