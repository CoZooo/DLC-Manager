package com.cozooo.dlc_manager.client.update

import com.cozooo.dlc_manager.client.update.DlcUpdateManifest.WhichSpec
import com.cozooo.dlc_manager.client.download.DlcDownloadCandidate
import com.cozooo.dlc_manager.client.download.DlcDownloadHeaderUtil
import com.cozooo.dlc_manager.client.download.DlcDownloadService
import com.cozooo.dlc_manager.client.download.DlcDownloadSource
import com.cozooo.dlc_manager.client.download.DlcDownloadUtil
import com.cozooo.dlc_manager.client.helper.DlcFileOpsHelperClient
import com.cozooo.dlc_manager.client.notice.DlcNoticeStateStore
import com.cozooo.dlc_manager.client.preset.DlcPresetLoader
import com.cozooo.dlc_manager.client.preset.DlcPresetRuntimeState
import com.cozooo.dlc_manager.client.preset.DlcPresetStateStore
import com.cozooo.dlc_manager.client.preset.DlcPresetStatus
import com.cozooo.dlc_manager.client.remote.DlcRemoteEntry
import com.cozooo.dlc_manager.client.remote.DlcRemoteLoader
import com.cozooo.dlc_manager.client.remote.DlcRemoteMarker
import com.cozooo.dlc_manager.client.required.DlcRequiredEntry
import com.cozooo.dlc_manager.client.required.DlcRequiredService
import com.cozooo.dlc_manager.client.required.DlcRequiredLoader
import com.cozooo.dlc_manager.client.selfupdate.DlcSelfUpdateService
import com.cozooo.dlc_manager.core.*
import com.cozooo.dlc_manager.core.DlcApplier.ApplyResult
import com.cozooo.dlc_manager.core.DlcStateConfig.DlcState
import com.cozooo.dclanguage.DcArray
import com.cozooo.dclanguage.DcNull
import com.cozooo.dclanguage.DcObject
import com.cozooo.dclanguage.DcString
import com.cozooo.dclanguage.DcValue
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.nio.charset.StandardCharsets
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.copyTo
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.moveTo
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.useDirectoryEntries
import kotlin.io.path.visitFileTree
import kotlin.io.path.walk
import kotlin.io.path.writeText

object DlcUpdateService {
    private const val PLATFORM_CLIENT = "client"
    private const val PLATFORM_SERVER = "server"
    private const val PLATFORM_UNIVERSAL = "universal"
    private val CURRENT_UPDATE_CONTEXT = ThreadLocal<UpdateContext?>()

    class DlcUpdateMessage private constructor(
        val type: Type,
        val value: String,
        private val rawArgs: Array<out Any?>,
    ) {
        enum class Type {
            EMPTY,
            LITERAL,
            TRANSLATABLE,
        }

        fun args(): Array<out Any?> = rawArgs.copyOf()

        fun asPlainString(): String {
            return when (type) {
                Type.EMPTY -> ""
                Type.LITERAL -> value
                Type.TRANSLATABLE -> {
                    val renderedArgs = rawArgs
                        .map(::renderArg)
                        .filter { it.isNotBlank() }
                        .joinToString(", ")
                    if (renderedArgs.isBlank()) value else "$value: $renderedArgs"
                }
            }
        }

        companion object {
            private val EMPTY = DlcUpdateMessage(Type.EMPTY, "", emptyArray())

            @JvmStatic
            fun empty(): DlcUpdateMessage = EMPTY

            @JvmStatic
            fun literal(value: String?): DlcUpdateMessage = DlcUpdateMessage(Type.LITERAL, value ?: "", emptyArray())

            @JvmStatic
            fun translatable(key: String?, vararg args: Any?): DlcUpdateMessage {
                return DlcUpdateMessage(Type.TRANSLATABLE, key ?: "", args)
            }

            private fun renderArg(arg: Any?): String {
                return when (arg) {
                    null -> ""
                    is DlcUpdateMessage -> arg.asPlainString()
                    else -> arg.toString()
                }
            }
        }
    }

    @JvmStatic
    @JvmOverloads
    fun checkForUpdates(ignoreRollback: Boolean = false): UpdateCheckResult {
        val root = dlcRoot
        val version = DlcUpdateVersion.load(root)
        val chain = if (DlcConfig.isUpdateManagerOn()) {
            resolveUpdateChain(version, scanUpdatePackages(root), ignoreRollback)
        } else mutableListOf()
        return UpdateCheckResult(version, chain)
    }

    @JvmStatic
    fun findUpdatePackage(dlcOld: String?, dlcNew: String?): DlcUpdatePackage? {
        val dlcRoot: Path? = dlcRoot
        if (dlcRoot == null) {
            return null
        }
        val current = DlcUpdateVersion.load(dlcRoot)
        val packages: MutableList<DlcUpdatePackage?> = scanUpdatePackages(dlcRoot)
        if (packages.isEmpty()) {
            return null
        }
        val base: String = safeVersion(current.base)
        val targetOld: String = safeVersion(dlcOld)
        var targetNew: String? = optionalVersion(dlcNew)
        if (targetNew == null) {
            targetNew = targetOld
        }
        for (pkg in packages) {
            if (pkg == null || pkg.manifest.version == null) {
                continue
            }
            val info = pkg.manifest.version
            if (!hasVersionTransition(info)) {
                continue
            }
            if (base != sourceBaseVersion(info)) {
                continue
            }
            if (targetOld == sourceDlcVersion(info) && targetNew == targetDlcVersion(info)) {
                return pkg
            }
        }
        return null
    }

    @JvmStatic
    fun resolveUpdateChainTo(targetDlcNew: String?, ignoreRollback: Boolean): MutableList<DlcUpdatePackage?> {
        val dlcRoot: Path? = dlcRoot
        if (dlcRoot == null) {
            return mutableListOf<DlcUpdatePackage?>()
        }
        val version = DlcUpdateVersion.load(dlcRoot)
        val packages: MutableList<DlcUpdatePackage?> = scanUpdatePackages(dlcRoot)
        val currentBase: String? = version.base
        return resolveUpdateChainTo(version, packages, currentBase, targetDlcNew, ignoreRollback)
    }

    @JvmStatic
    fun resolveUpdateChainTo(
        targetDlcOld: String?,
        targetDlcNew: String?,
        ignoreRollback: Boolean
    ): MutableList<DlcUpdatePackage?> {
        val dlcRoot: Path? = dlcRoot
        if (dlcRoot == null) {
            return mutableListOf<DlcUpdatePackage?>()
        }
        val version = DlcUpdateVersion.load(dlcRoot)
        val packages: MutableList<DlcUpdatePackage?> = scanUpdatePackages(dlcRoot)
        val currentBase: String? = version.base
        return resolveUpdateChainTo(
            version,
            packages,
            currentBase,
            targetDlcOld,
            currentBase,
            targetDlcNew,
            ignoreRollback
        )
    }

    @JvmStatic
    fun resolveUpdateChainTo(
        targetBaseOld: String?,
        targetDlcOld: String?,
        targetBaseNew: String?,
        targetDlcNew: String?,
        ignoreRollback: Boolean
    ): MutableList<DlcUpdatePackage?> {
        val dlcRoot: Path? = dlcRoot
        if (dlcRoot == null) {
            return mutableListOf<DlcUpdatePackage?>()
        }
        val version = DlcUpdateVersion.load(dlcRoot)
        val packages: MutableList<DlcUpdatePackage?> = scanUpdatePackages(dlcRoot)
        return resolveUpdateChainTo(
            version,
            packages,
            targetBaseOld,
            targetDlcOld,
            targetBaseNew,
            targetDlcNew,
            ignoreRollback
        )
    }

    @JvmStatic
    @JvmOverloads
    fun applyUpdates(
        packages: List<DlcUpdatePackage?>?,
        forceMissing: Boolean,
        progressListener: ApplyProgressListener? = null,
    ): UpdateApplyResult = applyUpdatesInternal(packages, forceMissing, progressListener, resuming = false)

    @JvmStatic
    fun resumeUpdates(packages: List<DlcUpdatePackage>, forceMissing: Boolean, listener: ApplyProgressListener): UpdateApplyResult =
        applyUpdatesInternal(packages, forceMissing, listener, resuming = true)

    private fun DlcUpdatePackage.requiresManagerUpdate() =
        manifest.isUpdateDLCM || compatibilityAction == DlcUpdatePackage.CompatibilityAction.UPDATE_MANAGER

    @JvmStatic
    fun willDefer(packages: List<DlcUpdatePackage?>?): Boolean = packages.orEmpty().any { it?.requiresManagerUpdate() == true }

    @JvmStatic
    fun unknownParameters(packages: List<DlcUpdatePackage?>?): List<String> = packages.orEmpty().flatMap { pkg ->
        if (pkg == null || pkg.compatibilityAction != DlcUpdatePackage.CompatibilityAction.ASK) emptyList()
        else pkg.manifest.unknownParameters.map { pkg.name + ": " + it }
    }

    @JvmStatic
    fun toFailureMessage(result: UpdateApplyResult?): String {
        return toFailureUpdateMessage(result).asPlainString()
    }

    @JvmStatic
    fun toFailureUpdateMessage(result: UpdateApplyResult?): DlcUpdateMessage {
        val message: String? = if (result == null) "" else result.message
        if (message == null || message.isBlank()) {
            return DlcUpdateMessage.translatable("dlc_manager.update.failed")
        }
        if ("Version mismatch".equals(message.trim { it <= ' ' }, ignoreCase = true)) {
            return DlcUpdateMessage.translatable("dlc_manager.update.failed_version_mismatch")
        }
        return DlcUpdateMessage.literal(message)
    }

    @JvmStatic
    fun toImportValidationMessage(result: ImportValidationResult?): String {
        return toImportValidationUpdateMessage(result).asPlainString()
    }

    @JvmStatic
    fun toImportValidationUpdateMessage(result: ImportValidationResult?): DlcUpdateMessage {
        if (result == null) {
            return DlcUpdateMessage.translatable("dlc_manager.update.import_invalid")
        }
        return when (result) {
            ImportValidationResult.VALID -> DlcUpdateMessage.empty()
            ImportValidationResult.DLC_ROOT_MISSING -> DlcUpdateMessage.translatable("dlc_manager.update.dlc_root_missing")
            ImportValidationResult.PLATFORM_MISMATCH -> DlcUpdateMessage.translatable("dlc_manager.update.import_platform_mismatch")
            ImportValidationResult.VERSION_MISMATCH -> DlcUpdateMessage.translatable("dlc_manager.update.import_version_mismatch")
            ImportValidationResult.INVALID_PACKAGE -> DlcUpdateMessage.translatable("dlc_manager.update.import_invalid")
        }
    }

    private fun applyUpdatesInternal(
        packages: List<DlcUpdatePackage?>?,
        forceMissing: Boolean,
        progress: ApplyProgressListener?,
        resuming: Boolean,
    ): UpdateApplyResult {
        if (packages.isNullOrEmpty()) return UpdateApplyResult.empty()
        if (packages.any { it == null }) return UpdateApplyResult.failed("Missing update manifest")
        val chain = packages.requireNoNulls()
        val unknown = unknownParameters(chain)
        if (unknown.isNotEmpty()) return UpdateApplyResult.compatibility(unknown)
        progress?.onProgress("Applying update...", -1f)
        val root = dlcRoot
        var current = DlcUpdateVersion.load(root)
        if (!resuming && willDefer(chain)) return scheduleManagerUpdate(chain, forceMissing, progress)

        var addedRequired = false
        var addedRemote = false
        var helperScheduled = false
        for (pkg in chain) {
            val result = applyPackage(pkg, current, forceMissing, progress)
            if (!result.isSuccess) return result
            addedRequired = addedRequired || result.addedRequired
            addedRemote = addedRemote || result.addedRemote
            helperScheduled = helperScheduled || result.isHelperScheduled
            current = DlcUpdateVersion.load(root)
        }
        clearUpdatePromptSkipMarker()
        return UpdateApplyResult.success("OK", addedRequired, addedRemote, helperScheduled, false)
    }

    private fun scheduleManagerUpdate(
        packages: List<DlcUpdatePackage>,
        forceMissing: Boolean,
        progress: ApplyProgressListener?,
    ): UpdateApplyResult {
        val latest = packages.any { it.compatibilityAction == DlcUpdatePackage.CompatibilityAction.UPDATE_MANAGER }
        val versions = if (latest) emptySet() else packages.mapNotNullTo(linkedSetOf()) { pkg ->
            pkg.manifest.takeIf { it.isUpdateDLCM }?.updateDLCMVersion?.takeIf { it.isNotBlank() }?.trim { it <= ' ' }
        }
        if (versions.size > 1) return UpdateApplyResult.failed("Conflicting UpdateDLCM versions in update chain")
        val version = versions.singleOrNull()
        val suffix = version?.let { " $it" }.orEmpty()
        progress?.onProgress("Downloading DLC Manager update$suffix...", -1f)
        val manager = applyRequiredDlcManagerUpdate(version)
        if (!manager.isSuccess) return manager
        return try {
            DlcPendingUpdate.schedule(packages, forceMissing)
            UpdateApplyResult.pending(manager.isDlcManagerUpdated)
        } catch (error: IOException) {
            UpdateApplyResult.failed(error.message)
        }
    }

    private fun applyRequiredDlcManagerUpdate(targetVersion: String?): UpdateApplyResult {
        val check = DlcSelfUpdateService.checkForUpdate(targetVersion)
        if (check.checkFailed) return UpdateApplyResult.failed("Failed to check DLC Manager update")
        if (check.missingRequestedVersion) {
            return UpdateApplyResult.Companion.failed("Failed to find DLC Manager version: " + targetVersion)
        }
        if (!check.hasUpdate) {
            return UpdateApplyResult.Companion.success("OK", false, false, false, false)
        }
        val downloadResult = DlcSelfUpdateService.downloadUpdate(check)
        if (!downloadResult.success) {
            var message = downloadResult.reason
            if (message.isBlank()) {
                message = "Failed to update DLC Manager"
            } else {
                message = "Failed to update DLC Manager: " + message
            }
            return UpdateApplyResult.Companion.failed(message)
        }
        return UpdateApplyResult.Companion.success("OK", false, false, false, true)
    }

    @JvmStatic
    fun applyUpdate(pkg: DlcUpdatePackage?, current: DlcUpdateVersion?, forceMissing: Boolean): UpdateApplyResult {
        if (pkg == null) return UpdateApplyResult.failed("Missing update manifest")
        if (pkg.compatibilityAction == DlcUpdatePackage.CompatibilityAction.ASK && pkg.manifest.unknownParameters.isNotEmpty()) {
            return UpdateApplyResult.compatibility(pkg.manifest.unknownParameters)
        }
        if (pkg.requiresManagerUpdate()) return applyUpdates(listOf(pkg), forceMissing)
        return applyPackage(pkg, current, forceMissing, null)
    }

    private fun applyPackage(
        pkg: DlcUpdatePackage,
        current: DlcUpdateVersion?,
        forceMissing: Boolean,
        progress: ApplyProgressListener?,
    ): UpdateApplyResult {
        val force = forceMissing || pkg.compatibilityAction == DlcUpdatePackage.CompatibilityAction.IGNORE
        val manifest = pkg.manifest
        val info = manifest.version
        if (info == null) {
            return UpdateApplyResult.Companion.failed("Missing version info")
        }
        val dlcRoot: Path? = dlcRoot
        if (dlcRoot == null) {
            return UpdateApplyResult.Companion.failed("Missing DLC root")
        }
        if (current == null || !matchesVersion(current, info)) {
            return UpdateApplyResult.Companion.failed("Version mismatch")
        }

        val hashIndex = try {
            progress?.onProgress("dlc_manager.update.organizing_resources", -1f)
            DlcUpdateHashIndex.prepare(DlcPaths.gameDir(), dlcRoot).also {
                progress?.onProgress("Applying update...", -1f)
            }
        } catch (exception: IOException) {
            return UpdateApplyResult.failed(exception.message)
        }
        val missingTargets: MutableList<String?> =
            findMissingUpdateTargets(manifest, DlcPaths.gameDir(), hashIndex)
        if (!missingTargets.isEmpty() && !force) {
            return UpdateApplyResult.Companion.missing(missingTargets)
        }

        val staging = pkg.extractTo(dlcRoot)
        if (staging == null) {
            return UpdateApplyResult.Companion.failed("Failed to extract update package")
        }

        val meta = DlcUpdateMeta()
        val manifestHasDlc = hasExplicitDlc(info)
        val persistDlc = hasPersistedDlc(current) || manifestHasDlc
        val sourceDlc = if (manifestHasDlc) sourceDlcVersion(info) else safeVersion(current.dlc)
        val targetDlc = if (manifestHasDlc) targetDlcVersion(info) else sourceDlc
        if (persistDlc) {
            meta.dlcOld = sourceDlc
            meta.dlcNew = targetDlc
        }
        meta.baseOld = safeVersion(current.base)
        val baseNew: String? = optionalVersion(info.baseNew)
        if (baseNew != null) {
            meta.baseNew = baseNew
        }
        meta.timestamp = System.currentTimeMillis().toString()
        meta.hidden = manifest.isHidden
        meta.setChangelog(manifest.changelog)
        val nextBase: String =
            if (baseNew != null) safeVersion(baseNew) else safeVersion(current.base)
        val nextDlc: String = targetDlc
        val backupRoot: Path? = resolveMetaRootByPair(dlcRoot, nextBase, nextDlc)
        val metaPath: Path? = resolveMetaPath(backupRoot)

        val context = UpdateContext(dlcRoot, staging, backupRoot, meta, progress)
        val presetSession = preparePresetUpdateSession(manifest.updateOps, dlcRoot)

        var worldBefore: String? = null
        var worldsRestored = false
        CURRENT_UPDATE_CONTEXT.set(context)
        try {
            val worldAfter = if (pkg.isRestoreWorldsAfterReapply) DlcUpdateWorldBackup.pointer(backupRoot!!, "after") else null
            val worlds = pkg.backupWorlds.toMutableSet()
            if (worldAfter != null) {
                worlds.addAll(DlcUpdateWorldBackup.worldNames(backupRoot!!, worldAfter))
            }
            progress?.onProgress("dlc_manager.update.world_backing_up", -1f)
            worldBefore = DlcUpdateWorldBackup.capture(DlcPaths.gameDir(), backupRoot!!, worlds, "update")
            progress?.onProgress("Applying update...", -1f)
            applyDeleteOps(manifest.fileOps, context, hashIndex)
            applyMoveOps(manifest.fileOps, context)
            applyAddOps(manifest.fileOps, context)
            applyModifyOps(manifest.fileOps, context, force)
            disablePresetUpdatesForApply(presetSession)
            applyUpdateOps(manifest.updateOps, context)
            check(context.failureMessages.isEmpty()) { context.failureMessages.joinToString("\n") }
            if (context.helperScheduled) {
                DlcUpdateHashIndex.invalidate(DlcPaths.gameDir(), dlcRoot, meta.restorePaths + meta.createdPaths)
            } else {
                DlcUpdateHashIndex.prepare(DlcPaths.gameDir(), dlcRoot)
            }
            if (worldAfter != null) {
                worldsRestored = true
                DlcUpdateWorldBackup.restore(DlcPaths.gameDir(), backupRoot, worldAfter, null)
            }
            DlcUpdateWorldBackup.point(backupRoot, "before", worldBefore)
            meta.save(metaPath)

            val updated = DlcUpdateVersion()
            updated.base = nextBase
            if (persistDlc) {
                updated.dlc = nextDlc
            }
            updated.rollbackFrom = null
            val previousChangelogShown = current.changelogShown
            updated.changelogShown = previousChangelogShown?.takeUnless { it.isBlank() }
                ?: composeVersionMarker(sourceBaseVersion(info), sourceDlc, persistDlc)
            updated.save(dlcRoot)

            if (context.addedRemote) {
                DlcRemoteMarker.clearPartMarker(dlcRoot)
            }
            finalizePresetUpdateSession(presetSession)

            pkg.cleanupStaging()
            return UpdateApplyResult.Companion.success(
                "OK",
                context.addedRequired,
                context.addedRemote,
                context.helperScheduled,
                false
            )
        } catch (ex: Exception) {
            if (worldsRestored && worldBefore != null) {
                try { DlcUpdateWorldBackup.restore(DlcPaths.gameDir(), backupRoot!!, worldBefore, null) }
                catch (restoreError: Exception) { ex.addSuppressed(restoreError) }
            }
            rollbackUpdate(context)
            restorePresetUpdatesAfterRollback(presetSession)
            pkg.cleanupStaging()
            var message = ex.message?.trim { it <= ' ' } ?: ""
            if (message.isBlank() && !context.failureMessages.isEmpty()) {
                message = context.failureMessages.joinToString("\n")
            }
            if (message.isBlank()) {
                message = "Update failed"
            }
            return UpdateApplyResult.Companion.failed(message)
        } finally {
            CURRENT_UPDATE_CONTEXT.remove()
        }
    }

    @JvmStatic
    fun rollbackTo(targetVersion: String?): UpdateRollbackResult {
        val dlcRoot: Path? = dlcRoot
        if (dlcRoot == null) {
            return UpdateRollbackResult.Companion.failed("Missing DLC root")
        }
        val current = DlcUpdateVersion.load(dlcRoot)
        if (targetVersion == null || targetVersion.isBlank()) {
            return UpdateRollbackResult.Companion.failed("Missing target version")
        }
        val currentBase: String = safeVersion(current.base)
        val currentDlc: String = safeVersion(current.dlc)
        val targetState = parseVersionState(targetVersion, currentBase)
        if (targetState == null) {
            return UpdateRollbackResult.Companion.failed("Missing target version")
        }
        if (stateMatchesTarget(currentBase, currentDlc, targetState)) {
            return UpdateRollbackResult.Companion.success(current.dlc)
        }

        val chain: MutableList<DlcUpdateMeta?> = loadRollbackChain(dlcRoot, currentBase, currentDlc)
        if (chain.isEmpty()) {
            return UpdateRollbackResult.Companion.failed("No rollback data")
        }
        var targetFound = false
        for (meta in chain) {
            if (meta != null && stateMatchesTarget(sourceBaseVersion(meta), sourceDlcVersion(meta), targetState)) {
                targetFound = true
                break
            }
        }
        if (!targetFound) {
            return UpdateRollbackResult.Companion.failed("Target version not found")
        }
        val persistDlc = hasPersistedDlc(current) || chain.any { hasExplicitDlc(it) }
        val beforeRollback = composeVersionMarker(currentBase, currentDlc, persistDlc)
        var working = currentDlc
        var workingBase = currentBase
        for (meta in chain) {
            if (meta == null) {
                break
            }
            val metaTargetDlc: String = targetDlcVersion(meta)
            val metaTargetBase: String = targetBaseVersion(meta)
            if (working != metaTargetDlc || safeVersion(workingBase) != metaTargetBase) {
                continue
            }
            val backupRoot: Path? = resolveMetaRootByPair(dlcRoot, metaTargetBase, metaTargetDlc)
            val context = UpdateContext(dlcRoot, null, backupRoot, meta)
            try { DlcUpdateWorldBackup.rollback(DlcPaths.gameDir(), backupRoot!!) }
            catch (exception: Exception) { return UpdateRollbackResult.failed(exception.message) }
            rollbackUpdate(context)
            working = sourceDlcVersion(meta)
            workingBase = sourceBaseVersion(meta)
            if (stateMatchesTarget(workingBase, working, targetState)) {
                break
            }
        }
        val updated = DlcUpdateVersion()
        updated.base = workingBase
        if (persistDlc) {
            updated.dlc = working
        }
        updated.rollbackFrom = beforeRollback
        updated.save(dlcRoot)
        if (!stateMatchesTarget(workingBase, working, targetState)) {
            return UpdateRollbackResult.Companion.failed("Rollback incomplete")
        }
        return UpdateRollbackResult.Companion.success(working)
    }

    @JvmStatic
    fun listUpdateHistory(): MutableList<DlcUpdateMeta?> {
        val dlcRoot: Path? = dlcRoot
        if (dlcRoot == null) {
            return mutableListOf<DlcUpdateMeta?>()
        }
        val version = DlcUpdateVersion.load(dlcRoot)
        return loadRollbackChain(dlcRoot, version.base, version.dlc)
    }

    @JvmStatic
    fun listUpdateHistoryFrom(startVersion: String?): MutableList<DlcUpdateMeta?> {
        val dlcRoot: Path? = dlcRoot
        if (dlcRoot == null || startVersion == null || startVersion.isBlank()) {
            return mutableListOf<DlcUpdateMeta?>()
        }
        val version = DlcUpdateVersion.load(dlcRoot)
        val start = parseVersionState(startVersion, version.base)
        if (start == null) {
            return mutableListOf<DlcUpdateMeta?>()
        }
        val chain: MutableList<DlcUpdateMeta?> = loadRollbackChain(dlcRoot, start.base, start.dlc)
        if (!chain.isEmpty()) {
            return chain
        }
        return loadRollbackChain(dlcRoot, null, start.dlc)
    }

    @JvmStatic
    fun loadMetaForVersion(dlcVersion: String?): DlcUpdateMeta? {
        val dlcRoot: Path? = dlcRoot
        if (dlcRoot == null || dlcVersion == null || dlcVersion.isBlank()) {
            return null
        }
        val version = DlcUpdateVersion.load(dlcRoot)
        val base: String? = version.base
        val meta = loadMetaForVersion(dlcRoot, base, dlcVersion)
        if (meta != null) {
            return meta
        }
        return loadMetaForVersion(dlcRoot, null, dlcVersion)
    }

    @JvmStatic
    fun loadMetaForVersion(baseVersion: String?, dlcVersion: String?): DlcUpdateMeta? {
        val dlcRoot: Path? = dlcRoot
        if (dlcRoot == null) {
            return null
        }
        return loadMetaForVersion(dlcRoot, baseVersion, dlcVersion)
    }

    @JvmStatic
    fun buildChangelogText(packages: MutableList<DlcUpdatePackage?>?, lang: String?): String {
        if (packages.isNullOrEmpty()) {
            return ""
        }
        return buildString {
            for (pkg in packages) {
                val info = pkg?.manifest?.version ?: continue
                val text = pkg.manifest.resolveChangelog(lang)
                if (text.isBlank()) {
                    continue
                }
                if (isNotEmpty()) {
                    append("\n\n")
                }
                append(
                    formatCompactTransition(
                        sourceBaseVersion(info),
                        sourceDlcVersion(info),
                        targetBaseVersion(info),
                        targetDlcVersion(info)
                    )
                ).append("\n")
                append(text.trim { it <= ' ' })
            }
        }
    }

    @get:JvmStatic
    val updateDir: Path? get() = dlcRoot?.resolve("update")

    @JvmStatic
    fun ensureUpdateDir() {
        if (!DlcConfig.isUpdateManagerOn()) return
        try {
            updateDir?.createDirectories()
        } catch (_: IOException) {
        }
    }

    @JvmStatic
    fun isImportPackageValid(zipPath: Path?) = validateImportPackage(zipPath).isValid

    @JvmStatic
    fun validateImportPackage(zipPath: Path?): ImportValidationResult =
        validateVersion(DlcUpdatePackage.fromZip(zipPath)?.manifest?.version)

    private fun validateVersion(info: DlcUpdateManifest.VersionInfo?): ImportValidationResult {
        if (info == null) return ImportValidationResult.INVALID_PACKAGE
        val root = dlcRoot ?: return ImportValidationResult.DLC_ROOT_MISSING
        val current = DlcUpdateVersion.load(root)
        return when {
            !hasVersionTransition(info) -> ImportValidationResult.INVALID_PACKAGE
            !isPlatformCompatible(info) -> ImportValidationResult.PLATFORM_MISMATCH
            safeVersion(current.base) != sourceBaseVersion(info) ||
                safeVersion(current.dlc) != sourceDlcVersion(info) -> ImportValidationResult.VERSION_MISMATCH
            else -> ImportValidationResult.VALID
        }
    }

    internal sealed interface PackageImport {
        object Imported : PackageImport
        object Rejected : PackageImport
        data class Invalid(val validation: ImportValidationResult) : PackageImport
    }

    internal fun importLocalPackage(path: Path): PackageImport {
        val before = path.snapshot() ?: return PackageImport.Invalid(ImportValidationResult.INVALID_PACKAGE)
        val info = DlcUpdatePackage.fromZip(path)?.manifest?.version
        val validation = validateVersion(info)
        if (before != path.snapshot()) return PackageImport.Rejected
        if (!validation.isValid || info == null) return PackageImport.Invalid(validation)
        return if (storePackage(path, info)) PackageImport.Imported else PackageImport.Rejected
    }

    private data class ArchiveStamp(val key: Any?, val size: Long, val modified: java.nio.file.attribute.FileTime)

    private fun Path.snapshot(): ArchiveStamp? = try {
        val attrs = Files.readAttributes(this, BasicFileAttributes::class.java)
        ArchiveStamp(attrs.fileKey(), attrs.size(), attrs.lastModifiedTime())
    } catch (_: IOException) {
        null
    }

    @JvmStatic
    fun importUpdatePackage(zipPath: Path?): Boolean {
        val pkg = DlcUpdatePackage.fromZip(zipPath) ?: return false
        return storePackage(pkg.archivePath, pkg.manifest.version ?: return false)
    }

    private fun storePackage(path: Path, info: DlcUpdateManifest.VersionInfo): Boolean {
        val dir = updateDir ?: return false
        return try {
            val target = dir.createDirectories().resolve(path.fileName.toString())
            if (target.normalize() != path.normalize() && !copyWithHelperFallback(path, target, true)) return false
            removeDuplicatePackages(dir, target, info)
            true
        } catch (_: IOException) {
            false
        }
    }

    @JvmStatic
    fun skipPromptForUpdate(result: UpdateCheckResult?) {
        result?.promptSpan()?.let(DlcUpdateSkipStore::saveHot)
    }

    @JvmStatic
    fun isPromptSkippedForUpdate(result: UpdateCheckResult?): Boolean =
        result?.promptSpan()?.let(DlcUpdateSkipStore::matchesHot) ?: false

    private fun UpdateCheckResult.promptSpan(): DlcUpdateSkipStore.Span? {
        val from = current ?: return null
        val to = updates.asReversed().firstNotNullOfOrNull { it?.manifest?.version } ?: return null
        return DlcUpdateSkipStore.Span(
            safeVersion(from.base), safeVersion(from.dlc), targetBaseVersion(to), targetDlcVersion(to),
        )
    }

    private fun clearUpdatePromptSkipMarker() {
        DlcUpdateSkipStore.removeSection(DlcUpdateSkipStore.SECTION_HOT_UPDATE)
    }

    private data class PackageKey(
        val platform: String,
        val fromBase: String,
        val toBase: String,
        val fromDlc: String,
        val toDlc: String,
    )

    private fun scanUpdatePackages(dlcRoot: Path?): MutableList<DlcUpdatePackage?> {
        val dir = dlcRoot?.resolve("update") ?: return mutableListOf()
        if (!dir.isDirectory()) return mutableListOf()
        val newest = linkedMapOf<PackageKey, Pair<Long, DlcUpdatePackage>>()
        try {
            dir.useDirectoryEntries { paths ->
                for (path in paths) {
                    if (!path.fileName.toString().endsWith(".zip", true) || !path.isRegularFile()) continue
                    val pkg = DlcUpdatePackage.fromZip(path) ?: continue
                    val info = pkg.manifest.version ?: continue
                    if (!isPlatformCompatible(info)) continue
                    val key = PackageKey(versionPlatform(info), sourceBaseVersion(info), targetBaseVersion(info),
                        sourceDlcVersion(info), targetDlcVersion(info))
                    val modified = try {
                        path.getLastModifiedTime().toMillis()
                    } catch (_: IOException) {
                        0L
                    }
                    if (modified >= (newest[key]?.first ?: Long.MIN_VALUE)) newest[key] = modified to pkg
                }
            }
        } catch (_: IOException) {
        }
        return newest.values.mapTo(mutableListOf()) { it.second }
    }

    @OptIn(ExperimentalPathApi::class)
    private fun removeDuplicatePackages(
        updateDir: Path?,
        keepPath: Path?,
        versionInfo: DlcUpdateManifest.VersionInfo?
    ) {
        if (updateDir == null || keepPath == null || versionInfo == null) {
            return
        }
        try {
            updateDir.walk()
                .filter { it != keepPath && it.name.endsWith(".zip", true) }
                .forEach { path ->
                    val info = DlcUpdatePackage.fromZip(path)?.manifest?.version ?: return@forEach
                    if (sameVersion(versionInfo, info)) deleteWithHelperFallback(path)
                }
        } catch (_: IOException) {
        }
    }

    private fun sameVersion(left: DlcUpdateManifest.VersionInfo?, right: DlcUpdateManifest.VersionInfo?): Boolean {
        if (left == null || right == null) {
            return false
        }
        return sourceBaseVersion(left) == sourceBaseVersion(right)
                && targetBaseVersion(left) == targetBaseVersion(right)
                && sourceDlcVersion(left) == sourceDlcVersion(right)
                && targetDlcVersion(left) == targetDlcVersion(right)
                && versionPlatform(left) == versionPlatform(right)
    }

    private fun DlcUpdateVersion.allowsUpdates(packages: List<DlcUpdatePackage?>, ignoreRollback: Boolean): Boolean {
        val marker = rollbackFrom
        return ignoreRollback || marker.isNullOrBlank() || packages.any { pkg ->
            val info = pkg?.manifest?.version ?: return@any false
            rollbackMarkerMatchesSource(marker, sourceBaseVersion(info), sourceDlcVersion(info))
        }
    }

    private fun resolveUpdateChain(
        version: DlcUpdateVersion,
        packages: List<DlcUpdatePackage?>,
        ignoreRollback: Boolean,
    ): MutableList<DlcUpdatePackage?> {
        if (!version.allowsUpdates(packages, ignoreRollback)) return mutableListOf()
        val remaining = packages.filterNotNull().filter { hasVersionTransition(it.manifest.version) }
            .groupByTo(mutableMapOf()) { sourceBaseVersion(it.manifest.version) }
        val order = Comparator<DlcUpdatePackage> { left, right ->
            val a = left.manifest.version
            val b = right.manifest.version
            val base = compareVersion(targetBaseVersion(a), targetBaseVersion(b))
            if (base != 0) base else compareVersion(targetDlcVersion(a), targetDlcVersion(b))
        }
        val chain = mutableListOf<DlcUpdatePackage?>()
        var base = safeVersion(version.base)
        var dlc = safeVersion(version.dlc)
        while (true) {
            val bucket = remaining[base] ?: break
            val chosen = bucket.asSequence().filter {
                val info = it.manifest.version
                !hasExplicitDlc(info) || sourceDlcVersion(info) == dlc
            }.minWithOrNull(order) ?: break
            chain += chosen
            bucket.remove(chosen)
            val info = chosen.manifest.version
            base = targetBaseVersion(info)
            if (hasExplicitDlc(info)) dlc = targetDlcVersion(info)
        }
        return chain
    }

    private data class VersionKey(val base: String, val dlc: String)

    private fun resolveUpdateChainTo(
        version: DlcUpdateVersion?,
        packages: List<DlcUpdatePackage?>?,
        targetBase: String?,
        targetDlc: String?,
        ignoreRollback: Boolean,
    ): MutableList<DlcUpdatePackage?> {
        if (version == null || packages.isNullOrEmpty()) return mutableListOf()
        val target = VersionKey(safeVersion(targetBase), safeVersion(targetDlc))
        val start = VersionKey(safeVersion(version.base), safeVersion(version.dlc))
        if (target.base.isEmpty() || target.dlc.isEmpty() || start == target) return mutableListOf()
        if (!version.allowsUpdates(packages, ignoreRollback)) return mutableListOf()
        val outgoing = packages.asSequence().filterNotNull()
            .filter { hasVersionTransition(it.manifest.version) }
            .groupBy {
                val info = it.manifest.version
                VersionKey(sourceBaseVersion(info), sourceDlcVersion(info))
            }
        val queue = ArrayDeque<VersionKey>()
        val previous = mutableMapOf<VersionKey, Pair<VersionKey, DlcUpdatePackage>>()
        queue.addLast(start)
        while (queue.isNotEmpty()) {
            val from = queue.removeFirst()
            for (pkg in outgoing[from].orEmpty()) {
                val info = pkg.manifest.version
                val next = VersionKey(targetBaseVersion(info), targetDlcVersion(info))
                if (next == start || next in previous) continue
                previous[next] = from to pkg
                if (next == target) {
                    val chain = mutableListOf<DlcUpdatePackage?>()
                    var cursor = target
                    while (cursor != start) {
                        val (parent, step) = previous.getValue(cursor)
                        chain += step
                        cursor = parent
                    }
                    chain.reverse()
                    return chain
                }
                queue.addLast(next)
            }
        }
        return mutableListOf()
    }

    private fun resolveUpdateChainTo(
        version: DlcUpdateVersion?,
        packages: MutableList<DlcUpdatePackage?>?,
        targetBaseOld: String?,
        targetDlcOld: String?,
        targetBaseNew: String?,
        targetDlcNew: String?,
        ignoreRollback: Boolean
    ): MutableList<DlcUpdatePackage?> {
        if (version == null || packages == null || packages.isEmpty()) {
            return mutableListOf<DlcUpdatePackage?>()
        }
        val oldBase: String = safeVersion(targetBaseOld)
        val targetOld: String = safeVersion(targetDlcOld)
        var newBase: String? = optionalVersion(targetBaseNew)
        if (newBase == null) {
            newBase = oldBase
        } else {
            newBase = safeVersion(newBase)
        }
        var targetNew: String? = optionalVersion(targetDlcNew)
        if (targetNew == null) {
            targetNew = targetOld
        } else {
            targetNew = safeVersion(targetNew)
        }
        if (oldBase.isEmpty() || targetOld.isEmpty()) {
            return mutableListOf<DlcUpdatePackage?>()
        }
        var targetPkg: DlcUpdatePackage? = null
        for (pkg in packages) {
            if (pkg == null || pkg.manifest.version == null) {
                continue
            }
            val info = pkg.manifest.version
            if (!hasVersionTransition(info)) {
                continue
            }
            if (oldBase != sourceBaseVersion(info)) {
                continue
            }
            if (targetOld == sourceDlcVersion(info)
                && newBase == targetBaseVersion(info)
                && targetNew == targetDlcVersion(info)
            ) {
                targetPkg = pkg
                break
            }
        }
        if (targetPkg == null) {
            return mutableListOf<DlcUpdatePackage?>()
        }
        val currentBase: String = safeVersion(version.base)
        val currentDlc: String = safeVersion(version.dlc)
        if (currentDlc == targetOld
            && currentBase == oldBase
        ) {
            return mutableListOf(targetPkg)
        }
        val prefix: MutableList<DlcUpdatePackage?> =
            resolveUpdateChainTo(version, packages, oldBase, targetOld, ignoreRollback)
        if (prefix.isEmpty()) {
            return mutableListOf<DlcUpdatePackage?>()
        }
        val chain: MutableList<DlcUpdatePackage?> = ArrayList<DlcUpdatePackage?>(prefix)
        chain.add(targetPkg)
        return chain
    }

    private fun matchesVersion(current: DlcUpdateVersion?, info: DlcUpdateManifest.VersionInfo?): Boolean {
        if (current == null || info == null) {
            return false
        }
        if (!hasVersionTransition(info)) {
            return false
        }
        if (!isPlatformCompatible(info)) {
            return false
        }
        val base: String = safeVersion(current.base)
        val dlc: String = safeVersion(current.dlc)
        return base == sourceBaseVersion(info)
                && (!hasExplicitDlc(info) || dlc == sourceDlcVersion(info))
    }

    private fun findMissingUpdateTargets(manifest: DlcUpdateManifest?, gameDir: Path, hashIndex: DlcUpdateHashIndex): MutableList<String?> {
        if (manifest == null || manifest.fileOps == null) {
            return mutableListOf<String?>()
        }
        val missing: LinkedHashSet<String?> = LinkedHashSet<String?>()
        for (entry in manifest.fileOps!!.modify) {
            val target: Path? = resolveGamePath(gameDir, entry.targetPath)
            if (target == null || !target.exists()) {
                addMissingPath(missing, entry.targetPath)
            }
        }
        for (raw in manifest.fileOps!!.del) {
            if (raw.isBlank()) {
                continue
            }
            if (!DlcPathUtil.hasWildcard(raw) && hashIndex.findDeleteMatches(gameDir, raw, manifest.fileOps!!.deleteHashes[raw]).isEmpty()) {
                addMissingPath(missing, raw)
            }
        }
        for (entry in manifest.fileOps!!.move.entries) {
            val rawFrom = entry.key
            if (rawFrom.isBlank()) {
                continue
            }
            if (DlcPathUtil.findMatches(gameDir, rawFrom).isEmpty()) {
                addMissingPath(missing, rawFrom)
            }
        }
        return ArrayList<String?>(missing)
    }

    private fun addMissingPath(missing: MutableSet<String?>, path: String?) {
        if (path.isNullOrBlank()) {
            return
        }
        missing.add(path)
    }

    private fun applyDeleteOps(ops: DlcUpdateManifest.FileOps?, context: UpdateContext, hashIndex: DlcUpdateHashIndex) {
        if (ops == null) {
            return
        }
        val gameDir = DlcPaths.gameDir()
        for (raw in ops.del) {
            if (raw.isBlank()) {
                continue
            }
            for (target in hashIndex.findDeleteMatches(gameDir, raw, ops.deleteHashes[raw])) {
                DlcUpdateJournal.beforeOperation(target)
                val actualRelative = DlcPathUtil.toGameRelativePath(target)
                backupPath(actualRelative, target, context)
                handleSpecialDelete(target, raw, context)
                deleteRecursive(target)
            }
        }
    }

    private fun applyAddOps(ops: DlcUpdateManifest.FileOps?, context: UpdateContext) {
        if (ops == null) {
            return
        }
        val addedRequiredFiles: MutableList<Path?> = ArrayList<Path?>()
        var hasRemoteAdd = false
        var hasRequiredAdd = false
        for (key in ops.add.keys) {
            val normalized = key.replace('\\', '/')
            if (normalized.startsWith("remote/")) {
                hasRemoteAdd = true
            }
            if (normalized.startsWith("required/")) {
                hasRequiredAdd = true
            }
        }
        for (entry in ops.add.entries) {
            val sourceKey = entry.key
            val add = entry.value
            if (sourceKey.isBlank()) {
                continue
            }
            val source: Path? = resolveStagingPath(context.stagingRoot, sourceKey)
            if (source == null || !source.exists()) {
                continue
            }
            val target: Path? = resolveGamePath(DlcPaths.gameDir(), add.appliedTarget)
            if (target == null) {
                continue
            }
            DlcUpdateJournal.beforeOperation(target)
            val sourceIsDir = add.isSourceDir || source.isDirectory()
            val targetIsDir = add.appliedTarget?.endsWith("/") == true
            if (sourceIsDir) {
                applyAddDirectory(source, target, add.overrideMode, sourceKey, targetIsDir, context)
                if (isRemotePath(target, context.dlcRoot)) {
                    context.addedRemote = true
                }
            } else {
                applyAddFile(source, target, add.overrideMode, sourceKey, targetIsDir, context)
            }
            if (isRequiredPath(target, context.dlcRoot)) {
                addedRequiredFiles.add(target)
            }
        }
        applyImplicitRemoteAndRequired(context, addedRequiredFiles, hasRemoteAdd, hasRequiredAdd)
        if (!addedRequiredFiles.isEmpty()) {
            context.addedRequired = true
        }
    }

    private fun applyMoveOps(ops: DlcUpdateManifest.FileOps?, context: UpdateContext?) {
        if (ops == null || context == null) {
            return
        }
        if (ops.move.isEmpty()) {
            return
        }
        val gameDir: Path = DlcPaths.gameDir()
        for (entry in ops.move.entries) {
            val rawFrom = entry.key
            val rawTo = entry.value
            if (rawFrom.isBlank() || rawTo.isBlank()) {
                continue
            }
            val from: Path? = resolveGamePath(gameDir, rawFrom)
            if (from == null || !from.exists()) {
                continue
            }
            val toIsDirHint = rawTo.endsWith("/")
            var to: Path? = resolveGamePath(gameDir, rawTo)
            if (to == null) {
                continue
            }
            if (toIsDirHint || to.isDirectory()) {
                to = to.resolve(from.fileName.toString())
            }
            DlcUpdateJournal.beforeOperation(from)
            DlcUpdateJournal.beforeOperation(to)
            val destExisted = to.exists()
            backupPath(DlcPathUtil.toGameRelativePath(from), from, context)
            if (destExisted) {
                backupPath(DlcPathUtil.toGameRelativePath(to), to, context)
                deleteRecursive(to)
            } else {
                context.meta.createdPaths.add(DlcPathUtil.toGameRelativePath(to))
            }
            try {
                to.parent?.createDirectories()
                if (moveWithHelperFallback(from, to, true)) {
                    continue
                }
            } catch (ignored: IOException) {
                try {
                    copyRecursive(from, to)
                    deleteRecursive(from)
                } catch (ignored2: Exception) {
                }
            }
        }
    }

    private fun applyAddDirectory(
        source: Path?, target: Path, mode: DlcUpdateManifest.OverrideMode, rawSourceKey: String?,
        targetIsDir: Boolean, context: UpdateContext
    ) {
        var targetIsDir = targetIsDir
        if (!targetIsDir && !target.isDirectory()) {
            targetIsDir = true
        }
        if (!targetIsDir) {
            return
        }
        if (target.exists()) {
            when (mode) {
                DlcUpdateManifest.OverrideMode.NONE -> {
                    return
                }

                DlcUpdateManifest.OverrideMode.ALL -> {
                    backupPath(DlcPathUtil.toGameRelativePath(target), target, context)
                    syncDirectory(source, target)
                    return
                }

                DlcUpdateManifest.OverrideMode.FALSE -> {
                    copyDirectory(source, target, false)
                    return
                }

                DlcUpdateManifest.OverrideMode.TRUE -> {
                    backupPath(DlcPathUtil.toGameRelativePath(target), target, context)
                    copyDirectory(source, target, true)
                    return
                }
            }
        } else {
            context.meta.createdPaths.add(DlcPathUtil.toGameRelativePath(target))
            copyRecursive(source, target)
        }
    }

    private fun applyAddFile(
        source: Path,
        target: Path,
        mode: DlcUpdateManifest.OverrideMode?,
        rawSourceKey: String?,
        targetIsDir: Boolean,
        context: UpdateContext
    ) {
        val actualTarget = if (targetIsDir || target.isDirectory()) target.resolve(source.fileName) else target
        if (actualTarget.exists()) {
            if (mode == DlcUpdateManifest.OverrideMode.FALSE || mode == DlcUpdateManifest.OverrideMode.NONE) {
                return
            }
            backupPath(DlcPathUtil.toGameRelativePath(actualTarget), actualTarget, context)
        } else {
            context.meta.createdPaths.add(DlcPathUtil.toGameRelativePath(actualTarget))
        }
        try {
            actualTarget.parent?.createDirectories()
            if (!copyWithHelperFallback(source, actualTarget, true)) {
                return
            }
            if (isNoticePath(actualTarget, context.dlcRoot)) {
                resetNoticeNeverShow(context.dlcRoot)
            }
            if (isRemotePath(actualTarget, context.dlcRoot)) {
                context.addedRemote = true
            }
        } catch (ignored: IOException) {
        }
    }

    private fun applyModifyOps(ops: DlcUpdateManifest.FileOps?, context: UpdateContext, forceMissing: Boolean) {
        if (ops == null) {
            return
        }
        for (entry in ops.modify) {
            val target: Path? = resolveGamePath(DlcPaths.gameDir(), entry.targetPath)
            if (target == null || !target.exists()) {
                if (forceMissing) {
                    continue
                }
                throw IllegalStateException("Missing modify target")
            }
            DlcUpdateJournal.beforeOperation(target)
            backupPath(entry.targetPath, target, context)
            val content: String? = readString(target)
            if (content == null) {
                continue
            }
            val find = entry.normalizedFind
            if (find == null || find.isEmpty()) {
                continue
            }
            val replaced: String? = replaceOccurrences(content, find, entry.replace!!, entry.which)
            if (content != replaced) {
                writeString(target, replaced)
            }
            if (isNoticePath(target, context.dlcRoot)) {
                resetNoticeNeverShow(context.dlcRoot)
            }
        }
    }

    @Throws(IOException::class, InterruptedException::class)
    private fun applyUpdateOps(ops: DlcUpdateManifest.UpdateOps?, context: UpdateContext?) {
        if (ops == null || context == null || context.dlcRoot == null) {
            return
        }
        if (ops.remote.isNotEmpty()) {
            applyRemoteUpdateOps(ops.remote, context)
        }
        if (ops.required.isNotEmpty()) {
            applyRequiredUpdateOps(ops.required, context)
        }
        if (ops.info.isNotEmpty()) {
            applyInfoUpdateOps(ops.info, context)
        }
        if (ops.preset.isNotEmpty()) {
            applyPresetUpdateOps(ops.preset, context)
        }
    }

    private fun applyInfoUpdateOps(
        updates: MutableMap<String, DlcUpdateManifest.UpdateEntry>,
        context: UpdateContext
    ) {
        val infoByIdentifier: MutableMap<String?, Path?> = loadInfoConfigPathByIdentifier(context.dlcRoot)
        if (infoByIdentifier.isEmpty()) {
            return
        }
        for (update in updates.entries) {
            val identifier = update.key
            if (identifier.isBlank()) {
                continue
            }
            val infoPath = infoByIdentifier.get(identifier)
            if (infoPath == null || !infoPath.exists()) {
                continue
            }
            val updateEntry = update.value
            backupPath(DlcPathUtil.toGameRelativePath(infoPath), infoPath, context)
            updateInfoConfigFields(infoPath, updateEntry)
        }
    }

    private fun applyPresetUpdateOps(
        updates: MutableMap<String, DlcUpdateManifest.UpdateEntry>,
        context: UpdateContext
    ) {
        val presetById = loadPresetConfigPathById(context.dlcRoot)
        if (presetById.isEmpty()) {
            return
        }
        for (update in updates.entries) {
            val presetId = update.key
            if (presetId.isBlank()) {
                continue
            }
            val presetPath: Path? = findPresetConfigPath(presetById, presetId)
            if (presetPath == null || !presetPath.exists()) {
                continue
            }
            val updateEntry = update.value
            backupPath(DlcPathUtil.toGameRelativePath(presetPath), presetPath, context)
            updatePresetConfigFields(presetPath, updateEntry)
        }
    }

    @Throws(IOException::class, InterruptedException::class)
    private fun applyRemoteUpdateOps(
        updates: MutableMap<String, DlcUpdateManifest.UpdateEntry>,
        context: UpdateContext
    ) {
        val entries: MutableMap<String?, DlcRemoteEntry?> = loadRemoteEntries(context.dlcRoot)
        if (entries.isEmpty()) {
            return
        }
        for (update in updates.entries) {
            val identifier = update.key
            if (identifier.isBlank()) {
                continue
            }
            var entry = entries.get(identifier)
            if (entry == null) {
                continue
            }
            val shouldRedownload = hasDownloadSourceChanges(entry, update.value)
            if (shouldRedownload) {
                context.addedRemote = true
            }
            val wasEnabled = isRemoteEnabled(entry)
            if (shouldRedownload && wasEnabled) prepareRemoteUpdateBackups(entry, context)
            val oldTarget: Path? = entry.getTargetPath()
            val oldHistoryKey = oldTarget?.let { DlcResourceHistory.key(buildConfigKey(entry.dlcRoot, it, entry.type) ?: "", "dlc") }
            if (shouldRedownload && wasEnabled && oldTarget != null) {
                uninstallDlcPath(oldTarget, context.dlcRoot, context)
            }
            if (shouldRedownload && oldTarget != null && oldTarget.exists()) {
                if (oldTarget.toAbsolutePath().normalize().startsWith(entry.dlcRoot!!.toAbsolutePath().normalize().resolve("downloaded/DLCs"))) backupAndDelete(oldTarget, context)
                else backupPath(DlcPathUtil.toGameRelativePath(oldTarget), oldTarget, context)
            }
            val updateEntry = update.value
            val configPath: Path? = entry.configPath
            if (configPath != null && configPath.exists()) {
                backupPath(DlcPathUtil.toGameRelativePath(configPath), configPath, context)
                updateDownloadConfig(configPath, updateEntry)
                entry = DlcRemoteLoader.loadSingle(configPath, context.dlcRoot)
                if (entry == null) {
                    continue
                }
            }
            if (!shouldRedownload) {
                continue
            }
            val downloaded = context.downloadWithRetry(entry.resolver(), entry::resolveTargetPath)
            if (downloaded.fileName.isNotBlank()) {
                updateRemoteFileName(configPath, downloaded.fileName)
            }
            if (wasEnabled) {
                if (oldHistoryKey != null) {
                    val newHistoryKey = DlcResourceHistory.key(buildConfigKey(entry.dlcRoot, downloaded.path, entry.type) ?: "", "dlc")
                    DlcResourceHistory.rekey(entry.dlcRoot!!, "dlc", oldHistoryKey, newHistoryKey)
                    context.resourceRekeys[oldHistoryKey] = newHistoryKey
                }
                val applied: MutableList<Path?> = applyRemoteTargets(entry, downloaded.path, context)
                updateConfigState(entry, downloaded.path, applied, context)
            }
        }
    }

    @Throws(IOException::class, InterruptedException::class)
    private fun applyRequiredUpdateOps(
        updates: MutableMap<String, DlcUpdateManifest.UpdateEntry>,
        context: UpdateContext
    ) {
        val entries: MutableMap<String?, DlcRequiredEntry?> = loadRequiredEntries(context.dlcRoot)
        val infoByIdentifier: MutableMap<String?, Path?> = loadInfoConfigPathByIdentifier(context.dlcRoot)
        if (entries.isEmpty()) {
            return
        }
        for (update in updates.entries) {
            val identifier = update.key
            if (identifier.isBlank()) {
                continue
            }
            var entry = entries.get(identifier)
            if (entry == null) {
                continue
            }
            val infoPath = infoByIdentifier.get(identifier)
            val shouldRedownload = hasDownloadSourceChanges(entry, update.value)
            val oldFileName: String? = resolveRequiredFileName(entry, context.dlcRoot)
            val appliedTargets: MutableList<AppliedTarget> = collectExistingRequiredTargets(entry, oldFileName)
            val wasApplied = !appliedTargets.isEmpty()
            if (shouldRedownload && oldFileName != null) {
                val oldDownload = entry.resolveDownloadPath(oldFileName)
                if (oldDownload != null && oldDownload.exists()) {
                    backupAndDelete(oldDownload, context)
                }
            }
            val updateEntry = update.value
            val configPath = entry.configPath
            if (configPath != null && configPath.exists()) {
                backupPath(DlcPathUtil.toGameRelativePath(configPath), configPath, context)
                updateDownloadConfig(configPath, updateEntry)
                syncInfoConfigFields(infoPath, updateEntry, context)
                entry = DlcRequiredLoader.loadSingle(configPath, context.dlcRoot)
                if (entry == null) {
                    continue
                }
            }
            if (!shouldRedownload) {
                continue
            }
            val downloaded = context.downloadWithRetry(entry.resolver(), entry::resolveDownloadPath) { target ->
                DlcResourceHistory.downloaded(requireNotNull(entry.dlcRoot), entry.historyKey, entry.getIdentifier(), entry.configPath, target)
            }
            if (downloaded.fileName.isNotBlank()) {
                updateRequiredFileName(configPath, downloaded.fileName)
                rewriteInfoFileWithNewFileName(infoPath, downloaded.fileName, context)
            }
            if (wasApplied) {
                applyRequiredTargets(entry, oldFileName, downloaded.path, downloaded.fileName, appliedTargets, context)
            }
        }
    }

    private fun hasDownloadSourceChanges(entry: DlcDownloadSource?, update: DlcUpdateManifest.UpdateEntry?): Boolean {
        if (entry == null || update == null) return false
        fun String?.normalized() = this?.trim { it <= ' ' }
        fun List<String?>.normalized() = mapNotNull { it.normalized()?.takeIf(String::isNotEmpty) }
        if (update.curseforge?.normalized()?.let { it != entry.curseforgeFileId.normalized() } == true) return true
        if (update.modrinth?.normalized()?.let { it != entry.modrinthVersionId.normalized() } == true) return true
        val fields = update.fields
        return "download.directUrl" in fields && readStringArray(fields["download.directUrl"]).normalized() != entry.directUrls.normalized()
    }

    private fun readStringArray(element: DcValue?): MutableList<String?> {
        val values: MutableList<String?> = ArrayList<String?>()
        if (element == null || element.isNull) {
            return values
        }
        if (element.isScalar) {
            values.add(element.asString())
            return values
        }
        if (element is DcArray) {
            for (child in element) {
                if (child != null && !child.isNull && child.isScalar) {
                    values.add(child.asString())
                }
            }
        }
        return values
    }

    private fun loadRemoteEntries(dlcRoot: Path?): MutableMap<String?, DlcRemoteEntry?> {
        val map: MutableMap<String?, DlcRemoteEntry?> = HashMap<String?, DlcRemoteEntry?>()
        for (entry in DlcRemoteLoader.load(dlcRoot)) {
            val id: String? = entry.dlcIdentifier
            if (id != null && !id.isBlank()) {
                map.put(id, entry)
            }
        }
        return map
    }

    private fun loadRequiredEntries(dlcRoot: Path?): MutableMap<String?, DlcRequiredEntry?> {
        val map: MutableMap<String?, DlcRequiredEntry?> = HashMap<String?, DlcRequiredEntry?>()
        val requiredDir = if (dlcRoot == null) null else dlcRoot.resolve("required")
        if (requiredDir == null || !requiredDir.isDirectory()) {
            return map
        }
        try {
            requiredDir.useDirectoryEntries { stream ->
                for (path in stream) {
                    if (path.fileName == null) {
                        continue
                    }
                    val fileName = path.name
                    if (!DlcDcFormatUtil.isDcName(fileName)) {
                        continue
                    }
                    if (isNoticeConfig(fileName)) {
                        continue
                    }
                    val entry = DlcRequiredLoader.loadSingle(path, dlcRoot)
                    if (entry == null) {
                        continue
                    }
                    val id = entry.getIdentifier()
                    if (!id.isBlank()) {
                        map.put(id, entry)
                    }
                }
            }
        } catch (ignored: IOException) {
        }
        return map
    }

    private fun remoteItem(entry: DlcRemoteEntry?, source: Path?): DlcItem? {
        if (entry == null || source == null) return null
        val type = entry.type ?: DlcType.UNKNOWN
        val identifier = entry.dlcIdentifier?.takeIf { it.isNotBlank() } ?: source.fileName.toString()
        val item = DlcItem(buildConfigKey(entry.dlcRoot, source, type), identifier, identifier, type, source, entry.appliedTargetRaw, false, null, null, emptyList(), emptyList(), true, false, entry.isConfigType, false)
        item.setDlcRoot(entry.dlcRoot!!)
        item.setMatchMode(entry.matchMode)
        return item
    }

    @Throws(IOException::class)
    private fun prepareRemoteUpdateBackups(entry: DlcRemoteEntry, context: UpdateContext) {
        val item = remoteItem(entry, entry.getTargetPath()) ?: return
        val key = DlcResourceHistory.key(item.getId() ?: "", "dlc")
        for (target in DlcItemFiles.installed(item)) {
            DlcResourceHistory.prepare(item.getDlcRoot(), "dlc", key, item.getIdentifier(), null, item.getSourcePath()!!, target, true, item.getMatchMode())
            backupAndDelete(target, context)
        }
    }

    private fun isRemoteEnabled(entry: DlcRemoteEntry?): Boolean {
        val item = remoteItem(entry, entry?.getTargetPath()) ?: return false
        return try { DlcItemFiles.installed(item).isNotEmpty() }
        catch (_: IOException) { false }
    }

    private fun isRequiredApplied(entry: DlcRequiredEntry?, dlcRoot: Path?): Boolean {
        if (entry == null || dlcRoot == null) return false
        return try { com.cozooo.dlc_manager.client.required.DlcRequiredInstaller.isInstalled(entry) } catch (exception: IOException) { false }
    }

    private fun collectExistingRequiredTargets(
        entry: DlcRequiredEntry?,
        fileName: String?
    ): MutableList<AppliedTarget> {
        if (entry == null) return mutableListOf()
        try {
            val result = mutableListOf<AppliedTarget>()
            for (path in com.cozooo.dlc_manager.client.required.DlcRequiredInstaller.paths(entry)) if (path.exists()) {
                val directory = !entry.shouldUnzip(fileName) && !entry.resolveAppliedTargets().contains(path)
                result.add(AppliedTarget(if (directory) path.parent else path, directory))
            }
            return result
        } catch (exception: IOException) { throw java.io.UncheckedIOException("Required resource target resolution failed", exception) }
    }

    private fun updateDownloadConfig(configPath: Path?, update: DlcUpdateManifest.UpdateEntry?) {
        if (configPath == null || update == null) return
        val obj = readDc(configPath) ?: return
        if (!update.curseforge.isNullOrBlank()) obj.put("curseforge_fileid", update.curseforge)
        if (!update.modrinth.isNullOrBlank()) obj.put("modrinth_versionid", update.modrinth)
        applyEntryFieldUpdates(obj, update, FieldUpdateMode.NORMAL)
        writeDc(configPath, obj)
    }

    private fun syncInfoConfigFields(infoPath: Path?, update: DlcUpdateManifest.UpdateEntry?, context: UpdateContext?) {
        if (infoPath == null || update == null || !infoPath.exists()) {
            return
        }
        val info = readDc(infoPath) ?: return
        if (applyEntryFieldUpdates(info, update, FieldUpdateMode.INFO_ALLOWED)) {
            backupPath(DlcPathUtil.toGameRelativePath(infoPath), infoPath, context)
            writeDc(infoPath, info)
        }
    }

    private fun updateInfoConfigFields(infoPath: Path?, update: DlcUpdateManifest.UpdateEntry?) {
        if (infoPath == null || update == null || !infoPath.exists()) {
            return
        }
        val info = readDc(infoPath) ?: return
        if (applyEntryFieldUpdates(info, update, FieldUpdateMode.NORMAL)) {
            writeDc(infoPath, info)
        }
    }

    private fun updatePresetConfigFields(presetPath: Path?, update: DlcUpdateManifest.UpdateEntry?) {
        if (presetPath == null || update == null || !presetPath.exists()) {
            return
        }
        val preset = readDc(presetPath) ?: return
        if (applyEntryFieldUpdates(preset, update, FieldUpdateMode.NORMAL)) {
            writeDc(presetPath, preset)
        }
    }

    private fun applyEntryFieldUpdates(
        obj: DcObject?,
        update: DlcUpdateManifest.UpdateEntry?,
        mode: FieldUpdateMode?
    ): Boolean {
        if (obj == null || update == null || update.fields.isEmpty()) {
            return false
        }
        var changed = false
        for (field in update.fields.entries) {
            val path = field.key
            val value = field.value
            if (path.isBlank()) {
                continue
            }
            if (applyStructuredFieldPath(obj, path, value, if (mode == null) FieldUpdateMode.NORMAL else mode)) {
                changed = true
            }
        }
        return changed
    }

    private val INFO_ALLOWED_TABLES = mutableSetOf<String?>(
        "basic", "displayname", "tip", "alarm", "dependencies", "conflicts"
    )
    private val INFO_ALLOWED_BASIC_KEYS = mutableSetOf<String?>(
        "identifier",
        "source",
        "type",
        "target",
        "RedirectUrl",
        "hidden",
        "AllowEnableByAll",
        "dependencies",
        "conflicts",
        "alarm"
    )

    private fun applyStructuredFieldPath(
        root: DcObject?,
        dottedPath: String?,
        value: DcValue?,
        mode: FieldUpdateMode?
    ): Boolean {
        if (root == null || dottedPath == null || dottedPath.isBlank()) {
            return false
        }
        val parts: Array<String?> =
            dottedPath.split("\\.".toRegex()).dropLastWhile { it.isEmpty() }.toTypedArray()
        if (parts.size < 2) {
            return false
        }
        val table = parts[0]!!.trim { it <= ' ' }.lowercase()
        if (table.isBlank()) {
            return false
        }
        if (mode == FieldUpdateMode.INFO_ALLOWED && !INFO_ALLOWED_TABLES.contains(table)) {
            return false
        }
        val keyPath = parts.copyOfRange(1, parts.size)
        if ("basic" == table || "download" == table) {
            if (mode == FieldUpdateMode.INFO_ALLOWED && "download" == table) {
                return false
            }
            var key = keyPath.joinToString(".").trim { it <= ' ' }
            if (key.isBlank()) {
                return false
            }
            if ("basic" == table) {
                key = normalizeBasicFieldKey(key)
            }
            if (mode == FieldUpdateMode.INFO_ALLOWED && !INFO_ALLOWED_BASIC_KEYS.contains(key)) {
                return false
            }
            upsertCaseInsensitive(root, key, safeCopy(value))
            return true
        }
        val containerKey = when (table) {
            "displayname" -> "DisplayName"
            "tip" -> "tip"
            "dependencies" -> "dependencies"
            "conflicts" -> "conflicts"
            else -> null
        }
        if (containerKey == null) {
            return false
        }
        val containerElement = DlcDcConfigIO.getIgnoreCase(root, containerKey)
        val container: DcObject = if (containerElement is DcObject) {
            containerElement
        } else {
            DcObject().also { upsertCaseInsensitive(root, containerKey, it) }
        }
        if (keyPath.size == 0) {
            return false
        }
        setNestedPath(container, keyPath, safeCopy(value))
        return true
    }

    private fun normalizeBasicFieldKey(key: String?): String {
        if (key == null) {
            return ""
        }
        if ("conflict".equals(key, ignoreCase = true)) {
            return "conflicts"
        }
        if ("dependency".equals(key, ignoreCase = true)) {
            return "dependencies"
        }
        if ("redirecturl".equals(key, ignoreCase = true)) {
            return "RedirectUrl"
        }
        return key
    }

    private fun findExistingKeyIgnoreCase(obj: DcObject?, key: String?): String? {
        if (obj == null || key == null) {
            return null
        }
        if (obj.has(key)) {
            return key
        }
        for (candidate in obj.keySet()) {
            if (candidate != null && candidate.equals(key, ignoreCase = true)) {
                return candidate
            }
        }
        return null
    }

    private fun upsertCaseInsensitive(obj: DcObject?, key: String?, value: DcValue?) {
        if (obj == null || key == null || key.isBlank()) {
            return
        }
        val existing: String? = findExistingKeyIgnoreCase(obj, key)
        val stored = value ?: DcNull.INSTANCE
        if (existing != null) {
            obj.put(existing, stored)
        } else {
            obj.put(key, stored)
        }
    }

    private fun setNestedPath(root: DcObject?, path: Array<String?>?, value: DcValue?) {
        if (root == null || path == null || path.size == 0) {
            return
        }
        var current: DcObject? = root
        for (i in path.indices) {
            val raw = path[i]
            val key = if (raw == null) "" else raw.trim { it <= ' ' }
            if (key.isBlank()) {
                return
            }
            if (i == path.size - 1) {
                upsertCaseInsensitive(current, key, value)
                return
            }
            val child = DlcDcConfigIO.getIgnoreCase(current, key)
            val next: DcObject = if (child is DcObject) {
                child
            } else {
                DcObject().also { upsertCaseInsensitive(current, key, it) }
            }
            current = next
        }
    }

    private fun safeCopy(value: DcValue?): DcValue {
        if (value == null || value.isNull) {
            return DcNull.INSTANCE
        }
        return value.deepCopy()
    }

    @OptIn(ExperimentalPathApi::class)
    private fun loadInfoConfigPathByIdentifier(dlcRoot: Path?): MutableMap<String?, Path?> {
        val map: MutableMap<String?, Path?> = HashMap<String?, Path?>()
        if (dlcRoot == null) {
            return map
        }
        val infoDir = dlcRoot.resolve("info")
        if (!infoDir.isDirectory()) {
            return map
        }
        try {
            infoDir.walk()
                .filter { path -> path.isRegularFile() }
                .forEach { path ->
                    if (path.fileName == null) {
                        return@forEach
                    }
                    val fileName = path.name
                        if (!DlcDcFormatUtil.isDcName(fileName)) {
                            return@forEach
                        }
                        val baseName: String = DlcDcFormatUtil.stripConfigExtension(fileName)
                        if ("version".equals(baseName, ignoreCase = true) || "notice".equals(
                                baseName,
                                ignoreCase = true
                            )
                        ) {
                            return@forEach
                        }
                        val obj = readDc(path)
                        if (obj == null) {
                            return@forEach
                        }
                        val identifier: String? = DlcDcConfigIO.getStringIgnoreCase(obj, "identifier")
                        if (identifier == null || identifier.isBlank()) {
                            return@forEach
                        }
                        map.putIfAbsent(identifier, path)
                    }
        } catch (ignored: IOException) {
        }
        return map
    }

    private fun loadPresetConfigPathById(dlcRoot: Path?): Map<String, Path> = buildMap {
        if (dlcRoot == null) return@buildMap
        for (entry in DlcPresetLoader.loadAll(listOf(dlcRoot))) {
            val path = entry.sourcePath ?: continue
            entry.id?.takeIf(String::isNotBlank)?.let { putIfAbsent(it, path) }
            entry.fileName?.takeIf(String::isNotBlank)?.let { putIfAbsent(it, path) }
        }
    }

    private fun findPresetConfigPath(presetById: Map<String, Path>, key: String?): Path? {
        if (key.isNullOrBlank()) return null
        return presetById[key] ?: presetById.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value
    }

    private fun updateRemoteFileName(configPath: Path?, fileName: String?) {
        if (configPath == null || fileName == null || fileName.isBlank()) {
            return
        }
        val obj = readDc(configPath)
        if (obj == null) {
            return
        }
        obj.put("source", fileName)
        writeDc(configPath, obj)
        val dlcRoot: Path? = dlcRoot
        if (dlcRoot != null) {
            DlcRemoteLoader.loadSingle(configPath, dlcRoot)
        }
    }

    private fun updateRequiredFileName(configPath: Path?, fileName: String?) {
        if (configPath == null || fileName == null || fileName.isBlank()) {
            return
        }
        val obj = readDc(configPath)
        if (obj == null) {
            return
        }
        obj.put("source", fileName)
        writeDc(configPath, obj)
        val dlcRoot: Path? = dlcRoot
        if (dlcRoot != null) {
            DlcRequiredLoader.loadSingle(configPath, dlcRoot)
        }
    }

    private fun rewriteInfoFileWithNewFileName(infoPath: Path?, fileName: String?, context: UpdateContext?) {
        if (infoPath == null || fileName == null || fileName.isBlank() || !infoPath.exists()) {
            return
        }
        val info = readDc(infoPath)
        if (info == null) {
            return
        }
        upsertCaseInsensitive(info, "source", DcString.of(fileName))
        val infoDir = infoPath.parent
        if (infoDir == null) {
            backupPath(DlcPathUtil.toGameRelativePath(infoPath), infoPath, context)
            writeDc(infoPath, info)
            return
        }
        val targetPath: Path? = DlcDcFormatUtil.resolveConfigPath(infoDir, fileName)
        if (targetPath == null) {
            backupPath(DlcPathUtil.toGameRelativePath(infoPath), infoPath, context)
            writeDc(infoPath, info)
            return
        }
        backupPath(DlcPathUtil.toGameRelativePath(infoPath), infoPath, context)
        if (targetPath.normalize() != infoPath.normalize() && targetPath.exists()) {
            backupPath(DlcPathUtil.toGameRelativePath(targetPath), targetPath, context)
            check(deleteWithHelperFallback(targetPath)) { latestFailureMessage("Failed to replace info file: " + targetPath)!! }
        }
        if (targetPath.normalize() != infoPath.normalize()) {
            check(deleteWithHelperFallback(infoPath)) { latestFailureMessage("Failed to remove old info file: " + infoPath)!! }
        }
        writeDc(targetPath, info)
    }

    private fun readDc(path: Path?): DcObject? {
        return DlcDcConfigIO.read(path, layoutForPath(path))
    }

    private fun writeDc(path: Path?, obj: DcObject?) {
        if (path == null || obj == null) {
            return
        }
        DlcUpdateJournal.beforeWrite(path)
        if (DlcDcConfigIO.write(path, obj, layoutForPath(path))) {
            return
        }
        val target: Path = DlcDcFormatUtil.toDcPath(path) ?: path
        val serialized: String = serializeDcForPath(target, obj)
        check(!DlcUpdateJournal.isActive()) { "Pending update file operation failed: $target" }
        val result = DlcFileOpsHelperClient.scheduleWriteText(target, serialized)
        if (result.ok) {
            markHelperScheduled()
            if (target != path) {
                deleteWithHelperFallback(path)
            }
            return
        }
        recordFileOpFailure(CURRENT_UPDATE_CONTEXT.get(), result.message, target, "write")
    }

    private fun layoutForPath(path: Path?): DlcDcConfigIO.Layout {
        if (path == null) {
            return DlcDcConfigIO.Layout.GENERIC
        }
        val normalized = path.toString().replace('\\', '/').lowercase()
        if (normalized.contains("/remote/")
            || normalized.contains("/required/")
            || normalized.contains("/info/")
            || normalized.contains("/preset/")
        ) {
            return DlcDcConfigIO.Layout.DLC_STRUCTURED
        }
        return DlcDcConfigIO.Layout.GENERIC
    }

    private fun UpdateContext.downloadWithRetry(
        resolver: DlcDownloadCandidate.Resolver,
        destination: (String) -> Path?,
        onDownloaded: (Path) -> Unit = {},
    ): DownloadedFile {
        val attempts = DlcConfig.getMaxRetryCount().coerceAtLeast(1)
        var lastError: IOException? = null
        while (true) {
            val candidates = resolver.next()
            if (candidates.isEmpty()) break
            for (candidate in candidates) {
                repeat(attempts) {
                    try {
                        val file = downloadCandidate(candidate, destination)
                        onDownloaded(file.path)
                        val created = DlcPathUtil.toGameRelativePath(file.path)
                        if (created.isNotBlank() && created !in meta.createdPaths) meta.createdPaths.add(created)
                        return file
                    } catch (error: IOException) {
                        lastError = error
                    }
                }
            }
        }
        throw lastError ?: resolver.lastError() ?: IOException("missing download url")
    }

    private fun UpdateContext.downloadCandidate(
        candidate: DlcDownloadCandidate,
        destination: (String) -> Path?,
    ): DownloadedFile {
        val name = candidate.fileNameOverride?.takeIf(DlcDownloadUtil::isLikelyFileName)
            ?: DlcDownloadUtil.extractFileNameFromUrl(candidate.url)?.takeIf(DlcDownloadUtil::isLikelyFileName)
            ?: fetchHeaderFileName(candidate.url)?.takeIf(DlcDownloadUtil::isLikelyFileName)
            ?: throw IOException("invalid file name")
        val fileName = sanitizeFileName(name) ?: throw IOException("invalid target path")
        progress?.onProgress("Downloading $fileName...", 0f)
        val target = destination(fileName) ?: throw IOException("invalid target path")
        val parent = target.parent ?: throw IOException("invalid target path")
        parent.createDirectories()
        val tempFile = target.resolveSibling("$fileName.part")
        deleteWithHelperFallback(tempFile)
        val displayName = tempFile.fileName.toString()
        val downloaded = DlcDownloadService.download(
            candidate.url, parent, displayName,
            DlcDownloadService.ProgressListener { done, total ->
                val fraction = if (total > 0) (done / total.toFloat()).coerceIn(0f, 1f) else -1f
                progress?.onProgress("Downloading $displayName...", fraction)
            },
            null,
        )
        if (downloaded != tempFile && !moveWithHelperFallback(downloaded, tempFile, true)) {
            throw IOException(latestFailureMessage("failed to finalize downloaded file"))
        }
        if (!moveWithHelperFallback(tempFile, target, true)) {
            throw IOException(latestFailureMessage("failed to move downloaded file"))
        }
        return DownloadedFile(target, fileName)
    }

    private fun fetchHeaderFileName(url: String): String? = try {
        val connection = URI.create(url).toURL().openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = true
            connection.requestMethod = "HEAD"
            connection.connectTimeout = DlcConfig.getConnectTimeoutMs()
            connection.readTimeout = DlcConfig.getTaskTimeoutMs()
            connection.setRequestProperty("User-Agent", "DLC-Manager")
            connection.connect()
            DlcDownloadHeaderUtil.extractFileNameFromHeaders(connection)
        } finally {
            connection.disconnect()
        }
    } catch (_: Exception) {
        null
    }

    private fun applyRemoteTargets(entry: DlcRemoteEntry?, source: Path?, context: UpdateContext?): MutableList<Path?> {
        val targets = ArrayList<Path?>()
        val item = remoteItem(entry, source) ?: return targets
        val key = DlcResourceHistory.key(item.getId() ?: "", "dlc")
        try {
            for (pair in DlcItemFiles.expected(item)) {
                val target = pair.target()
                backupOrCreate(target, context)
                val replace = !DlcFileMatch.matches(pair.source(), target, "hash")
                DlcResourceHistory.prepare(item.getDlcRoot(), "dlc", key, item.getIdentifier(), null, pair.source(), target, replace, item.getMatchMode())
                if (replace && !copyWithHelperFallback(pair.source(), target, true)) return targets
                targets.add(target)
            }
            if (targets.isNotEmpty()) DlcResourceHistory.complete(item.getDlcRoot(), "dlc", key)
        } catch (exception: IOException) { throw java.io.UncheckedIOException("Remote update installation failed", exception) }
        return targets
    }

    private fun applyRequiredTargets(
        entry: DlcRequiredEntry,
        oldFileName: String?,
        source: Path?,
        fileName: String?,
        targets: MutableList<AppliedTarget>?,
        context: UpdateContext?
    ) {
        if (source == null || fileName.isNullOrBlank() || targets.isNullOrEmpty()) return
        entry.resolvedFileName = fileName
        if (entry.shouldUnzip(fileName)) {
            val currentPaths = com.cozooo.dlc_manager.client.required.DlcRequiredInstaller.paths(entry).toSet()
            for (previous in targets) if (previous.path != null && !currentPaths.contains(previous.path) && previous.path.isRegularFile()) backupAndDelete(previous.path, context)
            com.cozooo.dlc_manager.client.required.DlcRequiredInstaller.install(entry) { target -> backupOrCreate(target, context) }
            return
        }
        for (applied in targets) {
            val appliedPath = applied.path ?: continue
            val target = if (applied.directory) appliedPath.resolve(fileName) else appliedPath
            val oldTarget = if (applied.directory && oldFileName != null) appliedPath.resolve(oldFileName) else appliedPath
            if (oldTarget != target && oldTarget.exists()) {
                DlcResourceHistory.prepare(entry.dlcRoot!!, "required", entry.historyKey, entry.getIdentifier(), entry.configPath, source, oldTarget, true, entry.matchMode)
                backupAndDelete(oldTarget, context)
            }
            backupOrCreate(target, context)
            val replace = !DlcFileMatch.matches(source, target, "hash")
            DlcResourceHistory.prepare(entry.dlcRoot!!, "required", entry.historyKey, entry.getIdentifier(), entry.configPath, source, target, replace, entry.matchMode)
            if (replace && !copyWithHelperFallback(source, target, true)) throw IOException(latestFailureMessage("required update installation failed"))
        }
        DlcResourceHistory.complete(entry.dlcRoot!!, "required", entry.historyKey)
    }

    private fun backupOrCreate(target: Path?, context: UpdateContext?) {
        if (target == null || context == null) {
            return
        }
        if (target.exists()) {
            backupPath(DlcPathUtil.toGameRelativePath(target), target, context)
        } else {
            context.meta.createdPaths.add(DlcPathUtil.toGameRelativePath(target))
        }
    }

    private fun updateConfigState(
        entry: DlcRemoteEntry?,
        source: Path?,
        applied: MutableList<Path?>?,
        context: UpdateContext?
    ) {
        if (entry == null || source == null || applied == null) {
            return
        }
        val type = entry.type ?: DlcType.UNKNOWN
        val key: String? = buildConfigKey(entry.dlcRoot, source, type)
        if (key == null || key.isBlank()) {
            return
        }
        var state = DlcStateConfig.getState(key)
        if (state == null) {
            state = DlcState()
        }
        state.root = DlcPathUtil.toGameRelativePath(entry.dlcRoot)
        state.mode = entry.matchMode
        state.enabled = true
        state.appliedTargets = applied.mapNotNull(DlcPathUtil::toGameRelativePath)
        DlcStateConfig.setState(key, state)
        DlcStateConfig.save()
    }

    private fun buildConfigKey(dlcRoot: Path?, source: Path?, type: DlcType?): String? {
        if (dlcRoot == null || source == null || type == null) {
            return null
        }
        val rootId: String = DlcPathUtil.toGameRelativePath(dlcRoot).replace('\\', '/')
        val relative = dlcRoot.relativize(source).toString().replace('\\', '/').removePrefix("downloaded/DLCs/")
        return type.name.lowercase() + ":" + rootId + "|" + relative
    }

    private fun sanitizeFileName(name: String?): String? {
        if (name == null) {
            return null
        }
        val cleaned = DlcDownloadUtil.stripQuery(name)
        if (cleaned == null) {
            return null
        }
        return cleaned.replace("[\\\\/:*?\"<>|]".toRegex(), "_")
    }

    private fun applyImplicitRemoteAndRequired(
        context: UpdateContext,
        addedRequiredFiles: MutableList<Path?>,
        hasRemoteAdd: Boolean,
        hasRequiredAdd: Boolean
    ) {
        if (context.stagingRoot == null || context.dlcRoot == null) {
            return
        }
        val remoteDir: Path = context.stagingRoot.resolve("remote")
        if (!hasRemoteAdd && remoteDir.isDirectory()) {
            val target: Path = context.dlcRoot.resolve("remote")
            if (target.exists()) {
                backupPath(DlcPathUtil.toGameRelativePath(target), target, context)
            } else {
                context.meta.createdPaths.add(DlcPathUtil.toGameRelativePath(target))
            }
            copyDirectory(remoteDir, target, true)
            context.addedRemote = true
        }
        val requiredDir: Path = context.stagingRoot.resolve("required")
        if (!hasRequiredAdd && requiredDir.isDirectory()) {
            val target: Path = context.dlcRoot.resolve("required")
            if (target.exists()) {
                backupPath(DlcPathUtil.toGameRelativePath(target), target, context)
            } else {
                context.meta.createdPaths.add(DlcPathUtil.toGameRelativePath(target))
            }
            copyDirectory(requiredDir, target, true)
            addedRequiredFiles.add(target)
            context.addedRequired = true
        }
    }

    private fun handleSpecialDelete(target: Path?, rawPath: String?, context: UpdateContext) {
        if (context.dlcRoot == null || target == null) {
            return
        }
        val normalized = target.normalize()
        val dlcRoot: Path = context.dlcRoot.normalize()
        if (isNoticePath(normalized, dlcRoot)) {
            return
        }
        if (isVersionPath(normalized, dlcRoot)) {
            return
        }
        if (!normalized.startsWith(dlcRoot)) {
            return
        }
        if (isUnderDir(normalized, dlcRoot.resolve("required"))) {
            uninstallRequiredConfig(normalized, dlcRoot, context)
            return
        }
        if (isUnderDir(normalized, dlcRoot.resolve("remote"))) {
            uninstallRemoteConfig(normalized, dlcRoot, context)
            return
        }
        if (isUnderDir(normalized, dlcRoot.resolve("preset"))) {
            if (normalized.isDirectory()) {
                uninstallPresetConfigsInDir(normalized, dlcRoot)
            } else if (normalized.fileName != null && DlcDcFormatUtil.isDcName(normalized.fileName.toString())) {
                uninstallPresetConfig(normalized, dlcRoot)
            }
            return
        }
        if (isUnderDir(normalized, dlcRoot.resolve("info"))) {
            return
        }
        uninstallDlcPath(normalized, dlcRoot, context)
    }

    private fun uninstallRequiredConfig(configPath: Path?, dlcRoot: Path?, context: UpdateContext?) {
        if (configPath == null || dlcRoot == null || !configPath.exists()) return
        val entry = DlcRequiredLoader.loadSingle(configPath, dlcRoot) ?: return
        try {
            val targets = DlcResourceHistory.installedPaths(dlcRoot, "required", entry.historyKey).toMutableList()
            for (target in com.cozooo.dlc_manager.client.required.DlcRequiredInstaller.paths(entry)) if (!targets.contains(target)) targets.add(target)
            for (target in targets) if (target.exists()) backupPath(DlcPathUtil.toGameRelativePath(target), target, context)
            if (!DlcResourceHistory.restore(dlcRoot, "required", entry.historyKey, true)) {
                for (target in targets) if (target.isRegularFile()) backupAndDelete(target, context)
            }
            deleteRequiredDownload(entry, dlcRoot, resolveRequiredFileName(entry, dlcRoot), context)
        } catch (exception: IOException) { throw java.io.UncheckedIOException("Required resource recovery failed", exception) }
    }

    private fun uninstallRemoteConfig(configPath: Path?, dlcRoot: Path?, context: UpdateContext?) {
        if (configPath == null || dlcRoot == null || !configPath.exists()) {
            return
        }
        val entry = DlcRemoteLoader.loadSingle(configPath, dlcRoot)
        if (entry == null) {
            return
        }
        val target: Path? = entry.getTargetPath()
        if (target == null) {
            return
        }
        if (context != null) {
            context.addedRemote = true
        }
        uninstallDlcPath(target, dlcRoot, context)
    }

    private fun uninstallPresetConfig(configPath: Path?, dlcRoot: Path?) {
        if (configPath == null || dlcRoot == null || !configPath.exists()) {
            return
        }
        if (configPath.fileName == null || !DlcDcFormatUtil.isDcName(configPath.fileName.toString())) {
            return
        }
        val presetId: String? = resolvePresetId(configPath, dlcRoot)
        if (presetId == null || presetId.isBlank()) {
            return
        }
        if (!DlcPlatformServices.isDedicatedServer()) {
            DlcPresetRuntimeState.setPresetEnabled(presetId, false)
        }
        val statuses: MutableMap<String, DlcPresetStatus?> = LinkedHashMap<String, DlcPresetStatus?>(
            DlcPresetStateStore.loadPresetStatus()
        )
        if (statuses.remove(presetId) != null) {
            DlcPresetStateStore.savePresetStatus(statuses)
        }
    }

    @OptIn(ExperimentalPathApi::class)
    private fun uninstallPresetConfigsInDir(dir: Path?, dlcRoot: Path?) {
        if (dir == null || dlcRoot == null || !dir.isDirectory()) {
            return
        }
        try {
            dir.walk()
                .filter { path -> path.fileName != null && DlcDcFormatUtil.isDcName(path.name) }
                .forEach { path -> uninstallPresetConfig(path, dlcRoot) }
        } catch (ignored: IOException) {
        }
    }

    private fun resolvePresetId(configPath: Path?, dlcRoot: Path?): String? {
        if (configPath == null || dlcRoot == null) {
            return null
        }
        val presetRoot = dlcRoot.resolve("preset").normalize()
        val normalized = configPath.normalize()
        val fallback: String = DlcDcFormatUtil.stripConfigExtension(configPath.fileName.toString())
        if (!normalized.startsWith(presetRoot)) {
            return fallback
        }
        try {
            val relative = presetRoot.relativize(normalized).toString().replace('\\', '/')
            return DlcDcFormatUtil.stripConfigExtension(relative)
        } catch (ignored: Exception) {
            return fallback
        }
    }

    private fun uninstallDlcPath(target: Path?, dlcRoot: Path?, context: UpdateContext?) {
        if (target == null || dlcRoot == null) {
            return
        }
        val rootId: String = DlcPathUtil.toGameRelativePath(dlcRoot).replace('\\', '/')
        val relative = dlcRoot.relativize(target).toString().replace('\\', '/').removePrefix("downloaded/DLCs/")
        val suffix = ":" + rootId + "|" + relative
        for (entry in DlcStateConfig.getAllStates().entries) {
            val key: String? = entry.key
            if (key == null) {
                continue
            }
            if (!key.contains(suffix)) {
                continue
            }
            val state: DlcState? = entry.value
            if (state != null && state.appliedTargets != null) {
                for (raw in state.appliedTargets) {
                    val applied: Path = resolveStoredPath(raw)
                    backupAndDelete(applied, context)
                }
                state.enabled = false
                state.appliedTargets = emptyList<String>()
                DlcStateConfig.setState(key, state)
            }
        }
        DlcStateConfig.save()
    }

    private fun deleteRequiredDownload(
        entry: DlcRequiredEntry?,
        dlcRoot: Path?,
        requiredFileName: String?,
        context: UpdateContext?
    ) {
        if (entry == null || requiredFileName == null) return
        val downloaded = entry.resolveDownloadPath(requiredFileName)
        if (downloaded != null && downloaded.exists()) backupAndDelete(downloaded, context)
    }

    private fun resolveRequiredFileName(entry: DlcRequiredEntry?, dlcRoot: Path?): String? {
        return DlcRequiredService.resolveExistingFileName(entry)
    }

    private fun backupAndDelete(target: Path?, context: UpdateContext?) {
        if (target == null) {
            return
        }
        if (target.exists() && context != null) {
            backupPath(DlcPathUtil.toGameRelativePath(target), target, context)
        }
        deleteRecursive(target)
    }

    private fun rollbackUpdate(context: UpdateContext?) {
        if (context == null || context.backupRoot == null) {
            return
        }
        try {
            val changed = context.meta.restorePaths + context.meta.createdPaths
            DlcUpdateHashIndex.invalidate(DlcPaths.gameDir(), context.dlcRoot!!, changed)
        } catch (exception: IOException) {
            recordFileOpFailure(context, "invalidate update hashes", context.dlcRoot)
        }
        for ((oldKey, newKey) in context.resourceRekeys) {
            try { DlcResourceHistory.rekey(context.dlcRoot!!, "dlc", newKey, oldKey) }
            catch (_: IOException) { recordFileOpFailure(context, "restore DLC history", context.dlcRoot) }
        }
        for (created in context.meta.createdPaths) {
            val target: Path? = resolveGamePath(DlcPaths.gameDir(), created)
            if (context.dlcRoot != null && target != null && target.exists()) {
                val dlcRoot: Path = context.dlcRoot
                val requiredRoot = dlcRoot.resolve("required")
                val remoteRoot = dlcRoot.resolve("remote")
                if (isUnderDir(target, requiredRoot)) {
                    if (target.isDirectory()) {
                        uninstallConfigsInDir(target, dlcRoot, true)
                    } else if (target.fileName != null && DlcDcFormatUtil.isDcName(target.fileName.toString())) {
                        uninstallRequiredConfig(target, dlcRoot, null)
                    }
                } else if (isUnderDir(target, remoteRoot)) {
                    if (target.isDirectory()) {
                        uninstallConfigsInDir(target, dlcRoot, false)
                    } else if (target.fileName != null && DlcDcFormatUtil.isDcName(target.fileName.toString())) {
                        uninstallRemoteConfig(target, dlcRoot, null)
                    }
                }
            }
            deleteRecursive(target)
        }
        for (restore in context.meta.restorePaths) {
            val backup: Path = context.backupRoot.resolve(restore)
            val target: Path? = resolveGamePath(DlcPaths.gameDir(), restore)
            if (backup.exists()) {
                deleteRecursive(target)
                copyRecursive(backup, target)
            }
        }
    }

    @OptIn(ExperimentalPathApi::class)
    private fun uninstallConfigsInDir(dir: Path?, dlcRoot: Path?, required: Boolean) {
        if (dir == null || dlcRoot == null || !dir.isDirectory()) {
            return
        }
        try {
            dir.walk()
                .filter { path -> path.fileName != null && DlcDcFormatUtil.isDcName(path.name) }
                .forEach { path ->
                    if (required) {
                        uninstallRequiredConfig(path, dlcRoot, null)
                    } else {
                        uninstallRemoteConfig(path, dlcRoot, null)
                    }
                }
        } catch (ignored: IOException) {
        }
    }

    private fun loadRollbackChain(
        dlcRoot: Path?,
        currentBaseVersion: String?,
        currentDlcVersion: String?
    ): MutableList<DlcUpdateMeta?> {
        if (dlcRoot == null || currentDlcVersion == null) {
            return mutableListOf<DlcUpdateMeta?>()
        }
        val chain: MutableList<DlcUpdateMeta?> = ArrayList<DlcUpdateMeta?>()
        var workingBase: String = safeVersion(currentBaseVersion)
        var workingDlc: String = safeVersion(currentDlcVersion)
        for (i in 0..31) {
            val meta = loadMetaForVersion(dlcRoot, workingBase, workingDlc)
            if (meta == null) {
                break
            }
            val sourceDlc: String = sourceDlcVersion(meta)
            val targetDlc: String = targetDlcVersion(meta)
            val sourceBase: String = sourceBaseVersion(meta)
            val targetBase: String = targetBaseVersion(meta)
            if (sourceDlc.isBlank() || targetDlc.isBlank()) {
                break
            }
            if (workingDlc != targetDlc || workingBase != targetBase) {
                break
            }
            chain.add(meta)
            if (sourceDlc == workingDlc && sourceBase == workingBase) {
                break
            }
            workingDlc = sourceDlc
            workingBase = sourceBase
        }
        return chain
    }

    private fun backupPath(rawRelative: String?, target: Path?, context: UpdateContext?) {
        if (context == null || target == null || rawRelative == null || rawRelative.isBlank()) {
            return
        }
        try {
            DlcUpdateHashIndex.invalidate(DlcPaths.gameDir(), context.dlcRoot!!, listOf(rawRelative))
        } catch (exception: IOException) {
            throw IllegalStateException("Failed to invalidate update hashes", exception)
        }
        val normalized: String = normalizePath(rawRelative, target)
        if (!context.meta.restorePaths.contains(normalized)) {
            context.meta.restorePaths.add(normalized)
        }
        val backupTarget: Path = context.backupRoot!!.resolve(normalized)
        copyRecursive(target, backupTarget)
    }

    private fun normalizePath(raw: String?, target: Path?): String {
        if (raw == null || raw.isBlank()) {
            return if (target == null) "" else target.toString()
        }
        var normalized = raw.replace('\\', '/')
        if (normalized.startsWith("/")) {
            normalized = normalized.substring(1)
        }
        return normalized
    }

    private fun resolveGamePath(gameDir: Path, rawPath: String?): Path? {
        if (rawPath == null || rawPath.isBlank()) {
            return null
        }
        var path = DlcPaths.parsePathLenient(rawPath) ?: return null
        if (!path.isAbsolute()) {
            path = gameDir.resolve(path)
        }
        path = path.normalize()
        for (root in DlcConfig.getDlcRoots()) {
            val normalizedRoot = root.toAbsolutePath().normalize()
            val legacyVersion = normalizedRoot.resolve("info/version.dc").normalize()
            val legacyNotice = normalizedRoot.resolve("info/notice.dc").normalize()
            if (path == legacyVersion) return DlcPaths.resolveVersionConfigPath(root)
            if (path == legacyNotice) return DlcPaths.resolveNoticeConfigPath(root)
        }
        return path
    }

    private fun resolveStagingPath(stagingRoot: Path?, rawPath: String?): Path? {
        if (stagingRoot == null || rawPath == null || rawPath.isBlank()) {
            return null
        }
        val path = stagingRoot.resolve(rawPath).normalize()
        if (!path.startsWith(stagingRoot)) {
            return null
        }
        return path
    }

    private fun isUnderDir(path: Path?, root: Path?): Boolean {
        if (path == null || root == null) {
            return false
        }
        return path.normalize().startsWith(root.normalize())
    }

    private fun isNoticePath(path: Path?, dlcRoot: Path?): Boolean {
        if (path == null || dlcRoot == null) {
            return false
        }
        val normalized = path.normalize()
        val legacy = DlcDcFormatUtil.resolveConfigPath(dlcRoot.resolve("info"), "notice")
        val canonical = DlcPaths.noticeConfigPath()
        return normalized == legacy?.normalize() || normalized == canonical.normalize()
    }

    private fun isVersionPath(path: Path?, dlcRoot: Path?): Boolean {
        if (path == null || dlcRoot == null) {
            return false
        }
        val normalized = path.normalize()
        val legacy = dlcRoot.resolve("info/version.dc").normalize()
        val canonical = DlcPaths.versionConfigPath().normalize()
        return normalized == legacy || normalized == canonical
    }

    private fun isNoticeConfig(fileName: String?): Boolean {
        if (fileName == null || fileName.isBlank()) {
            return false
        }
        return "notice".equals(DlcDcFormatUtil.stripConfigExtension(fileName), ignoreCase = true)
    }

    private fun isRequiredPath(target: Path?, dlcRoot: Path?): Boolean {
        if (target == null || dlcRoot == null) {
            return false
        }
        return isUnderDir(target, dlcRoot.resolve("required"))
    }

    private fun isRemotePath(target: Path?, dlcRoot: Path?): Boolean {
        if (target == null || dlcRoot == null) {
            return false
        }
        return isUnderDir(target, dlcRoot.resolve("remote"))
    }

    private fun refreshPresetRuntimeState() {
        if (DlcPlatformServices.isDedicatedServer()) {
            return
        }
        try {
            DlcPresetRuntimeState.reload()
        } catch (ignored: Throwable) {
        }
    }

    private fun preparePresetUpdateSession(ops: DlcUpdateManifest.UpdateOps?, dlcRoot: Path?): PresetUpdateSession {
        if (DlcPlatformServices.isDedicatedServer() || !DlcConfig.isPresetFuncOn() || ops == null || ops.preset
                .isEmpty()
        ) {
            return PresetUpdateSession.Companion.empty()
        }
        val presetById = loadPresetConfigPathById(dlcRoot)
        if (presetById.isEmpty()) {
            return PresetUpdateSession.Companion.empty()
        }
        val temporarilyDisabled: MutableSet<String?> = LinkedHashSet<String?>()
        for (rawId in ops.preset.keys) {
            val presetPath: Path? = findPresetConfigPath(presetById, rawId)
            if (presetPath == null) {
                continue
            }
            val presetId: String? = resolvePresetId(presetPath, dlcRoot)
            if (presetId == null || presetId.isBlank()) {
                continue
            }
            if (DlcPresetRuntimeState.isPresetEnabled(presetId)) {
                temporarilyDisabled.add(presetId)
            }
        }
        return PresetUpdateSession(temporarilyDisabled)
    }

    @Throws(IOException::class)
    private fun disablePresetUpdatesForApply(session: PresetUpdateSession?) {
        if (session == null || session.temporarilyDisabledPresetIds!!.isEmpty() || DlcPlatformServices.isDedicatedServer()) {
            return
        }
        scanDlcItemsForLocalIndex()
        var changed = false
        for (presetId in session.temporarilyDisabledPresetIds) {
            if (presetId == null || presetId.isBlank()) {
                continue
            }
            if (DlcPresetRuntimeState.isPresetEnabled(presetId)) {
                DlcPresetRuntimeState.setPresetEnabled(presetId, false)
                changed = true
            }
        }
        if (changed) {
            applyLocalPresetState()
        }
    }

    @Throws(IOException::class)
    private fun finalizePresetUpdateSession(session: PresetUpdateSession?) {
        if (DlcPlatformServices.isDedicatedServer()) {
            return
        }
        refreshPresetRuntimeState()
        if (session == null || session.temporarilyDisabledPresetIds!!.isEmpty()) {
            return
        }
        scanDlcItemsForLocalIndex()
        DlcPresetRuntimeState.restoreEnabledPresets(session.temporarilyDisabledPresetIds)
        applyLocalPresetState()
    }

    private fun restorePresetUpdatesAfterRollback(session: PresetUpdateSession?) {
        if (DlcPlatformServices.isDedicatedServer()) {
            return
        }
        try {
            refreshPresetRuntimeState()
            if (session == null || session.temporarilyDisabledPresetIds!!.isEmpty()) {
                return
            }
            scanDlcItemsForLocalIndex()
            DlcPresetRuntimeState.restoreEnabledPresets(session.temporarilyDisabledPresetIds)
            applyLocalPresetState()
        } catch (ignored: Throwable) {
        }
    }

    @Throws(IOException::class)
    private fun applyLocalPresetState() {
        if (DlcPlatformServices.isDedicatedServer()) {
            return
        }
        val items: MutableList<DlcItem> = scanDlcItemsForLocalIndex()
        if (DlcConfig.isPresetFuncOn()) {
            DlcPresetRuntimeState.applyOverridesToRuntime()
        }
        var pending = DlcConfig.isPresetFuncOn() && DlcPresetRuntimeState.hasPendingFileConflictChanges()
        for (item in items) {
            if (item.getId() == null || item.getId()!!.isBlank()) {
                continue
            }
            val override: Boolean? = DlcRuntimeState.getOverride(item.getId())
            if (override != null) {
                item.setEnabled(override)
            }
            if (DlcRuntimeState.isBaselineDifferent(item.getId(), item.isEnabled())) {
                pending = true
            }
        }
        if (pending) {
            val result = DlcApplier.apply(items, DlcApplyMode.RESTART_ONLY)
            val failureMessage: String = extractApplyFailureMessage(result)
            if (!failureMessage.isBlank()) {
                throw IOException(failureMessage)
            }
            for (item in items) {
                if (item.getId() == null || item.getId()!!.isBlank()) {
                    continue
                }
                DlcRuntimeState.updateBaseline(item.getId(), item.isEnabled())
                DlcRuntimeState.clearOverride(item.getId())
            }
        }
        if (DlcConfig.isPresetFuncOn()) {
            DlcPresetRuntimeState.syncStatusFromRuntime()
        }
    }

    private fun scanDlcItemsForLocalIndex(): MutableList<DlcItem> {
        val grouped: MutableMap<DlcType?, MutableList<DlcItem?>?> = DlcScanner().scan()
        val items: MutableList<DlcItem> = ArrayList<DlcItem>()
        for (group in grouped.values) {
            if (group == null) {
                continue
            }
            for (item in group) {
                if (item == null || item.getId() == null || item.getId()!!.isBlank()) {
                    continue
                }
                items.add(item)
                DlcRuntimeState.ensureBaseline(item.getId(), item.isEnabled())
            }
        }
        DlcRuntimeState.updateItemIndex(items)
        return items
    }

    private fun extractApplyFailureMessage(result: ApplyResult?): String {
        if (result == null || result.messages.isEmpty()) {
            return ""
        }
        val failures: MutableList<String?> = ArrayList<String?>()
        for (message in result.messages) {
            if (message.startsWith("Failed to ")) {
                failures.add(message)
            }
        }
        return failures.joinToString("\n")
    }

    private fun resetNoticeNeverShow(dlcRoot: Path?) {
        DlcNoticeStateStore.clearNeverShow(dlcRoot)
    }

    @OptIn(ExperimentalPathApi::class)
    @JvmStatic
    fun deleteRecursive(path: Path?) {
        DlcUpdateJournal.beforeWrite(path)
        if (path == null || !path.exists()) {
            return
        }
        try {
            path.visitFileTree {
                onVisitFile { file, _ ->
                    forceDelete(file)
                    FileVisitResult.CONTINUE
                }

                onVisitFileFailed { file, _ ->
                    forceDelete(file)
                    FileVisitResult.CONTINUE
                }

                onPostVisitDirectory { dir, _ ->
                    forceDelete(dir)
                    FileVisitResult.CONTINUE
                }
            }
        } catch (ignored: IOException) {
        }
    }

    private fun forceDelete(path: Path?) {
        if (path == null) {
            return
        }
        if (deleteWithHelperFallback(path)) {
            return
        }
        try {
            Files.setAttribute(path, "dos:readonly", false)
        } catch (ignored: Exception) {
        }
        try {
            val file = path.toFile()
            file.setWritable(true)
            file.setReadable(true)
            file.setExecutable(true, false)
        } catch (ignored: Exception) {
        }
        if (deleteWithHelperFallback(path)) {
            return
        }
        try {
            path.toFile().deleteOnExit()
        } catch (ignored: Exception) {
        }
    }

    private fun deleteWithHelperFallback(path: Path?): Boolean {
        DlcUpdateJournal.beforeWrite(path)
        if (path == null) {
            return false
        }
        try {
            return path.deleteIfExists() || !path.exists()
        } catch (ignored: IOException) {
            if (DlcUpdateJournal.isActive()) {
                recordFileOpFailure(CURRENT_UPDATE_CONTEXT.get(), "Pending update file operation failed", path, "delete")
                return false
            }
            val result = DlcFileOpsHelperClient.scheduleDelete(path)
            if (result.ok) {
                markHelperScheduled()
                return true
            }
            recordFileOpFailure(CURRENT_UPDATE_CONTEXT.get(), result.message, path, "delete")
            return false
        }
    }

    private fun copyWithHelperFallback(source: Path?, target: Path?, replaceExisting: Boolean): Boolean {
        DlcUpdateJournal.beforeWrite(target)
        if (source == null || target == null) {
            return false
        }
        try {
            target.parent?.createDirectories()
            source.copyTo(target, overwrite = replaceExisting)
            return true
        } catch (ignored: IOException) {
            if (DlcUpdateJournal.isActive()) {
                recordFileOpFailure(CURRENT_UPDATE_CONTEXT.get(), "Pending update file operation failed", target, "copy")
                return false
            }
            val result = DlcFileOpsHelperClient.scheduleCopy(source, target, replaceExisting)
            if (result.ok) {
                markHelperScheduled()
                return true
            }
            recordFileOpFailure(CURRENT_UPDATE_CONTEXT.get(), result.message, target, "copy")
            return false
        }
    }

    private fun moveWithHelperFallback(source: Path?, target: Path?, replaceExisting: Boolean): Boolean {
        DlcUpdateJournal.beforeWrite(source)
        DlcUpdateJournal.beforeWrite(target)
        if (source == null || target == null) {
            return false
        }
        try {
            target.parent?.createDirectories()
            source.moveTo(target, overwrite = replaceExisting)
            return true
        } catch (ignored: IOException) {
            if (DlcUpdateJournal.isActive()) {
                recordFileOpFailure(CURRENT_UPDATE_CONTEXT.get(), "Pending update file operation failed", target, "move")
                return false
            }
            val result = DlcFileOpsHelperClient.scheduleMove(source, target, replaceExisting)
            if (result.ok) {
                markHelperScheduled()
                return true
            }
            recordFileOpFailure(CURRENT_UPDATE_CONTEXT.get(), result.message, target, "move")
            return false
        }
    }

    @OptIn(ExperimentalPathApi::class)
    private fun copyRecursive(source: Path?, target: Path?) {
        DlcUpdateJournal.beforeWrite(target)
        if (source == null || target == null) {
            return
        }
        try {
            if (source.isDirectory()) {
                source.visitFileTree {
                    onPreVisitDirectory { dir, _ ->
                        val relative = source.relativize(dir)
                        try {
                            target.resolve(relative).createDirectories()
                        } catch (ignored: IOException) {
                        }
                        FileVisitResult.CONTINUE
                    }

                    onVisitFile { file, _ ->
                        val relative = source.relativize(file)
                        try {
                            val dest = target.resolve(relative)
                            dest.ensureParentDirectories()
                            copyWithHelperFallback(file, dest, true)
                        } catch (ignored: IOException) {
                        }
                        FileVisitResult.CONTINUE
                    }

                    onVisitFileFailed { _, _ -> FileVisitResult.CONTINUE }
                }
            } else {
                target.parent?.createDirectories()
                copyWithHelperFallback(source, target, true)
            }
        } catch (ignored: IOException) {
        }
    }

    private fun syncDirectory(source: Path?, target: Path?) {
        if (source == null || target == null) {
            return
        }
        if (!target.exists()) {
            copyRecursive(source, target)
            return
        }
        deleteExtras(source, target)
        copyRecursive(source, target)
    }

    @OptIn(ExperimentalPathApi::class)
    private fun deleteExtras(source: Path?, target: Path?) {
        if (source == null || target == null || !target.exists()) {
            return
        }
        try {
            target.visitFileTree {
                onVisitFile { file, _ ->
                    val relative = target.relativize(file)
                    if (!source.resolve(relative).exists()) {
                        forceDelete(file)
                    }
                    FileVisitResult.CONTINUE
                }

                onPostVisitDirectory { dir, _ ->
                    if (dir == target) {
                        return@onPostVisitDirectory FileVisitResult.CONTINUE
                    }
                    val relative = target.relativize(dir)
                    if (!source.resolve(relative).exists()) {
                        forceDelete(dir)
                    }
                    FileVisitResult.CONTINUE
                }
            }
        } catch (ignored: IOException) {
        }
    }

    @OptIn(ExperimentalPathApi::class)
    private fun copyDirectory(source: Path?, target: Path?, override: Boolean) {
        DlcUpdateJournal.beforeWrite(target)
        if (source == null || target == null) {
            return
        }
        try {
            source.visitFileTree {
                onPreVisitDirectory { dir, _ ->
                    val relative = source.relativize(dir)
                    try {
                        target.resolve(relative).createDirectories()
                    } catch (ignored: IOException) {
                    }
                    FileVisitResult.CONTINUE
                }

                onVisitFile { file, _ ->
                    val relative = source.relativize(file)
                    val dest = target.resolve(relative)
                    if (!override && dest.exists()) {
                        return@onVisitFile FileVisitResult.CONTINUE
                    }
                    try {
                        dest.ensureParentDirectories()
                        copyWithHelperFallback(file, dest, true)
                    } catch (ignored: IOException) {
                    }
                    FileVisitResult.CONTINUE
                }

                onVisitFileFailed { _, _ -> FileVisitResult.CONTINUE }
            }
        } catch (ignored: IOException) {
        }
    }

    private fun readString(path: Path): String? {
        try {
            return path.readText()
        } catch (ignored: IOException) {
            return null
        }
    }

    private fun writeString(path: Path, content: String?) {
        DlcUpdateJournal.beforeWrite(path)
        try {
            path.parent?.createDirectories()
            path.writeText(content.orEmpty())
        } catch (ignored: IOException) {
            val result = DlcFileOpsHelperClient.scheduleWriteText(path, content.orEmpty())
            if (result.ok) {
                markHelperScheduled()
                return
            }
            recordFileOpFailure(CURRENT_UPDATE_CONTEXT.get(), result.message, path, "write")
        }
    }

    private fun replaceOccurrences(content: String, find: String, replace: String, which: WhichSpec): String {
        if (find.isEmpty()) return content
        when (which) {
            WhichSpec.All -> return content.replace(find, replace)
            WhichSpec.Last -> {
                var last = -1
                var pos = content.indexOf(find)
                while (pos >= 0) {
                    last = pos
                    pos = content.indexOf(find, pos + find.length)
                }
                return if (last < 0) content else content.replaceRange(last, last + find.length, replace)
            }
            is WhichSpec.Selected -> {
                val targets = which.indexes.filterTo(mutableSetOf()) { it > 0 }
                if (targets.isEmpty()) return content
                var offset = 0
                var occurrence = 0
                var copied = 0
                val result = buildString {
                    while (targets.isNotEmpty()) {
                        val pos = content.indexOf(find, offset)
                        if (pos < 0) break
                        offset = pos + find.length
                        if (targets.remove(++occurrence)) {
                            append(content, copied, pos).append(replace)
                            copied = offset
                        }
                    }
                    if (copied > 0) append(content, copied, content.length)
                }
                return if (copied == 0) content else result
            }
        }
    }

    private fun safeVersion(value: String?): String {
        return if (value == null || value.isBlank()) "1.0.0" else value.trim { it <= ' ' }
    }

    @JvmStatic
    fun isRollbackMarkerActive(
        rollbackFrom: String?,
        currentBase: String?,
        currentDlc: String?
    ): Boolean {
        val marker = parseVersionState(rollbackFrom, currentBase)
        if (marker == null) {
            return false
        }
        if (marker.explicitBase) {
            return !stateEquals(marker.base, marker.dlc, currentBase, currentDlc)
        }
        return safeVersion(marker.dlc) != safeVersion(currentDlc)
    }

    private fun sourceBaseVersion(meta: DlcUpdateMeta?): String {
        return safeVersion(if (meta == null) null else meta.baseOld)
    }

    private fun targetBaseVersion(meta: DlcUpdateMeta?): String {
        if (meta == null) {
            return safeVersion(null)
        }
        val target: String? = optionalVersion(meta.baseNew)
        return if (target == null) sourceBaseVersion(meta) else safeVersion(target)
    }

    private fun sourceDlcVersion(meta: DlcUpdateMeta?): String {
        return safeVersion(if (meta == null) null else meta.dlcOld)
    }

    private fun targetDlcVersion(meta: DlcUpdateMeta?): String {
        if (meta == null) {
            return safeVersion(null)
        }
        val target: String? = optionalVersion(meta.dlcNew)
        return if (target == null) sourceDlcVersion(meta) else safeVersion(target)
    }

    private fun metaPairKey(baseVersion: String?, dlcVersion: String?): String {
        return safeVersion(baseVersion) + "+" + safeVersion(dlcVersion)
    }

    @JvmStatic
    fun resolveMetaRootByPair(dlcRoot: Path?, baseVersion: String?, dlcVersion: String?): Path? {
        return DlcTmpPaths.resolve(dlcRoot, metaPairKey(baseVersion, dlcVersion))
    }

    private fun resolveMetaPath(metaRoot: Path?): Path? {
        if (metaRoot == null) {
            return null
        }
        return DlcDcFormatUtil.resolveConfigPath(metaRoot, "meta")
    }

    private fun loadMetaFromRoot(metaRoot: Path?): DlcUpdateMeta? {
        val metaPath: Path? = resolveMetaPath(metaRoot)
        if (metaPath == null) {
            return null
        }
        return DlcUpdateMeta.load(metaPath)
    }

    private fun loadMetaForVersion(
        dlcRoot: Path?,
        baseVersion: String?,
        dlcVersion: String?
    ): DlcUpdateMeta? {
        if (dlcRoot == null || dlcVersion == null || dlcVersion.isBlank()) {
            return null
        }
        val expectedBase: String = safeVersion(baseVersion)
        val expectedDlc: String = safeVersion(dlcVersion)
        val pairRoot: Path? = resolveMetaRootByPair(dlcRoot, expectedBase, expectedDlc)
        var meta = loadMetaFromRoot(pairRoot)
        if (meta != null && expectedBase == targetBaseVersion(meta) && expectedDlc == targetDlcVersion(meta)) {
            return meta
        }

        val legacyRoot: Path? = DlcTmpPaths.resolve(dlcRoot, expectedDlc)
        if (legacyRoot != pairRoot) {
            val legacy = loadMetaFromRoot(legacyRoot)
            if (legacy != null) {
                if (expectedDlc == targetDlcVersion(legacy) && (baseVersion == null || baseVersion.isBlank() || expectedBase == targetBaseVersion(
                        legacy
                    ))
                ) {
                    return legacy
                }
                if (meta == null) {
                    meta = legacy
                }
            }
        }

        val tmpRoot: Path? = DlcTmpPaths.root(dlcRoot)
        if (tmpRoot == null || !tmpRoot.isDirectory()) {
            return meta
        }
        var dlcMatch = meta
        var dlcMatchTs = parseTimestamp(meta)
        try {
            tmpRoot.useDirectoryEntries { entries ->
                for (child in entries) {
                    if (!child.isDirectory()) {
                        continue
                    }
                    val candidate = loadMetaFromRoot(child)
                    if (candidate == null || expectedDlc != targetDlcVersion(candidate)) {
                        continue
                    }
                    val candidateTs = parseTimestamp(candidate)
                    if (expectedBase == targetBaseVersion(candidate)) {
                        if (dlcMatch == null || candidateTs >= dlcMatchTs) {
                            dlcMatch = candidate
                            dlcMatchTs = candidateTs
                        }
                        continue
                    }
                    if (dlcMatch == null || candidateTs > dlcMatchTs) {
                        dlcMatch = candidate
                        dlcMatchTs = candidateTs
                    }
                }
            }
        } catch (ignored: IOException) {
        }
        return dlcMatch
    }

    private fun parseTimestamp(meta: DlcUpdateMeta?): Long =
        meta?.timestamp?.trim { it <= ' ' }?.toLongOrNull() ?: Long.MIN_VALUE

    private fun sourceBaseVersion(info: DlcUpdateManifest.VersionInfo?): String {
        return if (info == null) safeVersion(null) else safeVersion(info.base)
    }

    private fun versionPlatform(info: DlcUpdateManifest.VersionInfo?): String {
        if (info == null) {
            return PLATFORM_UNIVERSAL
        }
        val raw = info.platform
        if (raw.isBlank()) {
            return PLATFORM_UNIVERSAL
        }
        val normalized = raw.trim { it <= ' ' }.lowercase()
        if (PLATFORM_CLIENT == normalized || PLATFORM_SERVER == normalized || PLATFORM_UNIVERSAL == normalized) {
            return normalized
        }
        return PLATFORM_UNIVERSAL
    }

    private fun isPlatformCompatible(info: DlcUpdateManifest.VersionInfo?): Boolean {
        return isPlatformCompatible(versionPlatform(info))
    }

    private fun isPlatformCompatible(platform: String?): Boolean {
        val normalized: String =
            if (platform == null || platform.isBlank()) PLATFORM_UNIVERSAL else platform.trim { it <= ' ' }.lowercase()
        if (PLATFORM_UNIVERSAL == normalized) {
            return true
        }
        val dedicated = DlcPlatformServices.isDedicatedServer()
        if (dedicated) {
            return PLATFORM_SERVER == normalized
        }
        return PLATFORM_CLIENT == normalized
    }

    private fun targetBaseVersion(info: DlcUpdateManifest.VersionInfo?): String {
        if (info == null) {
            return safeVersion(null)
        }
        val target: String? = optionalVersion(info.baseNew)
        return if (target == null) sourceBaseVersion(info) else target
    }

    private fun sourceDlcVersion(info: DlcUpdateManifest.VersionInfo?): String {
        return if (info == null) safeVersion(null) else safeVersion(info.dlcOld)
    }

    private fun targetDlcVersion(info: DlcUpdateManifest.VersionInfo?): String {
        if (info == null) {
            return safeVersion(null)
        }
        val target: String? = optionalVersion(info.dlcNew)
        return if (target == null) sourceDlcVersion(info) else target
    }

    private fun hasPersistedDlc(version: DlcUpdateVersion?): Boolean {
        return !version?.dlc.isNullOrBlank()
    }

    private fun hasExplicitDlc(info: DlcUpdateManifest.VersionInfo?): Boolean {
        return info != null && (!info.dlcOld.isNullOrBlank() || !info.dlcNew.isNullOrBlank())
    }

    private fun hasExplicitDlc(meta: DlcUpdateMeta?): Boolean {
        return meta != null && (!meta.dlcOld.isNullOrBlank() || !meta.dlcNew.isNullOrBlank())
    }

    private fun composeVersionMarker(base: String?, dlc: String?, includeDlc: Boolean): String {
        val baseMarker = safeVersion(base)
        return if (includeDlc) baseMarker + "+" + safeVersion(dlc) else baseMarker
    }

    private fun hasVersionTransition(info: DlcUpdateManifest.VersionInfo?): Boolean {
        if (info == null) {
            return false
        }
        return sourceBaseVersion(info) != targetBaseVersion(info) || sourceDlcVersion(info) != targetDlcVersion(info)
    }

    private fun optionalVersion(value: String?): String? {
        if (value == null) {
            return null
        }
        val trimmed = value.trim { it <= ' ' }
        return if (trimmed.isBlank()) null else trimmed
    }

    private fun formatCompactTransition(
        oldBase: String?,
        oldDlc: String?,
        newBase: String?,
        newDlc: String?
    ): String {
        val sourceBase: String = safeVersion(oldBase)
        val sourceDlc: String = safeVersion(oldDlc)
        val targetBase: String = safeVersion(newBase)
        val targetDlc: String = safeVersion(newDlc)
        val baseChanged = sourceBase != targetBase
        val dlcChanged = sourceDlc != targetDlc
        if (baseChanged && dlcChanged) {
            return sourceBase + "+" + sourceDlc + " -> " + targetBase + "+" + targetDlc
        }
        if (baseChanged) {
            return sourceBase + " -> " + targetBase
        }
        if (dlcChanged) {
            return sourceDlc + " -> " + targetDlc
        }
        return sourceBase + "+" + sourceDlc + " -> " + targetBase + "+" + targetDlc
    }

    private fun parseVersionState(raw: String?, defaultBase: String?): VersionState? {
        if (raw == null || raw.isBlank()) {
            return null
        }
        val normalized = raw.trim { it <= ' ' }
        val plus = normalized.indexOf('+')
        if (plus >= 0) {
            val base = normalized.substring(0, plus).trim { it <= ' ' }
            val dlc = normalized.substring(plus + 1).trim { it <= ' ' }
            return VersionState(safeVersion(base), safeVersion(dlc), true)
        }
        return VersionState(safeVersion(defaultBase), safeVersion(normalized), false)
    }

    private fun rollbackMarkerMatchesSource(
        rollbackFrom: String?,
        sourceBase: String?,
        sourceDlc: String?
    ): Boolean {
        val marker = parseVersionState(rollbackFrom, sourceBase)
        if (marker == null) {
            return false
        }
        if (marker.explicitBase) {
            return stateEquals(marker.base, marker.dlc, sourceBase, sourceDlc)
        }
        return safeVersion(marker.dlc) == safeVersion(sourceDlc)
    }

    private fun stateMatchesTarget(base: String?, dlc: String?, target: VersionState?): Boolean {
        if (target == null) {
            return false
        }
        if (safeVersion(dlc) != target.dlc) {
            return false
        }
        if (!target.explicitBase) {
            return true
        }
        return safeVersion(base) == target.base
    }

    private fun stateEquals(
        leftBase: String?,
        leftDlc: String?,
        rightBase: String?,
        rightDlc: String?
    ): Boolean {
        return safeVersion(leftBase) == safeVersion(rightBase)
                && safeVersion(leftDlc) == safeVersion(rightDlc)
    }

    private fun compareVersion(a: String?, b: String?): Int {
        return DlcVersionUtil.compare(a, b)
    }

    @JvmStatic
    fun compareVersions(a: String?, b: String?): Int {
        return compareVersion(a, b)
    }

    private val dlcRoot: Path?
        get() = if (DlcConfig.getDlcRoots()
                .isEmpty()
        ) null else DlcConfig.getDlcRoots().get(0)

    private fun resolveStoredPath(rawPath: String?): Path {
        if (rawPath == null || rawPath.isBlank()) {
            return Path.of("")
        }
        val path = DlcPaths.parsePathLenient(rawPath) ?: return Path.of("")
        if (path.isAbsolute()) {
            return path.normalize()
        }
        return DlcPaths.gameDir().resolve(path).normalize()
    }

    private fun recordFileOpFailure(context: UpdateContext?, operation: String?, path: Path?) {
        if (context == null || path == null) {
            return
        }
        val relative: String = DlcPathUtil.toGameRelativePath(path)
        val label = if (relative.isBlank()) path.toString() else relative
        recordFileOpFailure(context, "Failed to " + operation + ": " + label, path, operation)
    }

    private fun recordFileOpFailure(
        context: UpdateContext?,
        message: String?,
        path: Path?,
        operation: String?
    ) {
        if (context == null) {
            return
        }
        var finalMessage = message
        if (finalMessage == null || finalMessage.isBlank()) {
            val relative: String = if (path == null) "" else DlcPathUtil.toGameRelativePath(path)
            val label = if (relative.isBlank())
                (if (path == null) "" else path.toString())
            else
                relative
            finalMessage = "Failed to " + operation + ": " + label
        }
        if (!context.failureMessages.contains(finalMessage)) {
            context.failureMessages.add(finalMessage)
        }
    }

    private fun markHelperScheduled() {
        val context: UpdateContext? = CURRENT_UPDATE_CONTEXT.get()
        if (context != null) {
            context.helperScheduled = true
        }
    }

    private fun latestFailureMessage(fallback: String?): String? {
        val context: UpdateContext? = CURRENT_UPDATE_CONTEXT.get()
        if (context == null || context.failureMessages.isEmpty()) {
            return fallback
        }
        return context.failureMessages.get(context.failureMessages.size - 1)
    }

    private fun serializeDcForPath(path: Path?, obj: DcObject?): String {
        if (obj == null) {
            return ""
        }
        var source: DcObject? = obj
        if (layoutForPath(path) == DlcDcConfigIO.Layout.DLC_STRUCTURED && isInfoPathForWrite(path)) {
            source = stripDownloadKeysForInfo(obj)
        }
        if (layoutForPath(path) == DlcDcConfigIO.Layout.DLC_STRUCTURED && !isNoticeConfigPathForWrite(path)) {
            return DlcDcFormatUtil.write(source)
        }
        return DlcDcFormatUtil.writeGeneric(source)
    }

    private fun isInfoPathForWrite(path: Path?): Boolean {
        if (path == null) {
            return false
        }
        val normalized = path.toString().replace('\\', '/').lowercase()
        return normalized.contains("/info/")
    }

    private fun isNoticeConfigPathForWrite(path: Path?): Boolean {
        if (path == null || path.fileName == null) {
            return false
        }
        val base: String = DlcDcFormatUtil.stripConfigExtension(path.fileName.toString())
        return "notice".equals(base, ignoreCase = true)
    }

    private fun stripDownloadKeysForInfo(input: DcObject?): DcObject {
        val out = DcObject()
        if (input == null) {
            return out
        }
        for (entry in input.entrySet()) {
            val key = entry.key
            if (key == null) {
                continue
            }
            if ("modrinth_projectid".equals(key, ignoreCase = true)
                || "modrinth_versionid".equals(key, ignoreCase = true)
                || "curseforge_projectid".equals(key, ignoreCase = true)
                || "curseforge_fileid".equals(key, ignoreCase = true)
                || "directUrl".equals(key, ignoreCase = true)
                || "priority".equals(key, ignoreCase = true)
            ) {
                continue
            }
            out.put(key, entry.value?.deepCopy() ?: DcValue.nullValue())
        }
        return out
    }

    private enum class FieldUpdateMode {
        NORMAL,
        INFO_ALLOWED
    }

    @JvmRecord
    private data class DownloadedFile(val path: Path, val fileName: String)

    @JvmRecord
    private data class AppliedTarget(val path: Path?, val directory: Boolean)

    @JvmRecord
    private data class PresetUpdateSession(val temporarilyDisabledPresetIds: MutableSet<String?>?) {
        companion object {
            fun empty(): PresetUpdateSession {
                return PresetUpdateSession(mutableSetOf<String?>())
            }
        }
    }

    private class VersionState(base: String?, dlc: String?, val explicitBase: Boolean) {
        val base: String
        val dlc: String

        init {
            this.base = safeVersion(base)
            this.dlc = safeVersion(dlc)
        }
    }

    private class UpdateContext(
        val dlcRoot: Path?,
        val stagingRoot: Path?,
        val backupRoot: Path?,
        val meta: DlcUpdateMeta,
        val progress: ApplyProgressListener? = null,
    ) {
        var addedRequired = false
        var addedRemote = false
        var helperScheduled = false
        val failureMessages: MutableList<String?> = ArrayList<String?>()
        val resourceRekeys = LinkedHashMap<String, String>()
    }

    private class DcObjectHolder(val obj: DcObject?) {
        fun save(path: Path?) {
            if (path == null || obj == null) {
                return
            }
            DlcUpdateJournal.beforeWrite(path)
            DlcDcConfigIO.write(path, obj, layoutForPath(path))
        }

        companion object {
            fun load(path: Path?): DcObjectHolder? {
                if (path == null || !path.exists()) {
                    return null
                }
                val obj = DlcDcConfigIO.read(path, layoutForPath(path))
                if (obj == null) {
                    return null
                }
                return DcObjectHolder(obj)
            }
        }
    }

    class UpdateCheckResult internal constructor(
        val current: DlcUpdateVersion?,
        updates: MutableList<DlcUpdatePackage?>?,
    ) {
        val updates = updates ?: mutableListOf()
        fun hasUpdates() = updates.isNotEmpty()
    }

    class UpdateApplyResult private constructor(
        val isSuccess: Boolean,
        val isMissing: Boolean,
        val message: String?,
        missingPaths: MutableList<String?>?,
        val addedRequired: Boolean,
        val addedRemote: Boolean,
        val isHelperScheduled: Boolean,
        val isDlcManagerUpdated: Boolean
    ) {
        var isPendingUpdate = false
            private set
        var compatibilityParameters: List<String> = emptyList()
            private set
        val isCompatibilityRequired: Boolean get() = compatibilityParameters.isNotEmpty()

        val missingPaths: MutableList<String?>

        init {
            this.missingPaths = if (missingPaths == null) mutableListOf<String?>() else missingPaths
        }

        fun hasRequiredAdd(): Boolean {
            return addedRequired
        }

        fun hasRemoteAdd(): Boolean {
            return addedRemote
        }

        companion object {
            fun success(
                message: String?,
                addedRequired: Boolean,
                addedRemote: Boolean,
                helperScheduled: Boolean,
                dlcManagerUpdated: Boolean
            ): UpdateApplyResult {
                return UpdateApplyResult(
                    true,
                    false,
                    message,
                    mutableListOf<String?>(),
                    addedRequired,
                    addedRemote,
                    helperScheduled,
                    dlcManagerUpdated
                )
            }

            fun failed(message: String?): UpdateApplyResult {
                return UpdateApplyResult(
                    false,
                    false,
                    message,
                    mutableListOf<String?>(),
                    false,
                    false,
                    false,
                    false
                )
            }

            fun missing(missingPaths: MutableList<String?>?): UpdateApplyResult {
                return UpdateApplyResult(false, true, "missing", missingPaths, false, false, false, false)
            }

            fun pending(managerUpdated: Boolean): UpdateApplyResult = success("pending", false, false, false, managerUpdated).also { it.isPendingUpdate = true }

            fun compatibility(unknown: List<String>): UpdateApplyResult = failed("Unknown update parameters: " + unknown.joinToString(", ")).also {
                it.compatibilityParameters = unknown.toList()
            }

            fun empty(): UpdateApplyResult {
                return UpdateApplyResult(
                    true,
                    false,
                    "empty",
                    mutableListOf<String?>(),
                    false,
                    false,
                    false,
                    false
                )
            }
        }
    }

    fun interface ApplyProgressListener {
        fun onProgress(status: String?, progress: Float)
    }

    class UpdateRollbackResult private constructor(
        val isSuccess: Boolean,
        val version: String?,
        val message: String?
    ) {
        companion object {
            fun success(version: String?): UpdateRollbackResult {
                return UpdateRollbackResult(true, version, "ok")
            }

            fun failed(message: String?): UpdateRollbackResult {
                return UpdateRollbackResult(false, null, message)
            }
        }
    }

    enum class ImportValidationResult {
        VALID,
        INVALID_PACKAGE,
        DLC_ROOT_MISSING,
        PLATFORM_MISMATCH,
        VERSION_MISMATCH;

        val isValid: Boolean
            get() = this == VALID
    }
}
