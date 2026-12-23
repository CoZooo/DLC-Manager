package com.cozooo.dlc_manager.model

import com.cozooo.dlc_manager.client.preset.DlcPresetEntry
import java.util.Locale

class PresetFlow<T>(
    private val idProvider: (T) -> String?,
    private val enabledProvider: (T) -> Boolean,
) {
    private val pendingEnabled = LinkedHashMap<String, Boolean>()

    fun hasPendingChanges(): Boolean = pendingEnabled.isNotEmpty()

    fun pendingChanges(): Map<String, Boolean> = LinkedHashMap(pendingEnabled)

    fun clear() {
        pendingEnabled.clear()
    }

    fun effectiveEnabled(entry: T?): Boolean {
        val id = idOf(entry)
        return pendingEnabled[id] ?: originalEnabled(entry)
    }

    fun isPending(entry: T?): Boolean {
        val id = idOf(entry)
        val pending = pendingEnabled[id]
        return pending != null && pending != originalEnabled(entry)
    }

    fun setPending(entry: T?, enabled: Boolean) {
        val id = idOf(entry)
        if (id.isBlank()) return
        if (enabled == originalEnabled(entry)) {
            pendingEnabled.remove(id)
        } else {
            pendingEnabled[id] = enabled
        }
    }

    fun setAll(entries: List<T>?, enabled: Boolean) {
        entries.orEmpty().forEach { setPending(it, enabled) }
    }

    private fun idOf(entry: T?): String = entry?.let(idProvider).orEmpty()

    private fun originalEnabled(entry: T?): Boolean = entry != null && enabledProvider(entry)
}

object PresetResolver {
    private const val PRESET_REF_PREFIX = "preset:"

    fun byId(entries: List<DlcPresetEntry>?): Map<String, DlcPresetEntry> = buildMap {
        for (entry in entries.orEmpty()) {
            val id = entry.id
            if (!id.isNullOrBlank()) put(id, entry)
        }
    }

    fun resolveEnableIdentifiers(
        presetId: String?,
        presetsById: Map<String, DlcPresetEntry>?,
        itemExists: ((String) -> Boolean)? = null,
    ): Set<String> = resolveEnable(presetId, presetsById, itemExists, LinkedHashMap(), LinkedHashSet())

    fun resolveConflictIdentifiers(
        presetId: String?,
        presetsById: Map<String, DlcPresetEntry>?,
        itemExists: ((String) -> Boolean)? = null,
    ): Set<String> = resolveConflicts(
        presetId,
        presetsById,
        itemExists,
        LinkedHashMap(),
        LinkedHashMap(),
        LinkedHashSet(),
        LinkedHashSet(),
    )

    fun normalizeIdentifier(identifier: String?): String =
        identifier.orEmpty().trim().lowercase(Locale.ROOT)

    private fun resolveEnable(
        presetId: String?,
        presetsById: Map<String, DlcPresetEntry>?,
        itemExists: ((String) -> Boolean)?,
        cache: MutableMap<String, Set<String>>,
        stack: MutableSet<String>,
    ): Set<String> {
        if (presetId.isNullOrBlank()) return emptySet()
        cache[presetId]?.let { return it }
        if (!stack.add(presetId)) return emptySet()
        val preset = presetsById?.get(presetId)
        if (preset == null) {
            stack.remove(presetId)
            return emptySet()
        }
        val result = LinkedHashSet<String>()
        for (token in preset.enable) {
            val value = token.trim()
            if (value.isBlank()) continue
            val refId = resolvePresetReference(value, presetsById, itemExists)
            if (refId != null) {
                result.addAll(resolveEnable(refId, presetsById, itemExists, cache, stack))
            } else {
                result += value
            }
        }
        stack.remove(presetId)
        return result.toSet().also { cache[presetId] = it }
    }

    private fun resolveConflicts(
        presetId: String?,
        presetsById: Map<String, DlcPresetEntry>?,
        itemExists: ((String) -> Boolean)?,
        enableCache: MutableMap<String, Set<String>>,
        conflictCache: MutableMap<String, Set<String>>,
        stack: MutableSet<String>,
        enableStack: MutableSet<String>,
    ): Set<String> {
        if (presetId.isNullOrBlank()) return emptySet()
        conflictCache[presetId]?.let { return it }
        if (!stack.add(presetId)) return emptySet()
        val preset = presetsById?.get(presetId)
        if (preset == null) {
            stack.remove(presetId)
            return emptySet()
        }
        val result = LinkedHashSet<String>()
        for (token in preset.conflicts) {
            val value = token.trim()
            if (value.isBlank()) continue
            val refId = resolvePresetReference(value, presetsById, itemExists)
            if (refId != null) {
                result.addAll(resolveEnable(refId, presetsById, itemExists, enableCache, enableStack))
            } else {
                result += value
            }
        }
        stack.remove(presetId)
        return result.toSet().also { conflictCache[presetId] = it }
    }

    private fun resolvePresetReference(
        token: String?,
        presetsById: Map<String, DlcPresetEntry>?,
        itemExists: ((String) -> Boolean)?,
    ): String? {
        if (token.isNullOrBlank()) return null
        var forcedPreset = false
        var value = token.trim()
        if (value.startsWith(PRESET_REF_PREFIX, ignoreCase = true)) {
            forcedPreset = true
            value = value.substring(PRESET_REF_PREFIX.length).trim()
            if (value.isBlank()) return null
        }
        val presetId = findPresetId(value, presetsById) ?: return null
        if (!forcedPreset && itemExists?.invoke(value) == true) return null
        return presetId
    }

    private fun findPresetId(value: String, presetsById: Map<String, DlcPresetEntry>?): String? {
        if (value.isBlank() || presetsById.isNullOrEmpty()) return null
        presetsById[value]?.id?.takeIf { it.isNotBlank() }?.let { return it }
        for (entry in presetsById.values) {
            val id = entry.id?.takeIf { it.isNotBlank() } ?: continue
            if (id.equals(value, ignoreCase = true)) return id
            if (!entry.fileName.isNullOrBlank() && entry.fileName.equals(value, ignoreCase = true)) return id
        }
        return null
    }
}
