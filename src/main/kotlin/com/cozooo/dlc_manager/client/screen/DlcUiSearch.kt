package com.cozooo.dlc_manager.client.screen

import com.ibm.icu.text.Transliterator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

object DlcUiSearch {
    private val whitespace = Regex("\\s+")
    private val pinyinCache = object : LinkedHashMap<String, String>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 1024
    }
    private val warming = mutableSetOf<String>()
    private val transliterators = ArrayDeque<Transliterator>()

    @OptIn(ExperimentalCoroutinesApi::class)
    private val warmupScope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))

    @JvmStatic
    fun warmup(vararg fields: String?) {
        val text = normalize(fields)
        if (!hasHan(text)) return
        synchronized(pinyinCache) {
            if (text in pinyinCache || !warming.add(text)) return
        }
        warmupScope.launch {
            try {
                pinyinFor(text)
            } finally {
                synchronized(pinyinCache) { warming.remove(text) }
            }
        }
    }

    private fun normalize(fields: Array<out String?>): String = buildString {
        var first = true
        for (field in fields) {
            if (field == null) continue
            if (!first) append(' ')
            append(field)
            first = false
        }
    }.lowercase()

    private fun hasHan(text: String): Boolean {
        var index = 0
        while (index < text.length) {
            val point = text.codePointAt(index)
            if (point >= 0x80 && Character.UnicodeScript.of(point) == Character.UnicodeScript.HAN) return true
            index += Character.charCount(point)
        }
        return false
    }

    private fun pinyinFor(text: String): String {
        val converter = synchronized(pinyinCache) {
            pinyinCache[text]?.let { return it }
            transliterators.removeFirstOrNull()
        } ?: Transliterator.getInstance("Han-Latin; Latin-ASCII")
        val latin = try {
            converter.transliterate(text).lowercase()
        } finally {
            synchronized(pinyinCache) {
                if (transliterators.size < 3) transliterators.addLast(converter)
            }
        }
        val compact = latin.replace(whitespace, "")
        val result = if (compact == latin) latin else "$latin $compact"
        synchronized(pinyinCache) { pinyinCache[text] = result }
        return result
    }

    internal class Query(query: String) {
        private val words = query.trim().lowercase().split(whitespace)

        fun matches(text: String): Boolean {
            var latin: String? = null
            for (word in words) {
                if (word in text) continue
                if (latin == null) {
                    if (!hasHan(text)) return false
                    latin = pinyinFor(text)
                }
                if (word !in latin) return false
            }
            return true
        }
    }

    @JvmStatic
    fun matches(query: String?, vararg fields: String?): Boolean {
        if (query.isNullOrBlank()) {
            warmup(*fields)
            return true
        }
        return Query(query).matches(normalize(fields))
    }
}
