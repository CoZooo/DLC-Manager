package com.cozooo.dlc_manager.model

import com.cozooo.dlc_manager.client.remote.DlcRedirectEntry
import com.cozooo.dlc_manager.core.DlcItem
import com.cozooo.dlc_manager.core.DlcType
import java.util.TreeMap

object DlcManagementListModel {
    const val ROOT_GROUP = "__root__"
    const val REDIRECT_FOLDER_KEY = "redirect:__links__"

    enum class RowType {
        GROUP_HEADER,
        PATH_HEADER,
        ITEM,
        REDIRECT_HEADER,
        REDIRECT_ITEM,
    }

    data class Row<T>(
        val type: RowType,
        val label: String? = null,
        val groupType: DlcType? = null,
        val item: T? = null,
        val redirectEntry: DlcRedirectEntry? = null,
        val itemFolderKey: String? = null,
        val folderKey: String? = null,
        val folderType: DlcType? = null,
        val folderRaw: String? = null,
        val collapsed: Boolean = false,
        val expanding: Boolean = false,
        val collapsing: Boolean = false,
    ) {
        companion object {
            fun <T> groupHeader(type: DlcType): Row<T> = Row(type = RowType.GROUP_HEADER, groupType = type)

            fun <T> pathHeader(
                label: String?,
                folderKey: String,
                folderType: DlcType,
                folderRaw: String,
                collapsed: Boolean,
            ): Row<T> = Row(
                type = RowType.PATH_HEADER,
                label = label,
                folderKey = folderKey,
                folderType = folderType,
                folderRaw = folderRaw,
                collapsed = collapsed,
            )

            fun <T> item(item: T, itemFolderKey: String): Row<T> =
                Row(type = RowType.ITEM, item = item, itemFolderKey = itemFolderKey)

            fun <T> redirectHeader(label: String?, folderKey: String, collapsed: Boolean): Row<T> =
                Row(type = RowType.REDIRECT_HEADER, label = label, folderKey = folderKey, collapsed = collapsed)

            fun <T> redirectItem(entry: DlcRedirectEntry, itemFolderKey: String): Row<T> =
                Row(type = RowType.REDIRECT_ITEM, redirectEntry = entry, itemFolderKey = itemFolderKey)
        }
    }

    fun rows(
        items: List<DlcItem>?,
        redirects: List<DlcRedirectEntry>?,
        searchText: String?,
        typeFilter: DlcType?,
        visibleTypePredicate: ((DlcType) -> Boolean)? = null,
        folderResolver: ((DlcItem) -> String?)? = null,
        displayNameResolver: ((DlcItem) -> String?)? = null,
        labelResolver: ((String) -> String?)? = null,
        collapsedPredicate: ((String) -> Boolean)? = null,
        dirtyPredicate: ((DlcItem) -> Boolean)? = null,
        redirectHeaderText: String? = null,
    ): List<Row<DlcItem>> = buildList {
        appendRedirectRows(this, redirects, typeFilter, collapsedPredicate, redirectHeaderText)
        addAll(
            rows(
                items = items,
                searchText = searchText,
                typeFilter = typeFilter,
                visibleTypePredicate = visibleTypePredicate,
                folderResolver = folderResolver,
                displayNameResolver = displayNameResolver,
                typeResolver = DlcItem::getType,
                labelResolver = labelResolver,
                collapsedPredicate = collapsedPredicate,
                dirtyPredicate = dirtyPredicate,
                dirtyWriter = DlcItem::setDirty,
            ),
        )
    }

    fun <T> rows(
        items: List<T>?,
        searchText: String?,
        typeFilter: DlcType?,
        visibleTypePredicate: ((DlcType) -> Boolean)? = null,
        folderResolver: ((T) -> String?)? = null,
        displayNameResolver: ((T) -> String?)? = null,
        typeResolver: ((T) -> DlcType?)? = null,
        labelResolver: ((String) -> String?)? = null,
        collapsedPredicate: ((String) -> Boolean)? = null,
        dirtyPredicate: ((T) -> Boolean)? = null,
        dirtyWriter: ((T, Boolean) -> Unit)? = null,
    ): List<Row<T>> {
        val result = mutableListOf<Row<T>>()
        val normalizedSearch = searchText.orEmpty().lowercase()
        for (type in DlcType.entries) {
            if (visibleTypePredicate != null && !visibleTypePredicate(type)) continue
            if (typeFilter != null && typeFilter != type) continue
            val typeItems = items.orEmpty().filter { item ->
                item != null && typeResolver?.invoke(item) == type && matchesSearch(item, normalizedSearch, displayNameResolver)
            }
            if (typeItems.isEmpty()) continue
            if (typeFilter == null) {
                result += Row.groupHeader(type)
            }
            val byPath = groupByRelativeFolder(typeItems, folderResolver)
            val hasSubDir = byPath.keys.any { it != ROOT_GROUP }
            for ((rawFolder, folderItems) in byPath) {
                val key = folderKey(type, rawFolder)
                val collapsed = collapsedPredicate?.invoke(key) == true
                if (rawFolder != ROOT_GROUP || hasSubDir) {
                    result += Row.pathHeader(resolveLabel(rawFolder, labelResolver), key, type, rawFolder, collapsed)
                }
                if (collapsed) continue
                for (item in folderItems) {
                    if (dirtyPredicate != null && dirtyWriter != null) {
                        dirtyWriter(item, dirtyPredicate(item))
                    }
                    result += Row.item(item, key)
                }
            }
        }
        return result
    }

    fun folderKey(type: DlcType?, raw: String?): String =
        "${type?.name ?: "unknown"}:${normalizeFolder(raw)}"

    fun normalizeFolder(raw: String?): String =
        if (raw.isNullOrBlank()) ROOT_GROUP else raw

    private fun appendRedirectRows(
        rows: MutableList<Row<DlcItem>>,
        redirects: List<DlcRedirectEntry>?,
        typeFilter: DlcType?,
        collapsedPredicate: ((String) -> Boolean)?,
        redirectHeaderText: String?,
    ) {
        if (typeFilter != null || redirects.isNullOrEmpty()) return
        val collapsed = collapsedPredicate?.invoke(REDIRECT_FOLDER_KEY) == true
        rows += Row.redirectHeader(redirectHeaderText, REDIRECT_FOLDER_KEY, collapsed)
        if (collapsed) return
        redirects.forEach { rows += Row.redirectItem(it, REDIRECT_FOLDER_KEY) }
    }

    private fun <T> matchesSearch(item: T, search: String, displayNameResolver: ((T) -> String?)?): Boolean {
        if (search.isBlank()) return true
        if (displayNameResolver?.invoke(item)?.lowercase()?.contains(search) == true) return true
        if (item is DlcItem) {
            return containsIgnoreCase(item.getName(), search) ||
                containsIgnoreCase(item.getId(), search) ||
                containsIgnoreCase(item.getIdentifier(), search)
        }
        return false
    }

    private fun containsIgnoreCase(value: String?, needleLower: String): Boolean =
        value != null && value.lowercase().contains(needleLower)

    private fun <T> groupByRelativeFolder(
        items: List<T>,
        folderResolver: ((T) -> String?)?,
    ): Map<String, List<T>> {
        val grouped = TreeMap<String, MutableList<T>>()
        for (item in items) {
            val folder = normalizeFolder(folderResolver?.invoke(item))
            grouped.getOrPut(folder) { mutableListOf() }.add(item)
        }
        return grouped
    }

    private fun resolveLabel(raw: String, labelResolver: ((String) -> String?)?): String {
        val label = labelResolver?.invoke(raw)
        return if (label.isNullOrBlank()) raw else label
    }
}
