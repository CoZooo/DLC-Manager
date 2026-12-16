package com.cozooo.dlc_manager.client.screen

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.Executor
import java.util.function.Consumer

class DlcUiAsyncSearch<K> private constructor(worker: CoroutineDispatcher, private val owner: Executor) : AutoCloseable {
    constructor(worker: Executor, owner: Executor) : this(worker.asCoroutineDispatcher(), owner)
    internal constructor(owner: Executor) : this(searchDispatcher, owner)

    class Entry<K>(val key: K, vararg fields: String?) {
        internal val text by fields.copyOf().let { snapshot ->
            lazy { snapshot.joinToString(" ") { it.orEmpty() }.lowercase() }
        }
    }

    private class Request<K>(val query: String, val entries: List<Entry<K>>, val apply: (Set<K>) -> Unit)

    private val latest = MutableStateFlow<Request<K>?>(null)
    private val requests = Channel<Request<K>>(Channel.CONFLATED)

    init {
        CoroutineScope(worker).launch(start = CoroutineStart.UNDISPATCHED) {
            for (request in requests) {
                if (latest.value !== request) continue
                val query = DlcUiSearch.Query(request.query)
                val matches = buildSet {
                    for (entry in request.entries) {
                        if (latest.value !== request) break
                        if (query.matches(entry.text)) add(entry.key)
                    }
                }
                if (latest.value === request) deliver(request, matches)
            }
        }
    }

    fun request(query: String?, entries: List<Entry<K>>, apply: Consumer<Set<K>>) =
        submit(query, entries.toList(), apply::accept)

    internal fun submit(query: String?, entries: List<Entry<K>>, apply: (Set<K>) -> Unit) {
        val request = Request(query.orEmpty(), entries, apply)
        latest.value = request
        if (request.query.isBlank()) {
            deliver(request, buildSet { request.entries.forEach { add(it.key) } })
        } else {
            requests.trySend(request)
        }
    }

    fun cancel() {
        latest.value = null
        requests.tryReceive()
    }

    override fun close() {
        latest.value = null
        requests.cancel()
    }

    private fun deliver(request: Request<K>, matches: Set<K>) {
        owner.execute {
            if (latest.compareAndSet(request, null)) request.apply(matches)
        }
    }

    private companion object {
        @OptIn(ExperimentalCoroutinesApi::class)
        val searchDispatcher = Dispatchers.Default.limitedParallelism(2)
    }
}
