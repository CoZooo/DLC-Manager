package com.cozooo.dlc_manager.client.pack;

import com.cozooo.dclanguage.DcArray;
import com.cozooo.dclanguage.DcObject;
import com.cozooo.dclanguage.DcValue;
import com.cozooo.dlc_manager.core.DlcDcConfigIO;
import com.cozooo.dlc_manager.core.DlcDcFormatUtil;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class DlcPackOrder {
    private static final String ORDER_KEY = "order";

    private DlcPackOrder() {
    }

    public static List<String> load(Path path) {
        if (path == null || !Files.exists(path)) {
            return List.of();
        }
        DcObject obj = DlcDcConfigIO.read(path, DlcDcConfigIO.Layout.GENERIC);
        if (obj != null) {
            DcValue orderEl = DlcDcConfigIO.getIgnoreCase(obj, ORDER_KEY);
            if (orderEl != null) {
                if (orderEl instanceof DcArray array) {
                    Set<String> out = new LinkedHashSet<>();
                    for (DcValue item : array) {
                        if (item != null && item.isScalar()) {
                            String value = normalize(item.asString());
                            if (value != null) {
                                out.add(value);
                            }
                        }
                    }
                    return List.copyOf(out);
                }
                if (orderEl.isScalar()) {
                    String value = normalize(orderEl.asString());
                    return value == null ? List.of() : List.of(value);
                }
                return List.of();
            }
            boolean allEmptyObjects = true;
            for (Map.Entry<String, DcValue> entry : obj.entrySet()) {
                DcValue child = entry.getValue();
                if (!(child instanceof DcObject childObj) || !childObj.isEmpty()) {
                    allEmptyObjects = false;
                    break;
                }
            }
            if (allEmptyObjects) {
                Set<String> out = new LinkedHashSet<>();
                for (String key : obj.keySet()) {
                    String value = normalize(key);
                    if (value != null) {
                        out.add(value);
                    }
                }
                return List.copyOf(out);
            }
            return List.of();
        }
        List<String> out = new ArrayList<>();
        try {
            for (String line : Files.readAllLines(path)) {
                String value = normalize(line);
                if (value != null && !out.contains(value)) {
                    out.add(value);
                }
            }
        } catch (IOException ignored) {
        }
        return out;
    }

    public static boolean save(Path path, Collection<String> order) {
        if (path == null) {
            return false;
        }
        Set<String> normalized = new LinkedHashSet<>();
        if (order != null) {
            for (String key : order) {
                String value = normalize(key);
                if (value != null) {
                    normalized.add(value);
                }
            }
        }
        DcArray array = new DcArray();
        for (String value : normalized) {
            array.add(value);
        }
        DcObject root = new DcObject();
        root.put(ORDER_KEY, array);
        Path target = DlcDcConfigIO.toDcPath(path);
        if (target == null) {
            return false;
        }
        if (DlcDcConfigIO.write(path, root, DlcDcConfigIO.Layout.GENERIC)) {
            return true;
        }
        if (Files.exists(target)
            && DlcDcConfigIO.read(target, DlcDcConfigIO.Layout.GENERIC) == null
            && DlcDcFormatUtil.writeGenericFresh(target, root)) {
            if (!target.toAbsolutePath().normalize().equals(path.toAbsolutePath().normalize())) {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                }
            }
            return true;
        }
        return false;
    }

    public static List<String> normalizeOrder(Collection<String> savedOrder, Collection<String> currentKeys) {
        List<String> out = new ArrayList<>();
        if (savedOrder != null) {
            for (String key : savedOrder) {
                String value = normalize(key);
                if (value != null && currentKeys != null && currentKeys.contains(value) && !out.contains(value)) {
                    out.add(value);
                }
            }
        }
        if (currentKeys != null) {
            for (String key : currentKeys) {
                String value = normalize(key);
                if (value != null && !out.contains(value)) {
                    out.add(value);
                }
            }
        }
        return out;
    }

    private static String normalize(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.trim().replace('\\', '/');
        while (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        if (normalized.isBlank() || normalized.startsWith("../") || normalized.equals("..") || normalized.contains("/../")) {
            return null;
        }
        return normalized;
    }
}
