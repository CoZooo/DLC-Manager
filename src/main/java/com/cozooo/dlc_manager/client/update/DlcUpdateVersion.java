package com.cozooo.dlc_manager.client.update;

import com.cozooo.dclanguage.DcObject;
import com.cozooo.dlc_manager.core.DlcDcConfigIO;
import com.cozooo.dlc_manager.core.DlcConfig;
import com.cozooo.dlc_manager.core.DlcPaths;
import com.cozooo.dlc_manager.core.DlcDcFormatUtil;
import java.nio.file.Files;
import java.nio.file.Path;

public class DlcUpdateVersion {
    private static final String DEFAULT_VERSION = "1.0.0";

    private String base;
    private String dlc;
    private String rollbackFrom;
    private String changelogShown;

    public static DlcUpdateVersion load(Path dlcRoot) {
        DlcUpdateVersion version = new DlcUpdateVersion();
        version.base = DEFAULT_VERSION;
        version.dlc = null;
        if (dlcRoot == null) {
            return version;
        }
        Path path = resolveVersionPath(dlcRoot);
        if (!Files.exists(path)) {
            version.save(dlcRoot);
            return version;
        }
        try {
            DcObject obj = DlcDcFormatUtil.readObject(path);
            if (obj == null) {
                return version;
            }
            String canonical = DlcDcConfigIO.getStringIgnoreCase(obj, "version");
            String legacy = DlcDcConfigIO.getStringIgnoreCase(obj, "base");
            boolean migrateLegacy = canonical == null || canonical.isBlank();
            version.base = migrateLegacy ? legacy : canonical;
            version.dlc = DlcDcConfigIO.getStringIgnoreCase(obj, "dlc");
            String rollback = DlcDcConfigIO.getStringIgnoreCase(obj, "rollback_from");
            if (rollback == null || rollback.isBlank()) {
                rollback = DlcDcConfigIO.getStringIgnoreCase(obj, "rollbackFrom");
            }
            version.rollbackFrom = rollback;
            String shown = DlcDcConfigIO.getStringIgnoreCase(obj, "changelog_shown");
            if (shown == null || shown.isBlank()) {
                shown = DlcDcConfigIO.getStringIgnoreCase(obj, "changelogShown");
            }
            version.changelogShown = shown;
            if (migrateLegacy && version.base != null && !version.base.isBlank()) {
                DlcDcFormatUtil.editRecord(path, root -> {
                    DcObject changes = new DcObject();
                    changes.put("version", legacy);
                    DlcDcFormatUtil.mergeRecord(root, changes, "base");
                });
            }
        } catch (Exception ignored) {
        }
        if (version.base == null || version.base.isBlank()) {
            version.base = DEFAULT_VERSION;
        }
        if (version.dlc != null && version.dlc.isBlank()) {
            version.dlc = null;
        }
        return version;
    }

    public void save(Path dlcRoot) {
        if (dlcRoot == null) {
            return;
        }
        Path path = resolveVersionPath(dlcRoot);
        DcObject changes = new DcObject();
        changes.put("version", base == null || base.isBlank() ? DEFAULT_VERSION : base);
        changes.put("dlc", dlc == null || dlc.isBlank() ? null : dlc);
        changes.put("rollback_from", rollbackFrom == null || rollbackFrom.isBlank() ? null : rollbackFrom);
        changes.put("changelog_shown", changelogShown == null || changelogShown.isBlank() ? null : changelogShown);
        DlcDcFormatUtil.editRecord(path, root ->
            DlcDcFormatUtil.mergeRecord(root, changes, "base", "rollbackFrom", "changelogShown"));
    }

    private static Path resolveVersionPath(Path dlcRoot) {
        return DlcPaths.resolveVersionConfigPath(dlcRoot);
    }

    public String getBase() {
        return base;
    }

    public String getVersion() {
        return base;
    }

    public String getModpack() {
        return DlcConfig.getModpack();
    }

    public void setModpack(String modpack) {
        DlcConfig.setModpack(modpack);
    }

    public void setBase(String base) {
        this.base = base;
    }

    public void setVersion(String version) {
        this.base = version;
    }

    public String getDlc() {
        return dlc;
    }

    public void setDlc(String dlc) {
        this.dlc = dlc;
    }

    public String getRollbackFrom() {
        return rollbackFrom;
    }

    public void setRollbackFrom(String rollbackFrom) {
        this.rollbackFrom = rollbackFrom;
    }

    public String getChangelogShown() {
        return changelogShown;
    }

    public void setChangelogShown(String changelogShown) {
        this.changelogShown = changelogShown;
    }
}
