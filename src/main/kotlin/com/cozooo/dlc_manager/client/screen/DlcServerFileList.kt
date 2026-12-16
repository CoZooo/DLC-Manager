package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.server.DlcServerFileEntry

internal class DlcServerFileList(private val directory: String, entries: List<DlcServerFileEntry>) {
    val entries = entries.toList()
    private var selectedIndex = -1

    fun matches(path: String) = directory == path.trim()
    fun selected(index: Int) = selectedIndex == index

    fun toggle(index: Int) {
        selectedIndex = if (selected(index) || index !in entries.indices) -1 else index
    }

    fun selection(path: String) = entries.getOrNull(selectedIndex)?.takeIf { matches(path) && !it.name.isNullOrBlank() }

    fun target(path: String): String? = selection(path)?.name?.let { child(directory, it) }

    companion object {
        fun child(directory: String, name: String) = if (directory.isEmpty()) name else "$directory/$name"
    }
}
