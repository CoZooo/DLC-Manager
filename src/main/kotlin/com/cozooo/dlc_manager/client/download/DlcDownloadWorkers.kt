package com.cozooo.dlc_manager.client.download

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import java.util.concurrent.atomic.AtomicInteger

internal fun <T, R> List<T>.runDownloadWorkers(
    parallelism: Int,
    canceled: (() -> Boolean)? = null,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    download: (Int, T) -> R,
    onResult: (Int, Result<R>) -> Boolean,
) {
    blockingDownload { awaitDownloadWorkers(parallelism, canceled, dispatcher, download, onResult) }
}

internal suspend fun <T, R> List<T>.awaitDownloadWorkers(
    parallelism: Int,
    canceled: (() -> Boolean)? = null,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    download: (Int, T) -> R,
    onResult: (Int, Result<R>) -> Boolean,
) = coroutineScope {
    if (isEmpty()) return@coroutineScope
    val limit = parallelism.coerceIn(1, size)
    val next = AtomicInteger()
    val results = Channel<IndexedValue<Result<R>>?>(limit)
    val workers = List(limit) {
        launch(dispatcher) {
            while (isActive && canceled?.invoke() != true) {
                val index = next.getAndIncrement()
                if (index >= size) break
                val result = runInterruptible { runCatching { download(index, this@awaitDownloadWorkers[index]) } }
                results.send(IndexedValue(index, result))
            }
        }
    }
    val monitor = canceled?.let { check ->
        launch {
            while (isActive) {
                delay(100)
                if (check()) {
                    results.send(null)
                    break
                }
            }
        }
    }
    try {
        for (i in indices) {
            if (canceled?.invoke() == true) break
            val (index, result) = results.receive() ?: break
            if (!onResult(index, result)) break
        }
    } finally {
        monitor?.cancel()
        workers.forEach { it.cancel() }
    }
}

internal fun <T> blockingDownload(work: suspend () -> T): T {
    val batch = Job()
    try {
        return runBlocking(batch) { work() }
    } catch (interrupted: InterruptedException) {
        batch.cancel()
        var interruptedAgain = false
        while (!batch.isCompleted) {
            try {
                runBlocking { batch.join() }
            } catch (_: InterruptedException) {
                interruptedAgain = true
            }
        }
        if (interruptedAgain) Thread.currentThread().interrupt()
        throw interrupted
    } finally {
        batch.complete()
    }
}
