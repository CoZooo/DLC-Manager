package com.cozooo.dlc_manager.client.pack

import com.cozooo.dclanguage.DcArray
import com.cozooo.dclanguage.DcObject
import com.cozooo.dlc_manager.core.DlcDcConfigIO
import com.cozooo.dlc_manager.core.DlcDcFormatUtil
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.useLines

object DlcPackOrder {
    private const val ORDER_KEY = "order"

    @JvmStatic
    fun load(path: Path?): List<String> {
        if (path == null || !path.exists()) return emptyList()
        val obj = DlcDcConfigIO.read(path, DlcDcConfigIO.Layout.GENERIC)
        if (obj != null) {
            val orderEl = DlcDcConfigIO.getIgnoreCase(obj, ORDER_KEY)
            if (orderEl != null) {
                return when {
                    orderEl is DcArray -> orderEl
                        .mapNotNull { item -> if (item.isScalar) normalize(item.asString()) else null }
                        .distinct()
                    orderEl.isScalar -> listOfNotNull(normalize(orderEl.asString()))
                    else -> emptyList()
                }
            }
            if (obj.entrySet().all { (_, value) -> value is DcObject && value.isEmpty }) {
                return obj.keySet().mapNotNull(::normalize).distinct()
            }
            return emptyList()
        }
        return try {
            path.useLines { lines -> lines.mapNotNull(::normalize).distinct().toList() }
        } catch (_: IOException) {
            emptyList()
        }
    }

    @JvmStatic
    fun save(path: Path?, order: Collection<String>?): Boolean {
        if (path == null) return false
        val normalized = order.orEmpty().mapNotNull(::normalize).distinct()
        val array = DcArray().apply { normalized.forEach(::add) }
        val root = DcObject().apply { put(ORDER_KEY, array) }
        val target = DlcDcConfigIO.toDcPath(path) ?: return false
        if (DlcDcConfigIO.write(path, root, DlcDcConfigIO.Layout.GENERIC)) {
            return true
        }
        if (target.exists() &&
            DlcDcConfigIO.read(target, DlcDcConfigIO.Layout.GENERIC) == null &&
            DlcDcFormatUtil.writeGenericFresh(target, root)
        ) {
            if (target.toAbsolutePath().normalize() != path.toAbsolutePath().normalize()) {
                try {
                    path.deleteIfExists()
                } catch (_: IOException) {
                }
            }
            return true
        }
        return false
    }

    @JvmStatic
    fun normalizeOrder(savedOrder: Collection<String>?, currentKeys: Collection<String>?): List<String> {
        val current = currentKeys.orEmpty().toSet()
        return buildSet {
            savedOrder.orEmpty().forEach { key -> normalize(key)?.takeIf { it in current }?.let(::add) }
            current.mapNotNullTo(this, ::normalize)
        }.toList()
    }

    internal fun <T> reorderedConflicts(
        entries: List<T>,
        previous: List<String>,
        key: (T) -> String,
        files: (T) -> Set<String>,
    ): Set<T> {
        if (entries.size < 2) return emptySet()
        val positions = previous.withIndex().associate { it.value to it.index }
        val ranks = entries.map { positions[key(it)] }
        val paths = entries.map(files)
        val affected = mutableSetOf<T>()
        val highest = mutableMapOf<String, Int>()
        for (index in entries.indices) {
            val rank = ranks[index]
            for (path in paths[index]) {
                val before = highest[path]
                if (before != null && (rank == null || rank < before)) affected += entries[index]
                highest[path] = maxOf(before ?: -1, rank ?: Int.MAX_VALUE)
            }
        }
        val lowest = mutableMapOf<String, Int>()
        for (index in entries.indices.reversed()) {
            val rank = ranks[index]
            for (path in paths[index]) {
                val after = lowest[path]
                if (after != null && (rank == null || rank > after)) affected += entries[index]
                lowest[path] = minOf(after ?: Int.MAX_VALUE, rank ?: -1)
            }
        }
        return affected
    }

    private fun normalize(value: String?): String? {
        if (value.isNullOrBlank()) {
            return null
        }
        val normalized = value.trim().replace('\\', '/').trim('/')
        if (normalized.isBlank() || normalized.startsWith("../") || normalized == ".." || normalized.contains("/../")) {
            return null
        }
        return normalized
    }
}
