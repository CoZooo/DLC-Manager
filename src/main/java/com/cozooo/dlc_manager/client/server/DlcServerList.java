package com.cozooo.dlc_manager.client.server;

import com.cozooo.dclanguage.DcArray;
import com.cozooo.dclanguage.DcNull;
import com.cozooo.dclanguage.DcNumber;
import com.cozooo.dclanguage.DcObject;
import com.cozooo.dclanguage.DcValue;
import com.cozooo.dlc_manager.core.DlcConfig;
import com.cozooo.dlc_manager.core.DlcDcConfigIO;
import com.cozooo.dlc_manager.core.DlcPaths;
import com.cozooo.dlc_manager.core.DlcUserPaths;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class DlcServerList {
    private static final String STORE_FILE = "servers.dc";
    private static final String PACKS_KEY = "packs";
    private static final String ID_KEY = "id";
    private static List<DlcServerEntry> entries = new ArrayList<>();
    private static String lastSelectedKey;
    private static String activeKey;

    public static Path storePath() {
        return DlcUserPaths.configFile(STORE_FILE);
    }

    public static void load() {
        entries = new ArrayList<>();
        lastSelectedKey = null;
        activeKey = identityKey();
        DcObject data = findProfile(activeKey);
        if (data != null) {
            apply(data);
            return;
        }
        migrateLegacy();
    }

    public static void save() {
        activeKey = identityKey();
        writeCurrent();
    }

    private static DcObject findProfile(String key) {
        DcArray packs = DlcDcConfigIO.getArrayIgnoreCase(
            DlcDcConfigIO.read(storePath(), DlcDcConfigIO.Layout.GENERIC), PACKS_KEY);
        if (packs == null) {
            return null;
        }
        for (DcValue element : packs) {
            if (element instanceof DcObject profile
                && key.equals(DlcDcConfigIO.getStringIgnoreCase(profile, ID_KEY))) {
                return profile;
            }
        }
        return null;
    }

    private static String identityKey() {
        String modpack = DlcConfig.getModpack();
        if (modpack != null && !modpack.isBlank()) {
            return "pack:" + modpack.trim();
        }
        Path root = DlcConfig.getDlcRoot();
        if (root == null) {
            return "path:";
        }
        return "path:" + root.toAbsolutePath().normalize();
    }

    private static void migrateLegacy() {
        Path legacyTmp = DlcPaths.tmpRoot().resolve("servers.dc");
        Path legacyConfig = DlcPaths.managerConfigDir().resolve("servers.dc");
        Path source = Files.exists(legacyTmp) ? legacyTmp : Files.exists(legacyConfig) ? legacyConfig : null;
        if (source == null) {
            return;
        }
        DcObject legacy = DlcDcConfigIO.read(source, DlcDcConfigIO.Layout.GENERIC);
        if (legacy == null) {
            return;
        }
        apply(legacy);
        if (writeCurrent()) {
            try {
                Files.deleteIfExists(source);
            } catch (IOException ignored) {
            }
        }
    }

    private static void apply(DcObject data) {
        if (data == null) {
            return;
        }
        entries = new ArrayList<>();
        DcArray servers = DlcDcConfigIO.getArrayIgnoreCase(data, "servers");
        if (servers != null) {
            for (DcValue element : servers) {
                if (element instanceof DcObject item) {
                    DlcServerEntry entry = new DlcServerEntry();
                    entry.name = DlcDcConfigIO.getStringIgnoreCase(item, "name");
                    entry.host = DlcDcConfigIO.getStringIgnoreCase(item, "host");
                    entry.port = readInt(item, "port", 0);
                    entry.password = DlcDcConfigIO.getStringIgnoreCase(item, "password");
                    entry.rconPort = readInt(item, "rconPort", 25575);
                    if (DlcDcConfigIO.getIgnoreCase(item, "rconPassword") instanceof DcNull) {
                        entry.rconPassword = null;
                    } else {
                        String rconPassword = DlcDcConfigIO.getStringIgnoreCase(item, "rconPassword");
                        if (rconPassword != null) {
                            entry.rconPassword = rconPassword;
                        }
                    }
                    entries.add(entry);
                }
            }
        }
        lastSelectedKey = DlcDcConfigIO.getStringIgnoreCase(data, "lastSelected");
    }

    private static int readInt(DcObject obj, String key, int fallback) {
        DcValue value = DlcDcConfigIO.getIgnoreCase(obj, key);
        if (value instanceof DcNumber number) {
            return number.intValue();
        }
        if (value != null && value.isScalar()) {
            try {
                return Integer.parseInt(value.asString().trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return fallback;
    }

    private static boolean writeCurrent() {
        if (activeKey == null || activeKey.isBlank()) {
            return false;
        }
        DcObject root = DlcDcConfigIO.read(storePath(), DlcDcConfigIO.Layout.GENERIC);
        if (root == null) {
            root = new DcObject();
        }
        DcArray packs = DlcDcConfigIO.getArrayIgnoreCase(root, PACKS_KEY);
        if (packs == null) {
            packs = new DcArray();
            root.put(PACKS_KEY, packs);
        }
        DcObject data = new DcObject();
        data.put(ID_KEY, activeKey);
        DcArray serializedServers = new DcArray();
        for (DlcServerEntry entry : entries) {
            if (entry == null) {
                serializedServers.add(DcNull.INSTANCE);
                continue;
            }
            DcObject obj = new DcObject();
            if (entry.name != null) obj.put("name", entry.name);
            if (entry.host != null) obj.put("host", entry.host);
            obj.put("port", entry.port);
            if (entry.password != null) obj.put("password", entry.password);
            obj.put("rconPort", entry.rconPort);
            if (entry.rconPassword != null) obj.put("rconPassword", entry.rconPassword);
            serializedServers.add(obj);
        }
        data.put("servers", serializedServers);
        if (lastSelectedKey != null) {
            data.put("lastSelected", lastSelectedKey);
        }
        boolean replaced = false;
        for (int i = 0; i < packs.size(); i++) {
            DcValue element = packs.get(i);
            if (element instanceof DcObject existing
                && activeKey.equals(DlcDcConfigIO.getStringIgnoreCase(existing, ID_KEY))) {
                packs.set(i, data);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            packs.add(data);
        }
        return write(root);
    }

    private static boolean write(DcObject root) {
        try {
            Path parent = storePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            return DlcDcConfigIO.write(storePath(), root, DlcDcConfigIO.Layout.GENERIC);
        } catch (IOException ignored) {
            return false;
        }
    }

    public static List<DlcServerEntry> getEntries() {
        return Collections.unmodifiableList(entries);
    }

    public static void setEntries(List<DlcServerEntry> newEntries) {
        entries = new ArrayList<>(newEntries == null ? List.of() : newEntries);
    }

    public static void addEntry(DlcServerEntry entry) {
        if (entry == null) {
            return;
        }
        entries.add(entry);
    }

    public static void removeEntry(String key) {
        if (key == null || key.isBlank()) {
            return;
        }
        entries.removeIf(entry -> entry != null && key.equals(entry.getKey()));
    }

    public static String getLastSelectedKey() {
        return lastSelectedKey;
    }

    public static void setLastSelectedKey(String key) {
        lastSelectedKey = key;
    }
}
