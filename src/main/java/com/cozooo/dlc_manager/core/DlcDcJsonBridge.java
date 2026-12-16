package com.cozooo.dlc_manager.core;

import com.cozooo.dclanguage.DcArray;
import com.cozooo.dclanguage.DcBoolean;
import com.cozooo.dclanguage.DcNull;
import com.cozooo.dclanguage.DcNumber;
import com.cozooo.dclanguage.DcObject;
import com.cozooo.dclanguage.DcString;
import com.cozooo.dclanguage.DcValue;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Map;

public final class DlcDcJsonBridge {
    private static final BigInteger MIN_LONG = BigInteger.valueOf(Long.MIN_VALUE);
    private static final BigInteger MAX_LONG = BigInteger.valueOf(Long.MAX_VALUE);

    private DlcDcJsonBridge() {
    }

    public static DcValue fromGson(JsonElement element) {
        if (element == null || element.isJsonNull()) {
            return DcNull.INSTANCE;
        }
        if (element.isJsonObject()) {
            return fromGsonObject(element.getAsJsonObject());
        }
        if (element.isJsonArray()) {
            DcArray array = new DcArray();
            for (JsonElement item : element.getAsJsonArray()) {
                array.add(fromGson(item));
            }
            return array;
        }
        if (element.isJsonPrimitive()) {
            JsonPrimitive primitive = element.getAsJsonPrimitive();
            if (primitive.isBoolean()) {
                return DcBoolean.of(primitive.getAsBoolean());
            }
            if (primitive.isNumber()) {
                return toDcNumber(primitive);
            }
            return DcString.of(primitive.getAsString());
        }
        return DcNull.INSTANCE;
    }

    public static DcObject fromGsonObject(JsonObject object) {
        if (object == null) {
            return null;
        }
        DcObject result = new DcObject();
        for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
            result.put(entry.getKey(), fromGson(entry.getValue()));
        }
        return result;
    }

    public static JsonElement toGson(DcValue value) {
        if (value == null || value.isNull()) {
            return JsonNull.INSTANCE;
        }
        if (value instanceof DcObject object) {
            return toGsonObject(object);
        }
        if (value instanceof DcArray array) {
            JsonArray result = new JsonArray();
            for (DcValue item : array) {
                result.add(toGson(item));
            }
            return result;
        }
        if (value instanceof DcBoolean bool) {
            return new JsonPrimitive(bool.value());
        }
        if (value instanceof DcNumber number) {
            return toGsonNumber(number);
        }
        if (value instanceof DcString string) {
            return new JsonPrimitive(string.value());
        }
        return JsonNull.INSTANCE;
    }

    public static JsonObject toGsonObject(DcObject object) {
        if (object == null) {
            return null;
        }
        JsonObject result = new JsonObject();
        for (Map.Entry<String, DcValue> entry : object.entrySet()) {
            result.add(entry.getKey(), toGson(entry.getValue()));
        }
        return result;
    }

    private static DcNumber toDcNumber(JsonPrimitive primitive) {
        Number number = primitive.getAsNumber();
        if (number instanceof BigDecimal decimal) {
            return DcNumber.of(decimal);
        }
        if (number instanceof BigInteger integer) {
            return DcNumber.of(integer);
        }
        if (number instanceof Integer || number instanceof Long || number instanceof Short || number instanceof Byte) {
            return DcNumber.of(number.longValue());
        }
        try {
            return DcNumber.of(new BigDecimal(primitive.getAsString()));
        } catch (NumberFormatException ignored) {
            return DcNumber.of(primitive.getAsDouble());
        }
    }

    private static JsonPrimitive toGsonNumber(DcNumber number) {
        if (number.isIntegral()) {
            BigInteger integer = number.bigDecimalValue().toBigInteger();
            if (integer.compareTo(MIN_LONG) >= 0 && integer.compareTo(MAX_LONG) <= 0) {
                return new JsonPrimitive(integer.longValue());
            }
            return new JsonPrimitive(integer);
        }
        return new JsonPrimitive(number.value());
    }
}
