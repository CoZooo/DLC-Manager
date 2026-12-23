package com.cozooo.dlc_manager.i18n

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import com.cozooo.dlc_manager.core.DlcDcConfigIO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

val LocalLanguage = compositionLocalOf { I18n.FALLBACK_LANG }

object I18n {
    const val FALLBACK_LANG = "en_us"
    const val CHINESE_LANG = "zh_cn"

    private val json = Json { ignoreUnknownKeys = true }
    private val cache = ConcurrentHashMap<String, Map<String, String>>()
    private val _language = MutableStateFlow(FALLBACK_LANG)

    val language: StateFlow<String> = _language.asStateFlow()

    val currentLanguage: String
        get() = _language.value

    fun setLanguage(code: String?) {
        _language.value = normalizeLanguage(code) ?: FALLBACK_LANG
    }

    fun normalizeLanguage(code: String?): String? {
        if (code.isNullOrBlank()) return null
        val normalized = code.trim().lowercase(Locale.ROOT).replace('-', '_')
        val canonical = DlcDcConfigIO.normalizeLangKey(normalized) ?: normalized
        return canonical.takeIf { it == FALLBACK_LANG || it == CHINESE_LANG }
    }

    fun tr(key: String, vararg args: Any?): String =
        trFor(currentLanguage, key, *args)

    fun trFor(languageCode: String, key: String, vararg args: Any?): String {
        if (key.isBlank()) return ""
        val lang = normalizeLanguage(languageCode) ?: FALLBACK_LANG
        val pattern = translations(lang)[key] ?: translations(FALLBACK_LANG)[key] ?: key
        if (args.isEmpty()) return pattern
        return runCatching { String.format(Locale.ROOT, pattern, *args) }.getOrDefault(pattern)
    }

    fun translations(languageCode: String): Map<String, String> {
        val key = normalizeLanguage(languageCode) ?: FALLBACK_LANG
        return cache.getOrPut(key) { loadLanguageFile(key) }
    }

    internal fun clearCache() {
        cache.clear()
    }

    internal fun parseJson(text: String): Map<String, String> = runCatching {
        val root = json.parseToJsonElement(text) as? JsonObject ?: return@runCatching emptyMap()
        buildMap(root.size) {
            for ((k, v) in root) {
                (v as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.let { put(k, it) }
            }
        }
    }.getOrDefault(emptyMap())

    private fun loadLanguageFile(lang: String): Map<String, String> {
        val resource = "/assets/dlc_manager/lang/$lang.json"
        val stream = I18n::class.java.getResourceAsStream(resource) ?: return emptyMap()
        return stream.bufferedReader(Charsets.UTF_8).use { parseJson(it.readText()) }
    }
}

@Composable
fun ProvideI18n(content: @Composable () -> Unit) {
    val lang by I18n.language.collectAsState()
    CompositionLocalProvider(LocalLanguage provides lang, content = content)
}

@Composable
fun tr(key: String, vararg args: Any?): String {
    val lang = LocalLanguage.current
    return I18n.trFor(lang, key, *args)
}
