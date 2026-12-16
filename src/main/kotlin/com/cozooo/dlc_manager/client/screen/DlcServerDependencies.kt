package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.server.DlcServerItem

internal fun String?.normalizedServerId() = this?.trim()?.lowercase()?.takeIf(String::isNotEmpty)

internal class DlcServerDependencies(items: List<DlcServerItem>) {
    private val dependents = mutableMapOf<String, MutableList<DlcServerItem>>()

    init {
        for (item in items) {
            for (dependency in item.dependencies) {
                val key = dependency.normalizedServerId() ?: continue
                dependents.getOrPut(key) { mutableListOf() }.add(item)
            }
        }
    }

    fun expand(roots: Collection<String>, visit: (DlcServerItem) -> Unit = {}): Set<String> {
        val seen = roots.toMutableSet()
        val pending = ArrayDeque(seen)
        while (pending.isNotEmpty()) {
            for (item in dependents[pending.removeFirst()].orEmpty()) {
                visit(item)
                val id = item.identifier.normalizedServerId() ?: continue
                if (seen.add(id)) pending.addLast(id)
            }
        }
        return seen
    }

    fun disable(roots: Collection<DlcServerItem>) {
        roots.forEach { it.enabled = false }
        expand(roots.mapNotNull { it.identifier.normalizedServerId() }) { it.enabled = false }
    }
}
