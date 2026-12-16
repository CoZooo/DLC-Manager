package com.cozooo.dclanguage;

import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;

public final class DcType<T> {
    private final String name;
    private final Predicate<DcValue> accepts;
    private final Function<DcValue, T> decode;
    private final Function<T, DcValue> encode;

    public DcType(String name, Predicate<DcValue> accepts, Function<DcValue, T> decode, Function<T, DcValue> encode) {
        this.name = Objects.requireNonNull(name);
        this.accepts = Objects.requireNonNull(accepts);
        this.decode = Objects.requireNonNull(decode);
        this.encode = Objects.requireNonNull(encode);
    }

    public String name() { return name; }
    public boolean accepts(DcValue value) { return value != null && accepts.test(value); }

    public T decode(DcValue value) {
        if (!accepts(value)) throw new IllegalArgumentException("Expected " + name);
        return decode.apply(value);
    }

    public DcValue encode(T value) {
        DcValue result = Objects.requireNonNull(encode.apply(value));
        if (!accepts(result)) throw new IllegalArgumentException("Expected " + name);
        return result;
    }
}
