package com.cozooo.dlc_manager.core;

import com.cozooo.dclanguage.DcArray;
import com.cozooo.dclanguage.DcObject;
import com.cozooo.dclanguage.DcString;
import com.cozooo.dclanguage.DcValue;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

public class DlcTooltipLoader {
    private static final Map<String, DlcType> TYPE_MAP = Map.of(
        "mod", DlcType.MOD,
        "resourcepack", DlcType.RESOURCE_PACK,
        "datapack", DlcType.DATA_PACK,
        "gunpack", DlcType.TACZ_PACK,
        "dlcpack", DlcType.DLC_PACK,
        "collection", DlcType.COLLECTION,
        "config", DlcType.UNKNOWN,
        "others", DlcType.UNKNOWN
    );

    public Map<String, TooltipData> loadTooltips(Path dlcRoot) {
        Map<String, TooltipData> result = new HashMap<>();
        Path infoDir = dlcRoot.resolve("info");
        if (!Files.isDirectory(infoDir)) {
            return result;
        }
        try (var stream = Files.list(infoDir)) {
            stream.filter(path -> path.getFileName() != null && DlcDcFormatUtil.isDcName(path.getFileName().toString()))
                .filter(path -> !isInfoMetaFile(path))
                .forEach(path -> {
                    TooltipEntry entry = readEntry(path);
                    if (entry != null && entry.dlcName != null) {
                        TooltipData data = new TooltipData(entry.dlcIdentifier, entry.tip, entry.displayName, entry.type, entry.typeValid, entry.hasTypeField, entry.configType,
                            entry.hidden, entry.allowEnableByAll, entry.dependencies, entry.conflicts, entry.appliedTargetRaw, entry.redirectUrl, entry.fileNames, entry.source, entry.alarm);
                        data.setAlarmTips(entry.alarmTips);
                        data.setIncludes(entry.includes);
                        data.setRemoteEntries(entry.remoteEntries);
                        data.setMatchMode(entry.matchMode);
                        result.put(entry.dlcName, data);
                    }
                });
        } catch (IOException ignored) {
        }
        return result;
    }

    private boolean isInfoMetaFile(Path path) {
        if (path == null || path.getFileName() == null) {
            return false;
        }
        String base = DlcDcFormatUtil.stripConfigExtension(path.getFileName().toString());
        return "version".equalsIgnoreCase(base);
    }

    public void ensureTooltipFile(Path infoDir, String dlcName, DlcType type, boolean updateExistingType) {
        if (dlcName == null || dlcName.isBlank()) {
            return;
        }
        try {
            Files.createDirectories(infoDir);
        } catch (IOException ignored) {
            return;
        }
        Path path = DlcDcFormatUtil.resolveConfigPath(infoDir, dlcName);
        if (path != null && Files.exists(path)) {
            updateTooltipFile(path, dlcName, type, updateExistingType);
            return;
        }
        Path existingByDlcName = findExistingTooltipByDlcName(infoDir, dlcName);
        if (existingByDlcName != null) {
            updateTooltipFile(existingByDlcName, dlcName, type, updateExistingType);
            return;
        }
        path = DlcDcFormatUtil.resolveConfigPath(infoDir, dlcName);
        DcObject obj = buildOrderedTooltipObject(
            null,
            dlcName,
            dlcName,
            buildDefaultDisplayName(dlcName),
            toTypeString(type),
            null,
            null,
            false,
            true,
            DcString.of(""),
            DcString.of(""),
            false,
            new DcObject()
        );
        writeTooltipObject(path, obj);
    }

    private Path findExistingTooltipByDlcName(Path infoDir, String dlcName) {
        if (infoDir == null || dlcName == null || dlcName.isBlank() || !Files.isDirectory(infoDir)) {
            return null;
        }
        try (var stream = Files.list(infoDir)) {
            return stream
                .filter(path -> path.getFileName() != null && DlcDcFormatUtil.isDcName(path.getFileName().toString()))
                .filter(path -> {
                    TooltipEntry entry = readEntry(path);
                    return entry != null && dlcName.equals(entry.dlcName);
                })
                .findFirst()
                .orElse(null);
        } catch (IOException ignored) {
            return null;
        }
    }

    private void updateTooltipFile(Path path, String dlcName, DlcType type, boolean updateExistingType) {
        DcObject obj = readTooltipObject(path);
        if (obj == null) {
            return;
        }
        DcObject displayName = localizedObjectFromAny(obj, "DisplayName");
        if (displayName.isEmpty()) {
            displayName = buildDefaultDisplayName(dlcName);
        }
        String identifier = getIdentifier(obj);
        if (identifier == null || identifier.isBlank()) {
            identifier = dlcName;
        }

        String typeValue = updateExistingType ? toTypeString(type) : getString(obj, "type");
        if (typeValue == null) {
            typeValue = toTypeString(type);
        }
        boolean hidden = getBoolean(obj, "hidden", false);
        boolean allowEnableByAll = getBoolean(obj, "AllowEnableByAll", true);
        DcValue dependencies = normalizeRelationElement(DlcDcConfigIO.getIgnoreCase(obj, "dependencies"));
        DcValue conflicts = normalizeRelationElement(DlcDcConfigIO.getIgnoreCase(obj, "conflicts"));
        boolean alarm = getBoolean(obj, "alarm", false);
        DcObject tip = localizedObjectFromAny(obj, "tip");
        String appliedTarget = getString(obj, "target");

        String redirectUrl = getString(obj, "RedirectUrl");
        obj = buildOrderedTooltipObject(obj, dlcName, identifier, displayName, typeValue, appliedTarget, redirectUrl,
            hidden, allowEnableByAll, dependencies, conflicts, alarm, tip);
        writeTooltipObject(path, obj);
    }

    private TooltipEntry readEntry(Path path) {
        DcObject obj = readTooltipObject(path);
        if (obj == null) {
            return null;
        }
        if (!isTooltipConfigObject(obj)) {
            return null;
        }
        TooltipEntry entry = new TooltipEntry();
        entry.dlcName = getFileName(obj);
        if (entry.dlcName == null || entry.dlcName.isBlank()) {
            entry.dlcName = path != null && path.getFileName() != null
                ? DlcDcFormatUtil.stripConfigExtension(path.getFileName().toString())
                : entry.dlcName;
        }
        if (entry.dlcName == null || entry.dlcName.isBlank()) {
            return null;
        }
        entry.dlcIdentifier = getIdentifier(obj);
        if (entry.dlcIdentifier == null || entry.dlcIdentifier.isBlank()) {
            entry.dlcIdentifier = entry.dlcName;
        }
        entry.hasTypeField = DlcDcConfigIO.hasIgnoreCase(obj, "type");
        entry.hidden = getBoolean(obj, "hidden", false);
        entry.allowEnableByAll = getBoolean(obj, "AllowEnableByAll", true);
        entry.dependencies = parseDependencyNames(DlcDcConfigIO.getIgnoreCase(obj, "dependencies"));
        entry.conflicts = parseDependencyNames(DlcDcConfigIO.getIgnoreCase(obj, "conflicts"));
        entry.alarm = getBoolean(obj, "alarm", false);
        entry.matchMode = DlcFileMatch.mode(getString(obj, "mode"));
        entry.fileNames = parseFileNames(DlcDcConfigIO.getIgnoreCase(obj, "fileNames"));
        if (entry.fileNames.isEmpty()) {
            entry.fileNames = parseFileNames(DlcDcConfigIO.getIgnoreCase(obj, "fileName"));
        }
        if (entry.fileNames.isEmpty()) {
            entry.fileNames = parseFileNames(DlcDcConfigIO.getIgnoreCase(obj, "files"));
        }
        entry.source = getString(obj, "source");
        entry.includes = parseStringList(DlcDcConfigIO.getIgnoreCase(obj, "include"));
        entry.remoteEntries = parseRemoteEntries(DlcDcConfigIO.getObjectIgnoreCase(obj, "remote"));
        entry.displayName = readLocalized(localizedObjectFromAny(obj, "DisplayName"));
        if (entry.displayName.isEmpty() && entry.dlcName != null) {
            entry.displayName = readLocalized(buildDefaultDisplayName(entry.dlcName));
        }
        entry.appliedTargetRaw = getString(obj, "target");
        entry.redirectUrl = getString(obj, "RedirectUrl");
        String type = getString(obj, "type");
        if (type != null) {
            DlcType parsed = parseTypeString(type);
            if (parsed != null) {
                entry.type = parsed;
                entry.typeValid = true;
                entry.configType = "config".equalsIgnoreCase(type.trim());
            }
        }
        DcObject tipObj = localizedObjectFromAny(obj, "tip");
        if (tipObj != null && !tipObj.isEmpty()) {
            Map<String, String> tips = new HashMap<>();
            for (Map.Entry<String, DcValue> e : tipObj.entrySet()) {
                if (e.getValue().isScalar()) {
                    String key = DlcDcConfigIO.normalizeLangKey(e.getKey());
                    if (key != null) {
                        tips.put(key, e.getValue().asString());
                    }
                }
            }
            entry.tip = tips;
        }
        entry.alarmTips = entry.alarm ? readLocalized(localizedObjectFromAny(obj, "Alarm")) : java.util.Map.of();
        return entry;
    }

    private boolean isTooltipConfigObject(DcObject obj) {
        if (obj == null) {
            return false;
        }
        return DlcDcConfigIO.hasIgnoreCase(obj, "source")
            || DlcDcConfigIO.hasIgnoreCase(obj, "identifier")
            || DlcDcConfigIO.hasIgnoreCase(obj, "DisplayName")
            || DlcDcConfigIO.hasIgnoreCase(obj, "tip")
            || DlcDcConfigIO.hasIgnoreCase(obj, "type")
            || DlcDcConfigIO.hasIgnoreCase(obj, "target")
            || DlcDcConfigIO.hasIgnoreCase(obj, "RedirectUrl")
            || DlcDcConfigIO.hasIgnoreCase(obj, "dependencies")
            || DlcDcConfigIO.hasIgnoreCase(obj, "conflicts")
            || DlcDcConfigIO.hasIgnoreCase(obj, "source")
            || DlcDcConfigIO.hasIgnoreCase(obj, "hidden")
            || DlcDcConfigIO.hasIgnoreCase(obj, "AllowEnableByAll")
            || DlcDcConfigIO.hasIgnoreCase(obj, "alarm")
            || DlcDcConfigIO.hasIgnoreCase(obj, "Alarm");
    }

    private DcObject readTooltipObject(Path path) {
        if (path == null || path.getFileName() == null) {
            return null;
        }
        return DlcDcConfigIO.read(path, DlcDcConfigIO.Layout.DLC_STRUCTURED);
    }

    private void writeTooltipObject(Path path, DcObject obj) {
        if (path == null) {
            return;
        }
        DlcDcConfigIO.write(path, obj, DlcDcConfigIO.Layout.DLC_STRUCTURED);
    }

    private String getString(DcObject obj, String key) {
        return DlcDcConfigIO.getStringIgnoreCase(obj, key);
    }

    private String getIdentifier(DcObject obj) {
        return getString(obj, "identifier");
    }

    private String getFileName(DcObject obj) {
        return getString(obj, "source");
    }

    private boolean getBoolean(DcObject obj, String key, boolean fallback) {
        return DlcDcConfigIO.getBooleanIgnoreCase(obj, key, fallback);
    }

    private boolean isValidDependencyElement(DcValue element) {
        if (element == null || element.isNull()) {
            return false;
        }
        return element.isScalar() || element.isArray() || element.isObject();
    }

    private boolean needsKeyMigration(DcObject obj) {
        if (obj == null) {
            return false;
        }
        return !DlcDcConfigIO.hasIgnoreCase(obj, "source") || !DlcDcConfigIO.hasIgnoreCase(obj, "identifier");
    }

    private boolean hasLegacyDownloadKeys(DcObject obj) {
        if (obj == null) {
            return false;
        }
        return DlcDcConfigIO.hasIgnoreCase(obj, "modrinth_projectid")
            || DlcDcConfigIO.hasIgnoreCase(obj, "modrinth_versionid")
            || DlcDcConfigIO.hasIgnoreCase(obj, "curseforge_projectid")
            || DlcDcConfigIO.hasIgnoreCase(obj, "curseforge_fileid")
            || DlcDcConfigIO.hasIgnoreCase(obj, "directUrl")
            || DlcDcConfigIO.hasIgnoreCase(obj, "priority");
    }

    private DcValue normalizeRelationElement(DcValue element) {
        if (element == null || element.isNull()) {
            return DcString.of("");
        }
        if (element.isScalar()) {
            return element.deepCopy();
        }
        if (element instanceof DcArray sourceArray) {
            DcArray array = new DcArray();
            for (DcValue child : sourceArray) {
                array.add(normalizeRelationElement(child));
            }
            return array;
        }
        DcObject obj = element.asObject();
        if (isIdentifierOnlyRelationObject(obj)) {
            DcObject normalized = new DcObject();
            String identifier = resolveRelationIdentifier(obj);
            normalized.put("identifier", identifier == null ? "" : identifier);
            return normalized;
        }
        DcObject normalized = new DcObject();
        for (Map.Entry<String, DcValue> entry : obj.entrySet()) {
            String key = entry.getKey();
            if (key == null) {
                continue;
            }
            String targetKey = key;
            if (isIdentifierAlias(key)) {
                targetKey = "identifier";
            }
            if (normalized.has(targetKey)) {
                continue;
            }
            normalized.put(targetKey, normalizeRelationElement(entry.getValue()));
        }
        return normalized;
    }

    private boolean isIdentifierOnlyRelationObject(DcObject obj) {
        if (obj == null || obj.isEmpty()) {
            return false;
        }
        boolean hasIdField = false;
        for (Map.Entry<String, DcValue> entry : obj.entrySet()) {
            String key = entry.getKey();
            if (key == null) {
                continue;
            }
            if (isIdentifierAlias(key)) {
                hasIdField = true;
                continue;
            }
            return false;
        }
        return hasIdField;
    }

    private String resolveRelationIdentifier(DcObject obj) {
        return getString(obj, "identifier");
    }

    private boolean isIdentifierAlias(String key) {
        return "identifier".equalsIgnoreCase(key);
    }

    private DcObject buildOrderedTooltipObject(DcObject source, String dlcName, String dlcIdentifier, DcObject displayName, String type,
        String appliedTarget, String redirectUrl,
        boolean hidden, boolean allowEnableByAll, DcValue dependencies, DcValue conflicts, boolean alarm, DcObject tip) {
        DcObject ordered = new DcObject();
        String sourceValue = getString(source, "source");
        ordered.put("source", sourceValue == null ? dlcName : sourceValue);
        ordered.put("identifier", dlcIdentifier == null ? dlcName : dlcIdentifier);
        DcObject normalizedDisplay = displayName;
        if (normalizedDisplay == null || normalizedDisplay.isEmpty()) {
            normalizedDisplay = buildDefaultDisplayName(dlcName);
        }
        ordered.put("DisplayName", normalizedDisplay);
        ordered.put("type", type);
        if (appliedTarget != null && !appliedTarget.isBlank()) {
            ordered.put("target", appliedTarget);
        }
        if (redirectUrl != null && !redirectUrl.isBlank()) {
            ordered.put("RedirectUrl", redirectUrl);
        }
        ordered.put("hidden", hidden);
        ordered.put("AllowEnableByAll", allowEnableByAll);
        ordered.put("dependencies", dependencies == null ? DcString.of("") : dependencies);
        ordered.put("conflicts", conflicts == null ? DcString.of("") : conflicts);
        ordered.put("alarm", alarm);
        ordered.put("tip", tip == null ? new DcObject() : tip);
        if (source != null) {
            for (Map.Entry<String, DcValue> entry : source.entrySet()) {
                String key = entry.getKey();
                if (key == null || ordered.has(key)) {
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
                ordered.put(key, entry.getValue());
            }
        }
        return ordered;
    }

    private DcObject buildDefaultDisplayName(String dlcName) {
        DcObject obj = new DcObject();
        if (dlcName != null) {
            obj.put("en_us", dlcName);
        }
        return obj;
    }

    private Map<String, String> readLocalized(DcObject obj) {
        Map<String, String> values = new HashMap<>();
        if (obj == null) {
            return values;
        }
        for (Map.Entry<String, DcValue> entry : obj.entrySet()) {
            if (entry.getValue().isScalar()) {
                String key = DlcDcConfigIO.normalizeLangKey(entry.getKey());
                if (key != null) {
                    values.put(key, entry.getValue().asString());
                }
            }
        }
        return values;
    }

    private DcObject sanitizeLocalized(DcObject obj) {
        DcObject result = new DcObject();
        if (obj == null) {
            return result;
        }
        for (Map.Entry<String, DcValue> entry : obj.entrySet()) {
            if (entry.getValue().isScalar()) {
                String key = DlcDcConfigIO.normalizeLangKey(entry.getKey());
                if (key != null) {
                    result.put(key, entry.getValue().asString());
                }
            }
        }
        return result;
    }

    private DcObject localizedObjectFromAny(DcObject obj, String key) {
        DcObject localized = sanitizeLocalized(DlcDcConfigIO.getObjectIgnoreCase(obj, key));
        if (!localized.isEmpty()) {
            return localized;
        }
        String single = DlcDcConfigIO.getStringIgnoreCase(obj, key);
        if (single != null && !single.isBlank()) {
            localized.put("en_us", single);
        }
        return localized;
    }

    private java.util.List<String> parseDependencyNames(DcValue element) {
        java.util.LinkedHashSet<String> result = new java.util.LinkedHashSet<>();
        collectDependencyNames(element, result);
        return new java.util.ArrayList<>(result);
    }

    private java.util.List<String> parseFileNames(DcValue element) {
        java.util.LinkedHashSet<String> result = new java.util.LinkedHashSet<>();
        collectFileNames(element, result);
        return new java.util.ArrayList<>(result);
    }

    private java.util.List<String> parseStringList(DcValue element) {
        java.util.LinkedHashSet<String> result = new java.util.LinkedHashSet<>();
        if (element == null || element.isNull()) return new java.util.ArrayList<>(result);
        if (element.isScalar()) {
            addStringListValue(result, element.asString());
        } else if (element instanceof DcArray array) {
            for (DcValue child : array) if (child.isScalar()) addStringListValue(result, child.asString());
        } else if (element instanceof DcObject obj) {
            for (Map.Entry<String, DcValue> entry : obj.entrySet()) {
                if (entry.getValue().isScalar()) {
                    String value = entry.getValue().asString();
                    addStringListValue(result, value.isBlank() ? entry.getKey() : value);
                }
                else if (entry.getValue().isNull()) result.add(entry.getKey().trim());
            }
        }
        return new java.util.ArrayList<>(result);
    }

    private void addStringListValue(java.util.Set<String> result, String value) {
        if (value == null) return;
        for (String part : value.split("[\\n\\r,]+")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) result.add(trimmed);
        }
    }

    private java.util.List<DcObject> parseRemoteEntries(DcObject remote) {
        java.util.List<DcObject> result = new java.util.ArrayList<>();
        if (remote == null) return result;
        for (Map.Entry<String, DcValue> entry : remote.entrySet()) {
            if (!(entry.getValue() instanceof DcObject obj)) continue;
            DcObject copy = obj.deepCopy();
            if (!copy.has("identifier")) copy.put("identifier", entry.getKey());
            result.add(copy);
        }
        return result;
    }

    private void collectFileNames(DcValue element, java.util.Set<String> result) {
        if (element == null || element.isNull()) {
            return;
        }
        if (element.isScalar()) {
            String raw = element.asString();
            for (String part : raw.split("[\\n\\r,]+")) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) {
                    result.add(trimmed.replace('\\', '/'));
                }
            }
            return;
        }
        if (element instanceof DcArray array) {
            for (DcValue child : array) {
                collectFileNames(child, result);
            }
            return;
        }
        if (element instanceof DcObject obj) {
            for (Map.Entry<String, DcValue> entry : obj.entrySet()) {
                collectFileNames(entry.getValue(), result);
            }
        }
    }

    private void collectDependencyNames(DcValue element, java.util.Set<String> result) {
        if (element == null || element.isNull()) {
            return;
        }
        if (element.isScalar()) {
            String raw = element.asString();
            for (String part : raw.split("[\\n\\r,]+")) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) {
                    result.add(trimmed);
                }
            }
            return;
        }
        if (element instanceof DcArray array) {
            for (DcValue child : array) {
                collectDependencyNames(child, result);
            }
            return;
        }
        if (element instanceof DcObject obj) {
            String name = getString(obj, "identifier");
            if (name != null && !name.isBlank()) {
                result.add(name.trim());
                collectDependencyNames(DlcDcConfigIO.getIgnoreCase(obj, "dependencies"), result);
                return;
            }
            for (Map.Entry<String, DcValue> entry : obj.entrySet()) {
                int before = result.size();
                collectDependencyNames(entry.getValue(), result);
                if (result.size() == before && entry.getValue() != null && entry.getValue().isObject()
                    && entry.getKey() != null && !entry.getKey().isBlank()) {
                    result.add(entry.getKey().trim());
                }
            }
        }
    }

    private static class TooltipEntry {
        String dlcName;
        String dlcIdentifier;
        Map<String, String> displayName = java.util.Map.of();
        Map<String, String> tip;
        java.util.List<String> dependencies = java.util.List.of();
        java.util.List<String> conflicts = java.util.List.of();
        DlcType type;
        boolean typeValid;
        boolean hasTypeField;
        boolean configType;
        boolean hidden = false;
        boolean allowEnableByAll = true;
        String appliedTargetRaw;
        String redirectUrl;
        java.util.List<String> fileNames = java.util.List.of();
        String source;
        boolean alarm;
        Map<String, String> alarmTips = java.util.Map.of();
        String matchMode = "hash";
        java.util.List<String> includes = java.util.List.of();
        java.util.List<DcObject> remoteEntries = java.util.List.of();
    }

    public static class TooltipData {
        private final String identifier;
        private final Map<String, String> tips;
        private final Map<String, String> displayName;
        private final DlcType type;
        private final boolean typeValid;
        private final boolean hasTypeField;
        private final boolean configType;
        private final boolean hidden;
        private final boolean allowEnableByAll;
        private final java.util.List<String> dependencies;
        private final java.util.List<String> conflicts;
        private final String appliedTargetRaw;
        private final String redirectUrl;
        private final java.util.List<String> fileNames;
        private final String source;
        private final boolean alarm;
        private Map<String, String> alarmTips = java.util.Map.of();
        private String matchMode = "hash";
        private java.util.List<String> includes = java.util.List.of();
        private java.util.List<DcObject> remoteEntries = java.util.List.of();
        public String getMatchMode() { return matchMode; }
        public void setMatchMode(String value) { matchMode = DlcFileMatch.mode(value); }

        public TooltipData(String identifier, Map<String, String> tips, Map<String, String> displayName, DlcType type, boolean typeValid, boolean hasTypeField, boolean configType,
            boolean hidden, boolean allowEnableByAll, java.util.List<String> dependencies, java.util.List<String> conflicts,
            String appliedTargetRaw, String redirectUrl, java.util.List<String> fileNames, boolean alarm) {
            this(identifier, tips, displayName, type, typeValid, hasTypeField, configType, hidden, allowEnableByAll,
                dependencies, conflicts, appliedTargetRaw, redirectUrl, fileNames, null, alarm);
        }

        public TooltipData(String identifier, Map<String, String> tips, Map<String, String> displayName, DlcType type, boolean typeValid, boolean hasTypeField, boolean configType,
            boolean hidden, boolean allowEnableByAll, java.util.List<String> dependencies, java.util.List<String> conflicts,
            String appliedTargetRaw, String redirectUrl, java.util.List<String> fileNames, String source, boolean alarm) {
            this.identifier = identifier;
            this.tips = tips == null ? Map.of() : tips;
            this.displayName = displayName == null ? Map.of() : displayName;
            this.type = type;
            this.typeValid = typeValid;
            this.hasTypeField = hasTypeField;
            this.configType = configType;
            this.hidden = hidden;
            this.allowEnableByAll = allowEnableByAll;
            this.dependencies = dependencies == null ? java.util.List.of() : dependencies;
            this.conflicts = conflicts == null ? java.util.List.of() : conflicts;
            this.appliedTargetRaw = appliedTargetRaw;
            this.redirectUrl = redirectUrl;
            this.fileNames = fileNames == null ? java.util.List.of() : fileNames;
            this.source = source;
            this.alarm = alarm;
        }

        public Map<String, String> getTips() {
            return tips;
        }

        public String getIdentifier() {
            return identifier;
        }

        public Map<String, String> getDisplayName() {
            return displayName;
        }

        public DlcType getType() {
            return type;
        }

        public boolean isTypeValid() {
            return typeValid;
        }

        public boolean hasTypeField() {
            return hasTypeField;
        }

        public boolean isConfigType() {
            return configType;
        }

        public boolean isHidden() {
            return hidden;
        }

        public boolean AllowEnableByAll() {
            return allowEnableByAll;
        }

        public java.util.List<String> getDependencies() {
            return dependencies;
        }

        public java.util.List<String> getConflicts() {
            return conflicts;
        }

        public String getAppliedTargetRaw() {
            return appliedTargetRaw;
        }

        public String getRedirectUrl() {
            return redirectUrl;
        }

        public java.util.List<String> getFileNames() {
            return fileNames;
        }

        public String getSource() {
            return source;
        }

        public boolean isAlarm() {
            return alarm;
        }

        public Map<String, String> getAlarmTips() {
            return alarmTips;
        }

        public void setAlarmTips(Map<String, String> values) {
            alarmTips = values == null ? java.util.Map.of() : values;
        }

        public java.util.List<String> getIncludes() { return includes; }
        public void setIncludes(java.util.List<String> values) { includes = values == null ? java.util.List.of() : values; }
        public java.util.List<DcObject> getRemoteEntries() { return remoteEntries; }
        public void setRemoteEntries(java.util.List<DcObject> values) { remoteEntries = values == null ? java.util.List.of() : values; }
    }

    public static DlcType parseTypeString(String raw) {
        if (raw == null) {
            return null;
        }
        return TYPE_MAP.get(raw.toLowerCase());
    }

    public static String toTypeString(DlcType type) {
        if (type == null) {
            return "others";
        }
        return switch (type) {
            case MOD -> "mod";
            case RESOURCE_PACK -> "resourcepack";
            case DATA_PACK -> "datapack";
            case TACZ_PACK -> "gunpack";
            case DLC_PACK -> "dlcpack";
            case COLLECTION -> "collection";
            case UNKNOWN -> "others";
        };
    }

    public static DlcType parseType(String raw) {
        return parseTypeString(raw);
    }
}
