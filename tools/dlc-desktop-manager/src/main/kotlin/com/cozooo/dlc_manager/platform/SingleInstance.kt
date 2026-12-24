package com.cozooo.dlc_manager.platform

import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE

internal class SingleInstance private constructor(
    private val path: Path,
    private val lock: FileLock,
) : AutoCloseable {
    override fun close() {
        synchronized(heldPaths) {
            if (!lock.channel().isOpen) return
            try {
                lock.channel().close()
            } finally {
                heldPaths.remove(path)
            }
        }
    }

    companion object {
        private val heldPaths = mutableSetOf<Path>()

        fun acquire(): SingleInstance? {
            val dataDirectory = System.getenv("LOCALAPPDATA")?.takeIf(String::isNotBlank)
                ?.let { Path.of(it, "NovaGate") }
                ?: Path.of(System.getProperty("user.home"), ".nova-gate")
            return acquire(dataDirectory)
        }

        internal fun acquire(dataDirectory: Path): SingleInstance? {
            // Keep the lock file on disk so another process cannot lock a replaced file.
            val path = Files.createDirectories(dataDirectory).toRealPath().resolve("launcher.lock")
            synchronized(heldPaths) {
                // On some platforms closing another channel can release this JVM's existing lock.
                if (path in heldPaths) return null
                val channel = FileChannel.open(path, CREATE, WRITE, NOFOLLOW_LINKS)
                val lock = try {
                    channel.tryLock()
                } catch (_: OverlappingFileLockException) {
                    null
                } catch (failure: Throwable) {
                    runCatching { channel.close() }.exceptionOrNull()?.let(failure::addSuppressed)
                    throw failure
                }
                if (lock == null) {
                    channel.close()
                    return null
                }
                heldPaths.add(path)
                return SingleInstance(path, lock)
            }
        }
    }
}
