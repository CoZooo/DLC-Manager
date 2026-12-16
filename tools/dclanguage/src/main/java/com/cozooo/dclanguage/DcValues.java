package com.cozooo.dclanguage;

final class DcValues {
    private DcValues() { }

    static boolean same(DcValue first, DcValue second) {
        if (first == second) return true;
        if (first == null || second == null) return false;
        if (first.isNull() || second.isNull()) return first.isNull() && second.isNull();
        if (first instanceof DcObject a && second instanceof DcObject b) {
            if (!a.keySet().equals(b.keySet())) return false;
            for (var entry : a.entrySet()) {
                if (!same(entry.getValue(), b.get(entry.getKey()))) return false;
            }
            return true;
        }
        if (first instanceof DcArray a && second instanceof DcArray b) {
            if (a.size() != b.size()) return false;
            for (int i = 0; i < a.size(); i++) {
                if (!same(a.get(i), b.get(i))) return false;
            }
            return true;
        }
        if (first instanceof DcNumber a && second instanceof DcNumber b) {
            return a.value().compareTo(b.value()) == 0;
        }
        if (first instanceof DcString a && second instanceof DcString b) {
            return a.value().equals(b.value());
        }
        if (first instanceof DcBoolean a && second instanceof DcBoolean b) {
            return a.value() == b.value();
        }
        return false;
    }
}
