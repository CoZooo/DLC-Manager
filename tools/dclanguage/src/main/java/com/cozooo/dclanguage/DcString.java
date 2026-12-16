package com.cozooo.dclanguage;

import java.util.Objects;

public final class DcString implements DcValue {
    private final String value;
    private final boolean quoted;

    private DcString(String value, boolean quoted) {
        this.value = Objects.requireNonNull(value, "String value");
        this.quoted = quoted;
    }

    public static DcString of(String value) {
        return new DcString(value, true);
    }

    public static DcString quoted(String value) {
        return new DcString(value, true);
    }

    public static DcString bare(String value) {
        return new DcString(value, false);
    }

    public String value() {
        return value;
    }

    public boolean quoted() {
        return quoted;
    }

    public boolean isBare() {
        return !quoted;
    }

    @Override public String asString() { return value; }
    @Override public DcString deepCopy() { return this; }
    @Override public int hashCode() { return value.hashCode(); }
    @Override public boolean equals(Object other) { return other instanceof DcString s && value.equals(s.value); }
    @Override public String toString() { return value; }
}
