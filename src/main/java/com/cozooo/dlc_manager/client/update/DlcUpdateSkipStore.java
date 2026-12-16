package com.cozooo.dlc_manager.client.update;

import com.cozooo.dclanguage.DcObject;
import com.cozooo.dlc_manager.core.DlcDcFormatUtil;
import com.cozooo.dlc_manager.platform.DlcPlatformServices;
import java.nio.file.Path;

public final class DlcUpdateSkipStore {
    public static final String SECTION_SELF_UPDATE = "self_update";
    public static final String SECTION_HOT_UPDATE = "hot_update";
    public static final String SECTION_PACK_UPDATE = "pack_update";

    private static final String STORE_BASENAME = "update_skip";
    private static final Object LOCK = new Object();

    private DlcUpdateSkipStore() {
    }

    public static DcObject readSection(String sectionKey) {
        synchronized (LOCK) {
            DcObject root = DlcDcFormatUtil.readObject(resolveStorePath(STORE_BASENAME));
            if (sectionKey == null || root == null) {
                return null;
            }
            return root.getObject(sectionKey);
        }
    }

    public static void writeSection(String sectionKey, DcObject section) {
        if (sectionKey == null) return;
        edit(root -> {
            if (section == null || section.isEmpty()) root.remove(sectionKey);
            else root.put(sectionKey, section.deepCopy());
        });
    }

    public static void removeSection(String sectionKey) {
        writeSection(sectionKey, null);
    }

    public static void saveMarker(String key, DcObject changes, String... obsolete) {
        edit(root -> DlcDcFormatUtil.mergeRecord(section(root, key), changes, obsolete));
    }

    static void updatePackSide(String side, DcObject changes) {
        edit(root -> {
            DcObject pack = section(root, SECTION_PACK_UPDATE);
            if (changes == null) {
                pack.keySet().removeIf(side::equalsIgnoreCase);
                if (pack.isEmpty()) root.remove(SECTION_PACK_UPDATE);
            } else {
                DlcDcFormatUtil.mergeRecord(section(pack, side), changes);
            }
        });
    }

    private static DcObject section(DcObject root, String key) {
        DcObject existing = root.getObject(key);
        if (existing == null) {
            existing = new DcObject();
            root.put(key, existing);
        }
        return existing;
    }

    private static void edit(java.util.function.Consumer<DcObject> change) {
        synchronized (LOCK) {
            Path path = resolveStorePath(STORE_BASENAME);
            if (path != null) DlcDcFormatUtil.editRecord(path, change);
        }
    }

    private static Path resolveStorePath(String baseName) {
        Path configDir = DlcPlatformServices.configDir();
        if (configDir == null) {
            return null;
        }
        Path dir = configDir.resolve("dlc_manager");
        return DlcDcFormatUtil.resolveConfigPath(dir, baseName);
    }
}
