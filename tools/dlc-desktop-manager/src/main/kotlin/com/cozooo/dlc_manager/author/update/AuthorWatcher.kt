package com.cozooo.dlc_manager.author.update

import java.io.IOException
import java.nio.file.ClosedWatchServiceException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardWatchEventKinds.*
import java.nio.file.WatchService
import kotlin.concurrent.thread

internal class AuthorWatcher(
    private val source: Path,
    excludes: List<String> = emptyList(),
    private val onChange: () -> Unit,
) : AutoCloseable {
    private val rules = AuthorExclusions(excludes)
    @Volatile private var watch: WatchService? = null
    private val worker = thread(isDaemon = true, name = "DLC author monitor") {
        try {
            source.fileSystem.newWatchService().use { service ->
                watch = service
                PackLinks().use { links ->
                    links.walk(
                        source,
                        skipDirectory = { isExcludedDirectory(it) || rules.excludes(it) },
                        onDirectory = { it.register(service, ENTRY_CREATE, ENTRY_DELETE, ENTRY_MODIFY) },
                    )
                }
                while (!Thread.currentThread().isInterrupted) {
                    val key = service.take()
                    val dir = key.watchable() as Path
                    val changed = key.pollEvents().any { event ->
                        if (event.kind() == OVERFLOW) return@any true
                        val path = dir.resolve(event.context() as Path)
                        val relative = relative(path)
                        if (rules.excludes(relative)) return@any false
                        UpdateManifestWriter.included(relative) || relative.endsWith("/version.dc") ||
                            Files.isDirectory(path, NOFOLLOW_LINKS) && !isExcludedDirectory(relative)
                    }
                    if (!key.reset() || changed) {
                        onChange()
                        return@thread
                    }
                }
            }
        } catch (_: ClosedWatchServiceException) {
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (_: IOException) {
        }
    }

    private fun relative(path: Path) = source.relativize(path).joinToString("/")

    override fun close() {
        worker.interrupt()
        watch?.close()
    }
}
