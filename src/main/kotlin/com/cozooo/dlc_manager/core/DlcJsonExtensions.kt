package com.cozooo.dlc_manager.core

import com.cozooo.dclanguage.DcArray
import com.cozooo.dclanguage.DcBoolean
import com.cozooo.dclanguage.DcNull
import com.cozooo.dclanguage.DcNumber
import com.cozooo.dclanguage.DcObject
import com.cozooo.dclanguage.DcString
import com.cozooo.dclanguage.DcValue
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.InputStream
import java.math.BigDecimal

internal val DlcJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

internal val DlcPrettyJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
    prettyPrint = true
}

private val DC_MIN_LONG = java.math.BigInteger.valueOf(Long.MIN_VALUE)
private val DC_MAX_LONG = java.math.BigInteger.valueOf(Long.MAX_VALUE)

internal fun JsonElement.toJsonString(pretty: Boolean = false): String =
    (if (pretty) DlcPrettyJson else DlcJson).encodeToString(JsonElement.serializer(), this)

internal fun String.parseJsonElementOrNull(): JsonElement? =
    try {
        DlcJson.parseToJsonElement(this)
    } catch (_: Exception) {
        null
    }

internal fun String.parseJsonObjectOrNull(): JsonObject? =
    parseJsonElementOrNull() as? JsonObject

internal fun String.parseJsonArrayOrNull(): JsonArray? =
    parseJsonElementOrNull() as? JsonArray

@OptIn(ExperimentalSerializationApi::class)
internal fun InputStream.decodeJsonObject(): JsonObject =
    DlcJson.decodeFromStream(JsonObject.serializer(), this)

@OptIn(ExperimentalSerializationApi::class)
internal fun InputStream.decodeJsonElement(): JsonElement =
    DlcJson.decodeFromStream(JsonElement.serializer(), this)

internal fun JsonObject.primitiveOrNull(key: String): JsonPrimitive? =
    (get(key) as? JsonPrimitive)?.takeUnless { it is JsonNull }

internal fun JsonObject.stringOrNull(key: String): String? =
    primitiveOrNull(key)?.contentOrNullOrFalse()

private fun JsonPrimitive.contentOrNullOrFalse(): String? =
    if (this is JsonNull) null else content

internal fun JsonObject.nonBlankString(key: String): String? =
    stringOrNull(key)?.trim()?.takeIf { it.isNotEmpty() }

internal fun JsonObject.boolOrNull(key: String): Boolean? =
    primitiveOrNull(key)?.booleanOrNull

internal fun JsonObject.bool(key: String, default: Boolean = false): Boolean =
    boolOrNull(key) ?: default

internal fun JsonObject.intOrNull(key: String): Int? {
    val prim = primitiveOrNull(key) ?: return null
    return prim.intOrNull ?: prim.doubleOrNull?.toInt()
}

internal fun JsonObject.int(key: String, default: Int = 0): Int =
    intOrNull(key) ?: default

internal fun JsonObject.longOrNull(key: String): Long? {
    val prim = primitiveOrNull(key) ?: return null
    return prim.longOrNull ?: prim.doubleOrNull?.toLong()
}

internal fun JsonObject.long(key: String, default: Long = 0L): Long =
    longOrNull(key) ?: default

internal fun JsonObject.float(key: String, default: Float = 0f): Float {
    val prim = primitiveOrNull(key) ?: return default
    return prim.floatOrNull ?: default
}

internal fun JsonObject.objOrNull(key: String): JsonObject? =
    get(key) as? JsonObject

internal fun JsonObject.arrOrNull(key: String): JsonArray? =
    get(key) as? JsonArray

internal fun JsonObject.ignoreCase(key: String): JsonElement? =
    get(key) ?: entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value

internal fun JsonObject.stringIgnoreCase(key: String): String? =
    (ignoreCase(key) as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content

internal fun JsonObject.boolIgnoreCase(key: String): Boolean? =
    (ignoreCase(key) as? JsonPrimitive)?.takeUnless { it is JsonNull }?.booleanOrNull

internal fun JsonObject.arrIgnoreCase(key: String): JsonArray? =
    ignoreCase(key) as? JsonArray

internal fun JsonObject.objIgnoreCase(key: String): JsonObject? =
    ignoreCase(key) as? JsonObject

internal fun JsonObject.stringList(key: String): List<String> =
    arrOrNull(key)?.mapNotNull { element ->
        val prim = (element as? JsonPrimitive)?.takeUnless { it is JsonNull } ?: return@mapNotNull null
        prim.content.trim().takeIf { it.isNotEmpty() }
    }.orEmpty()

internal fun JsonObject.rawStringList(key: String): List<String> =
    arrOrNull(key)?.mapNotNull { element ->
        val prim = (element as? JsonPrimitive)?.takeUnless { it is JsonNull } ?: return@mapNotNull null
        prim.content
    }.orEmpty()

internal fun JsonObject.stringMap(key: String): Map<String, String> =
    objOrNull(key)?.entries?.mapNotNull { (k, v) ->
        val prim = (v as? JsonPrimitive)?.takeUnless { it is JsonNull } ?: return@mapNotNull null
        k to prim.content
    }?.toMap().orEmpty()

internal fun JsonObjectBuilder.putStrings(key: String, values: Iterable<String>) {
    putJsonArray(key) {
        for (value in values) add(value)
    }
}

internal fun JsonObjectBuilder.putStringMap(key: String, values: Map<String, String>) {
    putJsonObject(key) {
        for ((k, v) in values) put(k, v)
    }
}

internal fun JsonObjectBuilder.putIfNotBlank(key: String, value: String?) {
    if (!value.isNullOrBlank()) put(key, value)
}

internal fun JsonObjectBuilder.putIfNotNull(key: String, value: String?) {
    if (value != null) put(key, value)
}

internal fun com.google.gson.JsonElement.toKxJson(): JsonElement = when {
    isJsonNull -> JsonNull
    isJsonPrimitive -> {
        val prim = asJsonPrimitive
        when {
            prim.isBoolean -> JsonPrimitive(prim.asBoolean)
            prim.isNumber -> {
                val raw = prim.asString
                raw.toLongOrNull()?.let(::JsonPrimitive)
                    ?: raw.toDoubleOrNull()?.let(::JsonPrimitive)
                    ?: JsonPrimitive(prim.asNumber)
            }
            else -> JsonPrimitive(prim.asString)
        }
    }
    isJsonArray -> JsonArray(asJsonArray.map { it.toKxJson() })
    isJsonObject -> asJsonObject.toKxJsonObject()
    else -> JsonNull
}

internal fun com.google.gson.JsonObject.toKxJsonObject(): JsonObject =
    JsonObject(entrySet().associate { (k, v) -> k to v.toKxJson() })

internal fun JsonElement.toGsonJson(): com.google.gson.JsonElement = when (this) {
    JsonNull -> com.google.gson.JsonNull.INSTANCE
    is JsonPrimitive -> when {
        isString -> com.google.gson.JsonPrimitive(content)
        booleanOrNull != null -> com.google.gson.JsonPrimitive(booleanOrNull!!)
        longOrNull != null -> com.google.gson.JsonPrimitive(longOrNull!!)
        else -> {
            val number = runCatching { BigDecimal(content) }.getOrNull()
            if (number != null) com.google.gson.JsonPrimitive(number)
            else com.google.gson.JsonPrimitive(content)
        }
    }
    is JsonArray -> com.google.gson.JsonArray().also { arr ->
        for (item in this) arr.add(item.toGsonJson())
    }
    is JsonObject -> toGsonJsonObject()
}

internal fun JsonObject.toGsonJsonObject(): com.google.gson.JsonObject =
    com.google.gson.JsonObject().also { obj ->
        for ((k, v) in this) obj.add(k, v.toGsonJson())
    }

internal fun DcValue.toKxJson(): JsonElement = when (this) {
    is DcNull -> JsonNull
    is DcBoolean -> JsonPrimitive(value())
    is DcString -> JsonPrimitive(value())
    is DcNumber -> {
        if (isIntegral) {
            val integer = bigDecimalValue().toBigInteger()
            if (integer >= DC_MIN_LONG && integer <= DC_MAX_LONG) {
                JsonPrimitive(integer.toLong())
            } else {
                JsonPrimitive(bigDecimalValue())
            }
        } else {
            JsonPrimitive(value())
        }
    }
    is DcArray -> JsonArray(map { it.toKxJson() })
    is DcObject -> toKxJsonObject()
}

internal fun DcObject.toKxJsonObject(): JsonObject =
    JsonObject(entrySet().associate { (k, v) -> k to v.toKxJson() })

internal fun JsonElement.toDcValue(): DcValue = when (this) {
    JsonNull -> DcNull.INSTANCE
    is JsonPrimitive -> when {
        isString -> DcString.of(content)
        booleanOrNull != null -> DcBoolean.of(booleanOrNull!!)
        else -> {
            val decimal = runCatching { BigDecimal(content) }.getOrNull()
            if (decimal != null) DcNumber.of(decimal) else DcString.of(content)
        }
    }
    is JsonArray -> DcArray().also { arr ->
        for (item in this) arr.add(item.toDcValue())
    }
    is JsonObject -> toDcObject()
}

internal fun JsonObject.toDcObject(): DcObject = DcObject().also { obj ->
    for ((k, v) in this) obj.put(k, v.toDcValue())
}
