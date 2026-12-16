package com.cozooo.dlc_manager.core

import com.cozooo.dlc_manager.core.DlcDcFormatUtil.Record
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import java.nio.file.Path
import kotlin.io.path.exists

object DlcStateConfig {
    private val stateFileLock = Any()
    private var stateById: MutableMap<String, DlcState> = HashMap()
    @Volatile
    private var loaded = false

    @JvmStatic
    fun isLoaded(): Boolean {
        return loaded
    }

    @JvmStatic
    fun ensureLoaded() {
        if (!loaded) {
            load()
        }
    }

    @JvmStatic
    fun load() {
        reloadFromDisk()
        migrateStoredPaths()
        migrateStateIds()
        normalizeEnabledStates()
        for (items in DlcScanner().scan(true).values) {
            for (item in items ?: emptyList()) {
                if (item == null) continue
                val state = DlcState()
                state.enabled = item.isEnabled()
                state.mode = item.getMatchMode()
                state.root = DlcResourceHistory.relativePath(item.getDlcRoot())
                state.appliedTargets = item.getAppliedTargets().map { DlcResourceHistory.relativePath(it) }
                item.getId()?.let { stateById[it] = state }
            }
        }
        save()
        loaded = true
    }

    internal fun legacyStatePath(): Path = DlcPlatformServices.configDir().resolve("dlc_manager/state.dc")

    internal fun editStateFile(path: Path, edit: Record.() -> Unit) = synchronized(stateFileLock) {
        DlcDcFormatUtil.editRecord(path, legacyStatePath(), edit)
    }

    private class StateRoot(root: Path, val primary: Boolean) {
        val path: Path = root.resolve("tmp/state.dc")
        private val relative = DlcResourceHistory.relativePath(root)

        fun contains(id: String, state: DlcState): Boolean {
            state.root?.let { return it == relative }
            val colon = id.indexOf(':')
            val separator = id.indexOf('|')
            return if (colon >= 0 && separator > colon) id.substring(colon + 1, separator) == relative else primary
        }
    }

    private fun roots() = DlcConfig.getDlcRoots().mapIndexed { index, root -> StateRoot(root, index == 0) }

    @JvmStatic
    fun reloadFromDisk() {
        val legacy by lazy(LazyThreadSafetyMode.NONE) { readStates(legacyStatePath()) }
        val states = hashMapOf<String, DlcState>()
        for (root in roots()) {
            val loaded = if (root.path.exists()) readStates(root.path) else legacy
            for ((id, state) in loaded) if (root.contains(id, state)) states[id] = state
        }
        stateById = states
    }

    @JvmStatic
    fun save() {
        for (root in roots()) {
            val states = stateById.filter { (id, state) -> root.contains(id, state) }
            editStateFile(root.path) {
                updateCategory("DLC") {
                    retainEntries(states.keys)
                    for ((id, state) in states) editSection(id) {
                        this["enabled"] = state.enabled
                        this["root"] = state.root
                        this["mode"] = state.mode
                        val targets = state.appliedTargets
                        if (targets == null) remove("appliedTargets") else this["appliedTargets"] = targets
                    }
                }
            }
        }
    }

    private fun readStates(path: Path): Map<String, DlcState> {
        val root = DlcDcFormatUtil.readRecord(path) ?: return emptyMap()
        val stored = root.category("DLC") ?: root.category("stateById")
        return buildMap {
            stored?.forEachSection { id, record -> put(id, record.toState()) }
            if (isEmpty()) root.forEachSection { id, record ->
                if (id.isBlank() || id.equals("DLC", true) || id.equals("stateById", true) || id.equals("presets", true)) {
                    return@forEachSection
                }
                if (record.text("enabled") != null || record.stringList("appliedTargets") != null) put(id, record.toState())
            }
        }
    }

    private fun Record.toState() = DlcState().also {
        it.enabled = text("enabled").toBoolean()
        it.root = text("root")
        it.mode = text("mode") ?: "hash"
        it.appliedTargets = stringList("appliedTargets")
    }

    @JvmStatic
    fun getState(id: String?): DlcState? {
        return stateById[id]
    }

    @JvmStatic
    fun setState(id: String?, state: DlcState?) {
        if (id == null || state == null) {
            return
        }
        stateById[id] = state
    }

    @JvmStatic
    fun getAllStates(): Map<String, DlcState> = stateById.toMap()

    class DlcState {
        @JvmField
        var enabled: Boolean = false

        @JvmField var root: String? = null
        @JvmField var mode: String = "hash"

        @JvmField
        var appliedTargets: List<String>? = null
    }

    private fun migrateStoredPaths(): Boolean {
        if (stateById.isEmpty()) {
            return false
        }
        val gameDir = DlcPaths.gameDir().toAbsolutePath().normalize()
        val gameReal = try {
            gameDir.toRealPath()
        } catch (_: Exception) {
            null
        }
        var changed = false
        for (state in stateById.values) {
            if (state.root != null) {
                val storedRoot = DlcPaths.parsePathLenient(state.root)
                if (storedRoot != null && storedRoot.isAbsolute) {
                    state.root = DlcResourceHistory.relativePath(storedRoot)
                    changed = true
                }
            }
            val applied = state.appliedTargets
            if (applied.isNullOrEmpty()) {
                continue
            }
            val migrated = ArrayList<String>()
            var localChanged = false
            for (raw in applied) {
                if (raw.isBlank()) {
                    continue
                }
                val path = DlcPaths.parsePathLenient(raw)
                if (path == null) {
                    localChanged = true
                    continue
                }
                if (path.isAbsolute) {
                    val normalized = path.toAbsolutePath().normalize()
                    var converted = false
                    if (gameReal != null) {
                        try {
                            val pathReal = normalized.toRealPath()
                            if (pathReal.startsWith(gameReal)) {
                                migrated.add(gameReal.relativize(pathReal).toString())
                                localChanged = true
                                converted = true
                            }
                        } catch (_: Exception) {
                        }
                    }
                    if (!converted && normalized.startsWith(gameDir)) {
                        migrated.add(gameDir.relativize(normalized).toString())
                        localChanged = true
                        converted = true
                    }
                    if (!converted) {
                        migrated.add(DlcResourceHistory.relativePath(normalized))
                        localChanged = true
                    }
                } else {
                    migrated.add(path.toString())
                    if (raw != path.toString()) {
                        localChanged = true
                    }
                }
            }
            if (localChanged || migrated.size != applied.size) {
                state.appliedTargets = migrated
                changed = true
            }
        }
        return changed
    }

    private fun migrateStateIds(): Boolean {
        if (stateById.isEmpty()) {
            return false
        }
        val gameDir = DlcPaths.gameDir().toAbsolutePath().normalize()
        val gameReal = try {
            gameDir.toRealPath()
        } catch (_: Exception) {
            null
        }
        var changed = false
        val migrated = HashMap<String, DlcState>()
        for ((key, state) in stateById) {
            val newKey = migrateIdKey(key, gameDir, gameReal)
            if (newKey != key) {
                changed = true
            }
            val existing = migrated[newKey]
            if (existing == null) {
                migrated[newKey] = state
            } else if (state.enabled && !existing.enabled) {
                migrated[newKey] = state
            }
        }
        if (changed) {
            stateById = migrated
        }
        return changed
    }

    private fun normalizeEnabledStates(): Boolean {
        if (stateById.isEmpty()) {
            return false
        }
        var changed = false
        for (state in stateById.values) {
            if (!state.enabled) {
                continue
            }
            val applied = state.appliedTargets
            if (applied.isNullOrEmpty()) {
                state.enabled = false
                changed = true
                continue
            }
            var allExist = true
            for (raw in applied) {
                if (raw.isBlank()) {
                    allExist = false
                    break
                }
                val path = resolveStoredPath(raw)
                if (!path.exists()) {
                    allExist = false
                    break
                }
            }
            if (!allExist) {
                state.enabled = false
                changed = true
            }
        }
        return changed
    }

    private fun resolveStoredPath(raw: String?): Path {
        if (raw == null) {
            return DlcPaths.gameDir()
        }
        val path = DlcPaths.parsePathLenient(raw)
        if (path == null) {
            return DlcPaths.gameDir().resolve("__invalid_path__")
        }
        return if (path.isAbsolute) path else DlcPaths.gameDir().resolve(path)
    }

    private fun migrateIdKey(key: String?, gameDir: Path, gameReal: Path?): String {
        if (key == null) {
            return ""
        }
        val colon = key.indexOf(':')
        val pipe = key.lastIndexOf('|')
        if (colon < 0 || pipe < 0 || pipe <= colon) {
            return key
        }
        val prefix = key.substring(0, colon + 1)
        val rootPart = key.substring(colon + 1, pipe)
        val suffix = key.substring(pipe)
        if (rootPart.isBlank()) {
            return key
        }
        try {
            val rootPath = DlcPaths.parsePathLenient(rootPart) ?: return key
            if (!rootPath.isAbsolute) {
                return key
            }
            val normalized = rootPath.toAbsolutePath().normalize()
            if (gameReal != null) {
                try {
                    val rootReal = normalized.toRealPath()
                    if (rootReal.startsWith(gameReal)) {
                        val relative = gameReal.relativize(rootReal).toString()
                        return prefix + relative + suffix
                    }
                } catch (_: Exception) {
                }
            }
            if (normalized.startsWith(gameDir)) {
                val relative = gameDir.relativize(normalized).toString()
                return prefix + relative + suffix
            }
        } catch (_: Exception) {
        }
        return key
    }
}
