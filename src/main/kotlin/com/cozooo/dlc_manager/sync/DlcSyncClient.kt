package com.cozooo.dlc_manager.sync

import com.cozooo.dlc_manager.sync.DlcSyncModel.*
import com.google.gson.JsonObject
import java.io.IOException
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.function.BooleanSupplier

class DlcSyncClient(private val local: Peer, private val remote: Peer, private val control: Peer) {
    private val localId = UUID.randomUUID().toString()
    private val remoteId = UUID.randomUUID().toString()
    private enum class Stage { RUNNING, CANCELING, SEALED }
    private enum class Recovery { NONE, AVAILABLE, PENDING }

    private val stage = MutableStateFlow(Stage.RUNNING)
    private val recovery = MutableStateFlow(Recovery.NONE)
    private val workers = SupervisorJob()
    private val io = CoroutineScope(workers + Dispatchers.IO)
    private val canceled get() = stage.value == Stage.CANCELING

    private fun prepare(source: Peer, progress: Progress) {
        check()
        val localSource = source === local
        val peer = if (localSource) local else control
        val operation = if (localSource) localId else remoteId
        val monitor = io.launch {
            delay(200)
            while (isActive && !canceled) {
                try {
                    val status = checked(peer, request("status").apply { addProperty("operation", operation) })
                    val value = status.get("progress")?.takeIf { it.isJsonObject }?.asJsonObject
                    if (isActive && !canceled && value?.get("phase")?.asString == "downloading") {
                        progress.update("downloading", value.get("resource")?.asString.orEmpty(), value.get("done")?.asLong ?: 0L, value.get("total")?.asLong ?: -1L)
                    }
                } catch (_: IOException) {}
                delay(400)
            }
        }
        try {
            checked(source, request("prepare").apply { addProperty("force", false) })
        } finally {
            monitor.cancel()
        }
    }

    fun canRollback() = recovery.value != Recovery.NONE

    @Throws(IOException::class)
    fun rollback(local: Peer, remote: Peer) = blockingRecovery { awaitRollback(local, remote) }

    internal suspend fun awaitRollback(local: Peer, remote: Peer) {
        recoverPeer(remote, remoteId)
        recoverPeer(local, localId)
        recovery.value = Recovery.NONE
    }

    fun needsRecovery() = recovery.value == Recovery.PENDING
    @Throws(IOException::class) fun recover() = rollback(local, control)
    private fun blockingRecovery(action: suspend () -> Unit) {
        try {
            runBlocking { action() }
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            throw DlcSyncFailure("recovery_interrupted").causedBy(error)
        }
    }

    private suspend fun recoverPeer(peer: Peer, operation: String) {
        repeat(20) { attempt ->
            try {
                checked(peer, request("recover_operation").apply { addProperty("operation", operation) })
                return
            } catch (error: IOException) {
                if (attempt == 19 || !DlcSyncFailure.`is`(error, "active")) throw error
            }
            delay(100)
        }
    }

    fun cancel(): Boolean {
        if (!stage.compareAndSet(Stage.RUNNING, Stage.CANCELING)) return canceled
        DlcSyncEndpoint.cancel(localId)
        io.launch {
            try {
                checked(control, request("cancel").apply { addProperty("operation", remoteId) })
            } catch (_: IOException) {
                try { remote.close() } catch (_: IOException) {}
            }
        }
        return true
    }

    private fun readManifest(peer: Peer) = blockingManifest(peer) { canceled }
    @Throws(IOException::class)
    fun execute(rows: List<Row>, mode: Mode, states: Boolean, progress: Progress): Result {
        val errors = mutableListOf<String>()
        val succeeded = mutableListOf<String>()
        var count = 0
        var restart = false
        var localStarted = false
        var remoteStarted = false
        try {
            check()
            recovery.value = Recovery.AVAILABLE; localStarted = true; begin(local, localId)
            remoteStarted = true; begin(remote, remoteId)
            val freshLocal = DlcSyncModel.index(readManifest(local))
            val freshRemote = DlcSyncModel.index(readManifest(remote))
            for (row in rows) {
                val expectedLocal = if (row.direction == Direction.PUSH) row.source else row.target
                val expectedRemote = if (row.direction == Direction.PUSH) row.target else row.source
                if (expectedLocal != freshLocal[row.key] || expectedRemote != freshRemote[row.key]) throw DlcSyncFailure("changed", "${row.key}")
            }
            for (row in DlcSyncModel.ordered(rows)) {
                check()
                val source = if (row.direction == Direction.PUSH) local else remote
                val target = if (row.direction == Direction.PUSH) remote else local
                var current = inspect(source, row.key)
                if (!DlcSyncModel.same(row.source.config, current.config)) throw DlcSyncFailure("config_changed", "${row.key}")
                val contentNeeded = row.target == null || !DlcSyncModel.same(row.source.config, row.target.config) || mode == Mode.FILES && DlcSyncModel.usesResources(row.source) && !DlcSyncModel.resourcesMatch(row.source.resources, row.target.resources, mode)
                var applied = false
                var itemRestart = false
                var targetResourcesMissing = mode == Mode.CONFIG && row.target != null && DlcSyncModel.usesResources(row.target) && row.target.resources.any { it.size < 0 || it.hash == null }
                if (contentNeeded) {
                    try {
                        start(local, row.key); start(remote, row.key)
                        progress.update("preparing", row.key, count.toLong(), rows.size.toLong())
                        if (mode == Mode.FILES) prepare(source, progress)
                        check(); current = inspect(source, row.key)
                        if (DlcSyncModel.category(current) == Category.UPDATE && mode != Mode.FILES) throw DlcSyncFailure("update_mode")
                        val validation = request("validate"); validation.add("item", DlcSyncEndpoint.JSON.toJsonTree(current)); checked(target, validation)
                        val destinationBeforeWrite = if (row.target == null) null else inspect(target, row.key)
                        val configChanged = destinationBeforeWrite == null || !DlcSyncModel.same(current.config, destinationBeforeWrite.config)
                        if (DlcSyncModel.category(current) == Category.MANAGER_CONFIG) {
                            val values = current.settings ?: throw DlcSyncFailure("settings_missing")
                            val settings = request("settings"); settings.add("settings", values); checked(target, settings)
                        } else {
                            if (configChanged) transfer(source, target, current.config, progress)
                            if (mode == Mode.FILES) {
                                val destination = inspect(target, row.key)
                                val files = destination.resources.associateBy { it.id }
                                for (file in current.resources) { check(); if (!DlcSyncModel.same(file, files[file.id])) transfer(source, target, file, progress) }
                            } else {
                                current = inspect(target, row.key)
                                targetResourcesMissing = DlcSyncModel.usesResources(current) && current.resources.any { it.size < 0 || it.hash == null }
                            }
                        }
                        check(); progress.update("applying", row.key, count.toLong(), rows.size.toLong())
                        if (!targetResourcesMissing) {
                            val apply = request("apply")
                            if (DlcSyncModel.category(current) != Category.PRESET) row.target?.enabled?.let { apply.addProperty("enabled", it) }
                            itemRestart = checked(target, apply).get("requiresRestart").asBoolean
                        }
                        check(); val result = inspect(target, row.key)
                        if (!DlcSyncModel.same(current.config, result.config) || mode == Mode.FILES && DlcSyncModel.usesResources(current) && !DlcSyncModel.sameResources(current.resources, result.resources)) throw DlcSyncFailure("verification", "${row.key}")
                        applied = true
                    } catch (error: Exception) {
                        if (canceled) throw DlcSyncFailure("canceled").causedBy(error)
                        checked(target, request("item_keep")); checked(source, request("item_keep"))
                        errors.add("${row.key}: ${error.message}")
                    }
                    if (!applied) continue
                    checked(target, request("item_done")); checked(source, request("item_done"))
                }
                if (!targetResourcesMissing && states && DlcSyncModel.sharedState(row.source, row.target) && row.source.enabled != row.target?.enabled) {
                    var stateApplied = false
                    try {
                        check(); start(target, row.key)
                        progress.update("applying", row.key, count.toLong(), rows.size.toLong())
                        val apply = request("apply"); apply.addProperty("enabled", row.source.enabled)
                        val stateRestart = checked(target, apply).get("requiresRestart").asBoolean
                        check(); stateApplied = true; itemRestart = itemRestart || stateRestart
                    } catch (error: Exception) {
                        if (canceled) throw DlcSyncFailure("canceled").causedBy(error)
                        checked(target, request("item_keep"))
                    }
                    if (stateApplied) { checked(target, request("item_done")); applied = true }
                }
                if (applied) { count++; succeeded.add(row.key); restart = restart || itemRestart }
            }
            if (!stage.compareAndSet(Stage.RUNNING, Stage.SEALED)) throw DlcSyncFailure("canceled")
            checked(remote, request("commit"))
            checked(local, request("commit")); remoteStarted = false; localStarted = false
            return Result(count, false, restart, errors, succeeded.toList())
        } catch (failure: Exception) {
            val error = if (failure is IOException) failure else DlcSyncFailure("invalid_response").causedBy(failure)
            stage.compareAndSet(Stage.RUNNING, Stage.SEALED)
            if (!canceled) {
                if (remoteStarted) try { checked(remote, request("retain")) } catch (failure: IOException) { error.addSuppressed(failure) }
                if (localStarted) try { checked(local, request("retain")) } catch (failure: IOException) { error.addSuppressed(failure) }
                throw error
            }
            progress.update("restoring", "", 0, rows.size.toLong())
            var unresolved: IOException? = null
            if (remoteStarted) try {
                checked(remote, request("rollback"))
            } catch (_: IOException) {
                try {
                    blockingRecovery { recoverPeer(control, remoteId) }
                } catch (failure: IOException) {
                    unresolved = failure
                }
            }
            if (localStarted) try {
                checked(local, request("rollback"))
            } catch (failure: IOException) {
                if (unresolved == null) unresolved = failure else unresolved.addSuppressed(failure)
            }
            unresolved?.let {
                recovery.value = Recovery.PENDING
                error.addSuppressed(it)
                throw DlcSyncFailure("recovery_incomplete", it.message).causedBy(error)
            }
            recovery.value = Recovery.NONE
            return Result(0, true, false, errors, emptyList())
        } finally {
            stage.value = Stage.SEALED
            workers.complete()
        }
    }
    private fun transfer(source: Peer, target: Peer, file: File, progress: Progress) {
        check()
        val inventory = request("inventory"); inventory.addProperty("id", file.id)
        val read = request("read"); read.addProperty("id", file.id); read.add("existing", checked(target, inventory).get("files"))
        val opened = checked(source, read)
        val size = opened.get("size").asLong
        val resourceSize = opened.get("resourceSize").asLong
        val contentHash = opened.get("contentHash").asString
        if (resourceSize != file.size || contentHash != file.hash) throw DlcSyncFailure("source_changed", "${file.id}")
        val write = request("write")
        write.add("file", DlcSyncEndpoint.JSON.toJsonTree(File(file.id, size, file.hash)))
        write.addProperty("hash", opened.get("hash").asString)
        if (opened.has("reused")) write.add("reused", opened.get("reused"))
        write.add("directory", opened.get("directory")); write.addProperty("resourceSize", resourceSize); checked(target, write)
        var offset = 0L
        while (offset < size) {
            check()
            val chunk = request("chunk"); chunk.addProperty("id", file.id); chunk.addProperty("offset", offset)
            val data = checked(source, chunk).get("data").asString
            val bytes = Base64.getDecoder().decode(data).size
            if (bytes == 0) throw DlcSyncFailure("truncated", "${file.id}")
            val upload = request("write_chunk"); upload.addProperty("data", data); checked(target, upload)
            offset += bytes; progress.update("transferring", file.id, offset, size)
        }
        val finish = request("read_end"); finish.addProperty("id", file.id); checked(source, finish)
        check(); checked(target, request("write_end"))
    }
    private fun inspect(peer: Peer, key: String): Item {
        val request = request("inspect"); request.addProperty("key", key)
        val value = DlcSyncEndpoint.JSON.fromJson(checked(peer, request).get("item"), Item::class.java)
        return value ?: throw DlcSyncFailure("config_missing")
    }
    private fun check() { if (canceled) throw DlcSyncFailure("canceled") }
    companion object {
        @JvmStatic
        @JvmOverloads
        @Throws(IOException::class)
        fun manifest(peer: Peer, canceled: BooleanSupplier = BooleanSupplier { false }): List<Item> =
            blockingManifest(peer, canceled::getAsBoolean)

        private fun blockingManifest(peer: Peer, canceled: () -> Boolean): List<Item> = try {
            runBlocking { awaitManifest(peer, canceled) }
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            throw DlcSyncFailure("comparison_interrupted").causedBy(error)
        }

        internal suspend fun awaitManifest(peer: Peer, canceled: () -> Boolean = { false }): List<Item> {
            checked(peer, request("manifest_start"))
            while (true) {
                if (canceled()) throw DlcSyncFailure("canceled")
                val response = checked(peer, request("manifest_poll"))
                if (response.get("ready").asBoolean) return DlcSyncEndpoint.JSON.fromJson(response.get("items"), Array<Item>::class.java).toList()
                delay(50)
            }
        }

        private fun begin(peer: Peer, id: String) { val r = request("begin"); r.addProperty("operation", id); checked(peer, r) }
        private fun start(peer: Peer, key: String) { val r = request("item"); r.addProperty("key", key); checked(peer, r) }
        @JvmStatic fun request(action: String): JsonObject = JsonObject().also { it.addProperty("action", action) }
        @JvmStatic @Throws(IOException::class) fun checked(peer: Peer, request: JsonObject): JsonObject {
            try {
                val result = peer.call(request)
                if (!result.has("ok") || !result.get("ok").asBoolean) throw DlcSyncFailure.read(result)
                return result
            } catch (error: RuntimeException) { throw DlcSyncFailure("invalid_response").causedBy(error) }
        }
    }
}
