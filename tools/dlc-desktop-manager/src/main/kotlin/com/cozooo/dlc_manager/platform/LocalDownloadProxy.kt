package com.cozooo.dlc_manager.platform

import com.cozooo.dlc_manager.i18n.I18n
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

internal enum class DownloadProxyMode {
    OFF, SYSTEM, CUSTOM,
}

internal enum class DownloadProxyProtocol(val type: Proxy.Type) {
    HTTP(Proxy.Type.HTTP), SOCKS5(Proxy.Type.SOCKS),
}

internal data class DownloadProxySettings(val mode: DownloadProxyMode, val address: String) {
    private val endpoint = parseAddress(address)
    val valid = mode != DownloadProxyMode.CUSTOM || endpoint != null
    val protocol = if (endpoint?.scheme == "socks5") DownloadProxyProtocol.SOCKS5 else DownloadProxyProtocol.HTTP
    val proxy = endpoint?.takeIf { mode == DownloadProxyMode.CUSTOM }?.let {
        Proxy(protocol.type, InetSocketAddress.createUnresolved(it.host.removeSurrounding("[", "]"), it.port))
    }

    fun save(config: DesktopConfig): DownloadProxySettings {
        require(valid)
        val normalized = endpoint?.toASCIIString().orEmpty()
        config.update {
            remove("downloads", "proxyEnabled")
            set("downloads", "proxyMode", mode.name.lowercase())
            set("downloads", "proxyAddress", normalized)
        }
        return DownloadProxySettings(mode, normalized)
    }

    companion object {
        fun read(config: DesktopConfig): DownloadProxySettings = runCatching {
            val data = config.read()
            val mode = data.getString("downloads", "proxyMode")?.let { DownloadProxyMode.valueOf(it.uppercase()) }
                ?: if (data.get("downloads", "proxyEnabled")?.asBoolean() == true) DownloadProxyMode.CUSTOM
                else DownloadProxyMode.OFF
            DownloadProxySettings(mode, data.getString("downloads", "proxyAddress").orEmpty())
        }.getOrElse {
            DownloadProxySettings(DownloadProxyMode.CUSTOM, "")
        }

        private fun parseAddress(address: String): URI? {
            if (address.length > 512 || address.any(Char::isISOControl)) return null
            val input = address.trim()
            val uri = runCatching { URI(if ("://" in input) input else "http://$input") }.getOrNull() ?: return null
            val host = uri.host?.takeIf { it.isNotBlank() && '%' !in it } ?: return null
            val scheme = uri.scheme?.lowercase() ?: return null
            if (scheme !in setOf("http", "socks5") || uri.port !in 1..65535 || uri.rawUserInfo != null ||
                uri.rawPath !in setOf("", "/") || uri.rawQuery != null || uri.rawFragment != null
            ) return null
            return URI(scheme, null, host.lowercase(), uri.port, null, null, null)
        }
    }
}

internal object LocalDownloadProxy {
    @Volatile
    var current = DownloadProxySettings(DownloadProxyMode.OFF, "")
        private set

    fun install() {
        val systemEnabled = java.lang.Boolean.getBoolean("java.net.useSystemProxies")
        System.setProperty("java.net.useSystemProxies", "true")
        val system = ProxySelector.getDefault()
        if (system !is DownloadProxySelector) {
            ProxySelector.setDefault(DownloadProxySelector(system, systemEnabled) { current })
        }
        current = DownloadProxySettings.read(DesktopConfig())
    }

    fun save(settings: DownloadProxySettings): Boolean = runCatching {
        current = settings.save(DesktopConfig())
    }.isSuccess
}

internal class DownloadProxySelector(
    private val system: ProxySelector?,
    private val systemEnabled: Boolean = true,
    private val settings: () -> DownloadProxySettings,
) : ProxySelector() {
    override fun select(uri: URI): List<Proxy> {
        if (uri.scheme == "socket" && uri.port in setOf(80, 443) && uri.isDownloadHost()) {
            return listOf(Proxy.NO_PROXY)
        }
        if (!uri.isDownloadSource()) {
            if (!systemEnabled && !uri.hasExplicitProxy()) return listOf(Proxy.NO_PROXY)
            return system?.select(uri) ?: listOf(Proxy.NO_PROXY)
        }
        val current = settings()
        return when (current.mode) {
            DownloadProxyMode.OFF -> listOf(Proxy.NO_PROXY)
            DownloadProxyMode.SYSTEM -> system?.select(uri) ?: listOf(Proxy.NO_PROXY)
            DownloadProxyMode.CUSTOM -> listOf(
                checkNotNull(current.proxy) { I18n.tr("dlc_manager.manager_settings.proxy.invalid") },
            )
        }
    }

    override fun connectFailed(uri: URI, sa: SocketAddress, ioe: IOException) {
        if (!uri.isDownloadSource() || settings().mode == DownloadProxyMode.SYSTEM) system?.connectFailed(uri, sa, ioe)
    }

    private fun URI.hasExplicitProxy(): Boolean =
        !System.getProperty("$scheme.proxyHost").isNullOrBlank() ||
            !System.getProperty("proxyHost").isNullOrBlank() ||
            !System.getProperty("socksProxyHost").isNullOrBlank()

    private fun URI.isDownloadSource(): Boolean =
        (scheme.equals("http", true) || scheme.equals("https", true)) && isDownloadHost()

    private fun URI.isDownloadHost(): Boolean {
        return when (host?.lowercase()?.removeSuffix(".")) {
            "api.curseforge.com", "www.curseforge.com", "curseforge.com",
            "mediafilez.forgecdn.net", "edge.forgecdn.net", "media.forgecdn.net",
            "api.modrinth.com", "cdn.modrinth.com", "cdn-alt.modrinth.com",
            "mod.mcimirror.top" -> true
            else -> false
        }
    }
}
