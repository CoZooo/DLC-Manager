package com.cozooo.dlc_manager.client.update

import com.cozooo.dclanguage.DcArray
import com.cozooo.dclanguage.DcBoolean
import com.cozooo.dclanguage.DcDocuments
import com.cozooo.dclanguage.DcNumber
import com.cozooo.dclanguage.DcObject
import com.cozooo.dclanguage.DcString
import com.cozooo.dlc_manager.client.pack.DlcPackUpdateCoordinator
import com.cozooo.dlc_manager.client.pack.DlcPackRecovery
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcDcFormatUtil
import com.cozooo.dlc_manager.core.DlcFileMatch
import com.cozooo.dlc_manager.core.DlcPaths
import com.cozooo.dlc_manager.core.DlcStateConfig
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.function.Consumer
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.isRegularFile
import kotlin.io.path.isSymbolicLink

object DlcPendingUpdate {
    @JvmStatic
    @Synchronized
    fun schedule(packages: List<DlcUpdatePackage>, forceMissing: Boolean) {
        val configuredRoot: Path? = DlcPaths.dlcRoot()
        val root = configuredRoot ?: throw IOException("Missing DLC root")
        val update = root.resolve("tmp/update")
        val previous = locateUpdate(root)
        if (previous.resolve("pending_update.dc").exists() || previous.resolve("pending_recovery.dc").exists()) {
            throw IOException("A pending update already exists")
        }
        if (update.resolve("pending_update.dc").exists() || update.resolve("pending_recovery.dc").exists()) {
            throw IOException("A pending update already exists")
        }
        val id = UUID.randomUUID().toString()
        val directory = update.resolve("jobs").resolve(id)
        directory.createDirectories()
        val archives = DcArray()
        var uninstall = false
        for ((index, pkg) in packages.withIndex()) {
            val name = "archive-$index.zip"
            val copy = directory.resolve(name)
            Files.copy(pkg.archivePath, copy, StandardCopyOption.COPY_ATTRIBUTES)
            val archive = DcObject()
            archive.put("file", name)
            archive.put("hash", DlcFileMatch.hash(copy))
            archive.put("ignore_unknown", pkg.compatibilityAction == DlcUpdatePackage.CompatibilityAction.IGNORE)
            val worlds = DcArray()
            pkg.backupWorlds.forEach { worlds.add(it) }
            archive.put("backup_worlds", worlds)
            archive.put("restore_worlds", pkg.isRestoreWorldsAfterReapply)
            archives.add(archive)
            uninstall = uninstall || pkg.isAllowUninstallPacks
        }
        val request = DcObject()
        request.put("format", 1)
        request.put("job", id)
        request.put("force_missing", forceMissing)
        request.put("uninstall_incompatible_packs", uninstall)
        request.put("archives", archives)
        write(update.resolve("pending_update.dc"), request)
        try { locate(update) }
        catch (exception: IOException) {
            update.resolve("pending_update.dc").deleteIfExists()
            throw exception
        }
    }

    @JvmStatic
    @Synchronized
    fun process(log: Consumer<String>, restartRequired: Boolean): Boolean {
        val configuredRoot: Path? = DlcPaths.dlcRoot()
        val configured = configuredRoot ?: return false
        val update = locateUpdate(configured)
        val root = update.parent.parent
        val pending = update.resolve("pending_update.dc")
        val recovery = update.resolve("pending_recovery.dc")
        if (!pending.exists() && !recovery.exists()) {
            locatorPath().deleteIfExists()
            return false
        }
        var directory: Path? = null
        var journal: DlcUpdateJournal? = null
        var packSession: DlcPackUpdateCoordinator.UpdateSession? = null
        var recovered = true
        try {
            locate(update)
            if (recovery.exists()) {
                val previous = DcDocuments.read(recovery).toObject()
                directory = job(update, previous.getString("job") ?: throw IOException("Invalid pending update job"))
                if (!readBoolean(previous, "committed")) {
                    journal = DlcUpdateJournal.open(DlcPaths.gameDir(), directory)
                    DlcPackRecovery.recover(DlcPaths.gameDir(), root)
                    journal.rollback()
                    throw IOException("The previous update was interrupted and has been rolled back")
                }
                saveResult(true, "OK", restartRequired)
                return true
            }
            val request = DcDocuments.read(pending).toObject()
            if (readInt(request, "format") != 1) throw IOException("Unsupported pending update format")
            directory = job(update, request.getString("job") ?: throw IOException("Invalid pending update job"))
            val packages = mutableListOf<DlcUpdatePackage>()
            for (value in request.getArray("archives") ?: DcArray()) {
                val archive = value.asObject()
                val file = archive.getString("file") ?: throw IOException("Invalid pending update archive")
                val path = directory.resolve(file).normalize()
                if (!path.startsWith(directory) || !path.isRegularFile() || path.isSymbolicLink()) throw IOException("Invalid pending update archive")
                if (DlcFileMatch.hash(path) != archive.getString("hash")) throw IOException("Pending update archive changed: ${path.fileName}")
                val pkg = DlcUpdatePackage.fromZip(path) ?: throw IOException("Invalid pending update package")
                val ignore = readBoolean(archive, "ignore_unknown")
                if (!ignore && pkg.manifest.unknownParameters.isNotEmpty()) {
                    throw IOException("Unknown update parameters: " + pkg.manifest.unknownParameters.joinToString(", "))
                }
                pkg.compatibilityAction = if (ignore) DlcUpdatePackage.CompatibilityAction.IGNORE else DlcUpdatePackage.CompatibilityAction.RESUME
                archive.getArray("backup_worlds")?.let { worlds -> pkg.backupWorlds = worlds.map { it.asString() } }
                pkg.isRestoreWorldsAfterReapply = readBoolean(archive, "restore_worlds")
                packages.add(pkg)
            }
            if (packages.isEmpty()) throw IOException("Pending update contains no packages")
            val marker = DcObject()
            marker.put("job", request.getString("job"))
            marker.put("committed", false)
            write(recovery, marker)
            journal = DlcUpdateJournal.open(DlcPaths.gameDir(), directory)
            journal.capture(DlcPaths.gameDir().resolve("config/dlc_manager"))
            for (dlcRoot in DlcConfig.getDlcRoots()) {
                for (folder in listOf("info", "remote", "required", "preset", "tmp/pack", "tmp/history", "tmp/state.dc")) journal.capture(dlcRoot.resolve(folder))
            }
            DlcStateConfig.reloadFromDisk()
            for (state in DlcStateConfig.getAllStates().values) {
                state.appliedTargets?.forEach { journal.capture(DlcPaths.gameDir().resolve(it)) }
            }
            val coordinator = DlcPackUpdateCoordinator(DlcPaths.gameDir(), root)
            val version = packages.last().manifest.version ?: throw IOException("Missing version info")
            packSession = coordinator.prepareForUpdate(version.baseNew ?: version.base, version.dlcNew ?: version.dlcOld,
                readBoolean(request, "uninstall_incompatible_packs"))
            val result = DlcUpdateService.resumeUpdates(packages,
                readBoolean(request, "force_missing")) { status, _ -> log.accept(status.orEmpty()) }
            if (!result.isSuccess || result.isHelperScheduled) throw IOException(result.message)
            packSession.finishAfterSuccessfulUpdate()
            DlcConfig.reloadFromDisk(com.cozooo.dlc_manager.platform.DlcPlatformServices.isDedicatedServer())
            marker.put("committed", true)
            write(recovery, marker)
            saveResult(true, "OK", restartRequired)
            log.accept(if (restartRequired) "Pending hot update completed; restart required to reload mods" else "Pending hot update completed")
            return true
        } catch (failure: Exception) {
            recovered = false
            try {
                packSession?.restoreAfterFailedUpdate()
                if (journal != null) {
                    journal.rollback()
                    DlcUpdateHashIndex.invalidate(DlcPaths.gameDir(), root, listOf("mods"))
                    DlcConfig.reloadFromDisk(com.cozooo.dlc_manager.platform.DlcPlatformServices.isDedicatedServer())
                    DlcStateConfig.reloadFromDisk()
                    com.cozooo.dlc_manager.client.preset.DlcPresetRuntimeState.clearAll()
                    com.cozooo.dlc_manager.client.preset.DlcPresetRuntimeState.reload()
                }
                recovered = true
            } catch (restore: Exception) {
                failure.addSuppressed(restore)
            }
            val message = failure.message ?: failure.toString()
            saveResult(false, message, false, recovered)
            log.accept("Pending hot update failed: $message")
            if (!recovered) throw IOException("Pending update rollback could not complete", failure)
            return true
        } finally {
            journal?.close()
            pending.deleteIfExists()
            if (recovered) {
                recovery.deleteIfExists()
                locatorPath().deleteIfExists()
                directory?.let { DlcUpdateService.deleteRecursive(it) }
            }
        }
    }

    @JvmStatic
    fun hasPending(): Boolean {
        val root: Path? = DlcPaths.dlcRoot()
        if (root == null) return false
        val directory = locateUpdate(root)
        return directory.resolve("pending_update.dc").exists() || directory.resolve("pending_recovery.dc").exists()
    }

    @JvmStatic
    fun readResult(): DcObject? {
        val path = resultPath()
        return if (path.exists()) DcDocuments.read(path).toObject() else null
    }

    @JvmStatic
    fun acknowledgeResult() { resultPath().deleteIfExists() }

    private fun resultPath(): Path = DlcPaths.gameDir().resolve(".dlc-manager/pending_update_result.dc")

    private fun locatorPath(): Path = DlcPaths.gameDir().resolve(".dlc-manager/pending_update_location.dc")

    private fun locate(update: Path) {
        val locator = DcObject()
        locator.put("directory", DlcUpdateJournal.relativePath(DlcPaths.gameDir(), update))
        write(locatorPath(), locator)
    }

    private fun locateUpdate(root: Path): Path {
        if (!locatorPath().exists()) return root.resolve("tmp/update").toAbsolutePath().normalize()
        val directory = DcDocuments.read(locatorPath()).toObject().getString("directory")
            ?: throw IOException("Invalid pending update location")
        val path = DlcUpdateJournal.resolveRelativePath(DlcPaths.gameDir(), directory)
        if (!path.endsWith(Path.of("tmp/update"))) throw IOException("Invalid pending update location")
        return path
    }

    private fun job(update: Path, id: String): Path {
        if (!id.matches(Regex("[0-9a-fA-F-]{36}"))) throw IOException("Invalid pending update job")
        val directory = update.resolve("jobs").resolve(id).toAbsolutePath().normalize()
        var part: Path? = directory
        while (part != null && part.startsWith(update.toAbsolutePath().normalize())) {
            if (part.isSymbolicLink()) throw IOException("Invalid pending update job link")
            part = part.parent
        }
        return directory
    }

    private fun saveResult(success: Boolean, message: String, restart: Boolean, rollbackComplete: Boolean = true) {
        val result = DcObject()
        result.put("success", success)
        result.put("rollback_complete", rollbackComplete)
        result.put("message", message)
        result.put("restart_required", restart)
        write(resultPath(), result)
    }

    private fun write(path: Path, value: DcObject) { DlcDcFormatUtil.writeDocument(path, DcDocuments.fromObject(value)) }

    private fun readBoolean(obj: DcObject?, key: String): Boolean = when (val value = obj?.get(key)) {
        is DcBoolean -> value.value()
        is DcString -> value.value().toBoolean()
        else -> false
    }

    private fun readInt(obj: DcObject?, key: String): Int = when (val value = obj?.get(key)) {
        is DcNumber -> value.asInt()
        is DcString -> value.value().trim().toIntOrNull() ?: -1
        else -> -1
    }
}
