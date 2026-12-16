package com.cozooo.dlc_manager.core;
import com.cozooo.dclanguage.DcArray;
import com.cozooo.dclanguage.DcObject;
import com.cozooo.dlc_manager.platform.DlcPlatformServices;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

public class DlcStateConfig {
    private static final Object STATE_FILE_LOCK = new Object();

    private static Map<String, DlcState> stateById = new HashMap<>();
    private static volatile boolean loaded = false;

    public static boolean isLoaded() {
        return loaded;
    }

    public static void ensureLoaded() {
        if (!loaded) {
            load();
        }
    }

    public static void load() {
        reloadFromDisk();
        migrateStoredPaths();
        migrateStateIds();
        normalizeEnabledStates();
        for (List<DlcItem> items : new DlcScanner().scan(true).values()) {
            for (DlcItem item : items) {
                DlcState state = new DlcState();
                state.enabled = item.isEnabled();
                state.mode = item.getMatchMode();
                state.root = DlcResourceHistory.relativePath(item.getDlcRoot());
                state.appliedTargets = item.getAppliedTargets().stream().map(DlcResourceHistory::relativePath).toList();
                stateById.put(item.getId(), state);
            }
        }
        save();
        loaded = true;
    }

    public static Path legacyStatePath() {
        return DlcPlatformServices.configDir().resolve("dlc_manager/state.dc");
    }

    public static void editStateFile(Path path, Consumer<DcObject> edit) {
        synchronized (STATE_FILE_LOCK) {
            DlcDcFormatUtil.editDocument(path, false, legacyStatePath(), edit);
        }
    }

    public static void reloadFromDisk() {
        Map<String, DlcState> states = new HashMap<>();
        Map<String, DlcState> legacy = null;
        var roots = DlcConfig.getDlcRoots();
        for (Path root : roots) {
            Path path = root.resolve("tmp/state.dc");
            String relative = DlcResourceHistory.relativePath(root);
            Map<String, DlcState> loaded;
            if (Files.exists(path)) loaded = readStates(path);
            else {
                if (legacy == null) legacy = readStates(legacyStatePath());
                loaded = legacy;
            }
            for (var entry : loaded.entrySet()) {
                if (belongsToRoot(entry.getKey(), entry.getValue(), relative, root.equals(roots.get(0)))) {
                    states.put(entry.getKey(), entry.getValue());
                }
            }
        }
        stateById = states;
    }

    public static void save() {
        var roots = DlcConfig.getDlcRoots();
        for (Path root : roots) {
            String relative = DlcResourceHistory.relativePath(root);
            boolean primary = root.equals(roots.get(0));
            editStateFile(root.resolve("tmp/state.dc"), output -> {
                var dlc = DlcDcConfigIO.getObjectIgnoreCase(output, "DLC");
                if (dlc == null) {
                    dlc = new DcObject();
                    output.put("DLC", dlc);
                }
                dlc.keySet().removeIf(id -> !stateById.containsKey(id) || !belongsToRoot(id, stateById.get(id), relative, primary));
                for (var entry : stateById.entrySet()) {
                    var id = entry.getKey();
                    var state = entry.getValue();
                    if (!belongsToRoot(id, state, relative, primary)) continue;
                    var existing = dlc.getObject(id);
                    var fields = existing != null ? existing : new DcObject();
                    var changes = new DcObject();
                    changes.put("enabled", state.enabled);
                    changes.put("root", state.root);
                    changes.put("mode", state.mode);
                    DcArray targets = null;
                    if (state.appliedTargets != null) {
                        targets = new DcArray();
                        for (String value : state.appliedTargets) targets.add(value);
                    }
                    changes.put("appliedTargets", targets);
                    DlcDcFormatUtil.mergeRecord(fields, changes);
                    dlc.put(id, fields);
                }
            });
        }
    }

    private static Map<String, DlcState> readStates(Path path) {
        DcObject root = DlcDcFormatUtil.readObject(path);
        if (root == null) return Map.of();
        var stored = DlcDcConfigIO.getObjectIgnoreCase(root, "DLC");
        if (stored == null) stored = DlcDcConfigIO.getObjectIgnoreCase(root, "stateById");
        Map<String, DlcState> states = new HashMap<>();
        if (stored != null) {
            for (var entry : stored.entrySet()) {
                if (entry.getValue() instanceof DcObject record) states.put(entry.getKey(), readState(record));
            }
        }
        if (!states.isEmpty()) return states;
        for (var entry : root.entrySet()) {
            String id = entry.getKey();
            if (id.isBlank() || "DLC".equalsIgnoreCase(id) || "stateById".equalsIgnoreCase(id)
                || "presets".equalsIgnoreCase(id) || !(entry.getValue() instanceof DcObject record)) continue;
            if (DlcDcConfigIO.getStringIgnoreCase(record, "enabled") != null ||
                DlcDcConfigIO.getArrayIgnoreCase(record, "appliedTargets") != null) states.put(id, readState(record));
        }
        return states;
    }

    private static DlcState readState(DcObject record) {
        DlcState state = new DlcState();
        state.enabled = Boolean.parseBoolean(DlcDcConfigIO.getStringIgnoreCase(record, "enabled"));
        state.root = DlcDcConfigIO.getStringIgnoreCase(record, "root");
        String mode = DlcDcConfigIO.getStringIgnoreCase(record, "mode");
        if (mode != null) state.mode = mode;
        var targets = DlcDcConfigIO.getArrayIgnoreCase(record, "appliedTargets");
        if (targets != null) {
            state.appliedTargets = new ArrayList<>();
            for (var value : targets) if (value.isScalar()) state.appliedTargets.add(value.asString());
        }
        return state;
    }

    private static boolean belongsToRoot(String id, DlcState state, String relative, boolean primary) {
        if (state.root != null) return state.root.equals(relative);
        int colon = id.indexOf(':');
        int separator = id.indexOf('|');
        if (colon >= 0 && separator > colon) return id.substring(colon + 1, separator).equals(relative);
        return primary;
    }

    public static DlcState getState(String id) {
        return stateById.get(id);
    }

    public static void setState(String id, DlcState state) {
        if (id != null && state != null) stateById.put(id, state);
    }

    public static Map<String, DlcState> getAllStates() {
        return Collections.unmodifiableMap(stateById);
    }

    public static class DlcState {
        public String root;
        public String mode = "hash";
        public boolean enabled;
        public List<String> appliedTargets;
    }

    private static boolean migrateStoredPaths() {
        if (stateById == null || stateById.isEmpty()) {
            return false;
        }
        Path gameDir = DlcPaths.gameDir().toAbsolutePath().normalize();
        Path gameReal = null;
        try {
            gameReal = gameDir.toRealPath();
        } catch (Exception ignored) {
        }
        boolean changed = false;
        for (DlcState state : stateById.values()) {
            if (state == null) continue;
            if (state.root != null) {
                Path storedRoot = DlcPaths.parsePathLenient(state.root);
                if (storedRoot != null && storedRoot.isAbsolute()) {
                    state.root = DlcResourceHistory.relativePath(storedRoot);
                    changed = true;
                }
            }
            if (state.appliedTargets == null || state.appliedTargets.isEmpty()) {
                continue;
            }
            List<String> migrated = new java.util.ArrayList<>();
            boolean localChanged = false;
            for (String raw : state.appliedTargets) {
                if (raw == null || raw.isBlank()) {
                    continue;
                }
                Path path = DlcPaths.parsePathLenient(raw);
                if (path == null) {
                    localChanged = true;
                    continue;
                }
                if (path.isAbsolute()) {
                    Path normalized = path.toAbsolutePath().normalize();
                    boolean converted = false;
                    if (gameReal != null) {
                        try {
                            Path pathReal = normalized.toRealPath();
                            if (pathReal.startsWith(gameReal)) {
                                migrated.add(gameReal.relativize(pathReal).toString());
                                localChanged = true;
                                converted = true;
                            }
                        } catch (Exception ignored) {
                        }
                    }
                    if (!converted && normalized.startsWith(gameDir)) {
                        migrated.add(gameDir.relativize(normalized).toString());
                        localChanged = true;
                        converted = true;
                    }
                    if (!converted) {
                        migrated.add(DlcResourceHistory.relativePath(normalized));
                        localChanged = true;
                    }
                } else {
                    migrated.add(path.toString());
                    if (!raw.equals(path.toString())) {
                        localChanged = true;
                    }
                }
            }
            if (localChanged || migrated.size() != state.appliedTargets.size()) {
                state.appliedTargets = migrated;
                changed = true;
            }
        }
        return changed;
    }

    private static boolean migrateStateIds() {
        if (stateById == null || stateById.isEmpty()) {
            return false;
        }
        Path gameDir = DlcPaths.gameDir().toAbsolutePath().normalize();
        Path gameReal = null;
        try {
            gameReal = gameDir.toRealPath();
        } catch (Exception ignored) {
        }
        boolean changed = false;
        Map<String, DlcState> migrated = new HashMap<>();
        for (Map.Entry<String, DlcState> entry : stateById.entrySet()) {
            String key = entry.getKey();
            DlcState state = entry.getValue();
            String newKey = migrateIdKey(key, gameDir, gameReal);
            if (!newKey.equals(key)) {
                changed = true;
            }
            DlcState existing = migrated.get(newKey);
            if (existing == null) {
                migrated.put(newKey, state);
            } else if (state != null && state.enabled && !existing.enabled) {
                migrated.put(newKey, state);
            }
        }
        if (changed) {
            stateById = migrated;
        }
        return changed;
    }

    private static boolean normalizeEnabledStates() {
        if (stateById == null || stateById.isEmpty()) {
            return false;
        }
        boolean changed = false;
        for (DlcState state : stateById.values()) {
            if (state == null || !state.enabled) {
                continue;
            }
            if (state.appliedTargets == null || state.appliedTargets.isEmpty()) {
                state.enabled = false;
                changed = true;
                continue;
            }
            boolean allExist = true;
            for (String raw : state.appliedTargets) {
                if (raw == null || raw.isBlank()) {
                    allExist = false;
                    break;
                }
                Path path = resolveStoredPath(raw);
                if (!Files.exists(path)) {
                    allExist = false;
                    break;
                }
            }
            if (!allExist) {
                state.enabled = false;
                changed = true;
            }
        }
        return changed;
    }

    private static Path resolveStoredPath(String raw) {
        if (raw == null) {
            return DlcPaths.gameDir();
        }
        Path path = DlcPaths.parsePathLenient(raw);
        if (path == null) {
            return DlcPaths.gameDir().resolve("__invalid_path__");
        }
        if (path.isAbsolute()) {
            return path;
        }
        return DlcPaths.gameDir().resolve(path);
    }

    private static String migrateIdKey(String key, Path gameDir, Path gameReal) {
        if (key == null) {
            return "";
        }
        int colon = key.indexOf(':');
        int pipe = key.lastIndexOf('|');
        if (colon < 0 || pipe < 0 || pipe <= colon) {
            return key;
        }
        String prefix = key.substring(0, colon + 1);
        String rootPart = key.substring(colon + 1, pipe);
        String suffix = key.substring(pipe);
        if (rootPart.isBlank()) {
            return key;
        }
        try {
            Path rootPath = DlcPaths.parsePathLenient(rootPart);
            if (rootPath == null) {
                return key;
            }
            if (!rootPath.isAbsolute()) {
                return key;
            }
            Path normalized = rootPath.toAbsolutePath().normalize();
            if (gameReal != null) {
                try {
                    Path rootReal = normalized.toRealPath();
                    if (rootReal.startsWith(gameReal)) {
                        String relative = gameReal.relativize(rootReal).toString();
                        return prefix + relative + suffix;
                    }
                } catch (Exception ignored) {
                }
            }
            if (normalized.startsWith(gameDir)) {
                String relative = gameDir.relativize(normalized).toString();
                return prefix + relative + suffix;
            }
        } catch (Exception ignored) {
        }
        return key;
    }
}
