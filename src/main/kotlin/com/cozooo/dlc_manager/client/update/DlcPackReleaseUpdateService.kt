package com.cozooo.dlc_manager.client.update

import com.cozooo.dlc_manager.client.download.DlcDownloadService
import com.cozooo.dlc_manager.client.update.DlcUpdateService.DlcUpdateMessage
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcJson
import com.cozooo.dlc_manager.core.DlcVersionUtil
import com.cozooo.dlc_manager.core.toKxJson
import com.google.gson.JsonParser
import com.google.gson.stream.JsonReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.IOException
import java.io.InterruptedIOException
import java.io.StringReader
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import kotlin.io.path.isRegularFile

object DlcPackReleaseUpdateService {
    private val SSH_REPO_PATTERN = Regex("^git@(\\[[^]]+]|[^:/?#@]+):(.+)$", RegexOption.IGNORE_CASE)
    private val IPV4_LITERAL = Regex("""\d{1,3}(?:\.\d{1,3}){3}""")
    private const val DEFAULT_VERSION = "1.0.0"
    private const val UNIVERSAL_PREFIX = "Universal_"
    private val VERSION_PAIR_DELIMITERS = arrayOf("_", "+", "@", "~", " ")
    private val VERSION_PATTERN = Regex("\\d+(?:\\.\\d+)*(?:[-+_][0-9A-Za-z][0-9A-Za-z._+-]*)?")
    private const val RELEASES_PER_PAGE = 100
    private const val RELEASES_MAX_PAGES = 10
    private const val CNB_API_HOST = "api.cnb.cool"
    private const val CNB_TOKEN_SHIFT = 7
    private const val CNB_TOKEN_MASK: Byte = 0x2D
    private val CNB_TOKEN_PART1 = byteArrayOf(
        0xF3.toByte(), 0xFA.toByte(), 0xE3.toByte(), 0x9B.toByte(), 0xB9.toByte(), 0x0B, 0xD0.toByte(), 0xAA.toByte(), 0xA0.toByte(),
        0xEE.toByte(), 0x1D, 0x95.toByte(), 0x91.toByte(), 0xDB.toByte(), 0x86.toByte(), 0x88.toByte(), 0x88.toByte(), 0x3A,
        0x88.toByte(), 0xA7.toByte(), 0xC1.toByte(), 0x2B, 0x30, 0x4B, 0x47, 0xF6.toByte(), 0x2E,
    )
    private const val CNB_TOKEN_PART2_SEED = 0x59
    private const val GITCODE_TOKEN_SHIFT = 5
    private const val GITCODE_TOKEN_MASK: Byte = 0x33
    private val GITCODE_TOKEN_PART1 = byteArrayOf(
        0x60.toByte(), 0x80.toByte(), 0x30.toByte(), 0x33.toByte(), 0xE9.toByte(), 0x58.toByte(), 0x6A.toByte(), 0xEB.toByte(),
        0x34.toByte(), 0x7D.toByte(), 0x53.toByte(), 0x17.toByte(), 0xD0.toByte(), 0x69.toByte(), 0xC6.toByte(), 0x88.toByte(),
        0xE6.toByte(), 0xC5.toByte(), 0xA7.toByte(), 0x16.toByte(), 0x34.toByte(), 0xF9.toByte(), 0x9F.toByte(), 0x47.toByte(),
    )
    private const val GITCODE_TOKEN_PART2_SEED = 0x6D
    private var gitcodeTokenCache: String? = null

    enum class Side(val assetPrefix: String) {
        CLIENT("Client_"),
        SERVER("Server_"),
    }

    data class ReleaseApi(val mode: String? = null, val path: String? = null) {
        companion object {
            fun local() = ReleaseApi(DlcConfig.getUpdateGitApi(), DlcConfig.getUpdateGitApiPath())
        }
    }

    class CheckResult(
        val modpackUrl: String,
        val repoUrl: String,
        val currentBase: String,
        val currentDlc: String,
        val currentDlcPresent: Boolean,
        val fullSteps: List<ReleaseStep> = emptyList(),
        val steps: List<ReleaseStep> = emptyList(),
        val error: String? = null,
    ) {
        val targetBase = fullSteps.lastOrNull()?.newBase ?: currentBase
        val targetDlc = fullSteps.lastOrNull()?.let { safeVersion(it.newDlc) } ?: currentDlc
        val downloadBase = steps.lastOrNull()?.newBase ?: currentBase
        val downloadDlc = steps.lastOrNull()?.let { safeVersion(it.newDlc) } ?: currentDlc
        val hasUpdate = compareState(currentBase, currentDlc, targetBase, targetDlc) < 0
        val canDownload = compareState(currentBase, currentDlc, downloadBase, downloadDlc) < 0 && steps.all { it.assets.isNotEmpty() }
        val hasLatestGap = hasUpdate && compareState(downloadBase, downloadDlc, targetBase, targetDlc) < 0
    }

    private sealed interface RepoResult {
        class Success(val releases: List<ReleaseStep>) : RepoResult
        class Failure(val error: String) : RepoResult
    }

    data class ReleaseStep(
        val oldBase: String,
        val oldDlc: String?,
        val newBase: String,
        val newDlc: String?,
        val repoIndex: Int,
        val assetName: String,
        val assets: List<AssetCandidate>,
        val changelog: String,
    )

    class AssetCandidate(val repoIndex: Int, val name: String, val url: String)

    sealed interface DownloadResult {
        data object Success : DownloadResult
        data object Canceled : DownloadResult
        class Failed(val message: String) : DownloadResult
    }

    private fun failureMessage(action: String, error: String?): DlcUpdateMessage {
        val detail = if (isTimeoutFailureMessage(error)) {
            DlcUpdateMessage.translatable("dlc_manager.pack_update.${action}_timeout")
        } else {
            error?.takeIf(String::isNotBlank) ?: "failed"
        }
        return DlcUpdateMessage.translatable("dlc_manager.pack_update.${action}_failed", detail)
    }

    internal fun repositoryErrorKey(error: String?) = when (error) {
        "invalid_repo_url", "invalid_update_git_api", "invalid_update_git_api_path" ->
            "dlc_manager.pack_update.$error"
        else -> null
    }

    fun toCheckFailureUpdateMessage(error: String?) = repositoryErrorKey(error)?.let { DlcUpdateMessage.translatable(it) }
        ?: failureMessage("check", error)
    fun toDownloadFailureUpdateMessage(error: String?) = failureMessage("download", error)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val releaseDispatcher by lazy { Dispatchers.IO.limitedParallelism(8) }

    @JvmOverloads
    suspend fun checkForUpdates(
        modpackUrl: String?, githubRepoUrl: String?, currentBase: String?, currentDlc: String?, side: Side,
        api: ReleaseApi = ReleaseApi.local(),
    ): CheckResult = withContext(Dispatchers.Default) {
        val base = safeVersion(currentBase)
        val dlc = safeVersion(currentDlc)
        val repos = githubRepoUrl.orEmpty().trim()
        val urls = repos.split(',').map(String::trim).filter(String::isNotEmpty)
        val filter = DlcVersionUtil.parseFilter(DlcConfig.getPackUpdateChannel())
        val results = urls.mapIndexed { index, url ->
            async(releaseDispatcher) {
                try {
                    val endpoints = releaseEndpoints(url, api) ?: return@async RepoResult.Failure("invalid_repo_url")
                    RepoResult.Success(fetchReleases(endpoints, base, dlc, side, index, filter))
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    RepoResult.Failure(error.message ?: "release_fetch_failed")
                }
            }
        }.awaitAll()
        val releases = results.filterIsInstance<RepoResult.Success>()
        val error = if (releases.isEmpty()) results.filterIsInstance<RepoResult.Failure>().lastOrNull()?.error else null
        val graph = ReleaseGraph()
        val complete = releases.all { repo -> repo.releases.all { it.assets.isNotEmpty() } }
        val downloads = if (complete) null else ReleaseGraph()
        for (repo in releases) {
            ensureActive()
            for (step in repo.releases) {
                graph.add(step)
                if (step.assets.isNotEmpty()) downloads?.add(step)
            }
        }
        val start = Version(base, dlc)
        val fullSteps = graph.bestChain(start)
        CheckResult(
            modpackUrl.orEmpty().trim(), repos, base, dlc, !currentDlc.isNullOrBlank(),
            fullSteps, downloads?.bestChain(start) ?: fullSteps, error,
        )
    }

    private data class Version(val base: String, val dlc: String?)

    private class Chain(val step: ReleaseStep, val next: Chain?) {
        val size: Int = 1 + (next?.size ?: 0)
        val last: ReleaseStep = next?.last ?: step

        fun beats(other: Chain?): Boolean {
            if (other == null) return true
            val target = compareState(last.newBase, last.newDlc, other.last.newBase, other.last.newDlc)
            if (target != 0) return target > 0
            if (size != other.size) return size > other.size
            var left: Chain? = this
            var right: Chain? = other
            while (left != null && right != null && left !== right) {
                val a = left.step
                val b = right.step
                val version = compareState(a.newBase, a.newDlc, b.newBase, b.newDlc)
                if (version != 0) return version > 0
                if (a.repoIndex != b.repoIndex) return a.repoIndex < b.repoIndex
                left = left.next
                right = right.next
            }
            return false
        }
    }

    private class ReleaseGraph {
        private val edges = mutableMapOf<Version, MutableMap<Version, ReleaseStep>>()

        fun add(step: ReleaseStep) {
            val from = Version(step.oldBase, step.oldDlc)
            val to = Version(step.newBase, safeVersion(step.newDlc))
            val targets = edges.getOrPut(from) { mutableMapOf() }
            val existing = targets[to]
            when {
                existing == null || existing.assets.isEmpty() && step.assets.isNotEmpty() -> targets[to] = step
                step.assets.isNotEmpty() -> {
                    val merged = (existing.assets + step.assets).distinctBy { it.repoIndex to it.url }
                    if (merged.size != existing.assets.size) targets[to] = existing.copy(assets = merged)
                }
            }
        }

        private inner class Search(val version: Version, val incoming: ReleaseStep?) {
            val choices = (edges[version].orEmpty().asSequence() + edges[Version(version.base, null)].orEmpty().asSequence()).iterator()
            var best: Chain? = null
            var cyclic = false

            fun consider(step: ReleaseStep, tail: Chain?) {
                val chain = Chain(step, tail)
                if (chain.beats(best)) best = chain
            }
        }

        suspend fun bestChain(start: Version): List<ReleaseStep> {
            val context = currentCoroutineContext()
            val cache = mutableMapOf<Version, Chain?>()
            val active = mutableSetOf(start)
            val stack = ArrayDeque<Search>()
            stack.addLast(Search(start, null))
            while (true) {
                context.ensureActive()
                val search = stack.last()
                if (search.choices.hasNext()) {
                    val (target, step) = search.choices.next()
                    when {
                        target in cache -> search.consider(step, cache[target])
                        active.add(target) -> stack.addLast(Search(target, step))
                        else -> search.cyclic = true
                    }
                } else {
                    stack.removeLast()
                    active.remove(search.version)
                    if (!search.cyclic) cache[search.version] = search.best
                    val step = search.incoming ?: return generateSequence(search.best) { it.next }.map { it.step }.toList()
                    val parent = stack.last()
                    if (search.cyclic) parent.cyclic = true
                    parent.consider(step, search.best)
                }
            }
        }
    }

    private fun CheckResult.span() = DlcUpdateSkipStore.Span(currentBase, currentDlc, targetBase, targetDlc)

    fun skipPromptForUpdate(result: CheckResult, side: Side) {
        if (result.hasUpdate) DlcUpdateSkipStore.savePack(side, result.repoUrl, result.span())
    }

    fun isPromptSkippedForUpdate(result: CheckResult, side: Side): Boolean =
        result.hasUpdate && DlcUpdateSkipStore.matchesPack(side, result.repoUrl, result.span())

    private fun safeVersion(value: String?) = value?.trim()?.takeIf(String::isNotBlank) ?: DEFAULT_VERSION

    fun hasDownloadedClientPackages(result: CheckResult): Boolean {
        if (!result.hasUpdate || result.steps.isEmpty()) return false
        val updateDir = DlcUpdateService.updateDir ?: return false
        return result.steps.all { it.assetName.isNotBlank() && updateDir.resolve(it.assetName).isRegularFile() }
    }

    fun downloadPackages(
        result: CheckResult,
        side: Side,
        progress: ((Int, Int, String, Float) -> Unit)? = null,
        canceled: () -> Boolean = { false },
        importRemote: ((String, String) -> Boolean)? = null,
    ): DownloadResult {
        if (!result.hasUpdate) return DownloadResult.Failed("no_update")
        if (!result.canDownload) return DownloadResult.Failed("missing_release_asset")
        val directory = if (importRemote == null) {
            DlcUpdateService.updateDir ?: return DownloadResult.Failed("missing_dlc_root")
        } else null
        val count = result.steps.size
        for ((index, step) in result.steps.withIndex()) {
            if (canceled()) return DownloadResult.Canceled
            fun report(name: String, fraction: Float) {
                progress?.invoke(index, count, name, (index + fraction.coerceIn(0f, 1f)) / count)
            }
            try {
                if (importRemote == null) {
                    val path = step.withFallback(local = true) { asset ->
                        DlcDownloadService.download(
                            asset.url, directory, asset.name,
                            { done, total -> report(asset.name, if (total > 0) done / total.toFloat() else 0f) },
                            { canceled() },
                        )
                    }
                    if (!DlcUpdateService.importUpdatePackage(path)) return DownloadResult.Failed("import_failed")
                } else {
                    val imported = step.withFallback { asset ->
                        if (canceled()) return DownloadResult.Canceled
                        report(asset.name, 0f)
                        importRemote(asset.url, asset.name)
                    }
                    if (!imported) return DownloadResult.Failed("server_import_failed")
                }
                report(step.assetName, 1f)
            } catch (_: DlcDownloadService.DownloadCanceledException) {
                return DownloadResult.Canceled
            } catch (error: Exception) {
                return DownloadResult.Failed((error.message ?: "download_failed").ifBlank { "failed" })
            }
        }
        DlcUpdateSkipStore.clearPack(side)
        return DownloadResult.Success
    }

    private inline fun <T> ReleaseStep.withFallback(local: Boolean = false, attempt: (AssetCandidate) -> T): T {
        for ((index, asset) in assets.withIndex()) {
            try {
                return attempt(asset)
            } catch (error: Exception) {
                if (index == assets.lastIndex || local && error !is IOException || error is DlcDownloadService.DownloadCanceledException ||
                    generateSequence<Throwable>(error) { it.cause }.none { it is ConnectException || it is InterruptedIOException }
                ) throw error
            }
        }
        throw IOException("download_failed")
    }

    private fun isTimeoutFailureMessage(message: String?): Boolean =
        message != null && (message.contains("timed out", true) || message.contains("timeout", true))

    private fun JsonObject.releaseStep(tag: ParsedTag, side: Side, repoIndex: Int): ReleaseStep {
        val universal = buildAssetNameCandidates(UNIVERSAL_PREFIX, tag.newBase, tag.newDlc)
        val specific = buildAssetNameCandidates(side.assetPrefix, tag.newBase, tag.newDlc)
        val names = universal + specific
        val assets = this["assets"]
        val links = when (assets) {
            is JsonArray -> assets
            is JsonObject -> assets["links"] as? JsonArray
            else -> null
        }
        val key = if (assets is JsonArray) "browser_download_url" else "direct_asset_url"
        var best = names.size
        var choice: AssetCandidate? = null
        for (link in links.orEmpty()) {
            if (link !is JsonObject) continue
            val direct = link.text(key)
            val alternate = link.text("url")
            val url = direct.ifBlank { alternate }
            if (url.isBlank()) continue
            val name = link.text("name")
            val primary = extractFileNameFromUrl(direct)
            val secondary = extractFileNameFromUrl(alternate)
            for (i in 0 until best) {
                val expected = names[i]
                if (name.equals(expected, true) || primary.equals(expected, true) || secondary.equals(expected, true)) {
                    best = i
                    choice = AssetCandidate(repoIndex, expected, url)
                    break
                }
            }
            if (best == 0) break
        }
        val changelog = changelogKeys.firstNotNullOfOrNull { text(it).takeIf(String::isNotBlank) }.orEmpty()
        return ReleaseStep(
            tag.oldBase, tag.oldDlc, tag.newBase, tag.newDlc, repoIndex,
            choice?.name ?: specific.first(), listOfNotNull(choice), changelog,
        )
    }

    private fun buildAssetNameCandidates(prefix: String, base: String, dlc: String?): List<String> {
        val stem = prefix + safeVersion(base)
        if (dlc.isNullOrBlank()) return listOf("$stem.zip")
        return VERSION_PAIR_DELIMITERS.map { "$stem$it${safeVersion(dlc)}.zip" }
    }

    private fun extractFileNameFromUrl(url: String?): String {
        if (url.isNullOrBlank()) return ""
        return try {
            val uri = URI.create(url.trim())
            val path = uri.path
            if (path.isNullOrBlank()) return ""
            val slash = path.lastIndexOf('/')
            if (slash >= 0 && slash + 1 < path.length) path.substring(slash + 1).trim() else path.trim()
        } catch (_: Exception) {
            val normalized = url.trim()
            val slash = normalized.lastIndexOf('/')
            if (slash >= 0 && slash + 1 < normalized.length) normalized.substring(slash + 1).trim() else ""
        }
    }

    private data class ParsedTag(val oldBase: String, val oldDlc: String?, val newBase: String, val newDlc: String?)
    private val whitespace = Regex("\\s+")

    private fun parseTag(tag: String): ParsedTag? {
        val text = tag.trim()
        fun splitAt(index: Int, requireVersions: Boolean): ParsedTag? {
            if (index <= 0 || index >= text.lastIndex) return null
            val old = text.substring(0, index).trim()
            val new = text.substring(index + 1).trim()
            if (old.isEmpty() || new.isEmpty()) return null
            if (requireVersions && !(VERSION_PATTERN.matches(old) && VERSION_PATTERN.matches(new))) return null
            val from = parseVersionPart(old)
            val to = parseVersionPart(new)
            return ParsedTag(from.base, from.dlc, to.base, to.dlc)
        }
        splitAt(text.indexOf('/'), false)?.let { return it }
        for (i in text.indices) {
            if (text[i] == '-') splitAt(i, true)?.let { return it }
        }
        val underscore = text.indexOf('_')
        return if (underscore == text.lastIndexOf('_')) splitAt(underscore, true) else null
    }

    private fun parseVersionPart(value: String): Version {
        for (delimiter in VERSION_PAIR_DELIMITERS) {
            val index = value.indexOf(delimiter)
            if (index <= 0 || index >= value.lastIndex) continue
            val left = value.substring(0, index).trim()
            val right = value.substring(index + delimiter.length).trim()
            if (left.isNotEmpty() && right.isNotEmpty()) return Version(left, right)
        }
        val parts = value.split(whitespace)
        return if (parts.size == 2) Version(parts.first(), parts.last()) else Version(value, null)
    }

    private suspend fun fetchReleases(
        endpoints: List<ApiEndpoint>, base: String, dlc: String, side: Side, repoIndex: Int, filter: DlcVersionUtil.Channel,
    ): List<ReleaseStep> {
        var failure: IOException? = null
        for (endpoint in endpoints) {
            val releases = mutableListOf<ReleaseStep>()
            var reachedCurrent = false
            try {
                for (page in 1..RELEASES_MAX_PAGES) {
                    currentCoroutineContext().ensureActive()
                    val items = runInterruptible { fetchReleasePage(endpoint, page) }
                    for (item in items) {
                        if (item !is JsonObject) continue
                        val tag = parseTag(item.text("tag_name").ifBlank { item.text("name") }) ?: continue
                        if (compareState(tag.oldBase, tag.oldDlc, base, dlc) < 0) {
                            if (reachedCurrent) return releases
                            continue
                        }
                        reachedCurrent = true
                        if ((item["draft"] as? JsonPrimitive)?.content.toBoolean()) continue
                        if (!DlcVersionUtil.isWithinFilter(tag.newBase, filter)) continue
                        if (tag.newDlc != null && !DlcVersionUtil.isWithinFilter(tag.newDlc, filter)) continue
                        releases.add(item.releaseStep(tag, side, repoIndex))
                    }
                    if (items.size < RELEASES_PER_PAGE) break
                }
                return releases
            } catch (error: IOException) {
                failure = error
            }
        }
        throw failure ?: IOException("release_fetch_failed")
    }

    private fun fetchReleasePage(endpoint: ApiEndpoint, page: Int): List<JsonElement> {
        val separator = if ('?' in endpoint.url) '&' else '?'
        val api = "${endpoint.url}${separator}page=$page"
        val connection = URI.create(api).toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 5000
            connection.readTimeout = 20000
            connection.setRequestProperty("User-Agent", "DLC-Manager")
            connection.setRequestProperty("Accept", endpoint.accept)
            if (!endpoint.authHeaderName.isNullOrBlank() && !endpoint.authHeaderValue.isNullOrBlank()) {
                connection.setRequestProperty(endpoint.authHeaderName, endpoint.authHeaderValue)
            }
            val code = connection.responseCode
            if (code >= 400) {
                connection.errorStream?.close()
                throw IOException("http $code @ $api")
            }
            val payload = connection.inputStream.bufferedReader().use { it.readText() }
            return parseReleaseArray(payload, api)
        } finally {
            connection.disconnect()
        }
    }

    private val wrapperKeys = listOf("data", "list", "items", "releases", "records")
    private val changelogKeys = listOf("body", "description", "release_notes", "notes")

    private fun JsonElement.releaseArray(): JsonArray? = when (this) {
        is JsonArray -> this
        is JsonObject -> wrapperKeys.firstNotNullOfOrNull { get(it)?.releaseArray() }
        else -> null
    }

    private fun JsonObject.text(key: String): String {
        var value = get(key)
        while (value is JsonArray) value = value.singleOrNull()
        return (value as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
    }

    @Suppress("DEPRECATION")
    private fun parseLenientJsonFallback(text: String): JsonElement? = try {
        val reader = JsonReader(StringReader(text)).apply { isLenient = true }
        JsonParser.parseReader(reader)?.toKxJson()
    } catch (_: Exception) {
        null
    }

    private fun parseReleaseArray(payload: String?, api: String): List<JsonElement> {
        if (payload == null) return emptyList()
        val raw = payload.removePrefix("\uFEFF").trim()
        val text = if (raw.startsWith(")]}'")) {
            val newline = raw.indexOf('\n')
            if (newline >= 0 && newline + 1 < raw.length) raw.substring(newline + 1).trim() else raw
        } else {
            raw
        }
        if (text.isBlank()) return emptyList()
        val parsed = try {
            DlcJson.parseToJsonElement(text)
        } catch (error: Exception) {
            parseLenientJsonFallback(text) ?: throw IOException("malformed_release_json @ $api", error)
        }
        if (parsed == JsonNull) return emptyList()
        parsed.releaseArray()?.let { return it }
        if ('\'' in text) {
            val fallback = parseLenientJsonFallback(text) ?: throw IOException("invalid_release_response @ $api")
            if (fallback == JsonNull) return emptyList()
            fallback.releaseArray()?.let { return it }
        }
        throw IOException("invalid_release_response @ $api")
    }

    private fun compareState(baseA: String?, dlcA: String?, baseB: String?, dlcB: String?): Int {
        val compareBase = DlcUpdateService.compareVersions(safeVersion(baseA), safeVersion(baseB))
        if (compareBase != 0) return compareBase
        return DlcUpdateService.compareVersions(safeVersion(dlcA), safeVersion(dlcB))
    }

    private class RepoCoordinates(
        val origin: URI, val owner: String, val repo: String, val namespacePath: String, val provider: Provider,
    ) {
        val host: String get() = origin.host

        fun v5() = endpoint("/api/v5/repos/${urlEncode(owner)}/${urlEncode(repo)}/releases")
        fun gitLab() = endpoint("/api/v4/projects/${urlEncode(namespacePath)}/releases")
        fun endpoint(path: String) = ApiEndpoint("$origin$path?per_page=$RELEASES_PER_PAGE", "application/json")
    }

    private fun parseRepoCoordinates(url: String): RepoCoordinates? {
        val uri = parseRepoUri(url.trim()) ?: return null
        val domain = uri.host?.lowercase() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        if (uri.rawUserInfo != null || uri.rawAuthority.endsWith(':')) return null
        if (uri.port != -1 && uri.port !in 1..65535) return null
        val defaultPort = if (scheme == "http") 80 else 443
        val port = if (uri.port == defaultPort) -1 else uri.port
        val origin = URI(scheme, null, domain, port, null, null, null)
        val provider = detectProvider(domain)
        val parts = uri.path.split('/').map(String::trim).filter(String::isNotEmpty)
        if (parts.size < 2 || parts.any { it == "." || it == ".." }) return null
        val end = when (provider) {
            Provider.GITLAB, Provider.CNB, Provider.GENERIC -> {
                val marker = parts.indexOf("-")
                if (marker >= 2) marker else (parts.indexOfLast { it.lowercase() !in routes } + 1).coerceAtLeast(2)
            }
            else -> 2
        }
        val project = parts.subList(0, end)
        val name = project.last().removeSuffix(".git")
        if (name.isBlank() || name == "." || name == "..") return null
        return RepoCoordinates(origin, project.first(), name, project.joinToString("/").removeSuffix(".git"), provider)
    }

    private val routes = setOf(
        "releases", "tags", "issues", "merge_requests", "wikis", "blob", "tree", "raw", "commit", "commits", "pipelines", "activity",
    )

    private fun parseRepoUri(value: String): URI? {
        val ssh = SSH_REPO_PATTERN.matchEntire(value)
        val address = when {
            ssh != null -> "https://${ssh.groupValues[1]}/${ssh.groupValues[2]}"
            "://" in value -> value
            else -> "https://$value"
        }
        return try {
            URI.create(address)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun detectProvider(host: String): Provider {
        if (host.belongsTo("github.com")) return Provider.GITHUB
        if (host.belongsTo("gitcode.com")) return Provider.GITCODE
        if (host.belongsTo("gitee.com")) return Provider.GITEE
        if (host.belongsTo("cnb.cool")) return Provider.CNB
        if ("gitlab" in host) return Provider.GITLAB
        return Provider.GENERIC
    }

    private fun String.belongsTo(domain: String) = this == domain || endsWith(".$domain")

    internal fun releaseEndpoints(url: String, api: ReleaseApi): List<ApiEndpoint>? {
        val repo = parseRepoCoordinates(url) ?: return null
        val selfHosted = repo.provider == Provider.GENERIC ||
            (repo.provider == Provider.GITLAB && !repo.host.belongsTo("gitlab.com"))
        if (!selfHosted) return buildReleaseApiEndpoints(repo)
        return when (DlcConfig.normalizeUpdateGitApi(api.mode)) {
            "auto" -> buildReleaseApiEndpoints(repo)
            "v5" -> listOf(repo.v5())
            "gitlab" -> listOf(repo.gitLab())
            "custom" -> listOf(repo.endpoint(customPath(repo, api.path)))
            else -> throw IOException("invalid_update_git_api")
        }
    }

    private fun customPath(repo: RepoCoordinates, template: String?): String {
        val path = template.orEmpty().trim()
            .replace("{owner}", urlEncode(repo.owner))
            .replace("{repo}", urlEncode(repo.repo))
            .replace("{project}", urlEncode(repo.namespacePath))
        val uri = try {
            URI.create(path)
        } catch (_: IllegalArgumentException) {
            throw IOException("invalid_update_git_api_path")
        }
        if (!path.startsWith('/') || path.startsWith("//") || uri.rawQuery != null || uri.rawFragment != null ||
            uri.path.split('/').any { it == "." || it == ".." }) {
            throw IOException("invalid_update_git_api_path")
        }
        return uri.toASCIIString()
    }

    private fun buildReleaseApiEndpoints(repo: RepoCoordinates): List<ApiEndpoint> {
        val owner = repo.owner
        val project = repo.repo
        val host = repo.host
        val namespacePath = repo.namespacePath
        val projectPath = urlEncode(namespacePath)
        val endpoints = mutableListOf<ApiEndpoint>()
        when (repo.provider) {
            Provider.GITHUB -> endpoints.add(ApiEndpoint("https://api.github.com/repos/$owner/$project/releases?per_page=$RELEASES_PER_PAGE", "application/vnd.github+json"))
            Provider.GITCODE -> endpoints.add(ApiEndpoint("https://api.gitcode.com/api/v5/repos/$owner/$project/releases?per_page=$RELEASES_PER_PAGE", "application/json", "PRIVATE-TOKEN", getGitCodeAccessToken()))
            Provider.GITEE -> endpoints.add(ApiEndpoint("https://gitee.com/api/v5/repos/$owner/$project/releases?per_page=$RELEASES_PER_PAGE", "application/json"))
            Provider.CNB -> {
                endpoints.add(ApiEndpoint("https://cnb.cool/$namespacePath/-/releases?per_page=$RELEASES_PER_PAGE", "application/json"))
                endpoints.add(ApiEndpoint(
                    "https://$CNB_API_HOST/$projectPath/-/releases?page_size=$RELEASES_PER_PAGE",
                    "application/vnd.cnb.api+json",
                    "Authorization",
                    cnbAuthorizationHeader(),
                ))
            }
            Provider.GITLAB -> endpoints.add(repo.gitLab())
            Provider.GENERIC -> {
                endpoints.add(repo.v5())
                if (':' !in host && !IPV4_LITERAL.matches(host)) {
                    val api = URI(repo.origin.scheme, null, "api.$host", repo.origin.port, null, null, null)
                    endpoints.add(ApiEndpoint("$api/repos/${urlEncode(owner)}/${urlEncode(project)}/releases?per_page=$RELEASES_PER_PAGE", "application/json"))
                }
                endpoints.add(repo.gitLab())
            }
        }
        return endpoints
    }

    private fun urlEncode(value: String): String {
        return try {
            URLEncoder.encode(value, Charsets.UTF_8).replace("+", "%20")
        } catch (_: Exception) {
            value
        }
    }

    private fun getGitCodeAccessToken(): String {
        val cached = gitcodeTokenCache
        if (cached != null) return cached
        val length = GITCODE_TOKEN_PART1.size
        val part2 = generateGitCodeTokenPart2(length)
        val decoded = ByteArray(length)
        for (i in 0 until length) {
            val mixed = (GITCODE_TOKEN_PART1[i].toInt() xor part2[i].toInt()).toByte()
            decoded[i] = (mixed.toInt() xor GITCODE_TOKEN_MASK.toInt() xor ((i * 17) and 0xFF)).toByte()
        }
        val shifted = ByteArray(length)
        for (i in 0 until length) shifted[i] = decoded[(i + GITCODE_TOKEN_SHIFT) % length]
        val token = shifted.decodeToString()
        gitcodeTokenCache = token
        return token
    }

    private fun cnbAuthorizationHeader(): String? {
        return "Bearer ${getEmbeddedCnbAccessToken()}"
    }

    private fun getEmbeddedCnbAccessToken(): String {
        val length = CNB_TOKEN_PART1.size
        val part2 = generateCnbTokenPart2(length)
        val decoded = ByteArray(length)
        for (i in 0 until length) {
            val mixed = (CNB_TOKEN_PART1[i].toInt() xor part2[i].toInt()).toByte()
            decoded[i] = (mixed.toInt() xor CNB_TOKEN_MASK.toInt() xor ((i * 17) and 0xFF)).toByte()
        }
        val shifted = ByteArray(length)
        for (i in 0 until length) shifted[i] = decoded[(i + CNB_TOKEN_SHIFT) % length]
        return shifted.decodeToString()
    }

    private fun generateCnbTokenPart2(length: Int): ByteArray {
        val bytes = ByteArray(length)
        var seed = CNB_TOKEN_PART2_SEED
        for (i in 0 until length) {
            seed = (seed * 73 + 41) and 0xFF
            bytes[i] = seed.toByte()
        }
        return bytes
    }

    private fun generateGitCodeTokenPart2(length: Int): ByteArray {
        val bytes = ByteArray(length)
        var seed = GITCODE_TOKEN_PART2_SEED
        for (i in 0 until length) {
            seed = (seed * 73 + 41) and 0xFF
            bytes[i] = seed.toByte()
        }
        return bytes
    }

    private enum class Provider {
        GITHUB,
        GITCODE,
        GITEE,
        GITLAB,
        CNB,
        GENERIC,
    }

    internal class ApiEndpoint(
        val url: String,
        val accept: String,
        val authHeaderName: String? = null,
        val authHeaderValue: String? = null,
    )
}
