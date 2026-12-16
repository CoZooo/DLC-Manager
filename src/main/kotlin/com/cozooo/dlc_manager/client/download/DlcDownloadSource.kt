package com.cozooo.dlc_manager.client.download

import com.cozooo.dlc_manager.core.DlcFileMatch

abstract class DlcDownloadSource internal constructor() {
    var modrinthProjectId: String? = null
    var modrinthVersionId: String? = null
    var curseforgeProjectId: String? = null
    var curseforgeFileId: String? = null
    var appliedTargetRaw: String? = null

    private var match = "hash"
    val matchMode get() = match
    fun setMatchMode(value: String?) { match = DlcFileMatch.mode(value) }

    private var urls = emptyList<String>()
    private var primaryUrl: String? = null
    var directUrl: String?
        get() = urls.firstOrNull() ?: primaryUrl
        set(value) {
            primaryUrl = value
            if (!value.isNullOrBlank()) urls = listOf(value)
        }

    val directUrls: List<String>
        get() = if (urls.isNotEmpty()) urls.toMutableList() else listOfNotNull(primaryUrl?.takeIf { it.isNotBlank() })

    fun setDirectUrls(values: List<String?>?) {
        urls = values.orEmpty().mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }
        urls.firstOrNull()?.let { primaryUrl = it }
    }

    private var priority = "curseforge"
    private var order = defaults
    val downloadPriority get() = priority
    val downloadPriorityList: List<String> get() = order.toMutableList()
    val isDirectUrlPriority get() = order.first() == "directurl"
    val isCurseForgePriority get() = order.first() == "curseforge"

    fun setDownloadPriority(value: String?) {
        order = buildSet {
            for (part in value.orEmpty().split(',')) {
                when (val key = part.trim().lowercase().replace("_", "").replace("-", "")) {
                    "direct" -> add("directurl")
                    in defaults -> add(key)
                }
            }
            addAll(defaults)
        }.toList()
        priority = order.joinToString(",")
    }

    internal val hasMultipleSources: Boolean
        get() {
            val curse = !curseforgeProjectId.isNullOrBlank() || !curseforgeFileId.isNullOrBlank()
            val modrinth = !modrinthProjectId.isNullOrBlank() || !modrinthVersionId.isNullOrBlank()
            return curse && modrinth || urls.size > 1 || (curse || modrinth) && !directUrl.isNullOrBlank()
        }

    internal fun resolver() = DlcDownloadCandidate.Resolver.create(
        order, curseforgeProjectId, curseforgeFileId, modrinthProjectId, modrinthVersionId, directUrls,
    )

    private companion object {
        val defaults = listOf("curseforge", "modrinth", "directurl")
    }
}
