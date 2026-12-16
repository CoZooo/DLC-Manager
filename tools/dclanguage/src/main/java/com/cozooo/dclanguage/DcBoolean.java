package com.cozooo.dclanguage;

public final class DcBoolean implements DcValue {
    public static final DcBoolean TRUE = new DcBoolean(true);
    public static final DcBoolean FALSE = new DcBoolean(false);

    private final boolean value;

    private DcBoolean(boolean value) {
        this.value = value;
    }

    public static DcBoolean of(boolean value) {
        return value ? TRUE : FALSE;
    }

    public boolean value() {
        return value;
    }

    @Override public boolean asBoolean() { return value; }
    @Override public String asString() { return Boolean.toString(value); }
    @Override public DcBoolean deepCopy() { return this; }
    @Override public int hashCode() { return Boolean.hashCode(value); }
    @Override public boolean equals(Object other) { return other instanceof DcBoolean b && value == b.value; }
    @Override public String toString() { return Boolean.toString(value); }
}
