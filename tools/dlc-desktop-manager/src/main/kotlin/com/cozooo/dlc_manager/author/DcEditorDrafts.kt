package com.cozooo.dlc_manager.author

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import java.security.MessageDigest
import java.util.HexFormat
import java.util.UUID

internal class DcEditorDrafts(private val directory: Path) {
    fun load(): JsonObject = locked {
        val bytes = read(CURRENT)
        val decoded = bytes?.let(::decode)
        val previous = if (decoded == null) read(PREVIOUS) else null
        val state = decoded ?: previous?.let(::decode)
        require(state != null || bytes == null && previous == null) { "Unreadable editor draft" }
        buildJsonObject {
            put("revision", revision(bytes))
            put("session", UUID.randomUUID().toString())
            put("recovered", previous != null)
            if (state != null) put("state", state)
        }
    }

    fun save(state: JsonObject, expected: String, session: String): JsonObject {
        require(UUID.fromString(session).toString() == session && valid(state)) { "Invalid editor draft" }
        val envelope = buildJsonObject {
            put("format", FORMAT)
            put("state", state)
        }
        val output = AuthorDc.encodeObject(envelope).toByteArray()
        require(output.size <= LIMIT) { "Editor draft too large" }
        return locked {
            val current = read(CURRENT)
            if (output.contentEquals(current)) return@locked saved(output)
            if (revision(current) != expected) {
                val copy = write("conflict-$session.dc", output)
                return@locked buildJsonObject { put("conflict", copy.toString()) }
            }
            if (current != null) {
                if (decode(current) != null) write(PREVIOUS, current)
                else {
                    require(read(PREVIOUS)?.let(::decode) != null) { "No valid draft backup" }
                    write("damaged-${UUID.randomUUID()}.bak", current)
                }
            }
            write(CURRENT, output)
            saved(output)
        }
    }

    private fun saved(bytes: ByteArray) = buildJsonObject { put("revision", revision(bytes)) }

    private fun revision(bytes: ByteArray?): String =
        if (bytes == null) "" else HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    private fun decode(bytes: ByteArray): JsonObject? {
        val envelope = try {
            AuthorDc.decodeObject(bytes.decodeToString(throwOnInvalidSequence = true))
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: java.nio.charset.CharacterCodingException) {
            null
        } ?: return null
        val format = (envelope["format"] as? JsonPrimitive)?.intOrNull ?: return null
        require(format == FORMAT) { "Unsupported editor draft version" }
        return (envelope["state"] as? JsonObject)?.takeIf(::valid)
    }

    private fun valid(state: JsonObject): Boolean {
        val documents = state["documents"] as? JsonArray ?: return false
        return documents.all { document ->
            document is JsonObject && listOf("id", "type", "name", "rawText", "originalText").all {
                (document[it] as? JsonPrimitive)?.isString == true
            }
        }
    }

    private fun read(name: String): ByteArray? {
        val path = directory.resolve(name)
        if (Files.notExists(path, NOFOLLOW_LINKS)) return null
        require(Files.isRegularFile(path, NOFOLLOW_LINKS) && Files.size(path) <= LIMIT)
        return Files.newInputStream(path, NOFOLLOW_LINKS).use { it.readNBytes(LIMIT + 1) }.also {
            require(it.size <= LIMIT)
        }
    }

    private fun write(name: String, bytes: ByteArray): Path {
        val path = directory.resolve(name)
        require(!Files.isSymbolicLink(path))
        DcEditorHostServer.atomicWrite(path, bytes)
        return path
    }

    private fun locked(block: () -> JsonObject): JsonObject = synchronized(monitor) {
        Files.createDirectories(directory)
        require(Files.isDirectory(directory, NOFOLLOW_LINKS))
        FileChannel.open(directory.resolve("workspace.lock"), CREATE, WRITE, NOFOLLOW_LINKS).use { file ->
            file.lock().use { block() }
        }
    }

    companion object {
        private val monitor = Any()
        private const val FORMAT = 1
        private const val CURRENT = "workspace.dc"
        private const val PREVIOUS = "workspace.previous.dc"
        const val LIMIT = 32 * 1024 * 1024
    }
}
