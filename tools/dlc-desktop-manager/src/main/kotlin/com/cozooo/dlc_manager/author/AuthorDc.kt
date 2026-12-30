package com.cozooo.dlc_manager.author

import com.cozooo.dclanguage.DcDocuments
import com.cozooo.dclanguage.DcParseException
import com.cozooo.dlc_manager.core.toDcObject
import com.cozooo.dlc_manager.core.toKxJsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

internal object AuthorDc {
    inline fun <reified T> fields(value: T): JsonObject = Json.encodeToJsonElement(value).jsonObject

    inline fun <reified T> encode(value: T): String = encodeObject(fields(value))

    inline fun <reified T> decode(text: String): T =
        Json.decodeFromJsonElement(decodeObject(text))

    fun encodeObject(value: JsonObject): String =
        DcDocuments.writeText(DcDocuments.fromObject(value.toDcObject()))

    inline fun <reified T> update(path: Path, value: T): String {
        if (Files.notExists(path, NOFOLLOW_LINKS)) return encode(value)
        require(Files.isRegularFile(path, NOFOLLOW_LINKS))
        val document = DcDocuments.read(path).caseSensitive(true)
        val original = document.root()
        val updated = fields(value).toDcObject()
        original.clear()
        for ((name, field) in updated.entrySet()) {
            original.put(name, field)
            if (field.isObject) document.asSection(name)
        }
        return DcDocuments.writeText(document)
    }

    fun decodeObject(text: String): JsonObject = try {
        DcDocuments.readText(text).root().toKxJsonObject()
    } catch (e: DcParseException) {
        throw IllegalArgumentException("Invalid DC document", e)
    }
}
