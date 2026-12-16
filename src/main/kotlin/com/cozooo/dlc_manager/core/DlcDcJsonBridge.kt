package com.cozooo.dlc_manager.core

import com.cozooo.dclanguage.DcArray
import com.cozooo.dclanguage.DcBoolean
import com.cozooo.dclanguage.DcNull
import com.cozooo.dclanguage.DcNumber
import com.cozooo.dclanguage.DcObject
import com.cozooo.dclanguage.DcString
import com.cozooo.dclanguage.DcValue
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import java.math.BigDecimal
import java.math.BigInteger

object DlcDcJsonBridge {
    private val MIN_LONG = BigInteger.valueOf(Long.MIN_VALUE)
    private val MAX_LONG = BigInteger.valueOf(Long.MAX_VALUE)

    @JvmStatic
    fun fromGson(element: JsonElement?): DcValue {
        if (element == null || element.isJsonNull) {
            return DcNull.INSTANCE
        }
        if (element.isJsonObject) {
            return fromGsonObject(element.asJsonObject)
        }
        if (element.isJsonArray) {
            val array = DcArray()
            for (item in element.asJsonArray) {
                array.add(fromGson(item))
            }
            return array
        }
        if (element.isJsonPrimitive) {
            val primitive = element.asJsonPrimitive
            if (primitive.isBoolean) {
                return DcBoolean.of(primitive.asBoolean)
            }
            if (primitive.isNumber) {
                return toDcNumber(primitive)
            }
            return DcString.of(primitive.asString)
        }
        return DcNull.INSTANCE
    }

    @JvmStatic
    fun fromGsonObject(obj: JsonObject): DcObject {
        val result = DcObject()
        for ((key, value) in obj.entrySet()) {
            result.put(key, fromGson(value))
        }
        return result
    }

    @JvmStatic
    fun fromGsonObjectOrNull(obj: JsonObject?): DcObject? {
        return obj?.let(::fromGsonObject)
    }

    @JvmStatic
    fun toGson(value: DcValue?): JsonElement {
        if (value == null || value.isNull) {
            return JsonNull.INSTANCE
        }
        return when (value) {
            is DcObject -> toGsonObject(value)
            is DcArray -> JsonArray().apply {
                for (item in value) {
                    add(toGson(item))
                }
            }
            is DcBoolean -> JsonPrimitive(value.value())
            is DcNumber -> toGsonNumber(value)
            is DcString -> JsonPrimitive(value.value())
            is DcNull -> JsonNull.INSTANCE
        }
    }

    @JvmStatic
    fun toGsonObject(obj: DcObject): JsonObject {
        val result = JsonObject()
        for ((key, value) in obj.entrySet()) {
            result.add(key, toGson(value))
        }
        return result
    }

    @JvmStatic
    fun toGsonObjectOrNull(obj: DcObject?): JsonObject? {
        return obj?.let(::toGsonObject)
    }

    private fun toDcNumber(primitive: JsonPrimitive): DcNumber {
        val number = primitive.asNumber
        return when (number) {
            is BigDecimal -> DcNumber.of(number)
            is BigInteger -> DcNumber.of(number)
            is Int, is Long, is Short, is Byte -> DcNumber.of(number.toLong())
            else -> try {
                DcNumber.of(BigDecimal(primitive.asString))
            } catch (_: NumberFormatException) {
                DcNumber.of(primitive.asDouble)
            }
        }
    }

    private fun toGsonNumber(number: DcNumber): JsonPrimitive {
        if (number.isIntegral) {
            val integer = number.bigDecimalValue().toBigInteger()
            if (integer >= MIN_LONG && integer <= MAX_LONG) {
                return JsonPrimitive(integer.toLong())
            }
            return JsonPrimitive(integer)
        }
        return JsonPrimitive(number.value())
    }
}
