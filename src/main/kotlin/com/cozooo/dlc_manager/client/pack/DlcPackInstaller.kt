package com.cozooo.dlc_manager.client.pack

import com.cozooo.dlc_manager.client.download.DlcDownloadService
import com.cozooo.dlc_manager.client.preset.DlcPresetRuntimeState
import com.cozooo.dlc_manager.client.remote.DlcRemoteLoader
import com.cozooo.dlc_manager.client.update.DlcUpdateVersion
import com.cozooo.dlc_manager.core.DlcApplier
import com.cozooo.dlc_manager.core.DlcApplyMode
import com.cozooo.dlc_manager.core.DlcItem
import com.cozooo.dlc_manager.core.DlcPathUtil
import com.cozooo.dlc_manager.core.DlcRuntimeState
import com.cozooo.dlc_manager.core.DlcScanner
import com.cozooo.dlc_manager.core.DlcType
import com.cozooo.dlc_manager.core.copyTreeTo
import com.cozooo.dlc_manager.core.deleteTreeQuietly
import com.cozooo.dlc_manager.core.ensureParentDirectories
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import java.io.IOException
import java.nio.file.Path
import java.time.Instant
import java.util.Locale
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.PathWalkOption
import kotlin.io.path.copyTo
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.moveTo
import kotlin.io.path.name
import kotlin.io.path.useDirectoryEntries
import kotlin.io.path.walk

class DlcPackInstaller(
    private val instanceRoot: Path,
    private val dlcRoot: Path,
) {
    fun install(pack: DlcPackPackage): InstallReport {
        return install(pack, false)
    }

    fun install(pack: DlcPackPackage, replaceExisting: Boolean): InstallReport {
        return install(pack, replaceExisting, InstallOptions.strict())
    }

    fun install(pack: DlcPackPackage, options: InstallOptions): InstallReport {
        return install(pack, false, options)
    }

    fun install(pack: DlcPackPackage, replaceExisting: Boolean, options: InstallOptions?): InstallReport {
        val effectiveOptions = options ?: InstallOptions.strict()
        val metadata = pack.metadata
        val identifier = metadata.identifier
        val packDir = packDir(identifier)
        val metaPath = packDir.resolve("meta.dc")
        if (metaPath.exists()) {
            if (!replaceExisting) {
                throw IOException("DLC Pack already installed: $identifier")
            }
            return replaceInstalledPack(pack, effectiveOptions, packDir, metaPath)
        }
        return installFresh(pack, effectiveOptions)
    }

    private fun replaceInstalledPack(
        pack: DlcPackPackage,
        options: InstallOptions,
        packDir: Path,
        metaPath: Path,
    ): InstallReport {
        val oldMeta = DlcPackMeta.load(metaPath) ?: throw IOException("DLC Pack is not installed: ${pack.metadata.identifier}")
        val precheck = precheck(pack)
        validatePrecheck(precheck, options)
        val replacementStaging = stagingDir(pack.metadata.identifier)
        val backupDir = replacementStaging.resolve("replacement_backup")
        val txnPath = replacementStaging.resolve("txn.dc")
        val txn = DlcPackTransaction.running(pack.metadata.identifier, replacementStaging.name)
        txn.replacement = true
        try {
            options.progressListener?.onProgress("Backing up ${pack.metadata.identifier}", -1f)
            replacementStaging.createDirectories()
            txn.save(txnPath)
            backupExistingInstallation(oldMeta, packDir, backupDir)
            options.progressListener?.onProgress("Uninstalling ${oldMeta.identifier}", -1f)
            uninstall(oldMeta.identifier, options.progressListener)
            val report = installFresh(pack, options)
            txn.status = DlcPackTransaction.Status.COMMITTED
            txn.save(txnPath)
            return report
        } catch (error: Throwable) {
            try {
                restoreExistingInstallation(oldMeta, packDir, backupDir)
            } catch (restoreError: Throwable) {
                error.addSuppressed(restoreError)
            }
            if (error is IOException) {
                throw error
            }
            throw IOException("Failed to replace DLC Pack: ${pack.metadata.identifier}", error)
        } finally {
            deleteRecursive(replacementStaging)
        }
    }

    private fun installFresh(pack: DlcPackPackage, effectiveOptions: InstallOptions): InstallReport {
        val metadata = pack.metadata
        val identifier = metadata.identifier
        val packDir = packDir(identifier)
        val metaPath = packDir.resolve("meta.dc")
        if (metaPath.exists()) {
            throw IOException("DLC Pack already installed: $identifier")
        }
        val plan = DlcPackInstallPlan.build(pack, instanceRoot, dlcRoot)
        val compatibility = resolveCompatibility(metadata)
        val dependencies = resolveDependencies(metadata.dependencies)
        val conflicts = resolveIdentifierConflicts(metadata.conflicts)
        val precheck = PrecheckResult(
            plan,
            compatibility.incompatible.toList(),
            dependencies.missing.toList(),
            dependencies.dlcToEnable.toList(),
            dependencies.presetsToEnable.toList(),
            conflicts.dlcToDisable.toList(),
            conflicts.presetsToDisable.toList(),
        )
        validatePrecheck(precheck, effectiveOptions)
        val staging = stagingDir(identifier)
        val txnPath = staging.resolve("txn.dc")
        val txn = DlcPackTransaction.running(identifier, staging.name)
        val meta = DlcPackMeta(identifier, metadata.version, pack.format.name, Instant.now().toString(), emptyList())
        try {
            checkCanceled(effectiveOptions.cancelChecker)
            effectiveOptions.progressListener?.onProgress("Preparing $identifier", 0f)
            staging.createDirectories()
            packDir.createDirectories()
            archiveMetadata(pack, packDir)
            effectiveOptions.progressListener?.onProgress("Applying runtime changes", 0.05f)
            applyRuntimeChanges(dependencies, conflicts, txn, txnPath)
            moveConfiguredConflicts(metadata.conflicts, packDir, txn, txnPath)
            val manifestFiles = DlcPackManifestResolver.downloadManifestFiles(pack, staging, packDir, effectiveOptions.cancelChecker) { status, progress ->
                val normalized = if (progress < 0f) -1f else 0.05f + progress.coerceIn(0f, 1f) * 0.9f
                effectiveOptions.progressListener?.onProgress(status, normalized)
            }
            val planWithManifest = DlcPackInstallPlan.merge(plan, manifestFiles, instanceRoot, dlcRoot)
            val totalFiles = planWithManifest.files.size.coerceAtLeast(1)
            for ((index, entry) in planWithManifest.files.withIndex()) {
                checkCanceled(effectiveOptions.cancelChecker)
                val relative = entry.relativePath
                effectiveOptions.progressListener?.onProgress("Installing $relative", 0.95f + index / totalFiles.toFloat() * 0.03f)
                val target = DlcPathUtil.resolveInside(instanceRoot, relative)
                if (target.exists()) {
                    val displaced = DlcPathUtil.resolveInside(packDir, relative)
                    txn.addMovedPath(relative)
                    txn.save(txnPath)
                    displaced.ensureParentDirectories()
                    target.moveTo(displaced, overwrite = true)
                }
                txn.addWrittenPath(relative)
                txn.save(txnPath)
                target.ensureParentDirectories()
                entry.source.copyTo(target, overwrite = true)
                meta.addInstalledPath(relative)
            }
            checkCanceled(effectiveOptions.cancelChecker)
            effectiveOptions.progressListener?.onProgress("Writing metadata", 0.98f)
            try {
                meta.saveOrThrow(metaPath)
            } catch (error: IOException) {
                throw IOException("Failed to write DLC Pack meta: $metaPath", error)
            }
            txn.status = DlcPackTransaction.Status.COMMITTED
            txn.save(txnPath)
            deleteRecursive(staging)
            effectiveOptions.progressListener?.onProgress("Installed $identifier", 1f)
            return InstallReport(
                identifier,
                meta.installedPaths.size,
                txn.movedPaths.size,
                txn.enabledDlc.size,
                txn.disabledDlc.size,
                txn.enabledPresets.size,
                txn.disabledPresets.size,
            )
        } catch (error: Throwable) {
            rollback(txn, packDir)
            txn.status = if (error is DlcDownloadService.DownloadCanceledException) {
                DlcPackTransaction.Status.CANCELLED
            } else {
                DlcPackTransaction.Status.ROLLED_BACK
            }
            txn.save(txnPath)
            deleteRecursive(staging)
            deletePackInstallState(packDir)
            if (error is IOException) {
                throw error
            }
            throw IOException("Failed to install DLC Pack: $identifier", error)
        }
    }

    private fun backupExistingInstallation(oldMeta: DlcPackMeta, packDir: Path, backupDir: Path) {
        val backupPackDir = backupDir.resolve("pack_dir")
        val backupInstalledDir = backupDir.resolve("installed")
        copyRecursive(packDir, backupPackDir)
        for (relative in oldMeta.installedPaths) {
            val source = DlcPathUtil.resolveInside(instanceRoot, relative)
            if (!source.isRegularFile()) {
                continue
            }
            val target = DlcPathUtil.resolveInside(backupInstalledDir, relative)
            target.ensureParentDirectories()
            source.copyTo(target, overwrite = true)
        }
    }

    private fun restoreExistingInstallation(oldMeta: DlcPackMeta, packDir: Path, backupDir: Path) {
        val backupPackDir = backupDir.resolve("pack_dir")
        val backupInstalledDir = backupDir.resolve("installed")
        val currentCacheBackup = backupDir.resolve("current_cf_cache")
        copyRecursive(packDir.resolve("cf_cache"), currentCacheBackup)
        deleteArchivedTargetsFromInstance(backupPackDir)
        deleteRecursive(packDir)
        copyRecursive(backupPackDir, packDir)
        copyRecursive(currentCacheBackup, packDir.resolve("cf_cache"))
        for (relative in oldMeta.installedPaths) {
            val source = DlcPathUtil.resolveInside(backupInstalledDir, relative)
            if (!source.isRegularFile()) {
                continue
            }
            val target = DlcPathUtil.resolveInside(instanceRoot, relative)
            target.ensureParentDirectories()
            source.copyTo(target, overwrite = true)
        }
    }

    @OptIn(ExperimentalPathApi::class)
    private fun deleteArchivedTargetsFromInstance(backupPackDir: Path) {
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

    fun precheck(pack: DlcPackPackage?): PrecheckResult {
        if (pack == null) {
            throw IOException("DLC Pack is not available")
        }
        val plan = DlcPackInstallPlan.build(pack, instanceRoot, dlcRoot)
        val compatibility = resolveCompatibility(pack.metadata)
        val dependencies = resolveDependencies(pack.metadata.dependencies)
        val conflicts = resolveIdentifierConflicts(pack.metadata.conflicts)
        return PrecheckResult(
            plan,
            compatibility.incompatible.toList(),
            dependencies.missing.toList(),
            dependencies.dlcToEnable.toList(),
            dependencies.presetsToEnable.toList(),
            conflicts.dlcToDisable.toList(),
            conflicts.presetsToDisable.toList(),
        )
    }

    private fun validatePrecheck(precheck: PrecheckResult, options: InstallOptions) {
        if (precheck.incompatibleVersions.isNotEmpty()) {
            throw IOException("DLC Pack is incompatible with current modpack version: ${precheck.incompatibleVersions.joinToString(", ")}")
        }
        if (precheck.missingDependencies.isNotEmpty()) {
            throw IOException("DLC Pack dependencies are missing: ${precheck.missingDependencies.joinToString(", ")}")
        }
        if (precheck.dlcToEnable.isNotEmpty() && !options.enableMissingDlcDependencies) {
            throw IOException("DLC Pack dependencies must be enabled: ${precheck.dlcToEnable.joinToString(", ")}")
        }
        if (precheck.presetsToEnable.isNotEmpty() && !options.enableMissingPresetDependencies) {
            throw IOException("DLC Pack preset dependencies must be enabled: ${precheck.presetsToEnable.joinToString(", ")}")
        }
        if (precheck.dlcToDisable.isNotEmpty() && !options.disableDlcConflicts) {
            throw IOException("DLC Pack conflicts require disabling DLC: ${precheck.dlcToDisable.joinToString(", ")}")
        }
        if (precheck.presetsToDisable.isNotEmpty() && !options.disablePresetConflicts) {
            throw IOException("DLC Pack conflicts require disabling presets: ${precheck.presetsToDisable.joinToString(", ")}")
        }
    }

    fun uninstall(identifier: String): UninstallReport {
        return uninstall(identifier, null)
    }

    @OptIn(ExperimentalPathApi::class)
    fun uninstall(identifier: String, progressListener: ProgressListener?): UninstallReport {
        if (!DlcPackMetadata.isValidIdentifier(identifier)) {
            throw IOException("Invalid DLC Pack identifier: $identifier")
        }
        val packDir = packDir(identifier)
        val meta = DlcPackMeta.load(packDir.resolve("meta.dc")) ?: throw IOException("DLC Pack is not installed: $identifier")
        uninstallInstalledDlcItems(meta, progressListener)
        var deleted = 0
        val deleteTotal = meta.installedPaths.size.coerceAtLeast(1)
        for ((index, relative) in meta.installedPaths.asReversed().withIndex()) {
            progressListener?.onProgress("Uninstalling $relative", index / deleteTotal.toFloat() * 0.5f)
            val target = DlcPathUtil.resolveInside(instanceRoot, relative)
            if (target.deleteIfExists()) {
                deleted++
                pruneEmptyParents(target.parent, instanceRoot)
            }
        }
        var restored = 0
        if (packDir.isDirectory()) {
            val archivedFiles = packDir.walk()
                .filter { it.isRegularFile() }
                .sortedDescending()
                .toList()
            val restoreTotal = archivedFiles.size.coerceAtLeast(1)
            for ((index, archived) in archivedFiles.withIndex()) {
                val relative = DlcPathUtil.normalizeRelativePath(packDir.relativize(archived).toString()) ?: continue
                progressListener?.onProgress("Restoring $relative", 0.5f + index / restoreTotal.toFloat() * 0.45f)
                if (isPackRecordPath(relative)) {
                    continue
                }
                val target = DlcPathUtil.resolveInside(instanceRoot, relative)
                target.ensureParentDirectories()
                archived.moveTo(target, overwrite = true)
                restored++
            }
        }
        deletePackInstallState(packDir)
        progressListener?.onProgress("Uninstalled $identifier", 1f)
        return UninstallReport(identifier, deleted, restored)
    }

    private fun uninstallInstalledDlcItems(meta: DlcPackMeta, progressListener: ProgressListener?) {
        val installedPaths = LinkedHashSet<String>()
        for (path in meta.installedPaths) {
            val relative = DlcPathUtil.normalizeRelativePath(path) ?: continue
            installedPaths.add(relative)
        }
        if (installedPaths.isEmpty()) {
            return
        }
        val remoteTargetPaths = collectRemoteTargetPaths(installedPaths)
        val allItems = collectCurrentDlcItems(true)
        if (allItems.isEmpty()) {
            deleteRemoteTargets(remoteTargetPaths)
            return
        }
        var changed = false
        for (item in allItems) {
            if (!item.isEnabled()) {
                continue
            }
            if (isPackInstalledDlcItem(item, installedPaths, remoteTargetPaths)) {
                item.setEnabled(false)
                DlcRuntimeState.setOverride(item.getId(), false)
                changed = true
            }
        }
        if (changed) {
            progressListener?.onProgress("Uninstalling installed DLC items", -1f)
            val result = DlcApplier.apply(allItems, DlcApplyMode.RESTART_ONLY)
            val failures = collectApplyFailures(result)
            if (failures.isNotEmpty()) {
                throw IOException("Failed to uninstall DLC Pack DLC items: " + failures.joinToString(", "))
            }
        }
        deleteRemoteTargets(remoteTargetPaths)
    }

    private fun collectApplyFailures(result: DlcApplier.ApplyResult?): List<String> {
        val messages = result?.messages() ?: return emptyList()
        return messages.filter { it.startsWith("Failed to ") }
    }

    private fun collectRemoteTargetPaths(installedPaths: Set<String>): Set<String> {
        val targets = LinkedHashSet<String>()
        for (entry in DlcRemoteLoader.load(dlcRoot)) {
            val configPath = entry.configPath
            if (configPath == null || entry.type == DlcType.DLC_PACK) {
                continue
            }
            val configRelative = toInstanceRelativePath(configPath)
            if (configRelative == null || !installedPaths.contains(configRelative)) {
                continue
            }
            val targetRelative = toInstanceRelativePath(entry.getTargetPath())
            if (targetRelative != null) {
                targets.add(targetRelative)
            }
        }
        return targets
    }

    private fun collectCurrentDlcItems(detectInstalledState: Boolean): List<DlcItem> {
        val items = ArrayList<DlcItem>()
        val grouped = DlcScanner().scan(detectInstalledState)
        for (list in grouped.values) {
            if (list == null) {
                continue
            }
            for (item in list) {
                if (item != null) {
                    items.add(item)
                }
            }
        }
        DlcRuntimeState.updateItemIndex(items)
        return items
    }

    private fun isPackInstalledDlcItem(item: DlcItem, installedPaths: Set<String>, remoteTargetPaths: Set<String>): Boolean {
        for (source in item.getSourcePaths()) {
            val relative = toInstanceRelativePath(source)
            if (relative != null && installedPaths.contains(relative)) {
                return true
            }
        }
        val sourceRelative = toInstanceRelativePath(item.getSourcePath())
        if (sourceRelative != null && (installedPaths.contains(sourceRelative) || remoteTargetPaths.contains(sourceRelative))) {
            return true
        }
        for (source in item.getSourcePaths()) {
            val relative = toInstanceRelativePath(source)
            if (relative != null && remoteTargetPaths.contains(relative)) {
                return true
            }
        }
        return false
    }

    private fun deleteRemoteTargets(remoteTargetPaths: Set<String>?) {
        if (remoteTargetPaths.isNullOrEmpty()) {
            return
        }
        for (relative in remoteTargetPaths) {
            val target = DlcPathUtil.resolveInside(instanceRoot, relative)
            if (target.deleteIfExists()) {
                pruneEmptyParents(target.parent, instanceRoot)
            }
        }
    }

    private fun toInstanceRelativePath(path: Path?): String? {
        if (path == null) {
            return null
        }
        val normalizedInstance = instanceRoot.toAbsolutePath().normalize()
        val normalizedPath = path.toAbsolutePath().normalize()
        if (!normalizedPath.startsWith(normalizedInstance)) {
            return null
        }
        return DlcPathUtil.normalizeRelativePath(normalizedInstance.relativize(normalizedPath).toString())
    }

    fun packDir(identifier: String): Path {
        if (!DlcPackMetadata.isValidIdentifier(identifier)) {
            throw IllegalArgumentException("Invalid DLC Pack identifier: $identifier")
        }
        return dlcRoot.resolve("tmp").resolve("pack").resolve(identifier).toAbsolutePath().normalize()
    }

    private fun stagingDir(identifier: String): Path {
        return dlcRoot.resolve("tmp").resolve("_staging").resolve(identifier + "-" + System.nanoTime()).toAbsolutePath().normalize()
    }

    private fun archiveMetadata(pack: DlcPackPackage, packDir: Path) {
        val metadataDir = packDir.resolve("metadata")
        metadataDir.createDirectories()
        pack.packFile.copyTo(metadataDir.resolve("pack.dc"), overwrite = true)
        val icon = pack.iconFile
        if (icon != null && icon.isRegularFile()) {
            icon.copyTo(metadataDir.resolve(icon.name), overwrite = true)
        }
    }

    private fun rollback(txn: DlcPackTransaction, packDir: Path) {
        for (relative in txn.writtenPaths.asReversed()) {
            try {
                val target = DlcPathUtil.resolveInside(instanceRoot, relative)
                target.deleteIfExists()
                pruneEmptyParents(target.parent, instanceRoot)
            } catch (_: Exception) {
            }
        }
        for (relative in txn.movedPaths.asReversed()) {
            try {
                val archived = DlcPathUtil.resolveInside(packDir, relative)
                if (!archived.exists()) {
                    continue
                }
                val target = DlcPathUtil.resolveInside(instanceRoot, relative)
                target.ensureParentDirectories()
                archived.moveTo(target, overwrite = true)
            } catch (_: Exception) {
            }
        }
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

    private fun resolveCompatibility(metadata: DlcPackMetadata): CompatibilityResolution {
        val result = CompatibilityResolution()
        val version = DlcUpdateVersion.load(dlcRoot)
        val currentModpack = version.modpack
        val currentBase = version.base
        val currentDlc = version.dlc
        val currentPlatform = DlcPackMetadata.currentPlatform()
        val currentGameVersion = DlcPlatformServices.mcVersion()
        val currentModLoader = DlcPlatformServices.loaderName()
        if (!DlcPackMetadata.anyStringMatches(metadata.modpacks, currentModpack, metadata.modpackAnyWildcard)) {
            result.incompatible.add("modpack ${safeText(currentModpack)} not in ${metadata.modpacks.joinToString(", ")}")
        }
        if (!DlcPackMetadata.platformMatches(metadata.platform, currentPlatform)) {
            result.incompatible.add("platform ${safeText(currentPlatform)} not in ${metadata.platform}")
        }
        if (!DlcPackMetadata.stringRuleMatches(metadata.gameVersion, currentGameVersion)) {
            result.incompatible.add("gameVersion ${safeText(currentGameVersion)} not in ${metadata.gameVersion}")
        }
        if (!DlcPackMetadata.stringRuleMatches(metadata.modLoader, currentModLoader)) {
            result.incompatible.add("modLoader ${safeText(currentModLoader)} not in ${metadata.modLoader}")
        }
        if (!DlcPackMetadata.anyVersionMatches(metadata.baseVersions, currentBase)) {
            result.incompatible.add("base ${safeVersion(currentBase)} not in ${metadata.baseVersions.joinToString(", ")}")
        }
        if (!DlcPackMetadata.anyVersionMatches(metadata.dlcVersions, currentDlc)) {
            result.incompatible.add("dlc ${safeVersion(currentDlc)} not in ${metadata.dlcVersions.joinToString(", ")}")
        }
        return result
    }

    private fun resolveDependencies(dependencies: List<String>): DependencyResolution {
        val result = DependencyResolution()
        for (dependency in dependencies) {
            val token = normalizeToken(dependency) ?: continue
            val item = DlcRuntimeState.getItemByIdentifier(token)
            if (item != null) {
                collectDlcDependency(item, result)
                continue
            }
            val presetId = DlcPresetRuntimeState.findPresetId(token)
            if (presetId != null) {
                if (!DlcPresetRuntimeState.isPresetEnabled(presetId)) {
                    result.presetsToEnable.add(presetId)
                }
                continue
            }
            val relative = DlcPathUtil.normalizeRelativePath(dependency) ?: continue
            if (DlcPackInstallPlan.isForbiddenPath(relative, instanceRoot, dlcRoot)) {
                result.missing.add(relative)
                continue
            }
            if (DlcPathUtil.findMatches(instanceRoot, relative).isEmpty()) {
                result.missing.add(relative)
            }
        }
        return result
    }

    private fun collectDlcDependency(item: DlcItem, result: DependencyResolution) {
        val batch = DlcRuntimeState.collectMissingDependencies(listOf(item))
        val identifier = item.getIdentifier()
        if (!identifier.isNullOrBlank() && !item.isEnabled()) {
            result.dlcToEnable.add(identifier)
        }
        for (toEnable in batch.getItemsToEnable()) {
            val id = toEnable.getIdentifier()
            if (!id.isNullOrBlank()) {
                result.dlcToEnable.add(id)
            }
        }
        for (line in batch.getLines()) {
            val dependency = line.getDependencyName()
            if (DlcRuntimeState.getItemByIdentifier(dependency) == null) {
                result.missing.add(dependency)
            }
        }
    }

    private fun resolveIdentifierConflicts(conflicts: List<String>): ConflictResolution {
        val result = ConflictResolution()
        for (conflict in conflicts) {
            val token = normalizeToken(conflict) ?: continue
            val item = DlcRuntimeState.getItemByIdentifier(token)
            if (item != null) {
                if (item.isEnabled()) {
                    item.getIdentifier()?.let { result.dlcToDisable.add(it) }
                }
                continue
            }
            val presetId = DlcPresetRuntimeState.findPresetId(token)
            if (presetId != null && DlcPresetRuntimeState.isPresetEnabled(presetId)) {
                result.presetsToDisable.add(presetId)
            }
        }
        return result
    }

    private fun applyRuntimeChanges(
        dependencies: DependencyResolution,
        conflicts: ConflictResolution,
        txn: DlcPackTransaction,
        txnPath: Path,
    ) {
        for (id in dependencies.dlcToEnable) {
            val item = DlcRuntimeState.getItemByIdentifier(id)
            if (item != null && !item.isEnabled()) {
                txn.addEnabledDlc(id)
                txn.save(txnPath)
                item.setEnabled(true)
            }
        }
        for (id in dependencies.presetsToEnable) {
            if (!DlcPresetRuntimeState.isPresetEnabled(id)) {
                txn.addEnabledPreset(id)
                txn.save(txnPath)
                DlcPresetRuntimeState.setPresetEnabled(id, true)
            }
        }
        for (id in conflicts.dlcToDisable) {
            val item = DlcRuntimeState.getItemByIdentifier(id)
            if (item != null && item.isEnabled()) {
                txn.addDisabledDlc(id)
                txn.save(txnPath)
                item.setEnabled(false)
            }
        }
        for (id in conflicts.presetsToDisable) {
            if (DlcPresetRuntimeState.isPresetEnabled(id)) {
                txn.addDisabledPreset(id)
                txn.save(txnPath)
                DlcPresetRuntimeState.setPresetEnabled(id, false)
            }
        }
    }

    private fun moveConfiguredConflicts(conflicts: List<String>, packDir: Path, txn: DlcPackTransaction, txnPath: Path) {
        for (conflict in conflicts) {
            if (isRuntimeIdentifier(conflict)) {
                continue
            }
            val relative = DlcPathUtil.normalizeRelativePath(conflict) ?: continue
            if (DlcPackInstallPlan.isForbiddenPath(relative, instanceRoot, dlcRoot)) {
                continue
            }
            val targets = DlcPathUtil.findMatches(instanceRoot, relative)
            if (targets.isEmpty()) {
                continue
            }
            for (target in targets) {
                val targetRelative = DlcPathUtil.normalizeRelativePath(
                    instanceRoot.toAbsolutePath().normalize()
                        .relativize(target.toAbsolutePath().normalize())
                        .toString(),
                ) ?: continue
                val displaced = DlcPathUtil.resolveInside(packDir, targetRelative)
                txn.addMovedPath(targetRelative)
                txn.save(txnPath)
                displaced.ensureParentDirectories()
                target.moveTo(displaced, overwrite = true)
            }
        }
    }

    private fun isRuntimeIdentifier(value: String?): Boolean {
        val token = normalizeToken(value) ?: return false
        return DlcRuntimeState.getItemByIdentifier(token) != null ||
            DlcPresetRuntimeState.findPresetId(token) != null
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

    private fun deleteRecursive(path: Path?) {
        path?.deleteTreeQuietly()
    }

    @OptIn(ExperimentalPathApi::class)
    private fun deletePackInstallState(packDir: Path?) {
        if (packDir == null || !packDir.exists()) {
            return
        }
        packDir.walk(PathWalkOption.INCLUDE_DIRECTORIES)
            .sortedDescending()
            .forEach { path ->
                if (path == packDir || isCfCachePath(packDir, path)) {
                    return@forEach
                }
                try {
                    path.deleteIfExists()
                } catch (_: IOException) {
                }
            }
        try {
            val cache = packDir.resolve("cf_cache")
            if (!cache.exists()) {
                packDir.deleteIfExists()
            }
        } catch (_: IOException) {
        }
    }

    private fun isCfCachePath(packDir: Path, path: Path): Boolean {
        val relative = packDir.relativize(path)
        return relative.nameCount > 0 && relative.getName(0).toString() == "cf_cache"
    }

    private fun copyRecursive(source: Path?, target: Path?) {
        if (source == null || target == null || !source.exists()) {
            return
        }
        source.copyTreeTo(target, replaceExisting = true)
    }

    private fun normalizeToken(token: String?): String? {
        val value = token?.trim()
        return if (value.isNullOrBlank()) null else value
    }

    private fun safeVersion(value: String?): String {
        return if (value.isNullOrBlank()) "unknown" else value
    }

    private fun safeText(value: String?): String {
        return if (value.isNullOrBlank()) "<empty>" else value
    }

    private fun checkCanceled(cancelChecker: DlcDownloadService.CancelChecker?) {
        if (cancelChecker?.isCanceled() == true) {
            throw DlcDownloadService.DownloadCanceledException("canceled")
        }
    }

    class InstallOptions(
        @JvmField val enableMissingDlcDependencies: Boolean,
        @JvmField val enableMissingPresetDependencies: Boolean,
        @JvmField val disableDlcConflicts: Boolean,
        @JvmField val disablePresetConflicts: Boolean,
        @JvmField val cancelChecker: DlcDownloadService.CancelChecker? = null,
        @JvmField val progressListener: ProgressListener? = null,
    ) {
        fun withCancelChecker(cancelChecker: DlcDownloadService.CancelChecker?): InstallOptions {
            return InstallOptions(
                enableMissingDlcDependencies,
                enableMissingPresetDependencies,
                disableDlcConflicts,
                disablePresetConflicts,
                cancelChecker,
                progressListener,
            )
        }

        fun withProgressListener(progressListener: ProgressListener?): InstallOptions {
            return InstallOptions(
                enableMissingDlcDependencies,
                enableMissingPresetDependencies,
                disableDlcConflicts,
                disablePresetConflicts,
                cancelChecker,
                progressListener,
            )
        }

        companion object {
            @JvmStatic
            fun strict(): InstallOptions {
                return InstallOptions(false, false, false, false)
            }

            @JvmStatic
            fun applyConfirmedRuntimeChanges(): InstallOptions {
                return InstallOptions(true, true, true, true)
            }
        }
    }

    class InstallReport(
        @JvmField val identifier: String,
        @JvmField val filesWritten: Int,
        @JvmField val displacedFiles: Int,
        @JvmField val enabledDlc: Int = 0,
        @JvmField val disabledDlc: Int = 0,
        @JvmField val enabledPresets: Int = 0,
        @JvmField val disabledPresets: Int = 0,
    )

    class UninstallReport(
        @JvmField val identifier: String,
        @JvmField val filesDeleted: Int,
        @JvmField val filesRestored: Int,
    )

    fun interface ProgressListener {
        fun onProgress(status: String?, progress: Float)
    }

    class PrecheckResult internal constructor(
        @JvmField val plan: DlcPackInstallPlan,
        @JvmField val incompatibleVersions: List<String>,
        @JvmField val missingDependencies: List<String>,
        @JvmField val dlcToEnable: List<String>,
        @JvmField val presetsToEnable: List<String>,
        @JvmField val dlcToDisable: List<String>,
        @JvmField val presetsToDisable: List<String>,
    ) {
        @JvmField val forbiddenPaths: List<String> = plan.forbiddenPaths

        fun hasBlockingIssues(): Boolean {
            return incompatibleVersions.isNotEmpty() ||
                missingDependencies.isNotEmpty()
        }

        fun requiresRuntimeConfirmation(): Boolean {
            return dlcToEnable.isNotEmpty() ||
                presetsToEnable.isNotEmpty() ||
                dlcToDisable.isNotEmpty() ||
                presetsToDisable.isNotEmpty()
        }
    }

    private class DependencyResolution {
        val missing: MutableSet<String> = LinkedHashSet()
        val dlcToEnable: MutableSet<String> = LinkedHashSet()
        val presetsToEnable: MutableSet<String> = LinkedHashSet()
    }

    private class CompatibilityResolution {
        val incompatible: MutableSet<String> = LinkedHashSet()
    }

    private class ConflictResolution {
        val dlcToDisable: MutableSet<String> = LinkedHashSet()
        val presetsToDisable: MutableSet<String> = LinkedHashSet()
    }
}
