package com.cozooo.dclanguage;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class DcObject implements DcValue {
    private final Map<String, DcValue> members = new LinkedHashMap<>();

    public DcObject() { }

    public DcObject(Map<String, ? extends DcValue> entries) {
        if (entries != null) {
            for (var entry : entries.entrySet()) {
                put(entry.getKey(), entry.getValue());
            }
        }
    }

    public DcObject put(String key, DcValue value) {
        Objects.requireNonNull(key, "Key");
        members.put(key, value == null ? DcNull.INSTANCE : value);
        return this;
    }

    public DcObject put(String key, String value) { return put(key, DcValue.of(value)); }
    public DcObject put(String key, boolean value) { return put(key, DcBoolean.of(value)); }
    public DcObject put(String key, int value) { return put(key, DcNumber.of(value)); }
    public DcObject put(String key, long value) { return put(key, DcNumber.of(value)); }
    public DcObject put(String key, double value) { return put(key, DcNumber.of(value)); }
    public DcObject put(String key, Number value) { return put(key, DcValue.of(value)); }
    public DcObject putNull(String key) { return put(key, DcNull.INSTANCE); }

    public DcValue remove(String key) {
        return members.remove(key);
    }

    public void clear() {
        members.clear();
    }

    public boolean renameKey(String oldKey, String newKey) {
        Objects.requireNonNull(oldKey, "Old key");
        Objects.requireNonNull(newKey, "New key");
        if (!members.containsKey(oldKey)) {
            return false;
        }
        if (oldKey.equals(newKey)) {
            return true;
        }
        if (members.containsKey(newKey)) {
            throw new IllegalArgumentException("Target key already exists: " + newKey);
        }
        Map<String, DcValue> rebuilt = new LinkedHashMap<>(members.size());
        for (var entry : members.entrySet()) {
            rebuilt.put(entry.getKey().equals(oldKey) ? newKey : entry.getKey(), entry.getValue());
        }
        members.clear();
        members.putAll(rebuilt);
        return true;
    }

    public boolean has(String key) {
        return members.containsKey(key);
    }

    public boolean containsKey(String key) {
        return members.containsKey(key);
    }

    public DcValue get(String key) {
        return members.get(key);
    }

    public DcObject getObject(String key) {
        return members.get(key) instanceof DcObject obj ? obj : null;
    }

    public DcArray getArray(String key) {
        return members.get(key) instanceof DcArray arr ? arr : null;
    }

    public DcString getDcString(String key) {
        return members.get(key) instanceof DcString str ? str : null;
    }

    public String getString(String key) {
        DcValue value = members.get(key);
        return value != null && value.isScalar() ? value.asString() : null;
    }

    public Boolean getBoolean(String key) {
        return members.get(key) instanceof DcBoolean b ? b.value() : null;
    }

    public DcNumber getNumber(String key) {
        return members.get(key) instanceof DcNumber n ? n : null;
    }

    public int size() {
        return members.size();
    }

    public boolean isEmpty() {
        return members.isEmpty();
    }

    public Set<String> keySet() {
        return members.keySet();
    }

    public Set<Map.Entry<String, DcValue>> entrySet() {
        return members.entrySet();
    }

    public Map<String, DcValue> asMap() {
        return members;
    }

    @Override
    public DcObject asObject() {
        return this;
    }

    @Override
    public DcObject deepCopy() {
        DcObject copy = new DcObject();
        for (var entry : members.entrySet()) {
            copy.members.put(entry.getKey(), entry.getValue().deepCopy());
        }
        return copy;
    }

    @Override
    public int hashCode() {
        return members.hashCode();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof DcObject o && members.equals(o.members);
    }

    @Override
    public String toString() {
        return members.toString();
    }
}
