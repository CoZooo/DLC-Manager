package com.cozooo.dclanguage;

public final class DcNull implements DcValue {
    public static final DcNull INSTANCE = new DcNull();

    private DcNull() { }

    @Override public DcNull deepCopy() { return this; }
    @Override public int hashCode() { return DcNull.class.hashCode(); }
    @Override public boolean equals(Object other) { return other instanceof DcNull; }
    @Override public String toString() { return "null"; }
}
