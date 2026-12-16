package com.cozooo.dlc_manager.client.required;

import com.cozooo.dclanguage.DcArray;
import com.cozooo.dclanguage.DcBoolean;
import com.cozooo.dclanguage.DcObject;
import com.cozooo.dclanguage.DcString;
import com.cozooo.dclanguage.DcValue;
import com.cozooo.dlc_manager.client.download.DlcDownloadCandidate;
import com.cozooo.dlc_manager.core.DlcDcFormatUtil;
import com.cozooo.dlc_manager.core.DlcDcConfigIO;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class DlcRequiredLoader {
    private DlcRequiredLoader() {
    }

    public static List<DlcRequiredEntry> load(Path dlcRoot) {
        List<DlcRequiredEntry> entries = new ArrayList<>();
        if (dlcRoot == null) {
            return entries;
        }
        Path requiredDir = dlcRoot.resolve("required");
        if (!Files.exists(requiredDir)) {
            return entries;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(requiredDir)) {
            for (Path path : stream) {
                if (path.getFileName() == null) {
                    continue;
                }
                String fileName = path.getFileName().toString();
                if (!DlcDcFormatUtil.isDcName(fileName)) {
                    continue;
                }
                if (isNoticeConfig(fileName)) {
                    continue;
                }
                DlcRequiredEntry entry = readEntry(path, requiredDir);
                if (entry != null) {
                    entries.add(entry);
                }
            }
        } catch (IOException ignored) {
        }
        return entries;
    }

    public static DlcRequiredEntry loadSingle(Path configPath, Path dlcRoot) {
        if (configPath == null || dlcRoot == null) {
            return null;
        }
        Path requiredDir = dlcRoot.resolve("required");
        if (!Files.isDirectory(requiredDir)) {
            return null;
        }
        configPath = resolveExistingConfigPath(configPath);
        if (!Files.exists(configPath)) {
            return null;
        }
        return readEntry(configPath, requiredDir);
    }

    private static DlcRequiredEntry readEntry(Path path, Path requiredDir) {
        if (path == null) {
            return null;
        }
        DcObject obj = readConfigObject(path);
        if (obj == null) {
            return null;
        }
        NormalizedRequired normalized = normalizeRequiredObject(obj, requiredDir, path, null);
        if (normalized == null) {
            return null;
        }
        return normalized.entry;
    }

    private static DcObject readConfigObject(Path path) {
        if (path == null || path.getFileName() == null) {
            return null;
        }
        if (DlcDcFormatUtil.isDcName(path.getFileName().toString())) {
            return DlcDcFormatUtil.read(path);
        }
        return null;
    }

    private static Path resolveExistingConfigPath(Path configPath) {
        if (configPath == null || configPath.getFileName() == null) {
            return configPath;
        }
        if (Files.exists(configPath)) {
            return configPath;
        }
        String name = configPath.getFileName().toString();
        String base = DlcDcFormatUtil.stripConfigExtension(name);
        Path parent = configPath.getParent();
        if (parent == null) {
            return configPath;
        }
        Path dc = parent.resolve(base + DlcDcFormatUtil.DC_EXTENSION);
        if (Files.exists(dc)) {
            return dc;
        }
        return configPath;
    }

    private static boolean isNoticeConfig(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return false;
        }
        return "notice".equalsIgnoreCase(DlcDcFormatUtil.stripConfigExtension(fileName));
    }

    public static DlcRequiredEntry fromDcObject(DcObject obj, Path requiredDir, Path configPath, String defaultIdentifier) {
        if (obj == null) {
            return null;
        }
        DlcRequiredEntry entry = new DlcRequiredEntry(configPath, requiredDir);
        entry.setMatchMode(getString(obj, "mode"));
        if (defaultIdentifier != null && !defaultIdentifier.isBlank()) {
            entry.setIdentifier(defaultIdentifier);
        }
        String identifier = getString(obj, "identifier");
        if (identifier != null && !identifier.isBlank()) {
            entry.setIdentifier(identifier);
        }
        String fileName = getString(obj, "source");
        if (fileName != null && !fileName.isBlank()) {
            entry.setRequiredFileName(fileName);
        }
        List<String> directUrls = getDirectUrls(obj);
        if (!directUrls.isEmpty()) {
            entry.setDirectUrls(directUrls);
        } else {
            String directUrl = getString(obj, "directUrl");
            if (directUrl != null && !directUrl.isBlank()) {
                entry.setDirectUrl(directUrl);
            }
        }
        String modrinthProjectId = getString(obj, "modrinth_projectid");
        if (modrinthProjectId != null && !modrinthProjectId.isBlank()) {
            entry.setModrinthProjectId(modrinthProjectId);
        }
        String modrinthVersionId = getString(obj, "modrinth_versionid");
        if (modrinthVersionId != null && !modrinthVersionId.isBlank()) {
            entry.setModrinthVersionId(modrinthVersionId);
        }
        String curseProjectId = getString(obj, "curseforge_projectid");
        if (curseProjectId != null && !curseProjectId.isBlank()) {
            entry.setCurseforgeProjectId(curseProjectId);
        }
        String curseFileId = getString(obj, "curseforge_fileid");
        if (curseFileId != null && !curseFileId.isBlank()) {
            entry.setCurseforgeFileId(curseFileId);
        }
        String priority = DlcDownloadCandidate.readPriority(obj);
        if (priority != null && !priority.isBlank()) {
            entry.setDownloadPriority(priority);
        }
        String applied = null;
        applied = getString(obj, "target");
        entry.setAppliedTargetRaw(applied == null ? "" : applied);
        DcValue unzip = DlcDcConfigIO.getIgnoreCase(obj, "unzip");
        entry.setUnzip(unzip instanceof DcBoolean boolVal && boolVal.value());
        DcValue depsElement = DlcDcConfigIO.getIgnoreCase(obj, "dependencies");
        if (depsElement != null) {
            parseDependencies(depsElement, entry, requiredDir);
        }
        return entry;
    }

    private static void parseDependencies(DcValue element, DlcRequiredEntry entry, Path requiredDir) {
        if (element == null || element.isNull() || entry == null) {
            return;
        }
        if (element.isScalar()) {
            String raw = element.asString();
            if (raw != null) {
                for (String part : raw.split(",")) {
                    String id = part == null ? "" : part.trim();
                    if (!id.isBlank()) {
                        entry.addDependency(new DlcRequiredDependency(id, null));
                    }
                }
            }
            return;
        }
        if (element instanceof DcArray array) {
            for (DcValue value : array) {
                parseDependencyValue(null, value, entry, requiredDir);
            }
            return;
        }
        if (element instanceof DcObject obj) {
            for (var e : obj.entrySet()) {
                parseDependencyValue(e.getKey(), e.getValue(), entry, requiredDir);
            }
        }
    }

    private static void parseDependencyValue(String key, DcValue value, DlcRequiredEntry owner, Path requiredDir) {
        if (value == null || value.isNull() || owner == null) {
            return;
        }
        if (value.isScalar()) {
            String raw = value.asString();
            if ((raw == null || raw.isBlank()) && key != null) {
                raw = key;
            }
            if (raw != null) {
                for (String part : raw.split(",")) {
                    String id = part == null ? "" : part.trim();
                    if (!id.isBlank()) {
                        owner.addDependency(new DlcRequiredDependency(id, null));
                    }
                }
            }
            return;
        }
        if (!(value instanceof DcObject obj)) {
            return;
        }
        String identifier = key;
        String resolved = getString(obj, "identifier");
        if (resolved != null && !resolved.isBlank()) {
            identifier = resolved;
        }
        DlcRequiredEntry depEntry = fromDcObject(obj, requiredDir, null, identifier);
        String depId = depEntry == null ? null : depEntry.getIdentifier();
        if (depId == null || depId.isBlank()) {
            depId = identifier;
        }
        owner.addDependency(new DlcRequiredDependency(depId, depEntry));
    }

    private static List<String> getDirectUrls(DcObject obj) {
        if (obj == null) {
            return List.of();
        }
        DcValue element = DlcDcConfigIO.getIgnoreCase(obj, "directUrl");
        if (element == null) {
            return List.of();
        }
        List<String> urls = new ArrayList<>();
        if (element.isScalar()) {
            String url = element.asString();
            if (url != null && !url.isBlank()) {
                urls.add(url.trim());
            }
            return urls;
        }
        if (element instanceof DcArray array) {
            for (DcValue item : array) {
                if (item != null && item.isScalar()) {
                    String url = item.asString();
                    if (url != null && !url.isBlank()) {
                        urls.add(url.trim());
                    }
                }
            }
        }
        return urls;
    }

    private static NormalizedRequired normalizeRequiredObject(DcObject obj, Path requiredDir, Path configPath, String defaultIdentifier) {
        if (obj == null) {
            return null;
        }
        DlcRequiredEntry entry = fromDcObject(obj, requiredDir, configPath, defaultIdentifier);
        if (entry == null) {
            return null;
        }
        String curseProjectId = entry.getCurseforgeProjectId();
        String curseFileId = entry.getCurseforgeFileId();
        String modrinthProjectId = entry.getModrinthProjectId();
        String modrinthVersionId = entry.getModrinthVersionId();
        List<String> directUrls = entry.getDirectUrls();
        String directUrl = directUrls.isEmpty() ? "" : directUrls.get(0);
        String priority = entry.getDownloadPriority();
        String identifier = entry.getIdentifier();
        String fileName = entry.getRequiredFileName();
        String appliedTarget = entry.getAppliedTargetRaw();
        DependencyResult deps = normalizeDependencies(DlcDcConfigIO.getIgnoreCase(obj, "dependencies"), requiredDir);
        DcObject ordered = new DcObject();
        ordered.put("curseforge_projectid", curseProjectId == null ? "" : curseProjectId);
        ordered.put("curseforge_fileid", curseFileId == null ? "" : curseFileId);
        ordered.put("modrinth_projectid", modrinthProjectId == null ? "" : modrinthProjectId);
        ordered.put("modrinth_versionid", modrinthVersionId == null ? "" : modrinthVersionId);
        if (directUrls.size() > 1) {
            DcArray urls = new DcArray();
            for (String url : directUrls) {
                urls.add(url);
            }
            ordered.put("directUrl", urls);
        } else {
            ordered.put("directUrl", directUrl == null ? "" : directUrl);
        }
        ordered.put("priority", priority == null || priority.isBlank() ? "curseforge" : priority);
        ordered.put("identifier", identifier == null ? "" : identifier);
        if (fileName != null && !fileName.isBlank()) {
            ordered.put("source", fileName);
        }
        ordered.put("target", appliedTarget == null ? "" : appliedTarget);
        ordered.put("dependencies", deps.element == null ? DcString.of("") : deps.element);

        for (var e : obj.entrySet()) {
            String key = e.getKey();
            if (key == null || ordered.has(key)) {
                continue;
            }
            ordered.put(key, e.getValue() == null ? DcValue.nullValue() : e.getValue().deepCopy());
        }

        NormalizedRequired normalized = new NormalizedRequired();
        normalized.entry = entry;
        normalized.ordered = ordered;
        return normalized;
    }

    private static final class NormalizedRequired {
        private DlcRequiredEntry entry;
        private DcObject ordered;
    }

    private static DependencyResult normalizeDependencies(DcValue element, Path requiredDir) {
        DependencyResult result = new DependencyResult();
        if (element == null || element.isNull()) {
            result.element = DcString.of("");
            return result;
        }
        if (element.isScalar()) {
            String raw = element.asString();
            result.element = DcString.of(raw);
            result.names.addAll(splitNames(raw));
            return result;
        }
        if (element instanceof DcArray sourceArray) {
            DcArray array = new DcArray();
            for (DcValue child : sourceArray) {
                if (child == null || child.isNull()) {
                    continue;
                }
                if (child.isScalar()) {
                    String raw = child.asString();
                    array.add(DcString.of(raw));
                    result.names.addAll(splitNames(raw));
                    continue;
                }
                if (child instanceof DcObject obj) {
                    if (isIdentifierOnlyObject(obj)) {
                        String identifier = resolveIdentifier(obj, null);
                        DcObject ordered = new DcObject();
                        ordered.put("identifier", identifier == null ? "" : identifier);
                        array.add(ordered);
                        if (identifier != null && !identifier.isBlank()) {
                            result.names.add(identifier);
                        }
                        continue;
                    }
                    if (isRequiredConfigObject(obj)) {
                        NormalizedRequired normalized = normalizeRequiredObject(obj, requiredDir, null, null);
                        if (normalized != null) {
                            array.add(normalized.ordered);
                            result.entries.add(normalized.entry);
                            String identifier = normalized.entry.getIdentifier();
                            if (identifier != null && !identifier.isBlank()) {
                                result.names.add(identifier);
                            }
                        }
                        continue;
                    }
                }
                DependencyResult childResult = normalizeDependencies(child, requiredDir);
                array.add(childResult.element == null ? DcString.of("") : childResult.element);
                result.names.addAll(childResult.names);
                result.entries.addAll(childResult.entries);
            }
            result.element = array;
            return result;
        }
        if (element instanceof DcObject obj) {
            if (isIdentifierOnlyObject(obj)) {
                String identifier = resolveIdentifier(obj, null);
                DcObject ordered = new DcObject();
                ordered.put("identifier", identifier == null ? "" : identifier);
                result.element = ordered;
                if (identifier != null && !identifier.isBlank()) {
                    result.names.add(identifier);
                }
                return result;
            }
            if (isRequiredConfigObject(obj)) {
                NormalizedRequired normalized = normalizeRequiredObject(obj, requiredDir, null, null);
                if (normalized != null) {
                    result.element = normalized.ordered;
                    result.entries.add(normalized.entry);
                    String identifier = normalized.entry.getIdentifier();
                    if (identifier != null && !identifier.isBlank()) {
                        result.names.add(identifier);
                    }
                } else {
                    result.element = DcString.of("");
                }
                return result;
            }
            DcObject ordered = new DcObject();
            for (var entry : obj.entrySet()) {
                String key = entry.getKey();
                DcValue value = entry.getValue();
                if (value == null || value.isNull()) {
                    continue;
                }
                if (value.isScalar()) {
                    if (value instanceof DcString) {
                        String raw = value.asString();
                        if (raw.isBlank()) {
                            continue;
                        }
                        DcObject childOrdered = new DcObject();
                        childOrdered.put("identifier", raw);
                        ordered.put(key, childOrdered);
                        result.names.add(raw);
                    } else {
                        ordered.put(key, value.deepCopy());
                    }
                    continue;
                }
                if (value instanceof DcObject childObj) {
                    if (isIdentifierOnlyObject(childObj)) {
                        String identifier = resolveIdentifier(childObj, key);
                        DcObject childOrdered = new DcObject();
                        childOrdered.put("identifier", identifier == null ? "" : identifier);
                        ordered.put(key, childOrdered);
                        if (identifier != null && !identifier.isBlank()) {
                            result.names.add(identifier);
                        }
                        continue;
                    }
                    if (isRequiredConfigObject(childObj)) {
                        NormalizedRequired normalized = normalizeRequiredObject(childObj, requiredDir, null, key);
                        if (normalized != null) {
                            ordered.put(key, normalized.ordered);
                            result.entries.add(normalized.entry);
                            String identifier = normalized.entry.getIdentifier();
                            if (identifier != null && !identifier.isBlank()) {
                                result.names.add(identifier);
                            }
                        }
                        continue;
                    }
                    if (key != null && !key.isBlank()) {
                        DcObject childOrdered = new DcObject();
                        childOrdered.put("identifier", key);
                        ordered.put(key, childOrdered);
                        result.names.add(key);
                        continue;
                    }
                }
                DependencyResult childResult = normalizeDependencies(value, requiredDir);
                ordered.put(key, childResult.element == null ? DcString.of("") : childResult.element);
                result.names.addAll(childResult.names);
                result.entries.addAll(childResult.entries);
            }
            result.element = ordered;
            return result;
        }
        result.element = DcString.of("");
        return result;
    }

    private static boolean isRequiredConfigObject(DcObject obj) {
        if (obj == null) {
            return false;
        }
        for (String key : obj.keySet()) {
            if (key == null) {
                continue;
            }
            String lowered = key.toLowerCase();
            if ("modrinth_projectid".equals(lowered)
                || "modrinth_versionid".equals(lowered)
                || "directurl".equals(lowered)
                || "curseforge_projectid".equals(lowered)
                || "curseforge_fileid".equals(lowered)
                || "priority".equals(lowered)
                || "identifier".equals(lowered)
                || "source".equals(lowered)
                || "file_name".equals(lowered)
                || "target".equals(lowered)
                || "appliedtarget".equals(lowered)
                || "appliedtaget".equals(lowered)
                || "dependencies".equals(lowered)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isIdentifierOnlyObject(DcObject obj) {
        if (obj == null || obj.size() != 1) {
            return false;
        }
        String value = getString(obj, "identifier");
        return value != null && !value.isBlank();
    }

    private static String resolveIdentifier(DcObject obj, String fallback) {
        String value = getString(obj, "identifier");
        if (value != null && !value.isBlank()) {
            return value;
        }
        return fallback;
    }

    private static List<String> splitNames(String raw) {
        List<String> names = new ArrayList<>();
        if (raw == null) {
            return names;
        }
        for (String part : raw.split(",")) {
            String value = part == null ? "" : part.trim();
            if (!value.isBlank()) {
                names.add(value);
            }
        }
        return names;
    }

    private static String getString(DcObject obj, String key) {
        return DlcDcConfigIO.getStringIgnoreCase(obj, key);
    }

    private static final class DependencyResult {
        private DcValue element;
        private final List<String> names = new ArrayList<>();
        private final List<DlcRequiredEntry> entries = new ArrayList<>();
    }
}
