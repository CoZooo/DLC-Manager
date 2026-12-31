package com.cozooo.dlc_manager.client.update

import com.cozooo.dlc_manager.client.download.DlcDownloadService
import com.cozooo.dlc_manager.client.download.DlcDownloadUtil
import com.cozooo.dlc_manager.client.update.DlcUpdateService.DlcUpdateMessage
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcVersionUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.fileSize
import kotlin.io.path.isRegularFile

object DlcPackReleaseUpdateService {
    private const val DEFAULT_VERSION = "1.0.0"
    private val SHA256 = Regex("[0-9a-f]{64}")

    enum class Side { CLIENT, SERVER }

    class CheckResult(
        val modpackUrl: String,
        val manifestUrl: String,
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

    private sealed interface SourceResult {
        class Success(val releases: List<ReleaseStep>) : SourceResult
        class Failure(val error: String) : SourceResult
    }

    data class ReleaseStep(
        val oldBase: String,
        val oldDlc: String?,
        val newBase: String,
        val newDlc: String?,
        val sourceIndex: Int,
        val assetName: String,
        val assets: List<AssetCandidate>,
        val changelog: String,
    )

    data class AssetCandidate(val url: String, val size: Long, val sha256: String, val version: DlcUpdateManifest.VersionInfo) {
        init {
            require(size > 0 && SHA256.matches(sha256))
        }

        val name = "update-${sha256.take(24)}.zip"

        fun matches(path: Path): Boolean {
            if (!path.isRegularFile(LinkOption.NOFOLLOW_LINKS) || path.fileSize() != size ||
                DlcDownloadUtil.computeHashHex(path, "SHA-256") != sha256
            ) return false
            val info = DlcUpdatePackage.releaseVersion(path) ?: return false
            return info.platform == version.platform && info.base == version.base &&
                (info.baseNew?.takeIf { it.isNotBlank() } ?: info.base) == version.baseNew &&
                info.dlcOld?.takeIf { it.isNotBlank() } == version.dlcOld &&
                info.dlcNew?.takeIf { it.isNotBlank() } == version.dlcNew
        }
    }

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

    internal fun manifestErrorKey(error: String?) = when (error) {
        "invalid_manifest_url", "invalid_manifest", "package_mismatch" ->
            "dlc_manager.pack_update.$error"
        else -> null
    }

    fun toCheckFailureUpdateMessage(error: String?) = manifestErrorKey(error)?.let { DlcUpdateMessage.translatable(it) }
        ?: failureMessage("check", error)
    fun toDownloadFailureUpdateMessage(error: String?) = manifestErrorKey(error)?.let { DlcUpdateMessage.translatable(it) }
        ?: failureMessage("download", error)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val releaseDispatcher by lazy { Dispatchers.IO.limitedParallelism(8) }

    suspend fun checkForUpdates(
        modpackUrl: String?, manifestUrl: String?, currentBase: String?, currentDlc: String?, side: Side,
    ): CheckResult = withContext(Dispatchers.Default) {
        val base = safeVersion(currentBase)
        val dlc = safeVersion(currentDlc)
        val sources = manifestUrl.orEmpty().trim()
        val urls = sources.split(',').map(String::trim).filter(String::isNotEmpty).distinct()
        val filter = DlcVersionUtil.parseFilter(DlcConfig.getPackUpdateChannel())
        val results = urls.mapIndexed { index, url ->
            async(releaseDispatcher) {
                try {
                    val steps = runInterruptible { DlcReleaseIndex.releases(url, index, side, filter) }
                    SourceResult.Success(steps)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    SourceResult.Failure(error.message ?: "release_fetch_failed")
                }
            }
        }.awaitAll()
        val releases = results.filterIsInstance<SourceResult.Success>()
        val error = if (releases.isEmpty()) results.filterIsInstance<SourceResult.Failure>().lastOrNull()?.error else null
        val graph = ReleaseGraph()
        for (source in releases) {
            ensureActive()
            for (step in source.releases) {
                if (compareState(step.oldBase, step.oldDlc, step.newBase, step.newDlc) < 0) graph.add(step)
            }
        }
        val steps = graph.bestChain(Version(base, dlc))
        CheckResult(modpackUrl.orEmpty().trim(), sources, base, dlc, !currentDlc.isNullOrBlank(), steps, steps, error)
    }

    private fun compareState(baseA: String?, dlcA: String?, baseB: String?, dlcB: String?): Int {
        val compareBase = DlcUpdateService.compareVersions(safeVersion(baseA), safeVersion(baseB))
        if (compareBase != 0) return compareBase
        return DlcUpdateService.compareVersions(safeVersion(dlcA), safeVersion(dlcB))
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
                if (a.sourceIndex != b.sourceIndex) return a.sourceIndex < b.sourceIndex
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
            val to = Version(step.newBase, step.newDlc)
            val targets = edges.getOrPut(from) { mutableMapOf() }
            val existing = targets[to]
            if (existing == null) {
                targets[to] = step
            } else {
                val merged = (existing.assets + step.assets).distinctBy { it.url to it.sha256 }
                if (merged.size != existing.assets.size) targets[to] = existing.copy(assets = merged)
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
                    val (destination, raw) = search.choices.next()
                    // 单版本包沿用当前 DLC 版本，后续双版本包仍按这个版本衔接。
                    val target = if (destination.dlc == null) destination.copy(dlc = search.version.dlc) else destination
                    val step = if (raw.newDlc == null) raw.copy(newDlc = target.dlc) else raw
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
        if (result.hasUpdate) DlcUpdateSkipStore.savePack(side, result.manifestUrl, result.span())
    }

    fun isPromptSkippedForUpdate(result: CheckResult, side: Side): Boolean =
        result.hasUpdate && DlcUpdateSkipStore.matchesPack(side, result.manifestUrl, result.span())

    private fun safeVersion(value: String?) = value?.trim()?.takeIf(String::isNotBlank) ?: DEFAULT_VERSION

    fun hasDownloadedClientPackages(result: CheckResult): Boolean {
        if (!result.canDownload) return false
        val dir = DlcUpdateService.updateDir ?: return false
        return result.steps.all { step ->
            step.assets.any { asset ->
                try {
                    asset.matches(dir.resolve(asset.name))
                } catch (_: IOException) {
                    false
                }
            }
        }
    }

    fun downloadPackages(
        result: CheckResult,
        side: Side,
        progress: ((Int, Int, String, Float) -> Unit)? = null,
        canceled: () -> Boolean = { false },
        importRemote: ((AssetCandidate) -> Boolean)? = null,
    ): DownloadResult {
        if (!result.hasUpdate) return DownloadResult.Failed("no_update")
        if (!result.canDownload) return DownloadResult.Failed("missing_release_asset")
        val count = result.steps.size
        for ((index, step) in result.steps.withIndex()) {
            var failure: String? = "download_failed"
            for (asset in step.assets) {
                if (canceled()) return DownloadResult.Canceled
                fun report(fraction: Float) {
                    progress?.invoke(index, count, asset.name, (index + fraction.coerceIn(0f, 1f)) / count)
                }
                try {
                    report(0f)
                    if (importRemote == null) {
                        downloadAndImport(asset, side, canceled) { done, total ->
                            if (total > 0) report(done / total.toFloat())
                        }
                    } else if (!importRemote(asset)) {
                        throw IOException("server_import_failed")
                    }
                    report(1f)
                    failure = null
                    break
                } catch (_: DlcDownloadService.DownloadCanceledException) {
                    return DownloadResult.Canceled
                } catch (error: CancellationException) {
                    throw error
                } catch (error: IOException) {
                    failure = error.message ?: "download_failed"
                } catch (error: Exception) {
                    return DownloadResult.Failed(error.message ?: "download_failed")
                }
            }
            if (failure != null) return DownloadResult.Failed(failure)
        }
        DlcUpdateSkipStore.clearPack(side)
        return DownloadResult.Success
    }

    internal fun downloadAndImport(
        asset: AssetCandidate,
        side: Side,
        canceled: () -> Boolean = { false },
        listener: DlcDownloadService.ProgressListener? = null,
    ) {
        val directory = DlcUpdateService.updateDir?.createDirectories() ?: throw IOException("missing_dlc_root")
        val expected = asset.version
        if (expected.platform != "universal" && expected.platform != side.name.lowercase()) throw IOException("package_mismatch")
        if (canceled()) throw DlcDownloadService.DownloadCanceledException("canceled")
        val target = directory.resolve(asset.name)
        if (asset.matches(target)) return
        // 更新扫描只读取目录顶层的 ZIP，校验前不要让它看见新包。
        val staging = Files.createTempDirectory(directory, ".release-")
        try {
            val path = DlcDownloadService.downloadRelease(asset.url, staging, asset.name, asset.size, listener) { canceled() }
            if (!asset.matches(path)) throw IOException("package_mismatch")
            if (canceled()) throw DlcDownloadService.DownloadCanceledException("canceled")
            DlcUpdateJournal.beforeWrite(target)
            try {
                Files.move(path, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(path, target, StandardCopyOption.REPLACE_EXISTING)
            }
            if (!DlcUpdateService.importUpdatePackage(target)) throw IOException("import_failed")
        } finally {
            staging.resolve("${asset.name}.part").deleteIfExists()
            staging.resolve(asset.name).deleteIfExists()
            staging.deleteIfExists()
        }
    }

    private fun isTimeoutFailureMessage(message: String?): Boolean =
        message != null && (message.contains("timed out", true) || message.contains("timeout", true))
}
