package com.cozooo.dlc_manager.client.remote;

import com.cozooo.dclanguage.DcArray;
import com.cozooo.dclanguage.DcObject;
import com.cozooo.dclanguage.DcValue;
import com.cozooo.dlc_manager.core.DlcConfig;
import com.cozooo.dlc_manager.core.DlcDcConfigIO;
import com.cozooo.dlc_manager.core.DlcDcFormatUtil;
import com.cozooo.dlc_manager.core.DlcPaths;
import com.cozooo.dlc_manager.core.DlcUserPaths;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class DlcRemoteMarker {
    private static final Logger LOGGER = Logger.getLogger(DlcRemoteMarker.class.getName());
    private static final String STORE_FILE = "remote-skip.dc";
    private static final String SKIPPED_KEY = "skipped";
    private static final Object LOCK = new Object();

    public static final String SKIP_MARKER = "SKIP";
    public static final String PART_DLC = "dlc";
    public static final String PART_DLC_PACK = "dlcpack";

    private DlcRemoteMarker() {
    }

    public static Path defaultStorePath() {
        return DlcUserPaths.stateFile(STORE_FILE);
    }

    public static boolean hasPartMarker(Path dlcRoot) {
        return hasPartMarker(dlcRoot, PART_DLC);
    }

    public static boolean hasPartMarker(Path dlcRoot, String key) {
        return hasPartMarker(dlcRoot, key, defaultStorePath());
    }

    public static boolean hasPartMarker(Path dlcRoot, String key, Path storePath) {
        if (dlcRoot == null || storePath == null) {
            return false;
        }
        String normalized = normalizeKey(key);
        if (normalized == null) {
            return false;
        }
        synchronized (LOCK) {
            migrateLegacyMarker(dlcRoot, storePath);
            String entryKey = entryKey(dlcRoot, normalized);
            return entryKey != null && readKeys(storePath).contains(entryKey);
        }
    }

    public static void writePartMarker(Path dlcRoot) {
        writePartMarker(dlcRoot, PART_DLC);
    }

    public static void writePartMarker(Path dlcRoot, String key) {
        writePartMarker(dlcRoot, key, defaultStorePath());
    }

    public static void writePartMarker(Path dlcRoot, String key, Path storePath) {
        if (dlcRoot == null || storePath == null) {
            return;
        }
        String normalized = normalizeKey(key);
        if (normalized == null) {
            return;
        }
        synchronized (LOCK) {
            migrateLegacyMarker(dlcRoot, storePath);
            String entryKey = entryKey(dlcRoot, normalized);
            if (entryKey == null) {
                return;
            }
            boolean readable = !Files.exists(storePath) || DlcDcConfigIO.read(storePath, DlcDcConfigIO.Layout.GENERIC) != null;
            Set<String> keys = readKeys(storePath);
            if (!keys.add(entryKey) && readable && Files.exists(storePath)) {
                return;
            }
            writeKeys(storePath, keys);
        }
    }

    public static void clearPartMarker(Path dlcRoot) {
        clearAllPartMarkers(dlcRoot, defaultStorePath());
    }

    public static void clearAllPartMarkers(Path dlcRoot, Path storePath) {
        if (dlcRoot == null || storePath == null) {
            return;
        }
        synchronized (LOCK) {
            deleteLegacyMarker(dlcRoot);
            boolean readable = !Files.exists(storePath) || DlcDcConfigIO.read(storePath, DlcDcConfigIO.Layout.GENERIC) != null;
            Set<String> keys = readKeys(storePath);
            boolean changed = false;
            String scopePrefix = scopeKeyFor(dlcRoot) + "#";
            String modpack = DlcConfig.getModpack();
            String packPrefix = modpack == null || modpack.isBlank() ? null : "pack:" + modpack.trim() + "@";
            Iterator<String> iterator = keys.iterator();
            while (iterator.hasNext()) {
                String existing = iterator.next();
                if (existing.startsWith(scopePrefix) || (packPrefix != null && existing.startsWith(packPrefix))) {
                    iterator.remove();
                    changed = true;
                }
            }
            if (!changed && readable) {
                return;
            }
            writeKeys(storePath, keys);
        }
    }

    public static void clearPartMarker(Path dlcRoot, String key) {
        clearPartMarker(dlcRoot, key, defaultStorePath());
    }

    public static void clearPartMarker(Path dlcRoot, String key, Path storePath) {
        if (dlcRoot == null || storePath == null) {
            return;
        }
        String normalized = normalizeKey(key);
        if (normalized == null) {
            return;
        }
        synchronized (LOCK) {
            migrateLegacyMarker(dlcRoot, storePath);
            boolean readable = !Files.exists(storePath) || DlcDcConfigIO.read(storePath, DlcDcConfigIO.Layout.GENERIC) != null;
            Set<String> keys = readKeys(storePath);
            String entryKey = entryKey(dlcRoot, normalized);
            boolean changed = entryKey != null && keys.remove(entryKey);
            if (!changed && readable) {
                return;
            }
            writeKeys(storePath, keys);
        }
    }

    public static Path resolveRemoteRoot(Path dlcRoot) {
        return dlcRoot.resolve("remote");
    }

    static String scopeKeyFor(Path dlcRoot) {
        if (dlcRoot == null) {
            return "";
        }
        String modpack = DlcConfig.getModpack();
        if (modpack == null || modpack.isBlank()) {
            return "path:" + dlcRoot.toAbsolutePath().normalize();
        }
        return "pack:" + modpack.trim() + "@" + installedVersion(dlcRoot);
    }

    private static String entryKey(Path dlcRoot, String normalizedPartKey) {
        String scope = scopeKeyFor(dlcRoot);
        if (scope == null || scope.isBlank() || normalizedPartKey == null || normalizedPartKey.isBlank()) {
            return null;
        }
        return scope + "#" + normalizedPartKey;
    }

    private static String installedVersion(Path dlcRoot) {
        Path path = DlcPaths.resolveVersionConfigPath(dlcRoot);
        DcObject object = DlcDcConfigIO.read(path, DlcDcConfigIO.Layout.GENERIC);
        String version = DlcDcConfigIO.getStringIgnoreCase(object, "version");
        if (version == null || version.isBlank()) {
            version = DlcDcConfigIO.getStringIgnoreCase(object, "base");
        }
        return version == null ? "" : version.trim();
    }

    private static void migrateLegacyMarker(Path dlcRoot, Path storePath) {
        Path marker = resolveRemoteRoot(dlcRoot).resolve(SKIP_MARKER);
        if (!Files.exists(marker)) {
            return;
        }
        Set<String> legacyParts = readLegacyPartKeys(marker);
        if (!legacyParts.isEmpty()) {
            Set<String> existing = readKeys(storePath);
            boolean changed = false;
            for (String part : legacyParts) {
                String key = entryKey(dlcRoot, part);
                if (key != null && existing.add(key)) {
                    changed = true;
                }
            }
            if (changed || !Files.exists(storePath)) {
                writeKeys(storePath, existing);
            }
        }
        deleteLegacyMarker(dlcRoot);
    }

    private static void deleteLegacyMarker(Path dlcRoot) {
        Path marker = resolveRemoteRoot(dlcRoot).resolve(SKIP_MARKER);
        try {
            Files.deleteIfExists(marker);
        } catch (IOException ignored) {
        }
    }

    private static String normalizeKey(String key) {
        if (key == null) {
            return null;
        }
        String normalized = key.trim().toLowerCase(Locale.ROOT);
        return normalized.isBlank() ? null : normalized;
    }

    private static Set<String> readLegacyPartKeys(Path marker) {
        Set<String> keys = new LinkedHashSet<>();
        if (!Files.exists(marker)) {
            return keys;
        }
        try {
            for (String line : Files.readAllLines(marker)) {
                String normalized = normalizeKey(line);
                if (normalized != null) {
                    keys.add(normalized);
                }
            }
            return keys;
        } catch (IOException ignored) {
            return keys;
        }
    }

    private static Set<String> readKeys(Path storePath) {
        Set<String> keys = new LinkedHashSet<>();
        DcObject object = DlcDcConfigIO.read(storePath, DlcDcConfigIO.Layout.GENERIC);
        DcArray skipped = DlcDcConfigIO.getArrayIgnoreCase(object, SKIPPED_KEY);
        if (skipped == null) {
            return keys;
        }
        for (DcValue element : skipped) {
            if (element != null && element.isScalar()) {
                String value = element.asString();
                if (value != null && !value.isBlank()) {
                    keys.add(value);
                }
            }
        }
        return keys;
    }

    private static boolean writeKeys(Path storePath, Set<String> keys) {
        DcObject object = new DcObject();
        DcArray skipped = new DcArray();
        for (String existing : keys) {
            skipped.add(existing);
        }
        object.put(SKIPPED_KEY, skipped);
        try {
            Path parent = storePath.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            if (DlcDcConfigIO.write(storePath, object, DlcDcConfigIO.Layout.GENERIC)) {
                return true;
            }
            if (Files.exists(storePath)
                && DlcDcConfigIO.read(storePath, DlcDcConfigIO.Layout.GENERIC) == null
                && DlcDcFormatUtil.writeGenericFresh(storePath, object)) {
                return true;
            }
            LOGGER.log(Level.WARNING, "Failed to persist remote skip state to {0}", storePath);
            return false;
        } catch (IOException e) {
            LOGGER.log(Level.WARNING, "Failed to persist remote skip state to " + storePath + ": " + e.getMessage(), e);
            return false;
        }
    }
}
