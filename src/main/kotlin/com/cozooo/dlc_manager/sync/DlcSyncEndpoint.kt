package com.cozooo.dlc_manager.sync

import com.cozooo.dlc_manager.core.DlcFileMatch
import com.cozooo.dlc_manager.sync.DlcSyncModel.*
import com.google.gson.Gson
import com.google.gson.JsonObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import kotlin.io.path.*
import java.util.*
import java.util.concurrent.ConcurrentHashMap

class DlcSyncEndpoint(private val adapter: Adapter) : Peer, AutoCloseable {
    private data class ActiveItem(val key: String, val journal: Journal)
    private data class Read(val source: Path, val wire: Path, val hash: String) {
        fun cleanup() {
            if (wire != source) wire.deleteIfExists()
        }
    }

    private class Upload(
        val path: Path,
        val file: File,
        val wireHash: String,
        val directory: Boolean,
        val resourceSize: Long,
        val reused: List<File>,
    ) {
        private var received = 0L

        fun append(bytes: ByteArray) {
            if (bytes.size > 1048576 || bytes.size > file.size - received) throw DlcSyncFailure("resource_size")
            path.writeBytes(bytes, StandardOpenOption.APPEND)
            received += bytes.size
        }

        fun verify() {
            if (received != file.size || DlcFileMatch.fullHash(path) != wireHash) throw DlcSyncFailure("resource_integrity")
        }
    }

    private val completed = mutableListOf<Journal>()
    private val reads = mutableMapOf<String, Read>()
    private var current: ActiveItem? = null
    private var operation: String? = null
    private var upload: Upload? = null
    @Volatile private var canceled = false
    @Volatile private var disconnected = false
    private val validationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var validation: Deferred<List<Item>>? = null

    private fun startValidation() {
        stopValidation()
        val inTransaction = operation != null
        validation = validationScope.async {
            runInterruptible {
                if (inTransaction) adapter.manifest()
                else guard(adapter.workDirectory()).use { adapter.manifest() }
            }
        }
    }

    private fun stopValidation() {
        val task = validation ?: return
        if (!task.isCompleted) {
            task.cancel()
            try {
                runBlocking { withTimeoutOrNull(5000) { task.join() } } ?: throw DlcSyncFailure("validation_stop")
            } catch (error: InterruptedException) {
                Thread.currentThread().interrupt()
                throw DlcSyncFailure("validation_interrupted").causedBy(error)
            }
        }
        validation = null
    }

    @Volatile private var progress = JsonObject()
    private fun report(phase: String, resource: String, done: Long, total: Long) {
        val value = JsonObject(); value.addProperty("phase", phase); value.addProperty("resource", resource)
        value.addProperty("done", done); value.addProperty("total", total); progress = value
    }
    private var writeLock: java.util.concurrent.locks.ReentrantReadWriteLock.WriteLock? = null

    override fun call(request: JsonObject): JsonObject {
        val result = JsonObject()
        result.addProperty("type", "dlc_sync")
        if (request.has("requestId")) result.add("requestId", request.get("requestId"))
        try {
            when (request.get("action").asString) {
                "status" -> OPERATIONS[request.get("operation").asString]?.let { result.add("progress", it.progress.deepCopy()) }
                "cancel" -> cancel(request.get("operation").asString)
                "recover_operation" -> exclusiveRecovery(request.get("operation").asString)
                "recover" -> exclusiveRecovery(null)
                "inspect" -> { val selected = request.get("key").asString; adapter.validateKey(selected); result.add("item", JSON.toJsonTree(adapter.item(selected))) }
                "manifest_start" -> startValidation()
                "manifest_poll" -> {
                    val task = validation ?: throw DlcSyncFailure("comparison_not_started")
                    val ready = task.isCompleted
                    result.addProperty("ready", ready)
                    if (ready) result.add("items", JSON.toJsonTree(runBlocking { task.await() }))
                }
                "begin" -> begin(request.get("operation").asString)
                "rollback" -> rollback()
                "retain" -> retain()
                "commit" -> { check(); if (current != null) throw DlcSyncFailure("unfinished_item"); retain() }
                else -> {
                    check()
                    when (request.get("action").asString) {
                        "validate" -> {
                            val (key) = requireItem()
                            val incoming = JSON.fromJson(request.get("item"), Item::class.java)
                            if (incoming == null || key != incoming.key) throw DlcSyncFailure("invalid_item")
                            adapter.validateIncoming(incoming)
                        }
                        "settings" -> {
                            val (key, journal) = requireItem()
                            adapter.writeSettings(key, request.getAsJsonObject("settings"), journal)
                        }
                        "item" -> start(request.get("key").asString)
                        "prepare" -> {
                            val (key) = requireItem()
                            report("downloading", key, 0, -1)
                            adapter.prepare(key, request.get("force")?.asBoolean ?: false, { canceled || disconnected }, ::report)
                            report("preparing", key, 0, -1)
                            check()
                            result.add("item", JSON.toJsonTree(adapter.item(key)))
                        }
                        "inventory" -> result.add("files", JSON.toJsonTree(DlcSyncArchive.inventory(allowed(request.get("id").asString)) { canceled || disconnected }))
                        "read" -> {
                            val id = request.get("id").asString
                            val path = allowed(id)
                            if (!path.isRegularFile() && !path.isDirectory()) throw DlcSyncFailure("resource_missing", "$id")
                            if (reads.containsKey(id)) throw DlcSyncFailure("read_open")
                            val hash = DlcFileMatch.hash(path)
                            val directory = path.isDirectory()
                            val wire = if (directory) createTempFile(adapter.workDirectory().createDirectories(), "outgoing-", ".zip") else path
                            reads[id] = Read(path, wire, hash)
                            if (directory) {
                                val existing = if (request.has("existing")) JSON.fromJson(request.get("existing"), Array<File>::class.java).toList() else emptyList()
                                val reused = DlcSyncArchive.reusable(path, existing) { canceled || disconnected }
                                result.add("reused", JSON.toJsonTree(reused))
                                DlcSyncArchive.pack(path, wire, { canceled || disconnected }, reused)
                            }
                            result.addProperty("resourceSize", DlcSyncArchive.size(path)); result.addProperty("contentHash", hash)
                            result.addProperty("directory", directory)
                            result.addProperty("size", wire.fileSize()); result.addProperty("hash", if (directory) DlcFileMatch.fullHash(wire) else hash)
                        }
                        "chunk" -> {
                            val id = request.get("id").asString
                            val path = reads[id]?.wire ?: throw DlcSyncFailure("read_not_open")
                            val offset = request.get("offset").asLong
                            val size = path.fileSize()
                            if (offset !in 0..size) throw DlcSyncFailure("invalid_offset")
                            val bytes = ByteArray(minOf(1048576L, size - offset).toInt())
                            RandomAccessFile(path.toFile(), "r").use { it.seek(offset); it.readFully(bytes) }
                            result.addProperty("data", Base64.getEncoder().encodeToString(bytes))
                        }
                        "read_end" -> {
                            val id = request.get("id").asString
                            val read = reads.remove(id) ?: throw DlcSyncFailure("source_changed_transfer", id)
                            try {
                                if (DlcFileMatch.fullHash(read.source) != read.hash) throw DlcSyncFailure("source_changed_transfer", id)
                            } finally {
                                read.cleanup()
                            }
                        }
                        "write" -> startUpload(request)
                        "write_chunk" -> {
                            val transfer = upload ?: throw DlcSyncFailure("no_upload")
                            transfer.append(Base64.getDecoder().decode(request.get("data").asString))
                        }
                        "write_end" -> finishUpload()
                        "apply" -> {
                            val (key, journal) = requireItem()
                            val restart = adapter.apply(key, request.get("enabled")?.asBoolean, journal) { canceled || disconnected }
                            check()
                            result.addProperty("requiresRestart", restart)
                        }
                        "item_done" -> {
                            val journal = requireItem().journal
                            completed.add(journal)
                            journal.close()
                            current = null
                        }
                        "item_rollback" -> rollbackItem()
                        "item_keep" -> keepItem()
                        else -> throw DlcSyncFailure("unsupported_action")
                    }
                }
            }
            result.addProperty("ok", true)
        } catch (error: Exception) {
            if (error is InterruptedException) Thread.currentThread().interrupt()
            result.addProperty("ok", false)
            result.addProperty("reason", error.message ?: error.javaClass.simpleName)
            if (error is DlcSyncFailure) error.write(result)
        }
        return result
    }
    private fun begin(id: String) {
        if (operation != null) throw DlcSyncFailure("already_active")
        UUID.fromString(id)
        val directory = adapter.workDirectory().toAbsolutePath().normalize()
        if (OWNERS.putIfAbsent(directory, this) != null) throw DlcSyncFailure("other_active")
        operation = id; OPERATIONS[id] = this
        try { acquire(directory); directory.createDirectories(); adapter.quiesce { canceled || disconnected } }
        catch (error: Exception) { release(); throw error }
    }
    private fun acquire(directory: Path) {
        writeLock = LOCKS.computeIfAbsent(directory) { java.util.concurrent.locks.ReentrantReadWriteLock(true) }.writeLock()
        val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(30)
        while (writeLock?.tryLock(100, java.util.concurrent.TimeUnit.MILLISECONDS) != true) {
            if (canceled || disconnected || System.nanoTime() > deadline) { writeLock = null; throw DlcSyncFailure("other_operation") }
        }
    }
    private fun exclusiveRecovery(operation: String?) {
        val directory = adapter.workDirectory().toAbsolutePath().normalize()
        if (OWNERS.putIfAbsent(directory, this) != null) throw DlcSyncFailure("active")
        try { acquire(directory); adapter.quiesce { false }; if (operation == null) adapter.recover() else adapter.recoverOperation(operation) }
        finally { release() }
    }
    private fun startUpload(request: JsonObject) {
        val (key) = requireItem()
        if (upload != null) throw DlcSyncFailure("unfinished_upload")
        val file = JSON.fromJson(request.get("file"), File::class.java) ?: throw DlcSyncFailure("invalid_item")
        allowed(file.id)
        if (file.size < 0) throw DlcSyncFailure("invalid_size")
        val hash = request.get("hash").asString
        val directory = request.get("directory")?.asBoolean ?: false
        val reused = if (directory && request.has("reused")) JSON.fromJson(request.get("reused"), Array<File>::class.java).toList() else emptyList()
        val resourceSize = request.get("resourceSize")?.asLong ?: file.size
        if (resourceSize < 0 || directory && file.id == key) throw DlcSyncFailure("invalid_directory")
        val path = createTempFile(adapter.workDirectory().createDirectories(), "incoming-", ".part")
        upload = Upload(path, file, hash, directory, resourceSize, reused)
    }

    private fun finishUpload() {
        val transfer = upload ?: throw DlcSyncFailure("resource_integrity")
        transfer.verify()
        val target = allowed(transfer.file.id)
        val journal = requireItem().journal
        if (transfer.directory) {
            val hash = transfer.file.hash ?: throw DlcSyncFailure("directory_integrity")
            DlcSyncArchive.install(transfer.path, target, transfer.resourceSize, hash, journal, { canceled || disconnected }, transfer.reused)
            transfer.path.deleteIfExists()
        } else {
            journal.capture(target)
            target.parent?.createDirectories()
            try {
                transfer.path.moveTo(target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: IOException) {
                transfer.path.moveTo(target, overwrite = true)
            }
        }
        upload = null
        adapter.reload()
    }

    private fun start(id: String) {
        if (current != null) throw DlcSyncFailure("previous_unfinished")
        val transaction = operation ?: throw DlcSyncFailure("not_started")
        adapter.validateKey(id)
        val name = completed.size.toString().padStart(8, '0') + "-" + UUID.randomUUID()
        val journal = adapter.journal(adapter.workDirectory().resolve(transaction).resolve(name).resolve("journal"))
        current = ActiveItem(id, journal)
        journal.capture(adapter.resolve(id))
    }

    private fun allowed(id: String): Path {
        val (key) = requireItem()
        if (key.startsWith("manager:")) throw DlcSyncFailure("settings_fields")
        if (id == key || adapter.item(key).resources.any { it.id == id }) return adapter.resolve(id)
        throw DlcSyncFailure("outside_item", id)
    }

    private fun requireItem() = current ?: throw DlcSyncFailure("no_item")
    private fun check() {
        if (operation == null) throw DlcSyncFailure("not_started")
        if (canceled) throw DlcSyncFailure("canceled")
        if (disconnected) throw DlcSyncFailure("connection_lost")
    }
    private fun cleanupTransfers() {
        stopValidation()
        upload?.let { it.path.deleteIfExists(); upload = null }
        reads.values.forEach(Read::cleanup)
        reads.clear()
    }
    private fun keepItem() {
        cleanupTransfers()
        current?.journal?.let { it.close(); completed.add(it); current = null }
    }
    private fun retain() {
        keepItem()
        completed.forEach { it.commit() }
        completed.clear(); release()
    }
    private fun rollbackItem() {
        cleanupTransfers()
        current?.journal?.let { it.close(); it.rollback(); current = null }
        adapter.reload()
    }
    private fun rollback() {
        var failure: IOException? = null
        try { rollbackItem() } catch (error: IOException) { failure = error }
        for (journal in completed.asReversed()) try { journal.rollback() }
        catch (error: IOException) { if (failure == null) failure = error else failure.addSuppressed(error) }
        try { adapter.reload() } catch (error: IOException) { if (failure == null) failure = error else failure.addSuppressed(error) }
        failure?.let { throw it }
        completed.clear(); release()
    }
    private fun release() {
        operation?.let { OPERATIONS.remove(it, this) }
        OWNERS.remove(adapter.workDirectory().toAbsolutePath().normalize(), this); operation = null
        if (writeLock != null && LOCKS[adapter.workDirectory().toAbsolutePath().normalize()]?.isWriteLockedByCurrentThread == true) writeLock?.unlock()
        writeLock = null
    }
    @Throws(IOException::class) override fun close() {
        val interrupted = Thread.interrupted()
        try { stopValidation(); if (operation != null) { if (canceled) rollback() else retain() } }
        catch (failure: IOException) { System.getLogger("DLC Sync").log(System.Logger.Level.ERROR, "DLC sync cleanup failed; recovery records retained", failure); throw failure }
        finally { validationScope.cancel(); release(); if (interrupted) Thread.currentThread().interrupt() }
    }
    class OperationGuard internal constructor(private val lock: java.util.concurrent.locks.Lock) : AutoCloseable {
        override fun close() = lock.unlock()
    }
    fun disconnectCurrent() { disconnected = true }
    companion object {
        @JvmField val JSON = Gson()
        private val LOCKS = ConcurrentHashMap<Path, java.util.concurrent.locks.ReentrantReadWriteLock>()
        private val OWNERS = ConcurrentHashMap<Path, DlcSyncEndpoint>()
        private val OPERATIONS = ConcurrentHashMap<String, DlcSyncEndpoint>()
        @JvmStatic @Throws(IOException::class) fun guard(directory: Path): OperationGuard {
            val key = directory.toAbsolutePath().normalize()
            val lock = LOCKS.computeIfAbsent(key) { java.util.concurrent.locks.ReentrantReadWriteLock(true) }.readLock()
            if (busy(key) || !lock.tryLock()) throw DlcSyncFailure("busy")
            if (busy(key)) { lock.unlock(); throw DlcSyncFailure("busy") }
            return OperationGuard(lock)
        }
        @JvmStatic fun busy(directory: Path) = OWNERS.containsKey(directory.toAbsolutePath().normalize())
        @JvmStatic fun cancel(id: String) { OPERATIONS[id]?.canceled = true }
    }
}
