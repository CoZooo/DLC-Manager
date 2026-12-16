package com.cozooo.dclanguage;

import java.math.BigDecimal;
import java.math.BigInteger;

public sealed interface DcValue permits DcObject, DcArray, DcString, DcNumber, DcBoolean, DcNull {
    DcValue deepCopy();

    default boolean isObject() { return this instanceof DcObject; }
    default boolean isArray() { return this instanceof DcArray; }
    default boolean isString() { return this instanceof DcString; }
    default boolean isNumber() { return this instanceof DcNumber; }
    default boolean isBoolean() { return this instanceof DcBoolean; }
    default boolean isNull() { return this instanceof DcNull; }
    default boolean isScalar() { return this instanceof DcString || this instanceof DcNumber || this instanceof DcBoolean; }

    default DcObject asObject() { throw new IllegalStateException("Expected DC object, got " + kindName(this)); }
    default DcArray asArray() { throw new IllegalStateException("Expected DC array, got " + kindName(this)); }
    default String asString() { throw new IllegalStateException("Expected DC scalar, got " + kindName(this)); }
    default boolean asBoolean() { throw new IllegalStateException("Expected DC boolean, got " + kindName(this)); }
    default BigDecimal asBigDecimal() { throw new IllegalStateException("Expected DC number, got " + kindName(this)); }
    default BigInteger asBigInteger() { return asBigDecimal().toBigInteger(); }
    default int asInt() { throw new IllegalStateException("Expected DC number, got " + kindName(this)); }
    default long asLong() { throw new IllegalStateException("Expected DC number, got " + kindName(this)); }
    default double asDouble() { throw new IllegalStateException("Expected DC number, got " + kindName(this)); }
    default float asFloat() { throw new IllegalStateException("Expected DC number, got " + kindName(this)); }

    static DcValue of(String value) { return value == null ? DcNull.INSTANCE : DcString.of(value); }
    static DcBoolean of(boolean value) { return DcBoolean.of(value); }
    static DcNumber of(int value) { return DcNumber.of(value); }
    static DcNumber of(long value) { return DcNumber.of(value); }
    static DcNumber of(double value) { return DcNumber.of(value); }
    static DcValue of(Number value) { return value == null ? DcNull.INSTANCE : DcNumber.of(value); }
    static DcNull nullValue() { return DcNull.INSTANCE; }

    private static String kindName(DcValue value) {
        if (value instanceof DcObject) return "object";
        if (value instanceof DcArray) return "array";
        if (value instanceof DcString) return "string";
        if (value instanceof DcNumber) return "number";
        if (value instanceof DcBoolean) return "boolean";
        return "null";
    }
}
