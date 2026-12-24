package com.cozooo.dlc_manager.sync

import com.cozooo.dlc_manager.platform.DlcPlatformServices
import com.google.gson.*
import java.io.IOException
import java.util.IllegalFormatException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

class DlcSyncFailure(private val code: String, vararg arguments: Any?) : IOException(PREFIX + code) {
    private val arguments = arguments.map { it.toString() }.toTypedArray()
    fun causedBy(cause: Throwable): DlcSyncFailure { initCause(cause); return this }
    override val message: String
        get() {
            val language = DlcPlatformServices.languageCode().lowercase().replace('-', '_')
                .takeIf(LANGUAGE::matches) ?: "en_us"
            val key = PREFIX + code
            val value = load(language).get(key) ?: load("en_us").get(key)
            val pattern = value?.asString ?: key
            return try { pattern.format(Locale.ROOT, *arguments) } catch (_: IllegalFormatException) { pattern }
        }
    fun write(response: JsonObject) {
        response.addProperty("reasonKey", PREFIX + code)
        response.add("reasonArgs", JsonArray().apply { arguments.forEach { add(it) } })
    }
    companion object {
        private const val serialVersionUID = 1L
        private const val PREFIX = "dlc_manager.sync.error."
        private val LANGUAGE = Regex("[a-z]{2,3}_[a-z]{2,3}")
        private val REASON = Regex("[a-z_]+")
        private val LANGUAGES = ConcurrentHashMap<String, JsonObject>()
        @JvmStatic fun `is`(error: Throwable?, code: String) = error is DlcSyncFailure && error.code == code
        @JvmStatic fun read(response: JsonObject?): IOException {
            if (response?.has("reasonKey") == true && response.get("reasonKey").isJsonPrimitive) {
                val key = response.get("reasonKey").asString
                if (key.startsWith(PREFIX) && REASON.matches(key.removePrefix(PREFIX))) {
                    val arguments = if (response.has("reasonArgs")) response.getAsJsonArray("reasonArgs").map { it.asString }.toTypedArray() else emptyArray()
                    return DlcSyncFailure(key.removePrefix(PREFIX), *arguments)
                }
            }
            return if (response?.has("reason") == true) IOException(response.get("reason").asString) else DlcSyncFailure("unsupported")
        }
        private fun load(language: String): JsonObject = LANGUAGES.computeIfAbsent(language) { name ->
            try {
                DlcSyncFailure::class.java.getResourceAsStream("/assets/dlc_manager/lang/$name.json")
                    ?.reader()?.use { JsonParser.parseReader(it).asJsonObject } ?: JsonObject()
            } catch (_: IOException) { JsonObject() } catch (_: RuntimeException) { JsonObject() }
        }
    }
}
