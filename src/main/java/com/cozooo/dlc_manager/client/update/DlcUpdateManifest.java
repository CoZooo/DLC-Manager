package com.cozooo.dlc_manager.client.update;

import com.cozooo.dclanguage.DcArray;
import com.cozooo.dclanguage.DcBoolean;
import com.cozooo.dclanguage.DcNull;
import com.cozooo.dclanguage.DcNumber;
import com.cozooo.dclanguage.DcObject;
import com.cozooo.dclanguage.DcValue;
import com.cozooo.dlc_manager.core.DlcDcConfigIO;
import com.cozooo.dlc_manager.core.DlcDcFormatUtil;
import com.cozooo.dlc_manager.core.DlcDcJsonBridge;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.stream.JsonReader;
import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class DlcUpdateManifest {
    private static final Gson GSON = new GsonBuilder().create();
    private static final Pattern LAST_JSON_PAIR = Pattern.compile("\".*?\"\\s*:\\s*\".*?\"");

    private final List<String> unknownParameters = new ArrayList<>();
    private VersionInfo version;
    private FileOps fileOps;
    private boolean hidden;
    private boolean updateDLCM;
    private String updateDLCMVersion;
    private Map<String, String> changelog = new java.util.LinkedHashMap<>();
    private UpdateOps updateOps = new UpdateOps();

    public static DlcUpdateManifest load(Path updateJson) {
        if (updateJson == null || !Files.exists(updateJson)) {
            return null;
        }
        String fileName = updateJson.getFileName() == null ? null : updateJson.getFileName().toString();
        if (DlcDcFormatUtil.isDcName(fileName)) {
            return fromDcObject(DlcUpdateDcParser.parse(updateJson));
        }
        JsonObject obj;
        try (Reader reader = Files.newBufferedReader(updateJson)) {
            JsonReader jsonReader = new JsonReader(reader);
            jsonReader.setLenient(true);
            obj = GSON.fromJson(jsonReader, JsonObject.class);
        } catch (IOException ignored) {
            return null;
        }
        return fromDcObject(DlcDcJsonBridge.fromGsonObject(obj));
    }

    public static DlcUpdateManifest fromDcObject(DcObject obj) {
        if (obj == null) {
            return null;
        }
        DlcUpdateManifest manifest = new DlcUpdateManifest();
        DlcDcConfigIO.canonicalizeAliases(obj);
        obj = DlcUpdateCompatibility.knownFields(obj, manifest.unknownParameters);
        manifest.version = parseVersion(DlcDcConfigIO.getObjectIgnoreCase(obj, "version"));
        manifest.hidden = getBoolean(obj, "hidden", false);
        UpdateDLCMConfig updateDLCMConfig = parseUpdateDLCM(DlcDcConfigIO.getIgnoreCase(obj, "UpdateDLCM"));
        manifest.updateDLCM = updateDLCMConfig.enabled;
        manifest.updateDLCMVersion = updateDLCMConfig.version;
        DcObject fileObj = DlcDcConfigIO.getObjectIgnoreCase(obj, "file");
        manifest.fileOps = parseFileOps(fileObj);
        manifest.updateOps = parseUpdateOps(DlcDcConfigIO.getIgnoreCase(obj, "update"));
        manifest.changelog = parseChangelog(DlcDcConfigIO.getIgnoreCase(obj, "changelog"));
        if ((manifest.changelog == null || manifest.changelog.isEmpty()) && fileObj != null && DlcDcConfigIO.hasIgnoreCase(fileObj, "changelog")) {
            manifest.changelog = parseChangelog(DlcDcConfigIO.getIgnoreCase(fileObj, "changelog"));
        }
        return manifest;
    }

    public List<String> getUnknownParameters() { return List.copyOf(unknownParameters); }

    public VersionInfo getVersion() {
        return version;
    }

    public FileOps getFileOps() {
        return fileOps;
    }

    public boolean isHidden() {
        return hidden;
    }

    public boolean isUpdateDLCM() {
        return updateDLCM;
    }

    public String getUpdateDLCMVersion() {
        return updateDLCMVersion;
    }

    public Map<String, String> getChangelog() {
        return changelog == null ? Map.of() : changelog;
    }

    public UpdateOps getUpdateOps() {
        return updateOps;
    }

    public String resolveChangelog(String lang) {
        if (changelog == null || changelog.isEmpty()) {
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

    private static VersionInfo parseVersion(DcObject obj) {
        VersionInfo info = new VersionInfo();
        if (obj == null) {
            return info;
        }
        info.platform = normalizePlatform(getString(obj, "platform"));
        info.base = firstNonBlank(getString(obj, "version"), getString(obj, "base"));
        info.baseNew = firstNonBlank(getString(obj, "version_new"), getString(obj, "base_new"));
        String dlc = getString(obj, "dlc");
        if (dlc == null || dlc.isBlank()) {
            dlc = getString(obj, "dlc_old");
        }
        info.dlcOld = dlc;
        info.dlcNew = getString(obj, "dlc_new");
        return info;
    }

    private static String firstNonBlank(String primary, String fallback) {
        return primary == null || primary.isBlank() ? fallback : primary;
    }

    private static Map<String, String> parseChangelog(DcValue element) {
        Map<String, String> values = new java.util.LinkedHashMap<>();
        if (element == null || element.isNull()) {
            return values;
        }
        if (element.isScalar()) {
            String raw = element.asString();
            if (raw != null && !raw.isBlank()) {
                values.put("en_us", raw);
            }
            return values;
        }
        if (element instanceof DcObject obj) {
            for (var entry : obj.entrySet()) {
                if (entry.getValue() != null && entry.getValue().isScalar()) {
                    String raw = entry.getValue().asString();
                    if (raw != null && !raw.isBlank()) {
                        values.put(DlcDcConfigIO.normalizeLangKey(entry.getKey()), raw);
                    }
                }
            }
        }
        return values;
    }

    private static UpdateDLCMConfig parseUpdateDLCM(DcValue element) {
        UpdateDLCMConfig config = new UpdateDLCMConfig();
        if (element == null || element.isNull() || !element.isScalar()) {
            return config;
        }
        if (element instanceof DcBoolean boolVal) {
            config.enabled = boolVal.value();
            return config;
        }
        String raw = element.asString();
        if (raw == null) {
            return config;
        }
        String value = raw.trim();
        if (value.isBlank() || "false".equalsIgnoreCase(value)) {
            return config;
        }
        if ("true".equalsIgnoreCase(value)) {
            config.enabled = true;
            return config;
        }
        config.enabled = true;
        config.version = value;
        return config;
    }

    private static FileOps parseFileOps(DcObject obj) {
        FileOps ops = new FileOps();
        if (obj == null) {
            return ops;
        }
        if (DlcDcConfigIO.hasIgnoreCase(obj, "del")) {
            DcValue deletes = DlcDcConfigIO.getIgnoreCase(obj, "del");
            if (deletes instanceof DcObject delObj) {
                for (var entry : delObj.entrySet()) {
                    ops.del.add(entry.getKey());
                    if (entry.getValue() instanceof DcObject childObj) {
                        String hash = DlcDcConfigIO.getStringIgnoreCase(childObj, "hash");
                        if (hash != null) ops.deleteHashes.put(entry.getKey(), hash);
                    }
                }
            } else {
                ops.del.addAll(readStringArray(deletes));
            }
        }
        if (DlcDcConfigIO.hasIgnoreCase(obj, "add")) {
            DcValue addEl = DlcDcConfigIO.getIgnoreCase(obj, "add");
            if (addEl instanceof DcObject addObj) {
                for (var entry : addObj.entrySet()) {
                    String key = entry.getKey();
                    if (key == null || key.isBlank()) {
                        continue;
                    }
                    AddEntry addEntry = parseAddEntry(key, entry.getValue());
                    if (addEntry != null) {
                        ops.add.put(key, addEntry);
                    }
                }
            }
        }
        if (DlcDcConfigIO.hasIgnoreCase(obj, "move")) {
            DcValue moveEl = DlcDcConfigIO.getIgnoreCase(obj, "move");
            if (moveEl instanceof DcObject moveObj) {
                for (var entry : moveObj.entrySet()) {
                    String from = entry.getKey();
                    if (from == null || from.isBlank()) {
                        continue;
                    }
                    DcValue value = entry.getValue();
                    if (value == null || !value.isScalar()) {
                        continue;
                    }
                    String to = value.asString();
                    if (to == null || to.isBlank()) {
                        continue;
                    }
                    ops.move.put(from, to);
                }
            }
        }
        if (DlcDcConfigIO.hasIgnoreCase(obj, "modify")) {
            DcValue modEl = DlcDcConfigIO.getIgnoreCase(obj, "modify");
            if (modEl instanceof DcObject modObj) {
                for (var entry : modObj.entrySet()) {
                    DcValue value = entry.getValue();
                    if (value instanceof DcArray array) {
                        for (DcValue child : array) {
                            ModifyEntry mod = parseModifyEntry(entry.getKey(), child);
                            if (mod != null) {
                                ops.modify.add(mod);
                            }
                        }
                    } else {
                        ModifyEntry mod = parseModifyEntry(entry.getKey(), value);
                        if (mod != null) {
                            ops.modify.add(mod);
                        }
                    }
                }
            } else if (modEl instanceof DcArray array) {
                for (DcValue element : array) {
                    if (!(element instanceof DcObject modObj)) {
                        continue;
                    }
                    String path = getString(modObj, "path");
                    if (path == null || path.isBlank()) {
                        continue;
                    }
                    ModifyEntry mod = parseModifyEntry(path, modObj);
                    if (mod != null) {
                        ops.modify.add(mod);
                    }
                }
            }
        }
        return ops;
    }

    private static UpdateOps parseUpdateOps(DcValue element) {
        UpdateOps ops = new UpdateOps();
        if (!(element instanceof DcObject obj)) {
            return ops;
        }
        DcObject infoObj = DlcDcConfigIO.getObjectIgnoreCase(obj, "info");
        if (infoObj != null) {
            for (var entry : infoObj.entrySet()) {
                String key = entry.getKey();
                if (key == null || key.isBlank()) {
                    continue;
                }
                UpdateEntry updateEntry = parseUpdateEntry(entry.getValue());
                if (updateEntry != null) {
                    ops.info.put(key, updateEntry);
                }
            }
        }
        DcObject remoteObj = DlcDcConfigIO.getObjectIgnoreCase(obj, "remote");
        if (remoteObj != null) {
            for (var entry : remoteObj.entrySet()) {
                String key = entry.getKey();
                if (key == null || key.isBlank()) {
                    continue;
                }
                UpdateEntry updateEntry = parseUpdateEntry(entry.getValue());
                if (updateEntry != null) {
                    ops.remote.put(key, updateEntry);
                }
            }
        }
        DcObject requiredObj = DlcDcConfigIO.getObjectIgnoreCase(obj, "required");
        if (requiredObj != null) {
            for (var entry : requiredObj.entrySet()) {
                String key = entry.getKey();
                if (key == null || key.isBlank()) {
                    continue;
                }
                UpdateEntry updateEntry = parseUpdateEntry(entry.getValue());
                if (updateEntry != null) {
                    ops.required.put(key, updateEntry);
                }
            }
        }
        DcObject presetObj = DlcDcConfigIO.getObjectIgnoreCase(obj, "preset");
        if (presetObj != null) {
            for (var entry : presetObj.entrySet()) {
                String key = entry.getKey();
                if (key == null || key.isBlank()) {
                    continue;
                }
                UpdateEntry updateEntry = parseUpdateEntry(entry.getValue());
                if (updateEntry != null) {
                    ops.preset.put(key, updateEntry);
                }
            }
        }
        return ops;
    }

    private static UpdateEntry parseUpdateEntry(DcValue element) {
        if (!(element instanceof DcObject obj)) {
            return null;
        }
        String curseforge = getString(obj, "curseforge");
        String modrinth = getString(obj, "modrinth");
        DcValue directUrl = DlcDcConfigIO.getIgnoreCase(obj, "directUrl");
        Map<String, DcValue> extraFields = new LinkedHashMap<>();
        for (Map.Entry<String, DcValue> entry : obj.entrySet()) {
            String key = entry.getKey();
            if (key == null || key.isBlank()) {
                continue;
            }
            if ("curseforge".equalsIgnoreCase(key)
                || "modrinth".equalsIgnoreCase(key)
                || "directUrl".equalsIgnoreCase(key)) {
                continue;
            }
            flattenUpdateField(key, entry.getValue(), extraFields);
        }
        if (directUrl != null && !extraFields.containsKey("download.directUrl")) {
            extraFields.put("download.directUrl", directUrl.deepCopy());
        }
        if ((curseforge == null || curseforge.isBlank())
            && (modrinth == null || modrinth.isBlank())
            && extraFields.isEmpty()) {
            return null;
        }
        UpdateEntry entry = new UpdateEntry();
        entry.curseforge = curseforge;
        entry.modrinth = modrinth;
        entry.fields.putAll(extraFields);
        return entry;
    }

    private static void flattenUpdateField(String key, DcValue value, Map<String, DcValue> out) {
        if (key == null || key.isBlank() || out == null) {
            return;
        }
        if (value == null || value.isNull()) {
            out.putIfAbsent(key, DcNull.INSTANCE);
            return;
        }
        if (!(value instanceof DcObject obj)) {
            out.putIfAbsent(key, value.deepCopy());
            return;
        }
        if (obj.isEmpty()) {
            out.putIfAbsent(key, new DcObject());
            return;
        }
        for (Map.Entry<String, DcValue> child : obj.entrySet()) {
            String childKey = child.getKey();
            if (childKey == null || childKey.isBlank()) {
                continue;
            }
            flattenUpdateField(key + "." + childKey, child.getValue(), out);
        }
    }

    private static AddEntry parseAddEntry(String key, DcValue element) {
        if (!(element instanceof DcObject obj)) {
            return null;
        }
        AddEntry entry = new AddEntry();
        entry.sourcePath = key;
        entry.appliedTarget = getString(obj, "target");
        entry.overrideMode = parseOverride(DlcDcConfigIO.getIgnoreCase(obj, "override"));
        entry.sourceIsDir = key != null && key.endsWith("/");
        return entry;
    }

    private static ModifyEntry parseModifyEntry(String path, DcValue element) {
        if (path == null || path.isBlank() || !(element instanceof DcObject obj)) {
            return null;
        }
        String find = getString(obj, "find");
        String replace = getString(obj, "replace");
        if (find == null || replace == null) {
            return null;
        }
        ModifyEntry entry = new ModifyEntry();
        entry.targetPath = path;
        entry.find = find;
        entry.replace = replace;
        entry.which = parseWhich(DlcDcConfigIO.getIgnoreCase(obj, "which"));
        entry.normalizedFind = normalizeFind(find);
        return entry;
    }

    private static String normalizeFind(String find) {
        if (find == null) {
            return null;
        }
        Matcher matcher = LAST_JSON_PAIR.matcher(find);
        String last = null;
        while (matcher.find()) {
            last = matcher.group();
        }
        if (last != null && !last.isBlank()) {
            return last.trim();
        }
        return find.trim();
    }

    private static OverrideMode parseOverride(DcValue element) {
        if (element == null || element.isNull() || !element.isScalar()) {
            return OverrideMode.TRUE;
        }
        if (element instanceof DcBoolean boolVal) {
            return boolVal.value() ? OverrideMode.TRUE : OverrideMode.FALSE;
        }
        String raw = element.asString();
        if (raw == null) {
            return OverrideMode.TRUE;
        }
        String value = raw.trim().toLowerCase(Locale.ROOT);
        return switch (value) {
            case "all" -> OverrideMode.ALL;
            case "none" -> OverrideMode.NONE;
            case "false" -> OverrideMode.FALSE;
            default -> OverrideMode.TRUE;
        };
    }

    private static WhichSpec parseWhich(DcValue element) {
        if (element == null || element.isNull()) {
            return WhichSpec.all();
        }
        if (element.isScalar()) {
            if (element instanceof DcNumber numberVal) {
                int value = numberVal.asInt();
                return value == -1 ? WhichSpec.last() : WhichSpec.indexes(List.of(value));
            }
            String raw = element.asString();
            if (raw == null) {
                return WhichSpec.all();
            }
            return parseWhichString(raw);
        }
        if (element instanceof DcArray array) {
            List<Integer> indexes = new ArrayList<>();
            boolean last = false;
            for (DcValue child : array) {
                if (child == null || !child.isScalar()) {
                    continue;
                }
                if (child instanceof DcNumber numberVal) {
                    int value = numberVal.asInt();
                    if (value == -1) {
                        last = true;
                    } else {
                        indexes.add(value);
                    }
                } else {
                    WhichSpec spec = parseWhichString(child.asString());
                    if (spec.all) {
                        return WhichSpec.all();
                    }
                    if (spec.last) {
                        last = true;
                    }
                    indexes.addAll(spec.indexes);
                }
            }
            if (last) {
                return WhichSpec.last();
            }
            if (indexes.isEmpty()) {
                return WhichSpec.all();
            }
            return WhichSpec.indexes(indexes);
        }
        return WhichSpec.all();
    }

    private static WhichSpec parseWhichString(String raw) {
        if (raw == null) {
            return WhichSpec.all();
        }
        String value = raw.trim().toLowerCase(Locale.ROOT);
        if (value.isBlank() || "all".equals(value)) {
            return WhichSpec.all();
        }
        if ("-1".equals(value) || "last".equals(value)) {
            return WhichSpec.last();
        }
        List<Integer> indexes = new ArrayList<>();
        for (String part : value.split(",")) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            try {
                int num = Integer.parseInt(trimmed);
                if (num == -1) {
                    return WhichSpec.last();
                }
                indexes.add(num);
            } catch (NumberFormatException ignored) {
            }
        }
        if (indexes.isEmpty()) {
            return WhichSpec.all();
        }
        return WhichSpec.indexes(indexes);
    }

    private static List<String> readStringArray(DcValue element) {
        List<String> values = new ArrayList<>();
        if (element == null || element.isNull()) {
            return values;
        }
        if (element.isScalar()) {
            values.add(element.asString());
            return values;
        }
        if (element instanceof DcArray array) {
            for (DcValue child : array) {
                if (child == null || child.isNull()) {
                    continue;
                }
                if (child.isScalar()) {
                    values.add(child.asString());
                }
            }
        }
        return values;
    }

    private static String getString(DcObject obj, String key) {
        return DlcDcConfigIO.getStringIgnoreCase(obj, key);
    }

    private static boolean getBoolean(DcObject obj, String key, boolean fallback) {
        return DlcDcConfigIO.getBooleanIgnoreCase(obj, key, fallback);
    }

    private static final class UpdateDLCMConfig {
        private boolean enabled;
        private String version;
    }

    private static String normalizePlatform(String value) {
        if (value == null) {
            return "universal";
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        if ("client".equals(normalized) || "server".equals(normalized) || "universal".equals(normalized)) {
            return normalized;
        }
        return "universal";
    }

    public static class VersionInfo {
        private String platform = "universal";
        private String base;
        private String baseNew;
        private String dlcOld;
        private String dlcNew;

        public String getPlatform() {
            return platform == null || platform.isBlank() ? "universal" : platform;
        }

        public String getBase() {
            return base;
        }

        public String getVersion() {
            return base;
        }

        public String getBaseNew() {
            return baseNew;
        }

        public String getVersionNew() {
            return baseNew;
        }

        public String getDlcOld() {
            return dlcOld;
        }

        public String getDlcNew() {
            return dlcNew;
        }
    }

    public static class FileOps {
        private final List<String> del = new ArrayList<>();
        private final Map<String, String> deleteHashes = new LinkedHashMap<>();
        private final Map<String, AddEntry> add = new LinkedHashMap<>();
        private final Map<String, String> move = new LinkedHashMap<>();
        private final List<ModifyEntry> modify = new ArrayList<>();

        public List<String> getDel() {
            return del;
        }

        public Map<String, String> getDeleteHashes() {
            return deleteHashes;
        }

        public Map<String, AddEntry> getAdd() {
            return add;
        }

        public Map<String, String> getMove() {
            return move;
        }

        public List<ModifyEntry> getModify() {
            return modify;
        }
    }

    public static class UpdateOps {
        private final Map<String, UpdateEntry> info = new LinkedHashMap<>();
        private final Map<String, UpdateEntry> remote = new LinkedHashMap<>();
        private final Map<String, UpdateEntry> required = new LinkedHashMap<>();
        private final Map<String, UpdateEntry> preset = new LinkedHashMap<>();

        public Map<String, UpdateEntry> getInfo() {
            return info;
        }

        public Map<String, UpdateEntry> getRemote() {
            return remote;
        }

        public Map<String, UpdateEntry> getRequired() {
            return required;
        }

        public Map<String, UpdateEntry> getPreset() {
            return preset;
        }
    }

    public static class UpdateEntry {
        private String curseforge;
        private String modrinth;
        private final Map<String, DcValue> fields = new LinkedHashMap<>();

        public String getCurseforge() {
            return curseforge;
        }

        public String getModrinth() {
            return modrinth;
        }

        public Map<String, DcValue> getFields() {
            return fields;
        }
    }

    public static class AddEntry {
        private String sourcePath;
        private String appliedTarget;
        private OverrideMode overrideMode = OverrideMode.TRUE;
        private boolean sourceIsDir;

        public String getSourcePath() {
            return sourcePath;
        }

        public String getAppliedTarget() {
            return appliedTarget;
        }

        public OverrideMode getOverrideMode() {
            return overrideMode;
        }

        public boolean isSourceDir() {
            return sourceIsDir;
        }
    }

    public static class ModifyEntry {
        private String targetPath;
        private String find;
        private String normalizedFind;
        private String replace;
        private WhichSpec which = WhichSpec.all();

        public String getTargetPath() {
            return targetPath;
        }

        public String getFind() {
            return find;
        }

        public String getNormalizedFind() {
            return normalizedFind;
        }

        public String getReplace() {
            return replace;
        }

        public WhichSpec getWhich() {
            return which;
        }
    }

    public enum OverrideMode {
        TRUE,
        FALSE,
        ALL,
        NONE
    }

    public static class WhichSpec {
        private final boolean all;
        private final boolean last;
        private final List<Integer> indexes;

        private WhichSpec(boolean all, boolean last, List<Integer> indexes) {
            this.all = all;
            this.last = last;
            this.indexes = indexes == null ? List.of() : indexes;
        }

        public static WhichSpec all() {
            return new WhichSpec(true, false, List.of());
        }

        public static WhichSpec last() {
            return new WhichSpec(false, true, List.of());
        }

        public static WhichSpec indexes(List<Integer> indexes) {
            return new WhichSpec(false, false, indexes);
        }

        public boolean isAll() {
            return all;
        }

        public boolean isLast() {
            return last;
        }

        public List<Integer> getIndexes() {
            return indexes;
        }
    }
}
