package com.cozooo.dlc_manager.model

import com.cozooo.dlc_manager.client.pack.DlcPackMetadata
import com.cozooo.dlc_manager.client.server.DlcServerPackInfo
import com.cozooo.dlc_manager.core.DlcType
import com.cozooo.dlc_manager.core.arrOrNull
import com.cozooo.dlc_manager.core.bool
import com.cozooo.dlc_manager.core.long
import com.cozooo.dlc_manager.core.stringOrNull
import kotlinx.serialization.json.JsonObject
import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class ResourceOperationModel {
    private val activeSingles = ConcurrentHashMap.newKeySet<String>()
    private val activeBatch = ConcurrentHashMap.newKeySet<String>()
    private val singleCancelRequests = ConcurrentHashMap<String, AtomicBoolean>()
    private val progressByKey = ConcurrentHashMap<String, Float>()
    private val batchCancelRequested = AtomicBoolean(false)

    fun reset() {
        activeSingles.clear()
        activeBatch.clear()
        singleCancelRequests.clear()
        progressByKey.clear()
        batchCancelRequested.set(false)
    }

    fun beginBatch(keys: Collection<String>?) {
        activeBatch.clear()
        batchCancelRequested.set(false)
        keys.orEmpty().filter { it.isNotBlank() }.forEach { key ->
            activeBatch.add(key)
            progressByKey[key] = 0f
        }
    }

    fun finishBatch() {
        for (key in activeBatch.toList()) {
            if (key !in activeSingles) progressByKey.remove(key)
        }
        activeBatch.clear()
        batchCancelRequested.set(false)
    }

    fun requestBatchCancel() {
        batchCancelRequested.set(true)
    }

    fun isBatchCancelRequested(): Boolean = batchCancelRequested.get()

    fun beginSingle(key: String?) {
        if (key.isNullOrBlank()) return
        singleCancelRequests[key] = AtomicBoolean(false)
        activeSingles.add(key)
        progressByKey[key] = 0f
    }

    fun finishSingle(key: String?) {
        if (key == null) return
        activeSingles.remove(key)
        singleCancelRequests.remove(key)
        if (key !in activeBatch) progressByKey.remove(key)
    }

    fun requestSingleCancel(key: String?) {
        key?.let { singleCancelRequests[it]?.set(true) }
    }

    fun isSingleCancelRequested(key: String?): Boolean =
        key != null && (singleCancelRequests[key]?.get() == true)

    fun setProgress(key: String?, progress: Float) {
        if (!key.isNullOrBlank()) {
            progressByKey[key] = progress.coerceIn(0f, 1f)
        }
    }

    fun progress(key: String?): Float =
        key?.let { progressByKey[it] } ?: Float.NaN

    fun batchProgress(): Float {
        if (activeBatch.isEmpty()) return 0f
        var total = 0f
        var count = 0
        for (key in activeBatch) {
            progressByKey[key]?.let { total += it }
            count++
        }
        return if (count == 0) 0f else total / count
    }

    fun isSingleActive(key: String?): Boolean = key != null && key in activeSingles

    fun isBatchActive(key: String?): Boolean = key != null && key in activeBatch

    fun hasAnyActive(): Boolean = activeSingles.isNotEmpty() || activeBatch.isNotEmpty()

    fun activeBatchKeys(): Set<String> = LinkedHashSet(activeBatch)
}

object RemoteDownloadListModel {
    const val ROOT_GROUP = "__root__"

    enum class RowType { GROUP, ITEM }

    data class Row<T>(
        val type: RowType,
        val groupKey: String,
        val groupLabel: String? = null,
        val folderRaw: String? = null,
        val item: T? = null,
        val collapsed: Boolean = false,
        val expanding: Boolean = false,
        val collapsing: Boolean = false,
    ) {
        companion object {
            fun <T> group(groupKey: String, label: String?, folderRaw: String?, collapsed: Boolean): Row<T> =
                Row(type = RowType.GROUP, groupKey = groupKey, groupLabel = label, folderRaw = folderRaw, collapsed = collapsed)

            fun <T> item(item: T, groupKey: String): Row<T> =
                Row(type = RowType.ITEM, groupKey = groupKey, item = item)
        }
    }

    fun <T> rows(
        items: List<T>?,
        typeFilter: DlcType?,
        folderResolver: ((T) -> String?)? = null,
        typeResolver: ((T) -> DlcType?)? = null,
        hiddenPredicate: ((T) -> Boolean)? = null,
        collapsedPredicate: ((String) -> Boolean)? = null,
        labelResolver: ((String) -> String?)? = null,
    ): List<Row<T>> {
        val filtered = items.orEmpty().filter { item ->
            item != null &&
                (hiddenPredicate == null || !hiddenPredicate(item)) &&
                (typeFilter == null || typeFilter == typeResolver?.invoke(item))
        }
        val byFolder = TreeMap<String, MutableList<T>>()
        for (item in filtered) {
            val folder = normalizeFolder(folderResolver?.invoke(item))
            byFolder.getOrPut(folder) { mutableListOf() }.add(item)
        }
        val hasSubDir = byFolder.keys.any { it != ROOT_GROUP }
        return buildList {
            for ((raw, groupItems) in byFolder) {
                val rawFolder = normalizeFolder(raw)
                if (rawFolder == ROOT_GROUP && !hasSubDir) {
                    groupItems.forEach { add(Row.item(it, rawFolder)) }
                    continue
                }
                val collapsed = collapsedPredicate?.invoke(rawFolder) == true
                val label = labelResolver?.invoke(rawFolder)?.takeIf { it.isNotBlank() } ?: rawFolder
                add(Row.group(rawFolder, label, rawFolder, collapsed))
                if (!collapsed) {
                    groupItems.forEach { add(Row.item(it, rawFolder)) }
                }
            }
        }
    }

    fun normalizeFolder(raw: String?): String =
        if (raw.isNullOrBlank()) ROOT_GROUP else raw
}

object RemoteDownloadProgressModel {
    fun applyItemProgress(status: JsonObject?, operationModel: ResourceOperationModel?) {
        if (status == null || operationModel == null) return
        val items = status.arrOrNull("items") ?: return
        for (element in items) {
            val item = element as? JsonObject ?: continue
            val key = listOf("key", "id", "name")
                .firstNotNullOfOrNull { field -> item.stringOrNull(field)?.takeIf(String::isNotBlank) }
                ?: continue
            val total = item.long("totalBytes")
            val downloaded = item.long("downloadedBytes")
            val done = item.bool("done")
            when {
                total > 0 -> operationModel.setProgress(key, (downloaded / total.toFloat()).coerceAtMost(1f))
                done -> operationModel.setProgress(key, 1f)
            }
        }
    }
}

class ResourceDownloadActionFlow<T>(private val actions: Actions<T>) {
    interface Actions<T> {
        fun requireAvailable(): Boolean
        fun missingItems(): List<T>
        fun selectedItems(): List<T>
        fun startDownload(items: List<T>)
        fun showNoMissingDownloads()
        fun showSelectListItem()
    }

    fun downloadMissing() {
        if (!actions.requireAvailable()) return
        val missing = actions.missingItems()
        if (missing.isEmpty()) {
            actions.showNoMissingDownloads()
            return
        }
        actions.startDownload(missing)
    }

    fun downloadSelected() {
        if (!actions.requireAvailable()) return
        val selected = actions.selectedItems()
        if (selected.isEmpty()) {
            actions.showSelectListItem()
            return
        }
        actions.startDownload(selected)
    }

    fun downloadOne(item: T?) {
        if (!actions.requireAvailable() || item == null) return
        actions.startDownload(listOf(item))
    }
}

object ServerPackListModel {
    data class Entry(val info: DlcServerPackInfo?) {
        val archivePath: String get() = info?.archivePath.orEmpty()
        val orderKey: String
            get() {
                val explicit = info?.orderKey.orEmpty()
                return if (explicit.isNotBlank()) explicit else "$archivePath#$identifier@$version"
            }
        val identifier: String get() = info?.identifier.orEmpty()
        val version: String get() = info?.version.orEmpty()
        val installed: Boolean get() = info?.installed == true
        val installedVersion: String get() = info?.installedVersion.orEmpty()
    }

    data class Group(
        val identifier: String,
        val versions: List<Entry>,
        val orderKey: String,
        val selectedVersionKey: String,
    ) {
        fun displayEntry(): Entry? =
            versions.firstOrNull { it.orderKey == selectedVersionKey } ?: versions.firstOrNull()

        fun withSelectedVersionKey(key: String): Group =
            copy(selectedVersionKey = key)
    }

    fun groups(packs: List<DlcServerPackInfo>?, order: List<String>?): List<Group> {
        val byIdentifier = LinkedHashMap<String, MutableList<Entry>>()
        for (info in packs.orEmpty()) {
            val entry = Entry(info)
            if (entry.identifier.isBlank() || entry.version.isBlank() || entry.archivePath.isBlank()) continue
            byIdentifier.getOrPut(entry.identifier) { mutableListOf() }.add(entry)
        }
        val groups = byIdentifier.entries.map { (id, rawVersions) ->
            val sorted = rawVersions.sortedWith { a, b ->
                val cmp = DlcPackMetadata.compareVersionStrings(b.version, a.version)
                if (cmp != 0) cmp else a.archivePath.compareTo(b.archivePath, ignoreCase = true)
            }
            val orderEntry = sorted.firstOrNull(Entry::installed) ?: sorted.first()
            Group(id, sorted, orderEntry.orderKey, orderEntry.orderKey)
        }
        val normalizedOrder = normalizedOrder(order, groups)
        return groups.sortedBy { group ->
            normalizedOrder.indexOf(group.orderKey).takeIf { it >= 0 } ?: Int.MAX_VALUE
        }
    }

    fun normalizedOrder(savedOrder: List<String>?, groups: List<Group>?): List<String> = buildList {
        savedOrder.orEmpty().forEach { key ->
            val identifier = identifierFromOrderKey(key) ?: return@forEach
            val group = groups.orEmpty().firstOrNull { it.identifier == identifier } ?: return@forEach
            if (group.orderKey !in this) add(group.orderKey)
        }
        groups.orEmpty().forEach { group ->
            if (group.orderKey !in this) add(group.orderKey)
        }
    }

    fun identifierFromOrderKey(key: String?): String? {
        if (key.isNullOrBlank()) return null
        val hash = key.lastIndexOf('#')
        val at = key.lastIndexOf('@')
        if (hash < 0 || at <= hash + 1) return null
        return key.substring(hash + 1, at).takeIf { it.isNotBlank() }
    }
}
