package com.cozooo.dlc_manager.client.notice;

import com.cozooo.dlc_manager.core.DlcConfig;
import com.cozooo.dlc_manager.core.DlcDcConfigIO;
import com.cozooo.dlc_manager.core.DlcDcFormatUtil;
import com.cozooo.dlc_manager.core.DlcPaths;
import com.cozooo.dlc_manager.core.DlcUserPaths;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class DlcNoticeStateStore {
    private static final Logger LOGGER = Logger.getLogger(DlcNoticeStateStore.class.getName());
    private static final String STORE_FILE = "notice-state.dc";
    private static final String SHOWN_KEY = "shown";
    private static final Object LOCK = new Object();

    private DlcNoticeStateStore() {
    }

    public static Path defaultStorePath() {
        return DlcUserPaths.stateFile(STORE_FILE);
    }

    public static Path resolveDlcRoot() {
        List<Path> roots = DlcConfig.getDlcRoots();
        return roots.isEmpty() ? null : roots.get(0);
    }

    public static boolean isNeverShow(Path dlcRoot) {
        return isNeverShow(dlcRoot, defaultStorePath());
    }

    public static boolean isNeverShow(Path dlcRoot, Path storePath) {
        if (dlcRoot == null || storePath == null) {
            return false;
        }
        synchronized (LOCK) {
            String key = keyFor(dlcRoot);
            return !key.isBlank() && readKeys(storePath).contains(key);
        }
    }

    public static boolean setNeverShow(Path dlcRoot, boolean neverShow) {
        return setNeverShow(dlcRoot, neverShow, defaultStorePath());
    }

    public static boolean setNeverShow(Path dlcRoot, boolean neverShow, Path storePath) {
        if (dlcRoot == null || storePath == null) {
            return false;
        }
        synchronized (LOCK) {
            String key = keyFor(dlcRoot);
            if (key.isBlank()) {
                return false;
            }
            boolean readable = !Files.exists(storePath) || DlcDcConfigIO.read(storePath, DlcDcConfigIO.Layout.GENERIC) != null;
            Set<String> keys = readKeys(storePath);
            boolean changed = neverShow ? keys.add(key) : keys.remove(key);
            if (!changed && readable && (!neverShow || Files.exists(storePath))) {
                return true;
            }
            return writeKeys(storePath, keys);
        }
    }

    public static boolean clearNeverShow(Path dlcRoot) {
        return clearNeverShow(dlcRoot, defaultStorePath());
    }

    public static boolean clearNeverShow(Path dlcRoot, Path storePath) {
        if (dlcRoot == null || storePath == null) {
            return false;
        }
        synchronized (LOCK) {
            boolean readable = !Files.exists(storePath) || DlcDcConfigIO.read(storePath, DlcDcConfigIO.Layout.GENERIC) != null;
            Set<String> keys = readKeys(storePath);
            boolean changed = false;
            String exactKey = keyFor(dlcRoot);
            if (!exactKey.isBlank() && keys.remove(exactKey)) {
                changed = true;
            }
            String modpack = DlcConfig.getModpack();
            if (modpack != null && !modpack.isBlank()) {
                String prefix = "pack:" + modpack.trim() + "@";
                Iterator<String> iterator = keys.iterator();
                while (iterator.hasNext()) {
                    if (iterator.next().startsWith(prefix)) {
                        iterator.remove();
                        changed = true;
                    }
                }
            }
            if (!changed && readable) {
                return true;
            }
            return writeKeys(storePath, keys);
        }
    }

    public static String keyFor(Path dlcRoot) {
        if (dlcRoot == null) {
            return "";
        }
        String modpack = DlcConfig.getModpack();
        if (modpack == null || modpack.isBlank()) {
            return "path:" + dlcRoot.toAbsolutePath().normalize();
        }
        return "pack:" + modpack.trim() + "@" + installedVersion(dlcRoot);
    }

    private static String installedVersion(Path dlcRoot) {
        Path path = DlcPaths.resolveVersionConfigPath(dlcRoot);
        JsonObject object = DlcDcConfigIO.read(path, DlcDcConfigIO.Layout.GENERIC);
        String version = DlcDcConfigIO.getStringIgnoreCase(object, "version");
        if (version == null || version.isBlank()) {
            version = DlcDcConfigIO.getStringIgnoreCase(object, "base");
        }
        return version == null ? "" : version.trim();
    }

    private static Set<String> readKeys(Path storePath) {
        Set<String> keys = new LinkedHashSet<>();
        JsonObject object = DlcDcConfigIO.read(storePath, DlcDcConfigIO.Layout.GENERIC);
        JsonArray shown = DlcDcConfigIO.getArrayIgnoreCase(object, SHOWN_KEY);
        if (shown == null) {
            return keys;
        }
        for (JsonElement element : shown) {
            if (element != null && element.isJsonPrimitive()) {
                String value = element.getAsString();
                if (value != null && !value.isBlank()) {
                    keys.add(value);
                }
            }
        }
        return keys;
    }

    private static boolean writeKeys(Path storePath, Set<String> keys) {
        JsonObject object = new JsonObject();
        JsonArray shown = new JsonArray();
        for (String existing : keys) {
            shown.add(existing);
        }
        object.add(SHOWN_KEY, shown);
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
            LOGGER.log(Level.WARNING, "Failed to persist notice state to {0}", storePath);
            return false;
        } catch (IOException e) {
            LOGGER.log(Level.WARNING, "Failed to persist notice state to " + storePath + ": " + e.getMessage(), e);
            return false;
        }
    }
}
