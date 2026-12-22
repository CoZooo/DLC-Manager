package com.cozooo.dlc_manager.client.download

import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.arrOrNull
import com.cozooo.dlc_manager.core.bool
import com.cozooo.dlc_manager.core.long
import com.cozooo.dlc_manager.core.objOrNull
import com.cozooo.dlc_manager.core.parseJsonArrayOrNull
import com.cozooo.dlc_manager.core.parseJsonObjectOrNull
import com.cozooo.dlc_manager.core.rawStringList
import com.cozooo.dlc_manager.core.stringOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

object DlcModrinthClient {
    private val CLIENT: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofMillis(DlcConfig.getConnectTimeoutMs().toLong()))
        .build()
    private val CACHE: MutableMap<String, ModrinthVersion> = ConcurrentHashMap()
    private val VERSION_LIST_CACHE: MutableMap<String, List<ModrinthVersion>> = ConcurrentHashMap()

    @JvmStatic
    @Throws(IOException::class, InterruptedException::class)
    fun fetchCatalog(resource: String, body: String?, mirror: Boolean): String? {
        val path = resource.substringBefore('?')
        val allowed = if (body == null) {
            path.matches(Regex("/search|/project/[a-zA-Z0-9_-][a-zA-Z0-9_.-]*(/version)?"))
        } else {
            resource == "/version_files"
        }
        require(allowed && '#' !in resource) { "Invalid Modrinth catalog resource" }
        val base = if (mirror) "https://mod.mcimirror.top/modrinth/v2" else "https://api.modrinth.com/v2"
        val response = request(base + resource, body)
        if (response.statusCode() == 404) return null
        if (response.statusCode() !in 200..299) throw IOException("Modrinth HTTP ${response.statusCode()}")
        if (path.matches(Regex("/project/[^/]+/version"))) {
            return parseVersions(response.body(), omitChangelog = true)?.toString()
        }
        return response.body()
    }

    private fun parseVersions(body: String, omitChangelog: Boolean = false): JsonArray? {
        val versions = body.parseJsonArrayOrNull() ?: return null
        if (!omitChangelog) return versions
        return JsonArray(versions.map { if (it is JsonObject) JsonObject(it - "changelog") else it })
    }

    private fun request(endpoint: String, body: String? = null): HttpResponse<String> {
        val builder = HttpRequest.newBuilder(URI.create(endpoint))
            .header("User-Agent", "DLC-Manager")
            .timeout(Duration.ofMillis(DlcConfig.getTaskTimeoutMs().toLong()))
        if (body != null) {
            builder.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body))
        }
        return CLIENT.send(builder.build(), HttpResponse.BodyHandlers.ofString())
    }

    @JvmStatic
    @Throws(IOException::class, InterruptedException::class)
    fun fetchVersion(versionId: String?): ModrinthVersion? {
        if (versionId.isNullOrBlank()) return null
        CACHE[versionId]?.let { return it }
        val response = request("https://api.modrinth.com/v2/version/$versionId")
        if (response.statusCode() !in 200..299) return null
        val obj = response.body().parseJsonObjectOrNull() ?: return null
        val version = parseVersion(obj, includeMetadata = false)
        CACHE[versionId] = version
        return version
    }

    @JvmStatic
    @Throws(IOException::class, InterruptedException::class)
    fun fetchVersionByIdOrVersion(
        projectIdOrSlug: String?,
        versionIdOrString: String?,
        mcVersion: String?,
        loader: String?,
    ): ModrinthVersion? {
        if (versionIdOrString.isNullOrBlank()) return null
        val trimmed = versionIdOrString.trim()
        fetchVersion(trimmed)?.let { return it }
        if (projectIdOrSlug.isNullOrBlank()) return null
        val cacheKey = "$projectIdOrSlug:${mcVersion.orEmpty()}:${loader.orEmpty()}:version:$trimmed"
        CACHE[cacheKey]?.let { return it }
        return fetchVersionByProjectVersion(projectIdOrSlug, trimmed, mcVersion, loader)?.also {
            CACHE[cacheKey] = it
        }
    }

    @JvmStatic
    @Throws(IOException::class, InterruptedException::class)
    fun fetchVersions(projectIdOrSlug: String?, mcVersion: String?, loader: String?): List<ModrinthVersion> {
        if (projectIdOrSlug.isNullOrBlank()) return emptyList()
        val normalizedLoader = normalizeLoader(loader)
        val cacheKey = "list:$projectIdOrSlug:${mcVersion.orEmpty()}:${loader.orEmpty()}"
        VERSION_LIST_CACHE[cacheKey]?.let { return it }
        val data = fetchProjectVersionsArray(projectIdOrSlug, mcVersion, normalizedLoader) ?: return emptyList()
        val snapshot = data.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            if (!matchesGameVersion(obj, mcVersion, normalizedLoader)) return@mapNotNull null
            parseVersion(obj, includeMetadata = true)
        }
        VERSION_LIST_CACHE[cacheKey] = snapshot
        return snapshot
    }

    @Throws(IOException::class, InterruptedException::class)
    private fun fetchVersionByProjectVersion(
        projectIdOrSlug: String,
        version: String,
        mcVersion: String?,
        loader: String?,
    ): ModrinthVersion? {
        val normalizedLoader = normalizeLoader(loader)
        val data = fetchProjectVersionsArray(projectIdOrSlug, mcVersion, normalizedLoader) ?: return null
        val versionLower = version.trim().lowercase()
        var matched: ModrinthVersion? = null
        var matchedTime: Instant? = null
        for (element in data) {
            val obj = element as? JsonObject ?: continue
            val versionNumber = obj.stringOrNull("version_number") ?: continue
            if (!versionNumber.lowercase().contains(versionLower)) continue
            if (!matchesGameVersion(obj, mcVersion, normalizedLoader)) continue
            val versionObj = parseVersion(obj, includeMetadata = false)
            val time = parseInstant(obj.stringOrNull("date_published"))
            if (matched == null || isAfter(time, matchedTime)) {
                matched = versionObj
                matchedTime = time
            }
        }
        return matched
    }

    @Throws(IOException::class, InterruptedException::class)
    private fun fetchProjectVersionsArray(
        projectIdOrSlug: String,
        mcVersion: String?,
        normalizedLoader: String?,
    ): JsonArray? {
        val params = buildList {
            if (!normalizedLoader.isNullOrBlank()) {
                add("loaders=" + URLEncoder.encode("[\"$normalizedLoader\"]", StandardCharsets.UTF_8))
            }
            if (!mcVersion.isNullOrBlank()) {
                add("game_versions=" + URLEncoder.encode("[\"$mcVersion\"]", StandardCharsets.UTF_8))
            }
        }
        val query = if (params.isEmpty()) "" else "?" + params.joinToString("&")
        val endpoint = "https://api.modrinth.com/v2/project/$projectIdOrSlug/version$query"
        val response = request(endpoint)
        if (response.statusCode() !in 200..299) return null
        return parseVersions(response.body())
    }

    private fun parseVersion(obj: JsonObject, includeMetadata: Boolean): ModrinthVersion {
        val version = ModrinthVersion()
        if (includeMetadata) {
            version.versionId = obj.stringOrNull("id")
            version.versionNumber = obj.stringOrNull("version_number")
            version.versionType = obj.stringOrNull("version_type")
            version.datePublished = parseInstant(obj.stringOrNull("date_published"))
        }
        val files = obj.arrOrNull("files")?.mapNotNull { it as? JsonObject }.orEmpty()
        val chosen = files.firstOrNull { it.bool("primary") } ?: files.firstOrNull()
        applyFile(version, chosen)
        obj.arrOrNull("dependencies")?.forEach { element ->
            val depObj = element as? JsonObject ?: return@forEach
            if (!"required".equals(depObj.stringOrNull("dependency_type"), ignoreCase = true)) return@forEach
            val dep = ModrinthDependency()
            dep.versionId = depObj.stringOrNull("version_id")
            dep.projectId = depObj.stringOrNull("project_id")
            version.requiredDependencies.add(dep)
        }
        return version
    }

    private fun matchesGameVersion(obj: JsonObject, mcVersion: String?, loader: String?): Boolean {
        if (!mcVersion.isNullOrBlank()) {
            if (obj.rawStringList("game_versions").none { it.equals(mcVersion, ignoreCase = true) }) {
                return false
            }
        }
        if (!loader.isNullOrBlank()) {
            if (obj.rawStringList("loaders").none { it.equals(loader, ignoreCase = true) }) {
                return false
            }
        }
        return true
    }

    private fun normalizeLoader(loader: String?): String? {
        if (loader.isNullOrBlank()) return null
        return when (val trimmed = loader.trim().lowercase()) {
            "forge" -> "forge"
            "neoforge", "neo_forge", "neo-forge" -> "neoforge"
            "fabric" -> "fabric"
            else -> trimmed
        }
    }

    private fun parseInstant(value: String?): Instant? =
        if (value.isNullOrBlank()) null else runCatching { Instant.parse(value) }.getOrNull()

    private fun isAfter(candidate: Instant?, current: Instant?): Boolean {
        if (candidate == null) return false
        return current == null || candidate.isAfter(current)
    }

    private fun applyFile(target: ModrinthVersion, file: JsonObject?) {
        if (file == null) return
        target.fileName = file.stringOrNull("filename")
        target.url = file.stringOrNull("url")
        target.size = file.long("size", default = -1L)
        val hashes = file.objOrNull("hashes")
        if (hashes != null) {
            target.sha1 = hashes.stringOrNull("sha1")
            target.sha512 = hashes.stringOrNull("sha512")
        }
    }

    class ModrinthVersion {
        @JvmField var versionId: String? = null
        @JvmField var versionNumber: String? = null
        @JvmField var versionType: String? = null
        @JvmField var datePublished: Instant? = null
        @JvmField var fileName: String? = null
        @JvmField var url: String? = null
        @JvmField var sha1: String? = null
        @JvmField var sha512: String? = null
        @JvmField var size: Long = 0L
        @JvmField val requiredDependencies: MutableList<ModrinthDependency> = mutableListOf()
    }

    class ModrinthDependency {
        @JvmField var versionId: String? = null
        @JvmField var projectId: String? = null
    }
}
