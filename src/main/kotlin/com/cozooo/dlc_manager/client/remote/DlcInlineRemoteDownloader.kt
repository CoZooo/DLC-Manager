package com.cozooo.dlc_manager.client.remote

import com.cozooo.dlc_manager.client.download.DlcDownloadService
import com.cozooo.dlc_manager.client.download.DlcSharedService
import com.cozooo.dlc_manager.core.DlcConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.Condition
import java.util.concurrent.locks.ReentrantLock

object DlcInlineRemoteDownloader {
    enum class Phase {
        IDLE,
        QUEUED,
        DOWNLOADING,
        CANCELING,
        FAILED,
    }

    class Status(
        private val phase: Phase = Phase.IDLE,
        progress: Double = 0.0,
        private val error: String? = null,
    ) {
        private val progress: Double = progress.coerceIn(0.0, 1.0)

        fun getPhase(): Phase = phase
        fun getProgress(): Double = progress
        fun getError(): String? = error
        fun isActive(): Boolean = phase == Phase.QUEUED || phase == Phase.DOWNLOADING || phase == Phase.CANCELING
        fun isFailed(): Boolean = phase == Phase.FAILED

        companion object {
            @JvmField
            val IDLE = Status(Phase.IDLE, 0.0, null)
        }
    }

    fun interface EntryDownloader {
        @Throws(IOException::class, InterruptedException::class)
        fun download(
            entry: DlcRemoteEntry,
            listener: DlcSharedService.ProgressListener,
            cancelChecker: DlcSharedService.CancelChecker,
        ): String
    }

    private class Task(
        val key: String,
        val root: DlcRemoteEntry,
    ) {
        @Volatile var phase: Phase = Phase.QUEUED
        @Volatile var progress: Double = 0.0
        @Volatile var cancelRequested: Boolean = false
        var slotAcquired: Boolean = false

        fun toStatus(): Status = Status(phase, progress, null)
    }

    private val activeTasks = ConcurrentHashMap<String, Task>()
    private val errorsByKey = ConcurrentHashMap<String, String>()
    private val entryLocks = ConcurrentHashMap<String, Any>()
    private val completionRevision = AtomicLong()
    private val gateLock = ReentrantLock()
    private val gateCondition: Condition = gateLock.newCondition()
    private var runningCount = 0
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @JvmStatic
    fun keyFor(entry: DlcRemoteEntry?): String {
        if (entry == null) {
            return ""
        }
        val config = entry.configPath
        if (config != null) {
            return config.toAbsolutePath().normalize().toString()
        }
        return entry.getUniqueKey()
    }

    @JvmStatic
    fun status(entry: DlcRemoteEntry?): Status {
        val key = keyFor(entry)
        if (key.isEmpty()) {
            return Status.IDLE
        }
        activeTasks[key]?.let { return it.toStatus() }
        errorsByKey[key]?.let { return Status(Phase.FAILED, 0.0, it) }
        return Status.IDLE
    }

    @JvmStatic
    fun hasActiveDownloads(): Boolean = activeTasks.isNotEmpty()

    @JvmStatic
    fun getCompletionRevision(): Long = completionRevision.get()

    @JvmStatic
    fun clearError(entry: DlcRemoteEntry?) {
        val key = keyFor(entry)
        if (key.isNotEmpty()) {
            errorsByKey.remove(key)
        }
    }

    @JvmStatic
    @JvmOverloads
    fun start(entry: DlcRemoteEntry?, downloader: EntryDownloader? = null): Boolean {
        val key = keyFor(entry)
        if (entry == null || key.isEmpty()) {
            return false
        }
        val task = Task(key, entry)
        if (activeTasks.putIfAbsent(key, task) != null) {
            return false
        }
        errorsByKey.remove(key)
        val actualDownloader = downloader ?: EntryDownloader { target, listener, cancelChecker ->
            DlcRemoteService.downloadOne(target, listener, cancelChecker)
        }
        return try {
            scope.launch { runTask(task, actualDownloader) }
            true
        } catch (ex: Throwable) {
            activeTasks.remove(key, task)
            errorsByKey[key] = messageOf(ex)
            false
        }
    }

    @JvmStatic
    fun cancel(entry: DlcRemoteEntry?): Boolean {
        val key = keyFor(entry)
        if (key.isEmpty()) {
            return false
        }
        val task = activeTasks[key] ?: return false
        task.cancelRequested = true
        task.phase = Phase.CANCELING
        gateLock.lock()
        try {
            gateCondition.signalAll()
        } finally {
            gateLock.unlock()
        }
        return true
    }

    @JvmStatic
    fun resetForTests() {
        gateLock.lock()
        try {
            for (task in activeTasks.values) {
                task.cancelRequested = true
                task.phase = Phase.CANCELING
            }
            gateCondition.signalAll()
        } finally {
            gateLock.unlock()
        }
        activeTasks.clear()
        errorsByKey.clear()
        entryLocks.clear()
        completionRevision.set(0L)
    }

    private fun runTask(task: Task, downloader: EntryDownloader) {
        try {
            if (!acquireSlot(task)) {
                return
            }
            task.phase = Phase.DOWNLOADING
            val expanded = DlcRemoteService.expandMissingWithDependencies(listOf(task.root))
            if (expanded.isEmpty()) {
                task.progress = 1.0
                completionRevision.incrementAndGet()
                return
            }
            val targets = expanded.asReversed()
            val total = targets.size
            for ((index, target) in targets.withIndex()) {
                if (task.cancelRequested || Thread.currentThread().isInterrupted) {
                    throw DlcSharedService.DownloadCanceledException("canceled")
                }
                val entryLock = entryLocks.computeIfAbsent(lockKeyFor(target)) { Any() }
                synchronized(entryLock) {
                    if (task.cancelRequested || Thread.currentThread().isInterrupted) {
                        throw DlcSharedService.DownloadCanceledException("canceled")
                    }
                    if (DlcRemoteService.isMissing(target)) {
                        downloader.download(
                            target,
                            DlcSharedService.ProgressListener { downloadedBytes, totalBytes ->
                                val fraction = if (totalBytes > 0) {
                                    (downloadedBytes.toDouble() / totalBytes.toDouble()).coerceIn(0.0, 1.0)
                                } else {
                                    0.0
                                }
                                task.progress = maxOf(task.progress, (index + fraction) / total)
                            },
                            DlcSharedService.CancelChecker { task.cancelRequested || Thread.currentThread().isInterrupted },
                        )
                    }
                }
                task.progress = maxOf(task.progress, (index + 1.0) / total)
                completionRevision.incrementAndGet()
            }
        } catch (ex: Throwable) {
            if (!task.cancelRequested && !isCanceledException(ex)) {
                errorsByKey[task.key] = messageOf(ex)
            }
        } finally {
            activeTasks.remove(task.key, task)
            releaseSlot(task)
            if (Thread.currentThread().isInterrupted) {
                Thread.interrupted()
            }
        }
    }

    private fun acquireSlot(task: Task): Boolean {
        gateLock.lock()
        try {
            while (!task.cancelRequested && !Thread.currentThread().isInterrupted) {
                val maxConcurrent = maxOf(1, DlcConfig.getMaxConcurrentDownloads())
                if (runningCount < maxConcurrent) {
                    runningCount++
                    task.slotAcquired = true
                    return true
                }
                try {
                    gateCondition.await(200L, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    return false
                }
            }
            return false
        } finally {
            gateLock.unlock()
        }
    }

    private fun releaseSlot(task: Task) {
        gateLock.lock()
        try {
            if (task.slotAcquired) {
                task.slotAcquired = false
                runningCount = maxOf(0, runningCount - 1)
                gateCondition.signalAll()
            }
        } finally {
            gateLock.unlock()
        }
    }

    private fun lockKeyFor(entry: DlcRemoteEntry?): String {
        if (entry == null) {
            return ""
        }
        val unique = entry.getUniqueKey()
        if (unique.isNotBlank()) {
            return unique
        }
        return keyFor(entry)
    }

    private fun isCanceledException(ex: Throwable?): Boolean {
        var current = ex
        while (current != null) {
            if (current is DlcSharedService.DownloadCanceledException ||
                current is DlcDownloadService.DownloadCanceledException ||
                current is InterruptedException ||
                current is CancellationException
            ) {
                return true
            }
            current = current.cause
        }
        return false
    }

    private fun messageOf(ex: Throwable?): String {
        if (ex == null) {
            return ""
        }
        val message = ex.message
        return if (message.isNullOrBlank()) ex::class.simpleName ?: "Error" else message
    }
}
