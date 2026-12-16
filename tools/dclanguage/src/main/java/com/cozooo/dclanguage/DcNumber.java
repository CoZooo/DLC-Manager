package com.cozooo.dclanguage;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Objects;

public final class DcNumber implements DcValue {
    private final BigDecimal value;
    private final String raw;

    private DcNumber(BigDecimal value, String raw) {
        this.value = Objects.requireNonNull(value, "Number value");
        this.raw = Objects.requireNonNull(raw, "Raw number representation");
    }

    public static DcNumber of(int value) {
        return of(BigDecimal.valueOf(value));
    }

    public static DcNumber of(long value) {
        return of(BigDecimal.valueOf(value));
    }

    public static DcNumber of(double value) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("Non-finite numbers are not supported in DC: " + value);
        }
        return of(BigDecimal.valueOf(value));
    }

    public static DcNumber of(BigDecimal value) {
        Objects.requireNonNull(value, "BigDecimal value");
        return new DcNumber(value, value.toString());
    }

    public static DcNumber of(BigInteger value) {
        Objects.requireNonNull(value, "BigInteger value");
        return of(new BigDecimal(value));
    }

    public static DcNumber of(Number value) {
        Objects.requireNonNull(value, "Number value");
        if (value instanceof BigDecimal decimal) return of(decimal);
        if (value instanceof BigInteger integer) return of(integer);
        if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long) {
            return of(value.longValue());
        }
        if (value instanceof Float f) {
            if (!Float.isFinite(f)) {
                throw new IllegalArgumentException("Non-finite numbers are not supported in DC: " + f);
            }
            return of(new BigDecimal(Float.toString(f)));
        }
        if (value instanceof Double d) {
            return of(d);
        }
        return of(new BigDecimal(value.toString()));
    }

    static DcNumber parsed(String raw) {
        Objects.requireNonNull(raw, "Raw number representation");
        return new DcNumber(new BigDecimal(raw), raw);
    }

    public BigDecimal value() {
        return value;
    }

    public BigDecimal bigDecimalValue() {
        return value;
    }

    public String raw() {
        return raw;
    }

    public int intValue() {
        return value.intValue();
    }

    public long longValue() {
        return value.longValue();
    }

    public double doubleValue() {
        return value.doubleValue();
    }

    public float floatValue() {
        return value.floatValue();
    }

    public boolean isIntegral() {
        return value.signum() == 0 || value.stripTrailingZeros().scale() <= 0;
    }

    @Override public BigDecimal asBigDecimal() { return value; }
    @Override public int asInt() { return intValue(); }
    @Override public long asLong() { return longValue(); }
    @Override public double asDouble() { return doubleValue(); }
    @Override public float asFloat() { return floatValue(); }
    @Override public String asString() { return raw; }
    @Override public DcNumber deepCopy() { return this; }

    @Override
    public int hashCode() {
        if (value.signum() == 0) {
            return 0;
        }
        return value.stripTrailingZeros().hashCode();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof DcNumber n && value.compareTo(n.value) == 0;
    }

    @Override
    public String toString() {
        return raw;
    }
}
