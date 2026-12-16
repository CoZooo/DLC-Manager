package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.server.DlcServerRemoteItem

internal class DlcServerRemoteSelection(items: List<DlcServerRemoteItem>) {
    private val keys = items.mapNotNullTo(linkedSetOf()) { it.key?.takeUnless(String::isBlank) }
    private val selected = keys.toMutableSet()

    val isAllSelected get() = keys.isNotEmpty() && selected.size == keys.size
    fun hasSelection() = selected.isNotEmpty()
    fun contains(key: String?) = key in selected

    fun toggleAll() {
        if (isAllSelected) selected.clear() else selected.addAll(keys)
    }

    fun toggle(key: String?) {
        if (key != null && key in keys && !selected.add(key)) selected.remove(key)
    }

    fun requestKeys(): List<String>? = when {
        selected.isEmpty() -> null
        isAllSelected -> emptyList()
        else -> selected.toList()
    }
}
