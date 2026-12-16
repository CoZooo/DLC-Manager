package com.cozooo.dclanguage;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class DcTypes {
    private DcTypes() { }

    public static final DcType<String> STRING = new DcType<>(
        "string",
        DcValue::isString,
        DcValue::asString,
        DcString::of
    );
    public static final DcType<Boolean> BOOLEAN = new DcType<>(
        "boolean",
        DcValue::isBoolean,
        DcValue::asBoolean,
        DcBoolean::of
    );
    public static final DcType<BigDecimal> NUMBER = new DcType<>(
        "number",
        DcValue::isNumber,
        DcValue::asBigDecimal,
        DcNumber::of
    );
    public static final DcType<DcObject> OBJECT = new DcType<>(
        "object",
        DcValue::isObject,
        v -> v.asObject().deepCopy(),
        DcObject::deepCopy
    );
    public static final DcType<DcArray> ARRAY = new DcType<>(
        "array",
        DcValue::isArray,
        v -> v.asArray().deepCopy(),
        DcArray::deepCopy
    );
    public static final DcType<DcValue> ANY = new DcType<>(
        "value",
        v -> true,
        DcValue::deepCopy,
        v -> v == null ? DcNull.INSTANCE : v.deepCopy()
    );
    public static final DcType<Void> NULL = new DcType<>(
        "null",
        DcValue::isNull,
        v -> null,
        v -> DcNull.INSTANCE
    );

    public static DcType<String> enumeration(String... values) {
        Set<String> allowed = Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(values)));
        if (allowed.isEmpty() || allowed.contains(null)) {
            throw new IllegalArgumentException("Enum values are empty or null");
        }
        return new DcType<>(
            "one of " + allowed,
            v -> STRING.accepts(v) && allowed.contains(v.asString()),
            DcValue::asString,
            DcString::of
        );
    }

    public static <T> DcType<List<T>> list(DcType<T> element) {
        Objects.requireNonNull(element);
        return new DcType<>(
            "list of " + element.name(),
            v -> v instanceof DcArray array && array.asList().stream().allMatch(element::accepts),
            v -> {
                List<T> values = new ArrayList<>();
                for (DcValue item : v.asArray()) {
                    values.add(element.decode(item));
                }
                return Collections.unmodifiableList(values);
            },
            values -> {
                DcArray array = new DcArray();
                for (T value : values) {
                    array.add(element.encode(value));
                }
                return array;
            }
        );
    }

    public static <T> DcType<T> nullable(DcType<T> type) {
        Objects.requireNonNull(type);
        return new DcType<>(
            type.name() + " or null",
            v -> v.isNull() || type.accepts(v),
            v -> v.isNull() ? null : type.decode(v),
            v -> v == null ? DcNull.INSTANCE : type.encode(v)
        );
    }
}
