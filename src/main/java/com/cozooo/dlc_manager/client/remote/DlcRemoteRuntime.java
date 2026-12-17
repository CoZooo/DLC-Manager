package com.cozooo.dlc_manager.client.remote;

import com.cozooo.dclanguage.DcArray;
import com.cozooo.dclanguage.DcBoolean;
import com.cozooo.dclanguage.DcObject;
import com.cozooo.dclanguage.DcString;
import com.cozooo.dclanguage.DcValue;
import com.cozooo.dlc_manager.client.download.DlcDownloadUtil;
import com.cozooo.dlc_manager.client.download.DlcDownloadCandidate;
import com.cozooo.dlc_manager.core.DlcDcConfigIO;
import com.cozooo.dlc_manager.core.DlcDcFormatUtil;
import com.cozooo.dlc_manager.core.DlcConfig;
import com.cozooo.dlc_manager.core.DlcTooltipLoader;
import com.cozooo.dlc_manager.core.DlcType;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class DlcRemoteRuntime {
    private static boolean promptedThisSession = false;

    private DlcRemoteRuntime() {
    }

    public static boolean hasMissing() {
        return !collectMissing(false).isEmpty();
    }

    public static boolean hasMissingDlcPacks() {
        return !collectMissing(true).isEmpty();
    }

    public static List<DlcRemoteEntry> pollMissingForManagerPrompt() {
        if (!DlcConfig.isComplementAutoPromptEnabled()) {
            return List.of();
        }
        if (promptedThisSession) {
            return List.of();
        }
        Path dlcRoot = DlcConfig.getDlcRoots().isEmpty() ? null : DlcConfig.getDlcRoots().get(0);
        if (dlcRoot != null && DlcRemoteMarker.hasPartMarker(dlcRoot, DlcRemoteMarker.PART_DLC)) {
            return List.of();
        }
        List<DlcRemoteEntry> missing = collectMissing(false);
        if (!missing.isEmpty()) {
            promptedThisSession = true;
        }
        return missing;
    }

    public static void markPrompted() {
        promptedThisSession = true;
    }

    public static void resetPromptState() {
        promptedThisSession = false;
    }

    public static List<DlcRemoteEntry> collectMissing() {
        return collectMissing(false);
    }

    public static List<DlcRemoteEntry> collectMissingDlcPacks() {
        return collectMissing(true);
    }

    private static List<DlcRemoteEntry> collectMissing(boolean dlcPackOnly) {
        List<DlcRemoteEntry> missing = new ArrayList<>();
        java.util.Set<Path> seen = new java.util.LinkedHashSet<>();
        for (Path dlcRoot : DlcConfig.getDlcRoots()) {
            if (dlcRoot == null) {
                continue;
            }
            Path normalized = dlcRoot.toAbsolutePath().normalize();
            if (!seen.add(normalized)) {
                continue;
            }
            List<DlcRemoteEntry> entries = DlcRemoteLoader.load(dlcRoot);
            for (DlcRemoteEntry entry : entries) {
                boolean isPack = entry.getType() == DlcType.DLC_PACK;
                if (dlcPackOnly != isPack) {
                    continue;
                }
                Path target = entry.getTargetPath();
                if (target == null || !Files.exists(target)) {
                    missing.add(entry);
                }
            }
        }
        return missing;
    }

    public static void updateFileNameKey(DlcRemoteEntry entry, String fileName) {
        if (entry == null) {
            return;
        }
        String normalized = normalizeFileName(fileName);
        if (normalized == null) {
            return;
        }
        Path config = entry.getConfigPath();
        if (config == null || !Files.exists(config)) {
            return;
        }
        DcObject obj = DlcDcConfigIO.read(config, DlcDcConfigIO.Layout.DLC_STRUCTURED);
        if (obj == null) {
            return;
        }
        DcObject reordered = reorderRemoteObject(obj, normalized);
        Path target = DlcDcFormatUtil.toDcPath(config);
        if (target != null && DlcDcFormatUtil.write(target, reordered)) {
            if (!target.equals(config)) {
                try {
                    Files.deleteIfExists(config);
                } catch (IOException ignored) {
                }
            }
            entry.setConfigPath(target);
        }
        entry.setFileNameHint(normalized);
    }

    private static DcObject reorderRemoteObject(DcObject obj, String fileNameOverride) {
        DcObject ordered = new DcObject();
        ordered.put("modrinth_projectid", getString(obj, "modrinth_projectid"));
        ordered.put("modrinth_versionid", getString(obj, "modrinth_versionid"));

        DcValue directUrl = obj.get("directUrl");
        if (directUrl == null || directUrl.isNull()) {
            ordered.put("directUrl", "");
        } else {
            ordered.put("directUrl", directUrl.deepCopy());
        }

        String priority = DlcDownloadCandidate.readPriority(obj);
        if (priority == null || priority.isBlank()) {
            priority = "curseforge";
        }
        ordered.put("priority", priority);

        ordered.put("identifier", getIdentifier(obj));

        String type = getString(obj, "type");
        if (type == null || type.isBlank()) {
            type = "mod";
        }
        ordered.put("type", type);
        String appliedTarget = getString(obj, "target");
        if (appliedTarget != null && !appliedTarget.isBlank()) {
            ordered.put("target", appliedTarget);
        }

        String fileName = fileNameOverride;
        if (fileName == null || fileName.isBlank()) {
            fileName = getFileName(obj);
        }
        if (fileName != null && !fileName.isBlank()) {
            ordered.put("source", fileName);
        }

        ordered.put("hidden", getBoolean(obj, "hidden", false));
        ordered.put("AllowEnableByAll", getBoolean(obj, "AllowEnableByAll", true));

        DcValue deps = obj.get("dependencies");
        ordered.put("dependencies", normalizeRelationElement(deps));
        DcValue conflicts = obj.get("conflicts");
        ordered.put("conflicts", normalizeRelationElement(conflicts));

        DcObject display = obj.get("DisplayName") instanceof DcObject displayObj
            ? displayObj.deepCopy()
            : new DcObject();
        if (display.isEmpty()) {
            display.put("en_us", "");
        }
        ordered.put("DisplayName", display);
        ordered.put("alarm", getBoolean(obj, "alarm", false));

        DcObject tip = obj.get("tip") instanceof DcObject tipObj
            ? tipObj.deepCopy()
            : new DcObject();
        ordered.put("tip", tip);

        for (var entry : obj.entrySet()) {
            String key = entry.getKey();
            if (key == null || ordered.has(key)) {
                continue;
            }
            ordered.put(key, entry.getValue() == null ? DcValue.nullValue() : entry.getValue().deepCopy());
        }
        return ordered;
    }

    private static String getString(DcObject obj, String key) {
        if (obj == null || key == null) {
            return "";
        }
        DcValue value = obj.get(key);
        return value != null && value.isScalar() ? value.asString() : "";
    }

    private static String getIdentifier(DcObject obj) {
        return getString(obj, "identifier");
    }

    private static String getFileName(DcObject obj) {
        return getString(obj, "source");
    }

    private static DcValue normalizeRelationElement(DcValue element) {
        if (element == null || element.isNull()) {
            return DcString.of("");
        }
        if (element.isScalar()) {
            return element.deepCopy();
        }
        if (element instanceof DcArray arrayValue) {
            DcArray array = new DcArray();
            for (DcValue child : arrayValue) {
                array.add(normalizeRelationElement(child));
            }
            return array;
        }
        if (element instanceof DcObject obj) {
            DcObject normalized = new DcObject();
            for (var entry : obj.entrySet()) {
                String key = entry.getKey();
                if (key == null || normalized.has(key)) {
                    continue;
                }
                normalized.put(key, normalizeRelationElement(entry.getValue()));
            }
            return normalized;
        }
        return DcString.of("");
    }

    private static Map<String, String> resolveDisplayNames(DlcRemoteEntry entry) {
        Map<String, String> values = new HashMap<>();
        if (entry != null && entry.getDisplayNames() != null) {
            values.putAll(entry.getDisplayNames());
        }
        if (!values.isEmpty()) {
            return values;
        }
        DcObject obj = entry == null ? null : DlcDcConfigIO.read(entry.getConfigPath(), DlcDcConfigIO.Layout.DLC_STRUCTURED);
        values.putAll(readLocalizedAny(obj, "DisplayName"));
        return values;
    }

    private static Map<String, String> resolveTips(DlcRemoteEntry entry) {
        Map<String, String> values = new HashMap<>();
        if (entry != null && entry.getTips() != null) {
            values.putAll(entry.getTips());
        }
        if (!values.isEmpty()) {
            return values;
        }
        DcObject obj = entry == null ? null : DlcDcConfigIO.read(entry.getConfigPath(), DlcDcConfigIO.Layout.DLC_STRUCTURED);
        values.putAll(readLocalizedAny(obj, "tip"));
        return values;
    }

    private static Map<String, String> readLocalizedAny(DcObject obj, String key) {
        Map<String, String> values = new HashMap<>();
        if (obj == null || key == null || key.isBlank()) {
            return values;
        }
        DcObject object = DlcDcConfigIO.getObjectIgnoreCase(obj, key);
        if (object != null) {
            for (Map.Entry<String, DcValue> entry : object.entrySet()) {
                if (entry.getValue() == null || !entry.getValue().isScalar()) {
                    continue;
                }
                String lang = DlcDcConfigIO.normalizeLangKey(entry.getKey());
                if (lang == null) {
                    continue;
                }
                values.put(lang, entry.getValue().asString());
            }
        }
        if (!values.isEmpty()) {
            return values;
        }
        String single = DlcDcConfigIO.getStringIgnoreCase(obj, key);
        if (single != null && !single.isBlank()) {
            values.put("en_us", single);
        }
        return values;
    }

    private static boolean getBoolean(DcObject obj, String key, boolean fallback) {
        if (obj == null || key == null) {
            return fallback;
        }
        DcValue value = obj.get(key);
        if (value instanceof DcBoolean boolVal) {
            return boolVal.value();
        }
        if (value instanceof DcString strVal) {
            return Boolean.parseBoolean(strVal.value());
        }
        return fallback;
    }

    private static String normalizeFileName(String fileName) {
        if (fileName == null) {
            return null;
        }
        String trimmed = DlcDownloadUtil.stripQuery(fileName);
        if (trimmed == null) {
            return null;
        }
        trimmed = trimmed.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (DlcDcFormatUtil.isDcName(trimmed)) {
            return null;
        }
        return trimmed.replaceAll("[\\\\/:*?\"<>|]", "_");
    }
}
