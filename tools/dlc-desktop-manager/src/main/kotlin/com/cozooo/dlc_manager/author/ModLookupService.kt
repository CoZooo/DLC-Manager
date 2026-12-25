package com.cozooo.dlc_manager.author

import com.cozooo.dlc_manager.client.download.DlcCurseForgeClient
import com.cozooo.dlc_manager.client.download.DlcHttpClient
import com.cozooo.dlc_manager.client.download.DlcModrinthClient
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.security.GeneralSecurityException
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.io.encoding.Base64

class ModLookupService(settings: Properties = loadSettings()) {
    data class Reply(val status: Int, val text: String) {
        companion object {
            fun catalog(result: String?): Reply =
                if (result == null) Reply(404, "") else Reply(200, result)
        }
    }

    private val index: String = endpoint(settings.getProperty("MOD_INDEX_URL", "").trim(), allowQuery = true)
    private val backend: String = endpoint(settings.getProperty("MOD_SEARCH_API_BASE", "").trim(), allowQuery = false)
        .trimEnd('/')
    private val apiKey: String = settings.getProperty("MOD_SEARCH_API_KEY", "").trim()
    private val authMode: String = settings.getProperty("MOD_SEARCH_AUTH_MODE", "").trim().lowercase()
    private val authHeader: String = settings.getProperty("MOD_SEARCH_AUTH_HEADER", "").trim()
    private val authQueryParam: String = settings.getProperty("MOD_SEARCH_AUTH_QUERY_PARAM", "").trim()

    private val activeThreads = ConcurrentHashMap<String, Thread>()

    fun publicSettings(): Map<String, String> = mapOf(
        "externalIndexUrl" to index,
        "backendBaseUrl" to backend,
    )

    fun fetchTracked(id: String, url: String, body: String): Reply {
        val current = Thread.currentThread()
        val key = id.takeIf { it.isNotBlank() }
        if (key != null && activeThreads.putIfAbsent(key, current) != null) {
            throw IllegalArgumentException("Duplicate lookup request")
        }
        return try {
            fetch(url, body)
        } finally {
            if (key != null) {
                activeThreads.remove(key, current)
            }
        }
    }

    fun cancel(id: String) {
        activeThreads.remove(id)?.interrupt()
    }

    fun cancelAll() {
        val snapshot = activeThreads.keys.toList()
        snapshot.forEach(::cancel)
    }

    @Throws(IOException::class, InterruptedException::class)
    fun fetch(url: String, body: String): Reply {
        if (url.length > 8192 || body.length > 2_000_000) {
            throw IllegalArgumentException("Lookup request too large")
        }
        if (index.isNotEmpty() && index == url && body.isEmpty()) {
            return send(index)
        }
        if (backend.isNotEmpty() && url.startsWith("$backend/")) {
            val route = url.substring(backend.length).substringBefore('?')
            val allowedRoute = if (body.isEmpty()) {
                route == "/v1/search" || route == "/v1/versions"
            } else {
                route == "/v1/resolve"
            }
            if ('#' in url || !allowedRoute) {
                throw IllegalArgumentException("Invalid search route")
            }
            val endpoint = URI.create(url).toASCIIString()
            val json = body.ifEmpty { null }
            if (apiKey.isEmpty()) return send(endpoint, json)
            val headers = when (authMode) {
                "bearer" -> mapOf("Authorization" to if (apiKey.startsWith("Bearer ", true)) apiKey else "Bearer $apiKey")
                "custom-header" -> mapOf(authHeader.ifEmpty { "X-API-Key" } to apiKey)
                "query" -> {
                    val param = URLEncoder.encode(authQueryParam.ifEmpty { "api_key" }, Charsets.UTF_8)
                    val separator = if ('?' in endpoint) "&" else "?"
                    return send(endpoint + separator + param + "=" + URLEncoder.encode(apiKey, Charsets.UTF_8), json)
                }
                else -> mapOf("X-API-Key" to apiKey)
            }
            return send(endpoint, json, headers)
        }
        if (body.length > 4096) {
            throw IllegalArgumentException("Catalog request too large")
        }
        if (url.startsWith("$CURSEFORGE/") && body.isEmpty()) {
            return Reply.catalog(DlcCurseForgeClient.fetchCatalog(url.substring(CURSEFORGE.length)))
        }
        val mirror = url.startsWith("$MIRROR/")
        if (mirror || url.startsWith("$MODRINTH/")) {
            val prefix = if (mirror) MIRROR else MODRINTH
            val resource = url.substring(prefix.length)
            return Reply.catalog(DlcModrinthClient.fetchCatalog(resource, body.ifEmpty { null }, mirror))
        }
        throw IllegalArgumentException("Unknown catalog")
    }

    companion object {
        private const val MODRINTH = "https://api.modrinth.com/v2"
        private const val MIRROR = "https://mod.mcimirror.top/modrinth/v2"
        private const val CURSEFORGE = "https://api.curseforge.com/v1"

        fun loadSettings(): Properties {
            val settings = Properties()
            try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(
                    Cipher.DECRYPT_MODE,
                    SecretKeySpec(ModLookupData.key, "AES"),
                    GCMParameterSpec(128, ModLookupData.iv),
                )
                val decoded = cipher.doFinal(Base64.decode(ModLookupData.data))
                settings.load(decoded.inputStream())
            } catch (_: GeneralSecurityException) {
                settings.clear()
            } catch (_: IOException) {
                settings.clear()
            } catch (_: IllegalArgumentException) {
                settings.clear()
            }
            return settings
        }

        internal fun endpoint(raw: String, allowQuery: Boolean): String {
            if (raw.isEmpty()) return ""
            return try {
                val uri = URI.create(raw)
                val host = uri.host ?: return ""
                if (uri.rawUserInfo != null || uri.rawFragment != null || (!allowQuery && uri.rawQuery != null)) {
                    return ""
                }
                val local = host == "localhost" || host == "127.0.0.1" || host == "[::1]"
                if (uri.scheme == "https" || (local && uri.scheme == "http")) raw else ""
            } catch (_: IllegalArgumentException) {
                ""
            }
        }

        private fun send(endpoint: String, body: String? = null, headers: Map<String, String> = emptyMap()): Reply {
            val response = DlcHttpClient.request(
                endpoint, body, headers,
                connectTimeoutMs = 4_000,
                requestTimeoutMs = 10_000,
            )
            return Reply(response.statusCode, response.body)
        }
    }
}
