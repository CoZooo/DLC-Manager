package com.cozooo.dlc_manager.author

import com.cozooo.dlc_manager.client.download.DlcCurseForgeClient
import com.cozooo.dlc_manager.client.download.DlcModrinthClient
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.GeneralSecurityException
import java.time.Duration
import java.util.Locale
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
    private val authMode: String = settings.getProperty("MOD_SEARCH_AUTH_MODE", "").trim().lowercase(Locale.ROOT)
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
            return send(HttpRequest.newBuilder(URI.create(index)))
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
            val request = HttpRequest.newBuilder(URI.create(url))
            if (body.isNotEmpty()) {
                request
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
            }
            if (apiKey.isNotEmpty()) {
                when (authMode) {
                    "bearer" -> {
                        val headerValue = if (apiKey.startsWith("Bearer ", ignoreCase = true)) apiKey else "Bearer $apiKey"
                        request.header("Authorization", headerValue)
                    }
                    "custom-header" -> {
                        request.header(authHeader.ifEmpty { "X-API-Key" }, apiKey)
                    }
                    "query" -> {
                        val paramName = authQueryParam.ifEmpty { "api_key" }
                        val separator = if ('?' in url) "&" else "?"
                        val target = url + separator +
                            URLEncoder.encode(paramName, Charsets.UTF_8) + "=" +
                            URLEncoder.encode(apiKey, Charsets.UTF_8)
                        request.uri(URI.create(target))
                    }
                    else -> request.header("X-API-Key", apiKey)
                }
            }
            return send(request)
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

        private val httpClient: HttpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(4))
            .build()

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
                settings.load(ByteArrayInputStream(decoded))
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

        private fun send(request: HttpRequest.Builder): Reply {
            val response = httpClient.send(
                request.timeout(Duration.ofSeconds(10))
                    .header("User-Agent", "DLC-Manager")
                    .build(),
                HttpResponse.BodyHandlers.ofString(Charsets.UTF_8),
            )
            return Reply(response.statusCode(), response.body())
        }
    }
}
