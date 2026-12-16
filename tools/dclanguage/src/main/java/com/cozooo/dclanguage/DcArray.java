package com.cozooo.dclanguage;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;

public final class DcArray implements DcValue, Iterable<DcValue> {
    private final List<DcValue> elements = new ArrayList<>();

    public DcArray() { }

    public DcArray(Collection<? extends DcValue> values) {
        if (values != null) {
            for (DcValue value : values) {
                add(value);
            }
        }
    }

    public static DcArray of(DcValue... values) {
        DcArray array = new DcArray();
        if (values != null) {
            for (DcValue value : values) {
                array.add(value);
            }
        }
        return array;
    }

    public static DcArray ofStrings(Iterable<String> values) {
        DcArray array = new DcArray();
        if (values != null) {
            for (String value : values) {
                array.add(value);
            }
        }
        return array;
    }

    public DcArray add(DcValue value) {
        elements.add(value == null ? DcNull.INSTANCE : value);
        return this;
    }

    public DcArray add(String value) { return add(DcValue.of(value)); }
    public DcArray add(boolean value) { return add(DcBoolean.of(value)); }
    public DcArray add(int value) { return add(DcNumber.of(value)); }
    public DcArray add(long value) { return add(DcNumber.of(value)); }
    public DcArray add(double value) { return add(DcNumber.of(value)); }
    public DcArray add(Number value) { return add(DcValue.of(value)); }

    public DcArray addAll(DcArray other) {
        if (other != null) {
            for (DcValue value : other.elements) {
                elements.add(value);
            }
        }
        return this;
    }

    public DcValue set(int index, DcValue value) {
        return elements.set(index, value == null ? DcNull.INSTANCE : value);
    }

    public DcValue remove(int index) {
        return elements.remove(index);
    }

    public void clear() {
        elements.clear();
    }

    public DcValue get(int index) {
        return elements.get(index);
    }

    public int size() {
        return elements.size();
    }

    public boolean isEmpty() {
        return elements.isEmpty();
    }

    public List<DcValue> asList() {
        return Collections.unmodifiableList(elements);
    }

    @Override
    public Iterator<DcValue> iterator() {
        return elements.iterator();
    }

    @Override
    public DcArray asArray() {
        return this;
    }

    @Override
    public DcArray deepCopy() {
        DcArray copy = new DcArray();
        for (DcValue value : elements) {
            copy.elements.add(value.deepCopy());
        }
        return copy;
    }

    @Override
    public int hashCode() {
        return elements.hashCode();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof DcArray a && elements.equals(a.elements);
    }

    @Override
    public String toString() {
        return elements.toString();
    }
}
