package com.cozooo.dlc_manager.client.pack

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Path
import java.util.concurrent.Executor
import java.util.function.Consumer
import kotlin.io.path.isDirectory
import kotlin.io.path.readBytes
import kotlin.io.path.useDirectoryEntries

class DlcPackPreviewLoader @JvmOverloads constructor(worker: Executor? = null) {
    private val dispatcher = worker?.asCoroutineDispatcher() ?: defaultDispatcher
    private var pending: Job? = null

    fun load(
        gameDir: Path,
        dlcRoot: Path,
        orderPath: Path,
        owner: Executor,
        apply: Consumer<Snapshot>,
        failed: Consumer<Exception>,
    ) {
        cancel()
        val delivery = owner.asCoroutineDispatcher()
        pending = CoroutineScope(dispatcher).launch {
            val snapshot = try {
                scan(gameDir, dlcRoot, orderPath)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                withContext(delivery) { failed.accept(error) }
                return@launch
            }
            withContext(delivery) { apply.accept(snapshot) }
        }
    }

    private suspend fun scan(gameDir: Path, dlcRoot: Path, orderPath: Path): Snapshot {
        val context = currentCoroutineContext()
        var compatibilityError: Exception? = null
        val uninstalled = try {
            DlcPackUpdateCoordinator(gameDir, dlcRoot).uninstallIncompatibleForCurrentVersion().size
        } catch (error: Exception) {
            compatibilityError = error
            0
        }
        context.ensureActive()
        val installedRoot = dlcRoot.resolve("tmp/pack")
        val installed = if (!installedRoot.isDirectory()) emptyMap() else installedRoot.useDirectoryEntries { paths ->
            paths.filter { it.isDirectory() }.mapNotNull { DlcPackMeta.load(it.resolve("meta.dc")) }.associateBy { it.identifier }
        }
        val previews = DlcPackArchive.findArchives(dlcRoot)
            .filter { DlcPackArchive.isArchiveFileName(it.fileName.toString()) }
            .sortedBy { it.fileName.toString().lowercase() }
            .mapNotNull {
                context.ensureActive()
                readPreview(it, dlcRoot)
            }
        return Snapshot(previews, installed, DlcPackOrder.load(orderPath), uninstalled, compatibilityError)
    }

    fun cancel() {
        pending?.cancel()
        pending = null
    }

    class Snapshot(
        @JvmField val previews: List<Preview>,
        @JvmField val installed: Map<String, DlcPackMeta>,
        @JvmField val savedOrder: List<String>,
        @JvmField val uninstalled: Int,
        @JvmField val compatibilityError: Exception?,
    )

    class Preview(
        @JvmField val archive: Path,
        @JvmField val metadata: DlcPackMetadata,
        @JvmField val icon: ByteArray?,
    )

    companion object {
        @OptIn(ExperimentalCoroutinesApi::class)
        private val defaultDispatcher = Dispatchers.IO.limitedParallelism(1)

        private fun readPreview(archive: Path, dlcRoot: Path): Preview? {
            var staging: Path? = null
            return try {
                val extracted = DlcPackArchive.extractPreviewToStaging(archive, dlcRoot)
                staging = extracted.stagingDir
                val result = DlcPackPackage.inspectPreview(extracted)
                val pack = result.pack
                if (!result.valid || pack == null) return null
                val icon = try { pack.iconFile?.readBytes() } catch (_: Exception) { null }
                Preview(archive.toAbsolutePath().normalize(), pack.metadata, icon)
            } catch (_: Exception) {
                null
            } finally {
                DlcPackArchive.deleteRecursive(staging)
            }
        }
    }
}
