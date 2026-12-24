package com.cozooo.dlc_manager.platform

import com.cozooo.dlc_manager.i18n.I18n
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

internal data class DownloadProxySettings(val enabled: Boolean, val address: String) {
    private val endpoint = parseAddress(address)
    val valid = endpoint != null || (!enabled && address.isBlank())
    val proxy = endpoint?.takeIf { enabled }?.let {
        Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved(it.host.removeSurrounding("[", "]"), it.port))
    }

    fun encode(): String = buildJsonObject {
        put("enabled", enabled)
        put("address", endpoint?.toASCIIString().orEmpty())
    }.toString()

    companion object {
        fun decode(value: String): DownloadProxySettings = runCatching {
            val data = Json.parseToJsonElement(value).jsonObject
            DownloadProxySettings(
                data.getValue("enabled").jsonPrimitive.boolean,
                data.getValue("address").jsonPrimitive.content,
            )
        }.getOrElse {
            // Corrupt settings must not silently turn a proxied download into a direct request.
            DownloadProxySettings(true, "")
        }

        private fun parseAddress(address: String): URI? {
            if (address.length > 512 || address.any(Char::isISOControl)) return null
            val input = address.trim()
            val uri = runCatching { URI(if ("://" in input) input else "http://$input") }.getOrNull() ?: return null
            val host = uri.host?.takeIf { it.isNotBlank() && '%' !in it } ?: return null
            if (!uri.scheme.equals("http", true) || uri.port !in 1..65535 || uri.rawUserInfo != null ||
                uri.rawPath !in setOf("", "/") || uri.rawQuery != null || uri.rawFragment != null
            ) return null
            return URI("http", null, host.lowercase(), uri.port, null, null, null)
        }
    }
}

internal object LocalDownloadProxy {
    @Volatile
    var current = DownloadProxySettings(false, "")
        private set

    // The shared API clients capture the default selector at construction. Keep it stable and
    // read the latest settings on each request, including URLConnection probes and file ranges.
    fun install(legacyEnabled: Boolean = false, legacyAddress: String = "") {
        val stored = PreferencesStore.getOrNull(PreferencesStore.KEY_DOWNLOAD_PROXY)
        current = stored?.let(DownloadProxySettings::decode) ?: DownloadProxySettings(legacyEnabled, legacyAddress)
        if (stored == null && (legacyEnabled || legacyAddress.isNotBlank())) save(current)
        val previous = ProxySelector.getDefault()
        if (previous !is DownloadProxySelector) {
            ProxySelector.setDefault(DownloadProxySelector(previous) { current })
        }
    }

    fun save(settings: DownloadProxySettings): Boolean {
        if (!settings.valid) return false
        val encoded = settings.encode()
        if (!PreferencesStore.put(PreferencesStore.KEY_DOWNLOAD_PROXY, encoded)) return false
        current = DownloadProxySettings.decode(encoded)
        return true
    }
}

internal class DownloadProxySelector(
    private val previous: ProxySelector?,
    private val settings: () -> DownloadProxySettings,
) : ProxySelector() {
    override fun select(uri: URI): List<Proxy> {
        val current = settings()
        if (current.enabled && uri.isDownloadSource()) {
            val proxy = checkNotNull(current.proxy) { I18n.tr("dlc_manager.manager_settings.proxy.invalid") }
            return listOf(proxy)
        }
        return previous?.select(uri) ?: listOf(Proxy.NO_PROXY)
    }

    override fun connectFailed(uri: URI, sa: SocketAddress, ioe: IOException) {
        if (!settings().enabled || !uri.isDownloadSource()) previous?.connectFailed(uri, sa, ioe)
    }

    private fun URI.isDownloadSource(): Boolean {
        if (!scheme.equals("http", true) && !scheme.equals("https", true)) return false
        return when (host?.lowercase()?.removeSuffix(".")) {
            "api.curseforge.com", "www.curseforge.com", "curseforge.com",
            "mediafilez.forgecdn.net", "edge.forgecdn.net", "media.forgecdn.net",
            "api.modrinth.com", "cdn.modrinth.com", "cdn-alt.modrinth.com",
            "mod.mcimirror.top" -> true
            else -> false
        }
    }
}
