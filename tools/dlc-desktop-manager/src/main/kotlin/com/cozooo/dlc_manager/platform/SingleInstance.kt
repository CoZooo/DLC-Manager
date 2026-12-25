package com.cozooo.dlc_manager.platform

import com.cozooo.dlc_manager.core.DlcUserPaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE

internal class SingleInstance private constructor(
    private val path: Path,
    private val lock: FileLock,
) : AutoCloseable {
    val requests: Flow<Path> = flow {
        while (lock.isValid) {
            val pending = synchronized(heldPaths) {
                val channel = lock.channel()
                if (lock.isValid && channel.size() > 0) receive(channel) else null
            }
            if (pending != null && LauncherLibrary.isGameDirectory(pending)) emit(pending)
            delay(300)
        }
    }.flowOn(Dispatchers.IO).conflate()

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
        private const val MAX_BYTES = 16_384L
        private const val PREFIX = "DLC-GAME-DIR\n"
        private val heldPaths = mutableMapOf<Path, SingleInstance>()

        fun acquireOrForward(game: Path?, dataDirectory: Path = DlcUserPaths.stateDir()): SingleInstance? {
            val request = game?.let { LauncherLibrary.checkedPath(it) }
                ?.takeIf { LauncherLibrary.isGameDirectory(it) }
                ?.let { (PREFIX + it).encodeToByteArray() }
            // Keep the lock file on disk so another process cannot lock a replaced file.
            val path = Files.createDirectories(dataDirectory).toRealPath().resolve("desktop.lock")
            synchronized(heldPaths) {
                // On some platforms closing another channel can release this JVM's existing lock.
                heldPaths[path]?.let {
                    val channel = it.lock.channel()
                    if (request != null) channel.tryLock(0, MAX_BYTES, false)?.use { send(channel, request) }
                    return null
                }
                val channel = FileChannel.open(path, CREATE, READ, WRITE, NOFOLLOW_LINKS)
                try {
                    val mailbox = channel.tryLock(0, MAX_BYTES, false) ?: return null
                    mailbox.use {
                        val lock = channel.tryLock(MAX_BYTES, 1, false)
                        if (lock == null) {
                            if (request != null) send(channel, request)
                            return null
                        }
                        if (channel.size() > 0) {
                            require(readRequest(channel) != null) { "Unrecognized desktop lock file" }
                            channel.truncate(0)
                        }
                        return SingleInstance(path, lock).also { heldPaths[path] = it }
                    }
                } finally {
                    if (path !in heldPaths) channel.close()
                }
            }
        }

        private fun send(channel: FileChannel, bytes: ByteArray) {
            require(bytes.size <= MAX_BYTES)
            if (channel.size() > 0 && readRequest(channel) == null) return
            val buffer = ByteBuffer.wrap(bytes)
            channel.truncate(0).position(0)
            while (buffer.hasRemaining()) channel.write(buffer)
        }

        private fun readRequest(channel: FileChannel): String? {
            val length = channel.size()
            if (length !in 1..MAX_BYTES) return null
            val buffer = ByteBuffer.allocate(length.toInt())
            channel.position(0)
            while (buffer.hasRemaining()) if (channel.read(buffer) <= 0) return null
            return buffer.array().decodeToString().takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)
        }

        private fun receive(channel: FileChannel): Path? {
            val mailbox = channel.tryLock(0, MAX_BYTES, false) ?: return null
            val path = mailbox.use {
                val request = readRequest(channel) ?: return null
                channel.truncate(0)
                request
            }
            return runCatching { LauncherLibrary.checkedPath(Path.of(path).normalize()) }.getOrNull()
        }
    }
}
