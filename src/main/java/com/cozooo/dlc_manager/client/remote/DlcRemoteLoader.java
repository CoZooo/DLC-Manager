package com.cozooo.dlc_manager.client.remote;

import com.cozooo.dclanguage.DcArray;
import com.cozooo.dclanguage.DcObject;
import com.cozooo.dclanguage.DcString;
import com.cozooo.dclanguage.DcValue;
import com.cozooo.dlc_manager.client.download.DlcDownloadUtil;
import com.cozooo.dlc_manager.client.download.DlcDownloadCandidate;
import com.cozooo.dlc_manager.core.DlcDcFormatUtil;
import com.cozooo.dlc_manager.core.DlcTooltipLoader;
import com.cozooo.dlc_manager.core.DlcDcConfigIO;
import com.cozooo.dlc_manager.core.DlcType;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

public final class DlcRemoteLoader {
    private DlcRemoteLoader() {
    }

    public static List<DlcRemoteEntry> load(Path dlcRoot) {
        if (dlcRoot == null) {
            return List.of();
        }
        Path remoteRoot = ensureRemoteRoot(dlcRoot);
        Path redirectRoot = remoteRoot.resolve("redirect");
        if (!Files.isDirectory(remoteRoot)) {
            return List.of();
        }
        List<DlcRemoteEntry> entries = new ArrayList<>();
        Map<String, Path> selectedFiles = new LinkedHashMap<>();
        try (var stream = Files.walk(remoteRoot)) {
            stream.filter(Files::isRegularFile)
                .filter(path -> isRemoteConfigName(path.getFileName().toString()))
                .filter(path -> !path.normalize().startsWith(redirectRoot))
                .forEach(path -> {
                    String rel = remoteRoot.relativize(path).toString().replace('\\', '/');
                    String key = DlcDcFormatUtil.stripConfigExtension(rel);
                    Path current = selectedFiles.get(key);
                    if (current == null || configPriority(path) > configPriority(current)) {
                        selectedFiles.put(key, path);
                    }
                });
        } catch (IOException ignored) {
        }
        for (Path candidate : selectedFiles.values()) {
            DlcRemoteEntry entry = readEntry(candidate, dlcRoot, remoteRoot);
            if (entry != null) {
                entries.add(entry);
            }
        }
        linkIdentifierDependencies(entries);
        return entries;
    }

    public static DlcRemoteEntry loadSingle(Path configPath, Path dlcRoot) {
        if (configPath == null || dlcRoot == null) {
            return null;
        }
        Path remoteRoot = ensureRemoteRoot(dlcRoot);
        Path legacyRoot = dlcRoot.resolve("info").resolve("remote");
        if (!Files.isDirectory(remoteRoot)) {
            return null;
        }
        Path resolved = configPath;
        if (!Files.exists(resolved)) {
            Path alt = resolveConfigPathWithDc(resolved);
            if (alt != null && Files.exists(alt)) {
                resolved = alt;
            }
            try {
                Path normalized = resolved.normalize();
                if (normalized.startsWith(legacyRoot.normalize())) {
                    Path relative = legacyRoot.relativize(normalized);
                    resolved = remoteRoot.resolve(relative);
                }
            } catch (Exception ignored) {
            }
            if (!Files.exists(resolved)) {
                return null;
            }
        }
        Path dcAlt = DlcDcFormatUtil.toDcPath(resolved);
        if (dcAlt != null && Files.exists(dcAlt)) {
            resolved = dcAlt;
        }
        return readEntry(resolved, dlcRoot, remoteRoot);
    }

    private static void linkIdentifierDependencies(List<DlcRemoteEntry> entries) {
        if (entries == null || entries.isEmpty()) {
            return;
        }
        Map<String, DlcRemoteEntry> index = new HashMap<>();
        for (DlcRemoteEntry entry : entries) {
            if (entry == null) {
                continue;
            }
            String identifier = entry.getDlcIdentifier();
            if (identifier == null || identifier.isBlank()) {
                continue;
            }
            index.putIfAbsent(identifier, entry);
        }
        for (DlcRemoteEntry entry : entries) {
            if (entry == null) {
                continue;
            }
            List<DlcRemoteEntry> linked = new ArrayList<>(entry.getRemoteDependencies());
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (DlcRemoteEntry dep : linked) {
                if (dep != null && dep.getDlcIdentifier() != null) {
                    seen.add(dep.getDlcIdentifier());
                }
            }
            for (String depId : entry.getDependencyNames()) {
                if (depId == null || depId.isBlank()) {
                    continue;
                }
                if (seen.contains(depId)) {
                    continue;
                }
                DlcRemoteEntry depEntry = index.get(depId);
                if (depEntry != null && depEntry != entry) {
                    linked.add(depEntry);
                    seen.add(depId);
                }
            }
            entry.setRemoteDependencies(linked);
        }
    }

    private static DlcRemoteEntry readEntry(Path path, Path dlcRoot, Path remoteRoot) {
        if (!isRemoteConfigName(path.getFileName().toString())) return null;
        DcObject obj = readConfigObject(path);
        if (obj == null) {
            return null;
        }
        String fileName = DlcDcFormatUtil.stripConfigExtension(path.getFileName().toString());
        Path relative = remoteRoot.relativize(path);
        Path baseDir = dlcRoot.resolve(relative.getParent() == null ? "" : relative.getParent().toString());

        NormalizedRemote normalized = normalizeRemoteObject(obj, fileName, dlcRoot, baseDir);
        if (normalized == null) {
            return null;
        }
        DlcRemoteEntry entry = normalized.entry;
        Path finalPath = path;
        if (entry.getFileNameHint() == null || entry.getFileNameHint().isBlank()) {
            entry.setFileNameHint(fileName);
        }
        boolean isDc = DlcDcFormatUtil.isDcName(path.getFileName().toString());
        if (isDc) {
            if (needsKeyMigration(obj)) {
                DlcDcFormatUtil.write(path, normalized.ordered);
            }
        } else {
            Path dcPath = DlcDcFormatUtil.toDcPath(path);
            boolean migratedToDc = dcPath != null && DlcDcFormatUtil.write(dcPath, normalized.ordered);
            if (migratedToDc) {
                finalPath = dcPath;
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                }
            }
        }
        entry.setConfigPath(finalPath);
        return entry;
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

    private static boolean isRemoteConfigName(String fileName) {
        return DlcDcFormatUtil.isDcName(fileName) && !DlcDcFormatUtil.FOLDER_METADATA_FILE_NAME.equalsIgnoreCase(fileName);
    }

    private static int configPriority(Path path) {
        if (path == null || path.getFileName() == null) {
            return 0;
        }
        String name = path.getFileName().toString().toLowerCase();
        if (name.endsWith(DlcDcFormatUtil.DC_EXTENSION)) {
            return 2;
        }
        return 0;
    }

    private static Path resolveConfigPathWithDc(Path path) {
        if (path == null) {
            return null;
        }
        if (path.getFileName() == null) {
            return path;
        }
        String name = path.getFileName().toString();
        if (DlcDcFormatUtil.isDcName(name)) {
            Path dc = DlcDcFormatUtil.toDcPath(path);
            if (dc != null && Files.exists(dc)) {
                return dc;
            }
            return path;
        }
        Path dir = path.getParent();
        String base = name;
        if (dir == null) {
            return null;
        }
        Path dc = dir.resolve(base + DlcDcFormatUtil.DC_EXTENSION);
        if (Files.exists(dc)) {
            return dc;
        }
        return dc;
    }

    private static Path ensureRemoteRoot(Path dlcRoot) {
        Path remoteRoot = dlcRoot.resolve("remote");
        Path legacyRoot = dlcRoot.resolve("info").resolve("remote");
        if (!Files.exists(remoteRoot) && Files.isDirectory(legacyRoot)) {
            moveLegacyRemote(legacyRoot, remoteRoot);
        } else if (Files.isDirectory(legacyRoot)) {
            moveLegacyRemote(legacyRoot, remoteRoot);
        }
        return remoteRoot;
    }

    private static void moveLegacyRemote(Path legacyRoot, Path remoteRoot) {
        try {
            Files.createDirectories(remoteRoot);
        } catch (IOException ignored) {
            return;
        }
        try {
            Files.walkFileTree(legacyRoot, new java.nio.file.SimpleFileVisitor<>() {
                @Override
                public java.nio.file.FileVisitResult visitFile(Path file, java.nio.file.attribute.BasicFileAttributes attrs) throws IOException {
                    Path relative = legacyRoot.relativize(file);
                    Path target = remoteRoot.resolve(relative);
                    if (!Files.exists(target)) {
                        Files.createDirectories(target.getParent());
                        Files.move(file, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    } else {
                        Files.deleteIfExists(file);
                    }
                    return java.nio.file.FileVisitResult.CONTINUE;
                }

                @Override
                public java.nio.file.FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                    if (!dir.equals(legacyRoot)) {
                        Files.deleteIfExists(dir);
                    }
                    return java.nio.file.FileVisitResult.CONTINUE;
                }
            });
            Files.deleteIfExists(legacyRoot);
        } catch (IOException ignored) {
        }
    }

    private static NormalizedRemote normalizeRemoteObject(DcObject obj, String fallbackName, Path dlcRoot, Path baseDir) {
        if (obj == null) {
            return null;
        }
        List<String> directUrls = getDirectUrls(obj);
        String directUrl = directUrls.isEmpty() ? getString(obj, "directUrl") : directUrls.get(0);
        String projectId = getString(obj, "modrinth_projectid");
        String versionId = getString(obj, "modrinth_versionid");
        String curseProjectId = getString(obj, "curseforge_projectid");
        String curseFileId = getString(obj, "curseforge_fileid");
        String priority = DlcDownloadCandidate.readPriority(obj);
        String identifier = null;
        String fileName = getString(obj, "source");
        String appliedTarget = getString(obj, "target");
        String redirectUrl = getString(obj, "RedirectUrl");
        if (appliedTarget != null) {
            appliedTarget = appliedTarget.trim();
        }
        boolean fileNameExplicit = fileName != null && !fileName.isBlank();
        String nameFallback = fallbackName;
        if (nameFallback == null || nameFallback.isBlank()) {
            if (directUrl != null && !directUrl.isBlank()) {
                nameFallback = extractFileName(directUrl);
            } else if (projectId != null && !projectId.isBlank()) {
                nameFallback = projectId;
            } else if (curseProjectId != null && !curseProjectId.isBlank()) {
                nameFallback = curseProjectId;
            }
        }
        identifier = resolveIdentifier(obj, nameFallback);
        if (fileName == null || fileName.isBlank()) {
            if (directUrl != null && !directUrl.isBlank()) {
                fileName = extractFileName(directUrl);
            }
            if (fileName == null || fileName.isBlank()) {
                fileName = nameFallback;
            }
        }
        DcObject displayObj = sanitizeLocalized(DlcDcConfigIO.getObjectIgnoreCase(obj, "DisplayName"));
        if (displayObj.isEmpty()) {
            displayObj = new DcObject();
            displayObj.put("en_us", nameFallback == null ? "" : nameFallback);
        }
        if (identifier == null || identifier.isBlank()) {
            identifier = nameFallback == null ? "" : nameFallback;
        }
        DcObject tipObj = DlcDcConfigIO.getObjectIgnoreCase(obj, "tip");
        if (tipObj == null) {
            tipObj = new DcObject();
        } else {
            tipObj = tipObj.deepCopy();
        }
        String typeRaw = getString(obj, "type");
        DlcType type = DlcTooltipLoader.parseTypeString(typeRaw);
        if (type == null) {
            type = DlcType.MOD;
        }
        boolean hidden = getBoolean(obj, "hidden", false);
        boolean allowEnableByAll = getBoolean(obj, "AllowEnableByAll", true);
        boolean alarm = getBoolean(obj, "alarm", false);
        if (type == DlcType.DLC_PACK) {
            hidden = true;
        }

        DependencyResult deps = normalizeDependencies(DlcDcConfigIO.getIgnoreCase(obj, "dependencies"), dlcRoot, baseDir);
        DependencyResult conflicts = normalizeConflicts(DlcDcConfigIO.getIgnoreCase(obj, "conflicts"));

        DcObject ordered = new DcObject();
        ordered.put("curseforge_projectid", curseProjectId == null ? "" : curseProjectId);
        ordered.put("curseforge_fileid", curseFileId == null ? "" : curseFileId);
        ordered.put("modrinth_projectid", projectId == null ? "" : projectId);
        ordered.put("modrinth_versionid", versionId == null ? "" : versionId);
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
        ordered.put("identifier", identifier);
        ordered.put("type", DlcTooltipLoader.toTypeString(type));
        if (appliedTarget != null && !appliedTarget.isBlank()) {
            ordered.put("target", appliedTarget);
        }
        if (redirectUrl != null && !redirectUrl.isBlank()) {
            ordered.put("RedirectUrl", redirectUrl);
        }
        if (fileName != null && !fileName.isBlank()) {
            ordered.put("source", fileName);
        }
        ordered.put("hidden", hidden);
        ordered.put("AllowEnableByAll", allowEnableByAll);
        ordered.put("dependencies", deps.element);
        ordered.put("conflicts", conflicts.element);
        ordered.put("DisplayName", displayObj);
        ordered.put("alarm", alarm);
        ordered.put("tip", tipObj);

        for (Map.Entry<String, DcValue> entry : obj.entrySet()) {
            String key = entry.getKey();
            if (key == null || ordered.has(key)) {
                continue;
            }
            if ("platform".equalsIgnoreCase(key) || "projectid".equalsIgnoreCase(key) || "version".equalsIgnoreCase(key)
                || "modid".equalsIgnoreCase(key)
                || "identifier".equalsIgnoreCase(key)) {
                continue;
            }
            ordered.put(key, entry.getValue() == null ? DcValue.nullValue() : entry.getValue().deepCopy());
        }

        DlcRemoteEntry entry = new DlcRemoteEntry(null, dlcRoot, baseDir, nameFallback);
        DcValue directUrlValue = ordered.get("directUrl");
        if (directUrlValue instanceof DcArray urlArray) {
            List<String> urls = new ArrayList<>();
            urlArray.forEach(el -> {
                if (el != null && el.isScalar()) {
                    String url = el.asString();
                    if (url != null && !url.isBlank()) {
                        urls.add(url);
                    }
                }
            });
            entry.setDirectUrls(urls);
        } else {
            entry.setDirectUrl(ordered.getString("directUrl"));
        }
        entry.setModrinthProjectId(ordered.getString("modrinth_projectid"));
        entry.setModrinthVersionId(ordered.getString("modrinth_versionid"));
        entry.setCurseforgeProjectId(ordered.getString("curseforge_projectid"));
        entry.setCurseforgeFileId(ordered.getString("curseforge_fileid"));
        entry.setDownloadPriority(ordered.getString("priority"));
        entry.setDlcIdentifier(ordered.getString("identifier"));
        String resolvedFileName = fileName;
        if (resolvedFileName == null || resolvedFileName.isBlank()) {
            resolvedFileName = nameFallback;
        }
        entry.setFileNameHint(resolvedFileName);
        entry.setFileNameExplicit(fileNameExplicit);
        entry.setType(type);
        entry.setConfigType("config".equalsIgnoreCase(typeRaw == null ? null : typeRaw.trim()));
        entry.setAppliedTargetRaw(appliedTarget);
        entry.setMatchMode(getString(obj, "mode"));
        entry.setRedirectUrl(redirectUrl);
        entry.setHidden(hidden);
        entry.setAllowEnableByAll(allowEnableByAll);
        entry.setDependencyNames(deps.names);
        entry.setConflictNames(conflicts.names);
        entry.setRemoteDependencies(deps.entries);
        entry.setDisplayNames(readLocalized(displayObj));
        entry.setTips(readLocalized(tipObj));
        entry.setAlarmTips(alarm ? readLocalized(DlcDcConfigIO.getObjectIgnoreCase(obj, "Alarm")) : Map.of());
        entry.setAlarm(alarm);

        return new NormalizedRemote(entry, ordered);
    }

    private static DependencyResult normalizeDependencies(DcValue element, Path dlcRoot, Path baseDir) {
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
                DependencyResult childResult = normalizeDependencies(child, dlcRoot, baseDir);
                array.add(childResult.element);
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
            if (isRemoteConfigObject(obj)) {
                NormalizedRemote normalized = normalizeRemoteObject(obj, null, dlcRoot, baseDir);
                if (normalized != null) {
                    result.element = normalized.ordered;
                    result.entries.add(normalized.entry);
                    String identifier = normalized.entry.getDlcIdentifier();
                    if (identifier != null && !identifier.isBlank()) {
                        result.names.add(identifier);
                    }
                } else {
                    result.element = DcString.of("");
                }
                return result;
            }
            DcObject ordered = new DcObject();
            for (Map.Entry<String, DcValue> entry : obj.entrySet()) {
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
                    NormalizedRemote normalized = normalizeRemoteObject(childObj, key, dlcRoot, baseDir);
                    if (normalized != null) {
                        ordered.put(key, normalized.ordered);
                        result.entries.add(normalized.entry);
                        String identifier = normalized.entry.getDlcIdentifier();
                        if (identifier != null && !identifier.isBlank()) {
                            result.names.add(identifier);
                        }
                    } else {
                        ordered.put(key, value.deepCopy());
                    }
                } else if (value instanceof DcArray) {
                    DependencyResult childResult = normalizeDependencies(value, dlcRoot, baseDir);
                    ordered.put(key, childResult.element);
                    result.names.addAll(childResult.names);
                    result.entries.addAll(childResult.entries);
                } else {
                    ordered.put(key, value.deepCopy());
                }
            }
            result.element = ordered;
            return result;
        }
        result.element = DcString.of("");
        return result;
    }

    private static DependencyResult normalizeConflicts(DcValue element) {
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
                DependencyResult childResult = normalizeConflicts(child);
                array.add(childResult.element);
                result.names.addAll(childResult.names);
            }
            result.element = array;
            return result;
        }
        if (element instanceof DcObject obj) {
            if (isIdentifierOnlyObject(obj)) {
                String name = resolveIdentifier(obj, null);
                result.element = DcString.of(name == null ? "" : name);
                result.names.addAll(splitNames(name));
                return result;
            }
            DcObject ordered = new DcObject();
            for (Map.Entry<String, DcValue> entry : obj.entrySet()) {
                String key = entry.getKey();
                DcValue value = entry.getValue();
                if (value == null || value.isNull()) {
                    continue;
                }
                if (value.isScalar()) {
                    String raw = value.asString();
                    if (raw.isBlank()) {
                        continue;
                    }
                    ordered.put(key, raw);
                    result.names.addAll(splitNames(raw));
                    continue;
                }
                if (value instanceof DcArray) {
                    DependencyResult childResult = normalizeConflicts(value);
                    ordered.put(key, childResult.element);
                    result.names.addAll(childResult.names);
                    continue;
                }
                if (value instanceof DcObject childObj) {
                    String identifier = resolveIdentifier(childObj, key);
                    String name = identifier == null || identifier.isBlank() ? key : identifier;
                    if (name != null && !name.isBlank()) {
                        ordered.put(key, name);
                        result.names.add(name);
                    }
                }
            }
            result.element = ordered;
            return result;
        }
        result.element = DcString.of("");
        return result;
    }

    private static List<String> splitNames(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<String> names = new ArrayList<>();
        for (String part : raw.split("[\\n\\r,]+")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                names.add(trimmed);
            }
        }
        return names;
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
            array.forEach(item -> {
                if (item != null && item.isScalar()) {
                    String url = item.asString();
                    if (url != null && !url.isBlank()) {
                        urls.add(url.trim());
                    }
                }
            });
        }
        return urls;
    }

    private static String extractFileName(String url) {
        if (url == null) {
            return null;
        }
        String cleaned = DlcDownloadUtil.stripQuery(url);
        if (cleaned == null || cleaned.isBlank()) {
            cleaned = url;
        }
        int idx = cleaned.lastIndexOf('/');
        if (idx >= 0 && idx + 1 < cleaned.length()) {
            return DlcDownloadUtil.decodeUrlPathSegment(cleaned.substring(idx + 1));
        }
        return cleaned;
    }

    private static boolean isIdentifierOnlyObject(DcObject obj) {
        if (obj == null) {
            return false;
        }
        boolean hasIdentifier = DlcDcConfigIO.hasIgnoreCase(obj, "identifier")
            || DlcDcConfigIO.hasIgnoreCase(obj, "source")
            || DlcDcConfigIO.hasIgnoreCase(obj, "name");
        if (!hasIdentifier) {
            return false;
        }
        for (Map.Entry<String, DcValue> entry : obj.entrySet()) {
            String key = entry.getKey();
            if ("identifier".equalsIgnoreCase(key)
                || "source".equalsIgnoreCase(key)
                || "name".equalsIgnoreCase(key)) {
                continue;
            }
            return false;
        }
        return true;
    }

    private static String resolveIdentifier(DcObject obj, String fallback) {
        if (obj == null) {
            return fallback;
        }
        String identifier = getString(obj, "identifier");
        if (identifier == null || identifier.isBlank()) {
            identifier = getString(obj, "source");
        }
        if (identifier == null || identifier.isBlank()) {
            identifier = getString(obj, "name");
        }
        if (identifier == null || identifier.isBlank()) {
            identifier = fallback;
        }
        return identifier;
    }

    private static boolean isRemoteConfigObject(DcObject obj) {
        if (obj == null) {
            return false;
        }
        return DlcDcConfigIO.hasIgnoreCase(obj, "directUrl")
            || DlcDcConfigIO.hasIgnoreCase(obj, "modrinth_projectid")
            || DlcDcConfigIO.hasIgnoreCase(obj, "modrinth_versionid")
            || DlcDcConfigIO.hasIgnoreCase(obj, "curseforge_projectid")
            || DlcDcConfigIO.hasIgnoreCase(obj, "curseforge_fileid")
            || DlcDcConfigIO.hasIgnoreCase(obj, "identifier")
            || DlcDcConfigIO.hasIgnoreCase(obj, "source")
            || DlcDcConfigIO.hasIgnoreCase(obj, "type")
            || DlcDcConfigIO.hasIgnoreCase(obj, "target")
            || DlcDcConfigIO.hasIgnoreCase(obj, "DisplayName")
            || DlcDcConfigIO.hasIgnoreCase(obj, "tip")
            || DlcDcConfigIO.hasIgnoreCase(obj, "hidden")
            || DlcDcConfigIO.hasIgnoreCase(obj, "AllowEnableByAll")
            || DlcDcConfigIO.hasIgnoreCase(obj, "dependencies")
            || DlcDcConfigIO.hasIgnoreCase(obj, "conflicts")
            || DlcDcConfigIO.hasIgnoreCase(obj, "alarm");
    }

    private static boolean needsKeyMigration(DcObject obj) {
        if (obj == null) {
            return false;
        }
        return !DlcDcConfigIO.hasIgnoreCase(obj, "source") || !DlcDcConfigIO.hasIgnoreCase(obj, "identifier");
    }

    private static String getString(DcObject obj, String key) {
        return DlcDcConfigIO.getStringIgnoreCase(obj, key);
    }

    private static boolean getBoolean(DcObject obj, String key, boolean fallback) {
        return DlcDcConfigIO.getBooleanIgnoreCase(obj, key, fallback);
    }

    private static DcObject sanitizeLocalized(DcObject obj) {
        DcObject result = new DcObject();
        if (obj == null) {
            return result;
        }
        for (Map.Entry<String, DcValue> entry : obj.entrySet()) {
            if (entry.getValue() != null && entry.getValue().isScalar()) {
                String key = DlcDcConfigIO.normalizeLangKey(entry.getKey());
                if (key != null) {
                    result.put(key, entry.getValue().asString());
                }
            }
        }
        return result;
    }

    private static Map<String, String> readLocalized(DcObject obj) {
        Map<String, String> values = new HashMap<>();
        if (obj == null) {
            return values;
        }
        for (Map.Entry<String, DcValue> entry : obj.entrySet()) {
            if (entry.getValue() != null && entry.getValue().isScalar()) {
                String key = DlcDcConfigIO.normalizeLangKey(entry.getKey());
                if (key != null) {
                    values.put(key, entry.getValue().asString());
                }
            }
        }
        return values;
    }

    private static final class DependencyResult {
        DcValue element = DcString.of("");
        List<String> names = new ArrayList<>();
        List<DlcRemoteEntry> entries = new ArrayList<>();
    }

    private static final class NormalizedRemote {
        final DlcRemoteEntry entry;
        final DcObject ordered;

        private NormalizedRemote(DlcRemoteEntry entry, DcObject ordered) {
            this.entry = entry;
            this.ordered = ordered;
        }
    }
}
