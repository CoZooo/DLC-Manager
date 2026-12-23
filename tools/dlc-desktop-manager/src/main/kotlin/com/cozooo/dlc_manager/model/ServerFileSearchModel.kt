package com.cozooo.dlc_manager.model

import java.util.Locale

object ServerFileSearchModel {
    fun <T> filter(items: List<T>?, query: String?, nameResolver: (T) -> String? = { it.toString() }): List<T> {
        if (items.isNullOrEmpty()) return emptyList()
        val normalized = query.orEmpty().trim().lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return items.toList()
        return items.filter { item ->
            item != null && nameResolver(item)?.lowercase(Locale.ROOT)?.contains(normalized) == true
        }
    }
}
