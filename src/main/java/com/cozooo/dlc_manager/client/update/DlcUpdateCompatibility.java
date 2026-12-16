package com.cozooo.dlc_manager.client.update;

import com.cozooo.dclanguage.DcArray;
import com.cozooo.dclanguage.DcObject;
import com.cozooo.dclanguage.DcSchemaCatalog;
import com.cozooo.dclanguage.DcValue;
import com.cozooo.dlc_manager.core.DlcDcDefinition;
import java.util.ArrayList;
import java.util.List;

public final class DlcUpdateCompatibility {
    private static final DcSchemaCatalog CATALOG = DlcDcDefinition.catalog();
    private static final DcSchemaCatalog.Profile PROFILE = CATALOG.profile("update");

    private DlcUpdateCompatibility() { }

    public static DcObject knownFields(DcObject source, List<String> unknown) {
        return filter(source, List.of(), unknown).asObject();
    }

    private static DcValue filter(DcValue value, List<String> path, List<String> unknown) {
        if (value instanceof DcArray array) {
            DcArray result = new DcArray();
            for (DcValue child : array) {
                List<String> entryPath = new ArrayList<>(path);
                if (CATALOG.category(PROFILE, append(path, "*")) != null) entryPath.add("*");
                result.add(child.isObject() || child.isArray() ? filter(child, entryPath, unknown) : child.deepCopy());
            }
            return result;
        }
        if (!(value instanceof DcObject obj)) return value.deepCopy();
        DcObject result = new DcObject();
        for (var entry : obj.entrySet()) {
            String key = entry.getKey();
            List<String> childPath = append(path, key);
            var field = CATALOG.field(PROFILE, path, key);
            var category = CATALOG.category(PROFILE, childPath);
            if (field != null) result.put(key, entry.getValue().deepCopy());
            else if (category != null) result.put(key, filter(entry.getValue(), childPath, unknown));
            else unknown.add(String.join(".", childPath));
        }
        return result;
    }

    private static List<String> append(List<String> path, String key) {
        List<String> result = new ArrayList<>(path);
        result.add(key);
        return result;
    }
}
