package com.cozooo.dlc_manager.client.sync

import com.cozooo.dclanguage.DcDocuments
import com.cozooo.dclanguage.DcObject
import com.cozooo.dclanguage.DcString
import com.cozooo.dlc_manager.sync.DlcSyncFailure
import com.cozooo.dlc_manager.sync.DlcSyncModel
import com.cozooo.dlc_manager.sync.DlcSyncModel.*
import com.cozooo.dlc_manager.core.*
import com.cozooo.dlc_manager.client.remote.*
import com.cozooo.dlc_manager.client.required.*
import com.cozooo.dlc_manager.client.update.DlcUpdateJournal
import com.cozooo.dlc_manager.sync.DlcSyncArchive
import com.google.gson.JsonObject
import java.nio.file.FileVisitResult.CONTINUE
import java.nio.file.Path
import java.util.function.BooleanSupplier
import kotlin.io.path.*

class DlcSyncAdapter @JvmOverloads constructor(private val quiesce: Quiesce = Quiesce {}) : Adapter {
    private val configuredRoots = DlcConfig.getDlcRoots().map { it.toAbsolutePath().normalize() }
    private val content = DlcSyncContent(configuredRoots)
    private val game = DlcPaths.gameDir().toAbsolutePath().normalize()
    private val aliases = mutableMapOf<String, Path>()
    private val previous = mutableMapOf<String, DlcItem>()
    override fun quiesce(canceled: BooleanSupplier) = quiesce.await(canceled)
    override fun workDirectory(): Path = configuredRoots.first().resolve("tmp/sync")
    private fun id(root: Path, path: Path?): String {
        val normalized = path?.toAbsolutePath()?.normalize() ?: throw DlcSyncFailure("invalid_path")
        if (!normalized.startsWith(root) || normalized == root) throw DlcSyncFailure("outside_root")
        return "${configuredRoots.indexOf(root)}:" + normalized.relativeTo(root).invariantSeparatorsPathString
    }
    override fun resolve(id: String): Path {
        if (id.startsWith("manager:")) return content.managerPath(id)
        val colon = id.indexOf(':')
        if (colon <= 0) throw DlcSyncFailure("invalid_resource")
        val index = id.substring(0, colon).toIntOrNull() ?: throw DlcSyncFailure("invalid_root")
        if (index !in configuredRoots.indices) throw DlcSyncFailure("root_missing")
        val relative = id.substring(colon + 1)
        if (relative.isBlank() || relative.contains('\\') || relative.contains(':') || relative.split('/').any { it.isEmpty() || it == "." || it == ".." }) throw DlcSyncFailure("invalid_path")
        val root = configuredRoots[index]
        val path = aliases[id] ?: root.resolve(relative).normalize()
        if (!path.startsWith(root) || path == root) throw DlcSyncFailure("outside_root")
        var part: Path? = path
        while (part != null && part.startsWith(root)) { if (part.isSymbolicLink()) throw DlcSyncFailure("symbolic_path"); part = part.parent }
        return path
    }
    fun completionTargets(rows: List<Row>, succeeded: Set<String>, mode: Mode): Map<Path, Direction> {
        if (mode != Mode.CONFIG || succeeded.isEmpty()) return emptyMap()
        return buildMap {
            for (row in rows) {
                if (row.key !in succeeded || !DlcSyncModel.usesResources(row.source)) continue
                val resources = row.target?.resources.orEmpty()
                if (resources.isNotEmpty() && resources.all { it.size >= 0 && it.hash != null }) continue
                put(resolve(row.key), row.direction)
            }
        }
    }

    private fun file(root: Path, path: Path?, config: Boolean): File = file(root, path, path, config)
    private fun file(root: Path, path: Path?, canonical: Path?, config: Boolean): File {
        if (path == null) throw DlcSyncFailure("filename_missing")
        val id = id(root, canonical)
        if (!config) aliases[id] = path.toAbsolutePath().normalize()
        resolve(id)
        return if (path.exists()) File(id, DlcSyncArchive.size(path), DlcFileMatch.hash(path)) else File(id, -1, null)
    }
    private fun items() = DlcScanner().scan(false).values.filterNotNull().flatMap { it.filterNotNull() }
    private fun DlcItem.source() = getSourcePath()?.toAbsolutePath()?.normalize()

    private fun remoteItem(root: Path, entry: DlcRemoteEntry, scanned: Map<Path, DlcItem>? = null): Item {
        val data = entry.getTargetPath()
        val target = data?.toAbsolutePath()?.normalize()
        val item = target?.let { path -> if (scanned == null) items().lastOrNull { it.source() == path } else scanned[path] }
        val enabled = item?.isEnabled() ?: if (entry.type == DlcType.DLC_PACK) null else false
        val resources = listOfNotNull(data?.let { file(root, it, entry.resolveTargetPath(it.name), false) })
        return Item(id(root, entry.configPath), entry.dlcIdentifier, file(root, entry.configPath, true), resources, enabled, entry.getDisplayNames(), entry.getTips())
    }

    private fun requiredItem(root: Path, entry: DlcRequiredEntry): Item {
        val name = DlcRequiredService.resolveExistingFileName(entry)?.takeIf { it.isNotBlank() } ?: entry.requiredFileName
        val resources = listOfNotNull(name?.takeIf { it.isNotBlank() }?.let {
            file(root, entry.resolveRequiredPath(it), entry.resolveDownloadPath(it), false)
        })
        val config = file(root, entry.configPath, true)
        val document = DlcDcConfigIO.read(entry.configPath, DlcDcConfigIO.Layout.GENERIC)
        return Item(config.id, entry.getIdentifier(), config, resources, null, localized(document, "DisplayName"), localized(document, "tip"))
    }

    private fun localized(document: DcObject?, category: String) = buildMap {
        val values = DlcDcConfigIO.getObjectIgnoreCase(document, category) ?: return@buildMap
        for ((key, value) in values.entrySet()) {
            val language = DlcDcConfigIO.normalizeLangKey(key) ?: continue
            if (value is DcString) put(language, value.asString())
        }
    }

    private fun synchronizable(path: Path?): Boolean {
        if (path == null) return false
        val name = path.name
        return DlcDcFormatUtil.isDcName(name) && !name.equals("notice.dc", true) && !name.equals("_metadata.dc", true)
    }
    @OptIn(ExperimentalPathApi::class)
    private fun validateConfigurations(root: Path, category: String, depth: Int) {
        val directory = root.resolve(category)
        if (!directory.exists()) return
        resolve(id(root, directory))
        val redirect = root.resolve("remote/redirect")
        directory.visitFileTree(maxDepth = depth) {
            onPreVisitDirectory { _, _ ->
                checkComparison()
                CONTINUE
            }
            onVisitFile { path, _ ->
                checkComparison()
                if (!path.startsWith(redirect) && synchronizable(path) && path.isRegularFile()) {
                    resolve(id(root, path))
                    DcDocuments.read(path)
                }
                CONTINUE
            }
        }
    }

    private fun checkComparison() {
        if (Thread.currentThread().isInterrupted) throw DlcSyncFailure("comparison_canceled")
    }

    override fun manifest(): List<Item> = buildList {
        val scanned = buildMap {
            for (item in items()) item.source()?.let { put(it, item) }
        }
        for (root in configuredRoots) {
            validateConfigurations(root, "remote", Int.MAX_VALUE)
            validateConfigurations(root, "required", 1)
            for (entry in DlcRemoteLoader.load(root)) {
                checkComparison()
                if (synchronizable(entry.configPath)) add(remoteItem(root, entry, scanned))
            }
            for (entry in DlcRequiredLoader.load(root)) {
                checkComparison()
                if (synchronizable(entry.configPath)) add(requiredItem(root, entry))
            }
        }
        addAll(content.manifest())
    }

    private fun auxiliary(key: String) = key.startsWith("manager:") || key.substringAfter(':').startsWith("preset/") || key.substringAfter(':').startsWith("update/")
    override fun item(key: String): Item {
        validateKey(key)
        if (auxiliary(key)) return content.item(key, resolve(key))
        val root = configuredRoots[key.substringBefore(':').toInt()]
        if (key.substringAfter(':').startsWith("remote/")) {
            val entry = DlcRemoteLoader.loadSingle(resolve(key), root) ?: throw DlcSyncFailure("invalid_remote")
            return remoteItem(root, entry)
        }
        return requiredItem(root, required(key))
    }
    override fun validateKey(key: String) {
        val path = resolve(key)
        val relative = key.substringAfter(':')
        if (key.startsWith("manager:")) return
        if (relative.startsWith("preset/") && DlcDcFormatUtil.isDcName(relative)) return
        if (relative.startsWith("update/") && relative.indexOf('/', 7) < 0 && relative.endsWith(".zip", ignoreCase = true)) return
        if ((!relative.startsWith("remote/") && !relative.startsWith("required/")) || relative.startsWith("remote/redirect/") ||
            !DlcDcFormatUtil.isDcName(relative) || path.name.equals("notice.dc", true) || path.name.equals("_metadata.dc", true)) throw DlcSyncFailure("not_config")
        if (!previous.containsKey(key) && relative.startsWith("remote/") && path.isRegularFile()) {
            val entry = DlcRemoteLoader.loadSingle(path, configuredRoots[key.substringBefore(':').toInt()])
            val target = entry?.getTargetPath()?.toAbsolutePath()?.normalize() ?: return
            items().lastOrNull { it.source() == target }?.let { previous[key] = it }
        }
    }
    override fun validateIncoming(item: Item) {
        if (DlcSyncModel.category(item) == Category.UPDATE && item.key !in DlcSyncModel.eligibleUpdates(listOf(item), content.manifest()))
            throw DlcSyncFailure("update_version")
    }
    override fun writeSettings(key: String, settings: JsonObject, journal: Journal) {
        if (key != "manager:config.dc") throw DlcSyncFailure("not_settings")
        DlcSyncSettings.write(content.managerPath(key), settings, journal)
    }
    override fun journal(directory: Path): Journal {
        val presetPaths = com.cozooo.dlc_manager.client.preset.DlcPresetRuntimeState.getAppliedDisabledRelativePathsByPreset()
        val journal = DlcUpdateJournal.openSync(game, directory)
        try {
            mark(directory, "pending")
            journal.capture(com.cozooo.dlc_manager.client.preset.DlcPresetStateStore.getStatePath())
            for (root in configuredRoots) {
                journal.capture(root.resolve("tmp/state.dc"))
                journal.capture(root.resolve("tmp/dlc/history.dc"))
                journal.capture(root.resolve("tmp/required/history.dc"))
            }
        } catch (error: Exception) { journal.close(); throw error }
        return object : Journal {
            override fun capture(path: Path) = journal.capture(path)
            override fun rollback() { journal.rollback(); reload(); com.cozooo.dlc_manager.client.preset.DlcPresetRuntimeState.setAppliedDisabledRelativePathsByPreset(presetPaths); mark(directory, "restored") }
            override fun commit() = mark(directory, "committed")
            override fun close() = journal.close()
        }
    }
    override fun prepare(key: String, force: Boolean, canceled: BooleanSupplier, progress: Progress) {
        validateKey(key)
        if (auxiliary(key)) return
        val config = resolve(key)
        val root = configuredRoots[key.substringBefore(':').toInt()]
        DlcUpdateJournal.beforeWrite(config)
        if (key.substringAfter(':').startsWith("remote/")) {
            val entry = DlcRemoteLoader.loadSingle(config, root) ?: throw DlcSyncFailure("invalid_remote")
            var target = entry.getTargetPath()
            if (force && target != null && target.exists()) {
                DlcUpdateJournal.beforeWrite(target)
                DlcResourceHistory.delete(target)
                target = entry.getTargetPath()
            }
            if (target == null || !target.exists()) DlcRemoteService.downloadOne(entry,
                { done, total -> progress.update("downloading", key, done, total) }, { canceled.asBoolean })
        } else {
            val entry = required(key)
            val existing = DlcRequiredService.resolveExistingFileName(entry)
            if (force && existing != null) { val path = entry.resolveRequiredPath(existing) ?: throw DlcSyncFailure("resource_missing", key); DlcUpdateJournal.beforeWrite(path); DlcResourceHistory.delete(path) }
            val available = DlcRequiredService.resolveExistingFileName(entry)
            if (available?.let { entry.resolveRequiredPath(it) }?.isRegularFile() != true) DlcRequiredService.downloadOne(entry,
                { done, total -> progress.update("downloading", key, done, total) }, { canceled.asBoolean })
        }
    }
    private fun required(key: String): DlcRequiredEntry {
        val config = resolve(key)
        for (root in configuredRoots) for (entry in DlcRequiredLoader.load(root)) if (entry.configPath?.toAbsolutePath()?.normalize() == config) return entry
        throw DlcSyncFailure("invalid_required")
    }
    override fun apply(key: String, enabled: Boolean?, journal: Journal, canceled: BooleanSupplier): Boolean {
        validateKey(key)
        if (canceled.asBoolean) throw DlcSyncFailure("canceled")
        if (auxiliary(key)) {
            val value = content.item(key, resolve(key))
            if (DlcSyncModel.category(value) == Category.UPDATE) { validateIncoming(value); return false }
            if (DlcSyncModel.category(value) == Category.PRESET) return enabled == null || DlcSyncPresets.apply(value.identifier ?: throw DlcSyncFailure("preset_missing", key), enabled) { canceled.asBoolean }
            return true
        }
        if (key.substringAfter(':').startsWith("required/")) {
            val entry = required(key)
            DlcRequiredInstaller.install(entry) { path -> if (canceled.asBoolean) throw DlcSyncFailure("canceled"); journal.capture(path) }
            return entry.resolveInstallationTargets(DlcRequiredService.resolveExistingFileName(entry)).isNotEmpty()
        }
        val root = configuredRoots[key.substringBefore(':').toInt()]
        val remote = DlcRemoteLoader.loadSingle(resolve(key), root) ?: throw DlcSyncFailure("remote_missing")
        val target = remote.getTargetPath() ?: throw DlcSyncFailure("remote_missing")
        if (!target.exists()) throw DlcSyncFailure("remote_missing")
        if (remote.type == DlcType.DLC_PACK) return false
        val normalizedTarget = target.toAbsolutePath().normalize()
        for (item in items()) if (item.source() == normalizedTarget) {
            val old = previous[key]
            val restart = item.isEnabled() || enabled == true || old?.isEnabled() == true
            if (old != null && old.getId() != item.getId() && old.isEnabled()) { old.setEnabled(false); DlcApplier.applySynced(old) }
            if (enabled != null) item.setEnabled(enabled)
            DlcApplier.applySynced(item)
            return restart
        }
        throw DlcSyncFailure("apply")
    }
    private fun mark(directory: Path, status: String) {
        val data = DcObject(); data.put("status", status)
        if (!DlcDcFormatUtil.writeGenericFresh(directory.resolve("sync.dc"), data)) throw DlcSyncFailure("recovery_save")
    }
    override fun recoverOperation(operation: String) {
        java.util.UUID.fromString(operation)
        restore(workDirectory().resolve(operation), true)
    }
    override fun recover() = restore(workDirectory(), false)
    @OptIn(ExperimentalPathApi::class)
    private fun restore(directory: Path, committed: Boolean) {
        if (!directory.isDirectory()) return
        var restored = false
        for (path in directory.walk().filter { it.name == "sync.dc" }.sortedDescending()) {
            val data = DlcDcConfigIO.read(path, DlcDcConfigIO.Layout.GENERIC) ?: throw DlcSyncFailure("invalid_recovery", "$path")
            val status = DlcDcConfigIO.getStringIgnoreCase(data, "status")
            if (status != "pending" && !(committed && status == "committed")) continue
            DlcUpdateJournal.open(game, path.parent).use { it.rollback() }
            mark(path.parent, "restored")
            restored = true
        }
        reload()
        if (restored) com.cozooo.dlc_manager.client.preset.DlcPresetRuntimeState.setAppliedDisabledRelativePathsByPreset(com.cozooo.dlc_manager.client.preset.DlcPresetRuntimeState.getDesiredDisabledRelativePathsByPreset())
    }
    override fun reload() { DlcStateConfig.reloadFromDisk(); DlcRuntimeState.updateItemIndex(items()); DlcSyncPresets.reload() }
}
