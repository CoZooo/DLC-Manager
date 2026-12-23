package com.cozooo.dlc_manager.model

class PendingToggleModel<T>(
    items: Collection<T> = emptyList(),
    private val idResolver: (T) -> String? = { it.toString() },
    private val baselineResolver: (T) -> Boolean,
    private val enabledResolver: (T) -> Boolean,
    private val enabledWriter: (T, Boolean) -> Unit,
) {
    constructor(
        items: Collection<T> = emptyList(),
        idResolver: (T) -> String? = { it.toString() },
        enabledResolver: (T) -> Boolean,
        enabledWriter: (T, Boolean) -> Unit,
    ) : this(items, idResolver, enabledResolver, enabledResolver, enabledWriter)

    private val baseline = LinkedHashMap<String, Boolean>()
    private val _selectedIds = LinkedHashSet<String>()
    private var _items: List<T> = emptyList()

    val items: List<T>
        get() = _items

    val selectedIds: Set<String>
        get() = _selectedIds

    init {
        resetItems(items)
    }

    fun resetItems(nextItems: Collection<T>?) {
        _items = nextItems.orEmpty().filterNotNull()
        baseline.clear()
        for (item in _items) {
            baseline[idOf(item)] = baselineResolver(item)
        }
        _selectedIds.retainAll(baseline.keys)
    }

    fun isSelected(item: T?): Boolean =
        item != null && idOf(item) in _selectedIds

    fun setSelected(item: T?, selected: Boolean) {
        if (item == null) return
        val id = idOf(item)
        if (selected) _selectedIds.add(id) else _selectedIds.remove(id)
    }

    fun selectAll(visibleItems: Collection<T>?) {
        _selectedIds.clear()
        visibleItems.orEmpty().filterNotNull().forEach { _selectedIds.add(idOf(it)) }
    }

    fun clearSelection() {
        _selectedIds.clear()
    }

    fun invertSelection(visibleItems: Collection<T>?) {
        val next = LinkedHashSet<String>()
        visibleItems.orEmpty().filterNotNull().forEach { item ->
            val id = idOf(item)
            if (id !in _selectedIds) next.add(id)
        }
        _selectedIds.clear()
        _selectedIds.addAll(next)
    }

    fun selectedItems(): List<T> =
        if (_selectedIds.isEmpty()) emptyList() else _items.filter { idOf(it) in _selectedIds }

    fun baselineEnabled(item: T?): Boolean =
        item != null && (baseline[idOf(item)] == true)

    fun effectiveEnabled(item: T?): Boolean =
        item != null && enabledResolver(item)

    fun setEffectiveEnabled(item: T?, enabled: Boolean) {
        if (item != null) enabledWriter(item, enabled)
    }

    fun setEffectiveEnabled(targetItems: Collection<T>?, enabled: Boolean) {
        targetItems.orEmpty().forEach { setEffectiveEnabled(it, enabled) }
    }

    fun isDirty(item: T?): Boolean =
        item != null && baselineEnabled(item) != effectiveEnabled(item)

    fun hasPendingChanges(): Boolean =
        _items.any(::isDirty)

    fun changedItems(): List<T> =
        _items.filter(::isDirty)

    fun resetChanges() {
        for (item in _items) {
            setEffectiveEnabled(item, baselineEnabled(item))
        }
        clearSelection()
    }

    fun commitCurrentState() {
        baseline.clear()
        for (item in _items) {
            baseline[idOf(item)] = enabledResolver(item)
        }
        clearSelection()
    }

    private fun idOf(item: T): String = idResolver(item).orEmpty()
}
