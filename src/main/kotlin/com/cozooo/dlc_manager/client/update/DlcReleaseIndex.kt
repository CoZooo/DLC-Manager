package com.cozooo.dlc_manager.client.update

import com.cozooo.dclanguage.DcDocuments
import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService.AssetCandidate
import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService.ReleaseStep
import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService.Side
import com.cozooo.dlc_manager.core.DlcDcDefinition
import com.cozooo.dlc_manager.core.DlcVersionUtil
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

internal object DlcReleaseIndex {
    private const val MAX_BYTES = 2 * 1024 * 1024
    private const val MAX_RELEASES = 4096
    private const val MAX_CACHED_SOURCES = 4

    private data class Entry(val asset: AssetCandidate, val changelog: String)

    private class Cached(val etag: String, val entries: List<Entry>)
    private val cache = LinkedHashMap<String, Cached>(MAX_CACHED_SOURCES, 0.75f, true)

    fun releases(url: String, source: Int, side: Side, filter: DlcVersionUtil.Channel): List<ReleaseStep> {
        val uri = try {
            URI.create(url)
        } catch (_: IllegalArgumentException) {
            throw IOException("invalid_manifest_url")
        }
        if (uri.scheme?.lowercase() !in setOf("http", "https") || uri.host.isNullOrBlank() ||
            uri.rawUserInfo != null || uri.rawFragment != null || uri.rawAuthority.endsWith(':') ||
            (uri.port != -1 && uri.port !in 1..65535) || !uri.path.endsWith(".dc", true)
        ) throw IOException("invalid_manifest_url")

        val platform = side.name.lowercase()
        return fetch(uri).asSequence()
            .filter { it.asset.version.platform == platform || it.asset.version.platform == "universal" }
            .filter {
                val version = it.asset.version
                DlcVersionUtil.isWithinFilter(version.baseNew, filter) &&
                    (version.dlcNew == null || DlcVersionUtil.isWithinFilter(version.dlcNew, filter))
            }
            .sortedBy { it.asset.version.platform != "universal" }
            .map { (asset, changelog) ->
                val version = asset.version
                ReleaseStep(
                    version.base!!, version.dlcOld, version.baseNew!!, version.dlcNew,
                    source, asset.name, listOf(asset), changelog,
                )
            }.toList()
    }

    private fun fetch(uri: URI): List<Entry> {
        val key = uri.toASCIIString()
        val cached = synchronized(cache) { cache[key] }
        val http = uri.toURL().openConnection() as HttpURLConnection
        try {
            http.instanceFollowRedirects = false
            http.connectTimeout = 5000
            http.readTimeout = 20000
            http.useCaches = false
            http.setRequestProperty("User-Agent", "DLC-Manager")
            http.setRequestProperty("Accept-Encoding", "identity")
            if (cached != null) http.setRequestProperty("If-None-Match", cached.etag)
            when (val status = http.responseCode) {
                HttpURLConnection.HTTP_NOT_MODIFIED -> {
                    val tag = http.getHeaderField("ETag")
                    if (cached == null || (tag != null && tag != cached.etag)) throw IOException("invalid_manifest")
                    return cached.entries
                }
                HttpURLConnection.HTTP_OK -> Unit
                else -> {
                    http.errorStream?.close()
                    throw IOException("HTTP $status")
                }
            }
            val length = http.contentLengthLong
            if (length > MAX_BYTES || http.getHeaderField("Content-Range") != null) throw IOException("invalid_manifest")
            val bytes = http.inputStream.use { it.readNBytes(MAX_BYTES + 1) }
            if (bytes.size > MAX_BYTES || (length >= 0 && length != bytes.size.toLong())) throw IOException("invalid_manifest")
            val entries = try {
                parse(uri, bytes.decodeToString(throwOnInvalidSequence = true))
            } catch (error: Exception) {
                throw IOException("invalid_manifest", error)
            }
            val etag = http.getHeaderField("ETag")
            synchronized(cache) {
                if (!etag.isNullOrBlank() && !http.getHeaderField("Cache-Control").orEmpty().contains("no-store", true)) {
                    cache[key] = Cached(etag, entries)
                    if (cache.size > MAX_CACHED_SOURCES) cache.remove(cache.keys.first())
                } else cache.remove(key)
            }
            return entries
        } finally {
            http.disconnect()
        }
    }

    private fun parse(uri: URI, text: String): List<Entry> {
        val document = DcDocuments.readText(text)
        val root = document.root()
        val releases = requireNotNull(root.getObject("releases"))
        require(releases.size() <= MAX_RELEASES)
        require(DlcDcDefinition.register("releases", root).validate(document).valid())
        require(root.getNumber("format").value().intValueExact() == 1)
        return releases.entrySet().map { (_, value) ->
            val fields = value.asObject()
            val version = DlcUpdateManifest.VersionInfo(
                fields.getString("platform"), fields.getString("version"), fields.getString("version_new"),
                fields.getString("dlc"), fields.getString("dlc_new"),
            )
            require(!version.base.isNullOrBlank() && !version.baseNew.isNullOrBlank())
            require((version.dlcOld == null) == (version.dlcNew == null))
            val file = fields.getString("file")
            require(file.endsWith(".zip", true) && file.none { it.isISOControl() || it in "\\:?#%" })
            require(file.split('/').all { it.isNotBlank() && it == it.trim() && !it.startsWith('.') })
            val url = uri.resolve(URI(null, null, file, null)).toASCIIString()
            val asset = AssetCandidate(url, fields.getNumber("size").value().longValueExact(), fields.getString("sha256").lowercase(), version)
            Entry(asset, fields.getString("changelog").orEmpty())
        }
    }
}
