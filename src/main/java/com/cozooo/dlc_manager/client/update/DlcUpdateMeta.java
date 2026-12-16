package com.cozooo.dlc_manager.client.update;

import com.cozooo.dclanguage.DcArray;
import com.cozooo.dclanguage.DcObject;
import com.cozooo.dclanguage.DcValue;
import com.cozooo.dlc_manager.core.DlcDcConfigIO;
import com.cozooo.dlc_manager.core.DlcDcFormatUtil;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;

public class DlcUpdateMeta {

    private String dlcOld;
    private String dlcNew;
    private String baseOld;
    private String baseNew;
    private String timestamp;
    private boolean hidden;
    private final Map<String, String> changelog = new LinkedHashMap<>();
    private final List<String> restorePaths = new ArrayList<>();
    private final List<String> createdPaths = new ArrayList<>();

    public static DlcUpdateMeta load(Path metaPath) {
        if (metaPath == null || !Files.exists(metaPath)) {
            return null;
        }
        DcObject obj = DlcDcFormatUtil.readObject(metaPath);
        if (obj == null) {
            return null;
        }
        DlcUpdateMeta meta = new DlcUpdateMeta();
        meta.dlcOld = DlcDcConfigIO.getStringIgnoreCase(obj, "dlc_old");
        meta.dlcNew = DlcDcConfigIO.getStringIgnoreCase(obj, "dlc_new");
        meta.baseOld = firstNonBlank(DlcDcConfigIO.getStringIgnoreCase(obj, "version_old"), DlcDcConfigIO.getStringIgnoreCase(obj, "base_old"));
        meta.baseNew = firstNonBlank(DlcDcConfigIO.getStringIgnoreCase(obj, "version_new"), DlcDcConfigIO.getStringIgnoreCase(obj, "base_new"));
        meta.timestamp = DlcDcConfigIO.getStringIgnoreCase(obj, "timestamp");
        meta.hidden = DlcDcConfigIO.getBooleanIgnoreCase(obj, "hidden", false);
        DcObject logObj = DlcDcConfigIO.getObjectIgnoreCase(obj, "changelog");
        if (logObj != null) {
            for (var entry : logObj.entrySet()) {
                if (entry.getValue() != null && entry.getValue().isScalar()) {
                    String raw = entry.getValue().asString();
                    if (raw != null && !raw.isBlank()) {
                        meta.changelog.put(DlcDcConfigIO.normalizeLangKey(entry.getKey()), raw);
                    }
                }
            }
        }
        var restoreArray = DlcDcConfigIO.getArrayIgnoreCase(obj, "restore");
        if (restoreArray != null) {
            restoreArray.forEach(el -> {
                if (el != null && el.isScalar()) {
                    meta.restorePaths.add(el.asString());
                }
            });
        }
        var createdArray = DlcDcConfigIO.getArrayIgnoreCase(obj, "created");
        if (createdArray != null) {
            createdArray.forEach(el -> {
                if (el != null && el.isScalar()) {
                    meta.createdPaths.add(el.asString());
                }
            });
        }
        return meta;
    }

    public void save(Path metaPath) {
        if (metaPath == null) {
            return;
        }
        DcObject changes = new DcObject();
        changes.put("dlc_old", dlcOld == null ? "" : dlcOld);
        changes.put("dlc_new", dlcNew == null ? "" : dlcNew);
        changes.put("version_old", baseOld == null || baseOld.isBlank() ? null : baseOld);
        changes.put("version_new", baseNew == null || baseNew.isBlank() ? null : baseNew);
        changes.put("timestamp", timestamp == null ? "" : timestamp);
        changes.put("hidden", hidden);
        DcObject log = new DcObject();
        changelog.forEach(log::put);
        changes.put("changelog", changelog.isEmpty() ? DcValue.nullValue() : log);
        DcArray restore = new DcArray();
        restorePaths.forEach(restore::add);
        DcArray created = new DcArray();
        createdPaths.forEach(created::add);
        changes.put("restore", restore);
        changes.put("created", created);
        DlcDcFormatUtil.editRecord(DlcDcFormatUtil.toDcPath(metaPath), root ->
            DlcDcFormatUtil.mergeRecord(root, changes, "base_old", "base_new", "isHidden"));
    }

    public String getDlcOld() {
        return dlcOld;
    }

    public void setDlcOld(String dlcOld) {
        this.dlcOld = dlcOld;
    }

    public String getDlcNew() {
        return dlcNew;
    }

    public void setDlcNew(String dlcNew) {
        this.dlcNew = dlcNew;
    }

    public String getBaseOld() {
        return baseOld;
    }

    public String getVersionOld() {
        return baseOld;
    }

    public void setBaseOld(String baseOld) {
        this.baseOld = baseOld;
    }

    public void setVersionOld(String versionOld) {
        this.baseOld = versionOld;
    }

    public String getBaseNew() {
        return baseNew;
    }

    public String getVersionNew() {
        return baseNew;
    }

    public void setBaseNew(String baseNew) {
        this.baseNew = baseNew;
    }

    public void setVersionNew(String versionNew) {
        this.baseNew = versionNew;
    }

    private static String firstNonBlank(String primary, String fallback) {
        return primary == null || primary.isBlank() ? fallback : primary;
    }

    public String getTimestamp() {
        return timestamp;
    }

    public void setTimestamp(String timestamp) {
        this.timestamp = timestamp;
    }

    public boolean isHidden() {
        return hidden;
    }

    public void setHidden(boolean hidden) {
        this.hidden = hidden;
    }

    public Map<String, String> getChangelog() {
        return changelog;
    }

    public void setChangelog(Map<String, String> values) {
        changelog.clear();
        if (values == null) {
            return;
        }
        for (Map.Entry<String, String> entry : values.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null && !entry.getValue().isBlank()) {
                changelog.put(DlcDcConfigIO.normalizeLangKey(entry.getKey()), entry.getValue());
            }
        }
    }

    public String resolveChangelog(String lang) {
        if (changelog.isEmpty()) {
            return "";
        }
        String key = DlcDcConfigIO.normalizeLangKey(lang);
        if (key != null && changelog.containsKey(key)) {
            return changelog.get(key);
        }
        if (changelog.containsKey("en_us")) {
            return changelog.get("en_us");
        }
        return changelog.values().stream().findFirst().orElse("");
    }

    public List<String> getRestorePaths() {
        return restorePaths;
    }

    public List<String> getCreatedPaths() {
        return createdPaths;
    }
}
