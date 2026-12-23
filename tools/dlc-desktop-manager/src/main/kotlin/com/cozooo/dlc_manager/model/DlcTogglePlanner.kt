package com.cozooo.dlc_manager.model

object DlcTogglePlanner {
    data class Item(
        val id: String,
        val identifier: String?,
        val enabled: Boolean,
        val dependencies: List<String> = emptyList(),
        val conflicts: List<String> = emptyList(),
        val allowEnableByAll: Boolean = true,
        val alarm: Boolean = false,
        val hidden: Boolean = false,
    )

    data class Conflict(val leftId: String, val rightId: String)

    data class Dependency(val itemId: String, val dependencyId: String)

    data class EnablePlan(
        val idsToEnable: List<String> = emptyList(),
        val dependencies: List<Dependency> = emptyList(),
        val conflicts: List<Conflict> = emptyList(),
        val hasAlarm: Boolean = false,
    )

    fun planEnable(allItems: Collection<Item>?, selectedIds: Collection<String>?): EnablePlan {
        val byId = indexById(allItems)
        val byIdentifier = indexByIdentifier(allItems)
        val closure = mutableListOf<Item>()
        val dependencies = mutableListOf<Dependency>()
        val visiting = LinkedHashSet<String>()
        val visited = LinkedHashSet<String>()
        val dependencyLines = LinkedHashSet<String>()
        val selected = selectedIds.orEmpty().filterTo(LinkedHashSet()) { it.isNotBlank() }

        for (id in selectedIds.orEmpty()) {
            visitDependencies(byId[id], byId, byIdentifier, visiting, visited, closure, dependencies, dependencyLines, selected)
        }

        val ids = mutableListOf<String>()
        val planned = LinkedHashSet<String>()
        var hasAlarm = false
        for (item in closure) {
            if (item.id.isBlank()) continue
            if (!item.enabled) {
                ids += item.id
                planned += item.id
            }
            hasAlarm = hasAlarm || item.alarm
        }
        val conflicts = collectConflicts(closure, byId, byIdentifier, planned)
        return EnablePlan(ids, dependencies, conflicts, hasAlarm)
    }

    fun planDisable(allItems: Collection<Item>?, selectedIds: Collection<String>?): List<String> {
        val byId = indexById(allItems)
        val byIdentifier = indexByIdentifier(allItems)
        val out = LinkedHashSet<String>()
        for (id in selectedIds.orEmpty()) {
            collectDependents(id, byId, out)
        }
        collectHiddenDependenciesToDisable(byId, byIdentifier, out)
        return out.toList()
    }

    fun collectConflictsForIds(allItems: Collection<Item>?, selectedIds: Collection<String>?): List<Conflict> {
        val byId = indexById(allItems)
        val byIdentifier = indexByIdentifier(allItems)
        val selectedItems = mutableListOf<Item>()
        val planned = LinkedHashSet<String>()
        for (id in selectedIds.orEmpty()) {
            val item = byId[id] ?: continue
            if (item.id.isBlank()) continue
            selectedItems += item
            if (!item.enabled) planned += item.id
        }
        return collectConflicts(selectedItems, byId, byIdentifier, planned)
    }

    fun filterConflictTargetIds(selectedIds: Collection<String>?, conflicts: Collection<Conflict>?): List<String> {
        if (selectedIds.isNullOrEmpty() || conflicts.isNullOrEmpty()) {
            return selectedIds?.toList().orEmpty()
        }
        val selected = selectedIds.filterTo(LinkedHashSet()) { it.isNotBlank() }
        val skipped = LinkedHashSet<String>()
        for (conflict in conflicts) {
            if (conflict.leftId in selected) skipped += conflict.leftId
            if (conflict.rightId in selected) skipped += conflict.rightId
        }
        return selected.filterNot { it in skipped }
    }

    private fun visitDependencies(
        item: Item?,
        byId: Map<String, Item>,
        byIdentifier: Map<String, Item>,
        visiting: MutableSet<String>,
        visited: MutableSet<String>,
        out: MutableList<Item>,
        dependencies: MutableList<Dependency>,
        dependencyLines: MutableSet<String>,
        selectedIds: Set<String>,
    ) {
        if (item == null || item.id.isBlank() || item.id in visited || item.id in visiting) return
        visiting += item.id
        for (dep in item.dependencies) {
            val depItem = byIdentifier[dep] ?: byId[dep]
            if (depItem != null && depItem.id.isNotBlank() && !depItem.enabled && depItem.id !in selectedIds) {
                val key = "${item.id}\u0000${depItem.id}"
                if (dependencyLines.add(key)) {
                    dependencies += Dependency(item.id, depItem.id)
                }
            }
            visitDependencies(depItem, byId, byIdentifier, visiting, visited, out, dependencies, dependencyLines, selectedIds)
        }
        visiting -= item.id
        visited += item.id
        out += item
    }

    private fun collectConflicts(
        closure: List<Item>,
        byId: Map<String, Item>,
        byIdentifier: Map<String, Item>,
        plannedIds: Set<String>,
    ): List<Conflict> {
        val conflicts = mutableListOf<Conflict>()
        val seen = LinkedHashSet<String>()
        for (item in closure) {
            if (item.id.isBlank()) continue
            for (conflictId in item.conflicts) {
                val other = byIdentifier[conflictId] ?: byId[conflictId] ?: continue
                if (other.id.isBlank()) continue
                if (!other.enabled && other.id !in plannedIds) continue
                addConflict(conflicts, seen, item.id, other.id)
            }
        }
        for (existing in byId.values) {
            if (existing.id.isBlank() || !existing.enabled || existing.id in plannedIds) continue
            for (conflictId in existing.conflicts) {
                val other = byIdentifier[conflictId] ?: byId[conflictId] ?: continue
                if (other.id.isBlank() || other.id !in plannedIds) continue
                addConflict(conflicts, seen, existing.id, other.id)
            }
        }
        return conflicts
    }

    private fun addConflict(conflicts: MutableList<Conflict>, seen: MutableSet<String>, left: String, right: String) {
        if (left.isBlank() || right.isBlank()) return
        val ordered = if (left.compareTo(right, ignoreCase = true) <= 0) left to right else right to left
        val key = "${ordered.first}\u0000${ordered.second}"
        if (seen.add(key)) {
            conflicts += Conflict(ordered.first, ordered.second)
        }
    }

    private fun collectDependents(id: String, byId: Map<String, Item>, out: MutableSet<String>) {
        if (id.isBlank() || !out.add(id)) return
        val identifier = byId[id]?.identifier ?: id
        for (item in byId.values) {
            if (!item.enabled || item.id.isBlank() || item.id in out) continue
            if (id in item.dependencies || identifier in item.dependencies) {
                collectDependents(item.id, byId, out)
            }
        }
    }

    private fun collectHiddenDependenciesToDisable(
        byId: Map<String, Item>,
        byIdentifier: Map<String, Item>,
        disabledIds: MutableSet<String>,
    ) {
        val candidates = LinkedHashSet<String>()
        for (id in disabledIds.toList()) {
            collectHiddenDependencies(byId[id], byId, byIdentifier, candidates, LinkedHashSet())
        }
        for (candidateId in candidates) {
            val candidate = byId[candidateId] ?: continue
            if (!candidate.hidden) continue
            if (!hasEnabledDependentOutsideDisabled(candidate, byId, disabledIds)) {
                disabledIds += candidateId
            }
        }
    }

    private fun collectHiddenDependencies(
        item: Item?,
        byId: Map<String, Item>,
        byIdentifier: Map<String, Item>,
        out: MutableSet<String>,
        visited: MutableSet<String>,
    ) {
        if (item == null || item.id.isBlank() || !visited.add(item.id)) return
        for (dep in item.dependencies) {
            val depItem = byIdentifier[dep] ?: byId[dep] ?: continue
            if (depItem.hidden) out += depItem.id
            collectHiddenDependencies(depItem, byId, byIdentifier, out, visited)
        }
    }

    private fun hasEnabledDependentOutsideDisabled(
        candidate: Item,
        byId: Map<String, Item>,
        disabledIds: Set<String>,
    ): Boolean = byId.values.any { item ->
        item.enabled && item.id !in disabledIds &&
            (candidate.id in item.dependencies || (candidate.identifier != null && candidate.identifier in item.dependencies))
    }

    private fun indexById(items: Collection<Item>?): Map<String, Item> =
        items.orEmpty().filter { it.id.isNotBlank() }.associateByTo(LinkedHashMap()) { it.id }

    private fun indexByIdentifier(items: Collection<Item>?): Map<String, Item> =
        items.orEmpty().filter { !it.identifier.isNullOrBlank() }.associateByTo(LinkedHashMap()) { it.identifier!! }
}
