package com.cozooo.dlc_manager.model

class SelectionModel<T>(
    private val idResolver: (T) -> String? = { it.toString() },
) {
    private val _selectedIds = LinkedHashSet<String>()

    val selectedIds: Set<String>
        get() = _selectedIds

    fun isSelected(item: T?): Boolean =
        item != null && idOf(item) in _selectedIds

    fun setSelected(item: T?, selected: Boolean) {
        if (item == null) return
        val id = idOf(item)
        if (selected) _selectedIds.add(id) else _selectedIds.remove(id)
    }

    fun clear() {
        _selectedIds.clear()
    }

    fun selectAll(items: Collection<T>?, selectable: (T) -> Boolean = { true }) {
        _selectedIds.clear()
        items.orEmpty()
            .filter { it != null && selectable(it) }
            .forEach { _selectedIds.add(idOf(it)) }
    }

    fun invert(items: Collection<T>?, selectable: (T) -> Boolean = { true }) {
        val next = LinkedHashSet<String>()
        items.orEmpty().forEach { item ->
            if (item != null && selectable(item)) {
                val id = idOf(item)
                if (id !in _selectedIds) next.add(id)
            }
        }
        _selectedIds.clear()
        _selectedIds.addAll(next)
    }

    fun invertVisible(items: Collection<T>?, selectable: (T) -> Boolean = { true }) {
        items.orEmpty().forEach { item ->
            if (item != null && selectable(item)) {
                val id = idOf(item)
                if (!_selectedIds.add(id)) _selectedIds.remove(id)
            }
        }
    }

    fun pruneTo(items: Collection<T>?) {
        val available = items.orEmpty().filterNotNull().mapTo(HashSet()) { idOf(it) }
        _selectedIds.retainAll(available)
    }

    fun selectedItems(items: Collection<T>?): List<T> {
        if (items.isNullOrEmpty() || _selectedIds.isEmpty()) return emptyList()
        return items.filter { it != null && idOf(it) in _selectedIds }
    }

    private fun idOf(item: T): String = idResolver(item).orEmpty()
}
