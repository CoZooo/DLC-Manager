package com.cozooo.dlc_manager.client.preset;

import com.cozooo.dclanguage.DcArray;
import com.cozooo.dclanguage.DcDocument;
import com.cozooo.dclanguage.DcObject;
import com.cozooo.dclanguage.DcValue;
import com.cozooo.dlc_manager.core.DlcDcConfigIO;
import com.cozooo.dlc_manager.core.DlcDcFormatUtil;
import com.cozooo.dlc_manager.core.DlcConfig;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class DlcPresetLoader {
    private DlcPresetLoader() {
    }

    public static List<DlcPresetEntry> loadAll() {
        return loadAll(DlcConfig.getDlcRoots());
    }

    public static List<DlcPresetEntry> loadAll(List<Path> roots) { return loadAll(roots, true); }

    public static List<DlcPresetEntry> loadAll(List<Path> roots, boolean migrate) {
        List<DlcPresetEntry> entries = new ArrayList<>();
        if (roots == null || roots.isEmpty()) {
            return entries;
        }
        Set<Path> seen = new HashSet<>();
        for (Path root : roots) {
            if (root == null || seen.contains(root)) {
                continue;
            }
            seen.add(root);
            Path presetRoot = ensurePresetRoot(root);
            if (!Files.isDirectory(presetRoot)) {
                continue;
            }
            try (var stream = Files.walk(presetRoot)) {
                stream.filter(path -> path.getFileName() != null && DlcDcFormatUtil.isDcName(path.getFileName().toString()))
                    .forEach(path -> {
                        DlcPresetEntry entry = readEntry(path, migrate);
                        if (entry != null) {
                            entries.add(entry);
                        }
                    });
            } catch (IOException ignored) {
            }
        }
        entries.sort((a, b) -> a.getFileName().compareToIgnoreCase(b.getFileName()));
        return entries;
    }

    public static Path ensurePresetRoot(Path dlcRoot) {
        if (dlcRoot == null) {
            return null;
        }
        Path presetRoot = dlcRoot.resolve("preset");
        if (!Files.exists(presetRoot)) {
            try {
                Files.createDirectories(presetRoot);
            } catch (IOException ignored) {
            }
        }
        return presetRoot;
    }

    private static DlcPresetEntry readEntry(Path path, boolean migrate) {
        DcDocument document = DlcDcFormatUtil.readDocument(path);
        if (document == null) {
            return null;
        }
        DcObject obj = document.root();

        DcObject basic = DlcDcConfigIO.getObjectIgnoreCase(obj, "basic");
        Map<String, String> displayName = readLangMap(DlcDcConfigIO.getObjectIgnoreCase(obj, "DisplayName"));
        Map<String, String> tip = readLangMap(DlcDcConfigIO.getObjectIgnoreCase(obj, "tip"));
        List<String> enable = readRelationList(DlcDcConfigIO.getIgnoreCase(obj, "dependencies"), DlcDcConfigIO.getIgnoreCase(obj, "enable"));
        List<String> conflicts = readRelationList(DlcDcConfigIO.getIgnoreCase(obj, "conflicts"), null);
        Boolean basicAlarm = DlcDcConfigIO.getBooleanIgnoreCase(basic, "alarm");
        boolean alarm = basicAlarm == null ? DlcDcConfigIO.getBooleanIgnoreCase(obj, "alarm", false) : basicAlarm;
        Map<String, String> alarmTip = alarm ? readLangMap(DlcDcConfigIO.getObjectIgnoreCase(obj, "Alarm")) : Map.of();

        String fileName = stripExtension(path.getFileName().toString());
        String id = readIdentifier(basic, obj, fileName);
        if (migrate) migrateIfNeeded(path, document, id, alarm, enable, conflicts);
        return new DlcPresetEntry(id, fileName, path, displayName, tip, alarmTip, enable, conflicts, alarm, DlcPresetStatus.OFF);
    }

    private static Map<String, String> readLangMap(DcObject obj) {
        if (obj == null || obj.isEmpty()) {
            return Map.of();
        }
        Map<String, String> map = new HashMap<>();
        for (Map.Entry<String, DcValue> entry : obj.entrySet()) {
            if (entry.getValue() == null || !entry.getValue().isScalar()) {
                continue;
            }
            try {
                String value = entry.getValue().asString();
                if (value != null) {
                    String key = DlcDcConfigIO.normalizeLangKey(entry.getKey());
                    if (key != null) {
                        map.put(key, value);
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return map;
    }

    private static List<String> readRelationList(DcValue primary, DcValue legacy) {
        java.util.LinkedHashSet<String> result = new java.util.LinkedHashSet<>();
        collectRelationNames(primary, result);
        collectRelationNames(legacy, result);
        return new ArrayList<>(result);
    }

    private static void collectRelationNames(DcValue element, java.util.Set<String> result) {
        if (element == null || element.isNull()) {
            return;
        }
        if (element.isScalar()) {
            addSplitNames(element.asString(), result);
            return;
        }
        if (element instanceof DcArray array) {
            for (DcValue child : array) {
                collectRelationNames(child, result);
            }
            return;
        }
        if (element instanceof DcObject obj) {
            String identifier = DlcDcConfigIO.getStringIgnoreCase(obj, "identifier");
            if (identifier != null && !identifier.isBlank()) {
                result.add(identifier.trim());
                return;
            }
            for (Map.Entry<String, DcValue> entry : obj.entrySet()) {
                int before = result.size();
                collectRelationNames(entry.getValue(), result);
                if (result.size() == before && entry.getKey() != null && !entry.getKey().isBlank()) {
                    result.add(entry.getKey().trim());
                }
            }
        }
    }

    private static void addSplitNames(String value, java.util.Set<String> result) {
        if (value == null || value.isBlank()) {
            return;
        }
        for (String part : value.split("[\\n\\r,]+")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                result.add(trimmed);
            }
        }
    }

    private static String readIdentifier(DcObject basic, DcObject obj, String fallback) {
        String identifier = DlcDcConfigIO.getStringIgnoreCase(basic, "identifier");
        if (identifier != null && !identifier.isBlank()) {
            return identifier.trim();
        }
        String legacyIdentifier = DlcDcConfigIO.getStringIgnoreCase(obj, "identifier");
        if (legacyIdentifier != null && !legacyIdentifier.isBlank()) {
            return legacyIdentifier.trim();
        }
        return fallback;
    }

    private static void migrateIfNeeded(Path path, DcDocument document, String identifier, boolean alarm,
                                        List<String> enable, List<String> conflicts) {
        DcObject root = document.root();
        DcObject basic = DlcDcConfigIO.getObjectIgnoreCase(root, "basic");
        String id = DlcDcConfigIO.getStringIgnoreCase(basic, "identifier");
        boolean rootAlarm = DlcDcConfigIO.getBooleanIgnoreCase(root, "alarm") != null;
        DcValue conflict = DlcDcConfigIO.getIgnoreCase(root, "conflicts");
        if (id != null && !id.isBlank() && !DlcDcConfigIO.hasIgnoreCase(root, "identifier") && !rootAlarm
            && !DlcDcConfigIO.hasIgnoreCase(root, "enable") && (conflict == null || conflict.isObject())) return;

        DlcDcConfigIO.removeIgnoreCase(root, "identifier");
        DlcDcConfigIO.removeIgnoreCase(root, "enable");
        if (rootAlarm) DlcDcConfigIO.removeIgnoreCase(root, "alarm");
        if (basic == null) {
            basic = new DcObject();
            DlcDcConfigIO.removeIgnoreCase(root, "basic");
            root.put("basic", basic);
        }
        var changes = new DcObject();
        changes.put("identifier", identifier);
        changes.put("alarm", alarm);
        DlcDcFormatUtil.mergeRecord(basic, changes);
        migrateRelations(root, "dependencies", enable);
        if (conflict == null || !conflict.isObject()) migrateRelations(root, "conflicts", conflicts);
        try {
            document.asSection("basic").asSection("dependencies").asSection("conflicts");
            DlcDcFormatUtil.writeDocument(path, document);
        } catch (IOException | IllegalArgumentException | IllegalStateException ignored) {
        }
    }

    private static void migrateRelations(DcObject root, String key, List<String> values) {
        var table = DlcDcConfigIO.getObjectIgnoreCase(root, key);
        if (table == null) {
            DlcDcConfigIO.removeIgnoreCase(root, key);
            table = new DcObject();
            root.put(key, table);
        }
        Set<String> existing = new HashSet<>();
        collectRelationNames(table, existing);
        for (String value : values) {
            if (!existing.contains(value) && !table.has(value)) table.put(value, value);
        }
    }

    private static String stripExtension(String name) {
        return DlcDcFormatUtil.stripConfigExtension(name);
    }

}
