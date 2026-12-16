package com.cozooo.dlc_manager.core;

import com.cozooo.dclanguage.DcArray;
import com.cozooo.dclanguage.DcBoolean;
import com.cozooo.dclanguage.DcObject;
import com.cozooo.dclanguage.DcValue;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;

public final class DlcDcConfigIO {
    public enum Layout {
        DLC_STRUCTURED,
        GENERIC
    }

    private DlcDcConfigIO() {
    }

    public static DcObject read(Path path, Layout layout) {
        if (path == null || !Files.exists(path)) {
            return null;
        }
        if (!isDc(path)) {
            return null;
        }
        DcObject result = layout == Layout.DLC_STRUCTURED && !isNoticeConfigPath(path)
            ? DlcDcFormatUtil.read(path)
            : DlcDcFormatUtil.readGeneric(path);
        canonicalizeAliases(result);
        return result;
    }

    public static boolean write(Path originalPath, DcObject obj, Layout layout) {
        if (originalPath == null || obj == null) {
            return false;
        }
        Path target = DlcDcFormatUtil.toDcPath(originalPath);
        if (target == null) {
            return false;
        }
        canonicalizeAliases(obj);
        DcObject source = obj;
        if (layout == Layout.DLC_STRUCTURED && isInfoPath(target)) {
            source = stripDownloadKeys(obj);
        }
        boolean written = layout == Layout.DLC_STRUCTURED && !isNoticeConfigPath(target)
            ? DlcDcFormatUtil.writeCanonical(target, source)
            : DlcDcFormatUtil.writeGeneric(target, source);
        if (!written) {
            return false;
        }
        if (!target.equals(originalPath)) {
            try {
                Files.deleteIfExists(originalPath);
            } catch (IOException ignored) {
            }
        }
        return true;
    }

    public static Path toDcPath(Path path) {
        return DlcDcFormatUtil.toDcPath(path);
    }

    public static boolean isDc(Path path) {
        return path != null
            && path.getFileName() != null
            && DlcDcFormatUtil.isDcName(path.getFileName().toString());
    }

    public static DcValue getIgnoreCase(DcObject obj, String key) {
        if (obj == null || key == null) {
            return null;
        }
        DcValue direct = obj.get(key);
        if (direct != null) {
            return direct;
        }
        for (Map.Entry<String, DcValue> entry : obj.entrySet()) {
            String candidate = entry.getKey();
            if (candidate != null && candidate.equalsIgnoreCase(key)) {
                return entry.getValue();
            }
        }
        java.util.List<String> aliases = switch (key.toLowerCase(Locale.ROOT)) {
            case "source", "file_name", "filename" -> java.util.List.of("source", "file_name", "filename");
            case "target", "appliedtarget" -> java.util.List.of("target", "appliedTarget");
            case "hidden", "ishidden" -> java.util.List.of("hidden", "isHidden");
            default -> java.util.List.of();
        };
        for (String alias : aliases) {
            for (Map.Entry<String, DcValue> entry : obj.entrySet()) {
                String candidate = entry.getKey();
                if (candidate != null && candidate.equalsIgnoreCase(alias)) {
                    return entry.getValue();
                }
            }
        }
        return null;
    }

    public static boolean hasIgnoreCase(DcObject obj, String key) {
        return getIgnoreCase(obj, key) != null;
    }

    public static DcObject getObjectIgnoreCase(DcObject obj, String key) {
        DcValue element = getIgnoreCase(obj, key);
        return element instanceof DcObject child ? child : null;
    }

    public static DcArray getArrayIgnoreCase(DcObject obj, String key) {
        DcValue element = getIgnoreCase(obj, key);
        return element instanceof DcArray array ? array : null;
    }

    public static String getStringIgnoreCase(DcObject obj, String key) {
        DcValue element = getIgnoreCase(obj, key);
        return element != null && element.isScalar() ? element.asString() : null;
    }

    public static Boolean getBooleanIgnoreCase(DcObject obj, String key) {
        DcValue element = getIgnoreCase(obj, key);
        return element instanceof DcBoolean bool ? bool.value() : null;
    }

    public static boolean getBooleanIgnoreCase(DcObject obj, String key, boolean fallback) {
        Boolean value = getBooleanIgnoreCase(obj, key);
        return value == null ? fallback : value;
    }

    public static String normalizeLangKey(String key) {
        if (key == null) {
            return null;
        }
        return key.toLowerCase(Locale.ROOT);
    }

    public static void removeIgnoreCase(DcObject obj, String key) {
        if (obj == null || key == null) {
            return;
        }
        if (obj.has(key)) {
            obj.remove(key);
            return;
        }
        String matched = null;
        for (String candidate : obj.keySet()) {
            if (candidate != null && candidate.equalsIgnoreCase(key)) {
                matched = candidate;
                break;
            }
        }
        if (matched != null) {
            obj.remove(matched);
        }
    }

    public static boolean canonicalizeAliases(DcObject obj) {
        if (obj == null) {
            return false;
        }
        boolean changed = false;
        changed = promoteAlias(obj, "source", java.util.List.of("file_name", "filename")) || changed;
        changed = promoteAlias(obj, "target", java.util.List.of("appliedTarget")) || changed;
        changed = promoteAlias(obj, "hidden", java.util.List.of("isHidden")) || changed;
        for (DcValue value : obj.asMap().values()) {
            if (value instanceof DcObject childObj) {
                changed = canonicalizeAliases(childObj) || changed;
            } else if (value instanceof DcArray childArray) {
                for (DcValue child : childArray) {
                    if (child instanceof DcObject childObj) {
                        changed = canonicalizeAliases(childObj) || changed;
                    }
                }
            }
        }
        return changed;
    }

    private static boolean promoteAlias(DcObject obj, String canonical, java.util.List<String> aliases) {
        boolean changed = false;
        DcValue replacement = obj.get(canonical);
        boolean replaced = false;
        DcObject rebuilt = new DcObject();
        for (Map.Entry<String, DcValue> entry : obj.entrySet()) {
            String key = entry.getKey();
            DcValue value = entry.getValue();
            if (key.equalsIgnoreCase(canonical)) {
                if (!key.equals(canonical)) changed = true;
                rebuilt.put(canonical, value);
                replacement = value;
                replaced = true;
            } else if (aliases.stream().anyMatch(alias -> key.equalsIgnoreCase(alias))) {
                if (!replaced && replacement == null) {
                    rebuilt.put(canonical, value.deepCopy());
                    replacement = value;
                    replaced = true;
                }
                changed = true;
            } else {
                rebuilt.put(key, value);
            }
        }
        if (!replaced && replacement != null) rebuilt.put(canonical, replacement);
        if (changed) {
            obj.clear();
            rebuilt.entrySet().forEach(entry -> obj.put(entry.getKey(), entry.getValue()));
        }
        return changed;
    }

    private static boolean isInfoPath(Path path) {
        if (path == null) {
            return false;
        }
        String normalized = path.toString().replace('\\', '/').toLowerCase(Locale.ROOT);
        return normalized.contains("/info/");
    }

    private static boolean isNoticeConfigPath(Path path) {
        if (path == null || path.getFileName() == null) {
            return false;
        }
        String base = DlcDcFormatUtil.stripConfigExtension(path.getFileName().toString());
        return "notice".equalsIgnoreCase(base);
    }

    private static DcObject stripDownloadKeys(DcObject input) {
        if (input == null) {
            return null;
        }
        DcObject out = new DcObject();
        for (var entry : input.entrySet()) {
            String key = entry.getKey();
            if (key == null) {
                continue;
            }
            if ("modrinth_projectid".equalsIgnoreCase(key)
                || "modrinth_versionid".equalsIgnoreCase(key)
                || "curseforge_projectid".equalsIgnoreCase(key)
                || "curseforge_fileid".equalsIgnoreCase(key)
                || "directUrl".equalsIgnoreCase(key)
                || "priority".equalsIgnoreCase(key)) {
                continue;
            }
            out.put(key, entry.getValue());
        }
        return out;
    }
}
