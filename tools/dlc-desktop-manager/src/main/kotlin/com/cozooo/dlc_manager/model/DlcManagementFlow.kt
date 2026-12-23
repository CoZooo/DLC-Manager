package com.cozooo.dlc_manager.model

class DlcManagementFlow<T>(
    private val adapter: Adapter<T>,
    private val prompts: Prompts<T>,
) {
    interface Adapter<T> {
        fun allItems(): List<T>
        fun id(item: T): String
        fun identifier(item: T): String?
        fun displayName(item: T): String
        fun alarm(item: T): Boolean
        fun collectConflicts(targets: List<T>): ConflictBatch<T>
        fun collectMissingDependencies(targets: List<T>): DependencyBatch<T>
        fun planDisable(targets: List<T>): List<T>
        fun applyEnabled(items: List<T>, enabled: Boolean)
        fun conflictFilterKey(item: T): String =
            identifier(item)?.takeIf { it.isNotBlank() } ?: id(item)
        fun clearSelection() {}
        fun refreshRows() {}
    }

    interface Prompts<T> {
        fun showConflict(lines: List<ConflictLine<T>>, skipConflictingTargets: () -> Unit)
        fun showDependencies(lines: List<DependencyLine<T>>, enableDependencies: () -> Unit)
        fun showAlarm(items: List<T>, confirm: () -> Unit)
    }

    data class ConflictBatch<T>(val lines: List<ConflictLine<T>> = emptyList()) {
        companion object {
            fun <T> empty(): ConflictBatch<T> = ConflictBatch()
        }
    }

    data class DependencyBatch<T>(
        val lines: List<DependencyLine<T>> = emptyList(),
        val itemsToEnable: List<T> = emptyList(),
    ) {
        companion object {
            fun <T> empty(): DependencyBatch<T> = DependencyBatch()
        }
    }

    data class ConflictLine<T>(
        val left: T,
        val right: T,
        val leftKey: String?,
        val rightKey: String?,
        val leftDisplayName: String,
        val rightDisplayName: String,
    )

    data class DependencyLine<T>(
        val item: T,
        val dependency: T,
        val itemDisplayName: String,
        val dependencyDisplayName: String,
    )

    fun enable(targets: Collection<T>?) {
        val active = targets.orEmpty().filterNotNull()
        if (active.isEmpty()) return
        val conflicts = adapter.collectConflicts(active)
        if (conflicts.lines.isNotEmpty()) {
            prompts.showConflict(conflicts.lines) {
                val filtered = filterConflictTargets(active, conflicts.lines)
                if (filtered.isNotEmpty()) continueEnable(filtered)
            }
            return
        }
        val dependencies = adapter.collectMissingDependencies(active)
        if (dependencies.lines.isNotEmpty()) {
            showDependencyPrompt(dependencies, active)
            return
        }
        if (active.any(adapter::alarm)) {
            prompts.showAlarm(active) { apply(active, true) }
            return
        }
        apply(active, true)
    }

    fun disable(targets: Collection<T>?) {
        val active = targets.orEmpty().filterNotNull()
        if (active.isEmpty()) return
        apply(adapter.planDisable(active), false)
    }

    private fun continueEnable(targets: List<T>) {
        if (targets.isEmpty()) return
        val dependencies = adapter.collectMissingDependencies(targets)
        if (dependencies.lines.isNotEmpty()) {
            showDependencyPrompt(dependencies, targets)
            return
        }
        val alarmItems = targets.filter(adapter::alarm)
        if (alarmItems.isNotEmpty()) {
            prompts.showAlarm(alarmItems) { apply(targets, true) }
            return
        }
        apply(targets, true)
    }

    private fun showDependencyPrompt(dependencies: DependencyBatch<T>, targets: List<T>) {
        prompts.showDependencies(dependencies.lines) {
            val planned = dependencies.itemsToEnable + targets
            val plannedConflicts = adapter.collectConflicts(planned)
            if (plannedConflicts.lines.isNotEmpty()) {
                prompts.showConflict(plannedConflicts.lines) {
                    val filtered = filterConflictTargets(planned, plannedConflicts.lines)
                    if (filtered.isNotEmpty()) continueEnable(filtered)
                }
                return@showDependencies
            }
            continueEnable(planned)
        }
    }

    private fun apply(items: List<T>, enabled: Boolean) {
        val active = items.filterNotNull()
        if (active.isEmpty()) return
        adapter.applyEnabled(active, enabled)
        adapter.clearSelection()
        adapter.refreshRows()
    }

    private fun filterConflictTargets(targets: List<T>, lines: List<ConflictLine<T>>): List<T> {
        if (targets.isEmpty() || lines.isEmpty()) return targets
        val targetKeys = targets.mapNotNullTo(HashSet()) { adapter.conflictFilterKey(it).takeIf(String::isNotBlank) }
        val skipped = HashSet<String>()
        for (line in lines) {
            if (line.leftKey != null && line.leftKey in targetKeys) skipped += line.leftKey
            if (line.rightKey != null && line.rightKey in targetKeys) skipped += line.rightKey
        }
        if (skipped.isEmpty()) return targets
        return targets.filter { adapter.conflictFilterKey(it) !in skipped }
    }
}
