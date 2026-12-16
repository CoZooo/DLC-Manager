package com.cozooo.dlc_manager.core;

import com.cozooo.dclanguage.DcArray;
import com.cozooo.dclanguage.DcDocuments;
import com.cozooo.dclanguage.DcObject;
import com.cozooo.dclanguage.DcValue;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.Map;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class DlcResourceHistory {
    private DlcResourceHistory() {}

    public static String key(String config, String identifier) {
        return UUID.nameUUIDFromBytes((config + "\u0000" + identifier).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
    }

    public static String relativePath(Path path) {
        return DlcPaths.gameDir().toAbsolutePath().normalize().relativize(path.toAbsolutePath().normalize()).toString().replace('\\', '/');
    }

    private static Path resolvePath(String path) {
        return DlcPaths.gameDir().toAbsolutePath().normalize().resolve(path).normalize();
    }

    private static DcObject read(Path root, String kind) throws IOException {
        Path file = root.resolve("tmp").resolve(kind).resolve("history.dc");
        DcObject data = DlcDcConfigIO.read(file, DlcDcConfigIO.Layout.GENERIC);
        if (data == null) {
            if (Files.exists(file)) throw new IOException("Invalid resource history: " + file);
            data = new DcObject();
            data.put("format", 1);
            data.put("resources", new DcObject());
            data.put("backups", new DcObject());
        }
        if (!(data.get("resources") instanceof DcObject) || !(data.get("backups") instanceof DcObject)) {
            throw new IOException("Invalid resource history: " + file);
        }
        return data;
    }

    private static void save(Path root, String kind, DcObject data) throws IOException {
        Path file = root.resolve("tmp").resolve(kind).resolve("history.dc");
        com.cozooo.dlc_manager.client.update.DlcUpdateJournal.beforeWrite(file);
        DlcDcFormatUtil.writeDocument(file, DcDocuments.fromObject(data));
    }

    public static synchronized void downloaded(Path root, String key, String identifier, Path config, Path source) throws IOException {
        DcObject data = read(root, "required");
        resource(data, root, key, identifier, config, source);
        save(root, "required", data);
    }

    private static DcObject resource(DcObject data, Path root, String key, String identifier, Path config, Path source) {
        DcObject resources = data.getObject("resources");
        DcObject existing = resources.getObject(key);
        DcObject item = existing != null ? existing : new DcObject();
        if (item.has("active") && !item.get("active").asBoolean()) {
            item.put("targets", new DcObject());
            item.put("status", "downloaded");
        }
        item.put("identifier", identifier);
        item.put("config", config == null ? "" : relativePath(config));
        item.put("source", relativePath(source));
        item.put("downloaded", source.toAbsolutePath().normalize().startsWith(root.toAbsolutePath().normalize().resolve("downloaded/required")));
        DcArray downloads = item.has("downloads") ? item.getArray("downloads") : new DcArray();
        String downloadedPath = relativePath(source);
        if (item.get("downloaded").asBoolean() && downloads.asList().stream().noneMatch(value -> downloadedPath.equals(value.asString()))) downloads.add(downloadedPath);
        item.put("downloads", downloads);
        item.put("active", true);
        if (!item.has("targets")) item.put("targets", new DcObject());
        if (!item.has("status")) item.put("status", "downloaded");
        resources.put(key, item);
        return item;
    }

    public static void prepare(Path root, String kind, String key, String identifier, Path config, Path source, Path target, boolean replace) throws IOException {
        prepare(root, kind, key, identifier, config, source, target, replace, "hash");
    }

    public static void prepare(Path root, String kind, String key, String identifier, Path config, Path source, Path target, boolean replace, String mode) throws IOException {
        prepare(root, kind, key, identifier, config, source, source, target, replace, mode);
    }

    public static synchronized void prepare(Path root, String kind, String key, String identifier, Path config, Path source, Path content, Path target, boolean replace, String mode) throws IOException {
        if (replace) com.cozooo.dlc_manager.client.update.DlcUpdateJournal.beforeWrite(target);
        DcObject data = read(root, kind);
        DcObject item = resource(data, root, key, identifier, config, source);
        DcObject targets = item.getObject("targets");
        String targetKey = key(relativePath(target), "target");
        DcObject previous = targets.getObject(targetKey);
        if (replace && Files.exists(target)) {
            Path directory = root.resolve("tmp").resolve(kind);
            String safeId = identifier == null || identifier.isBlank() ? key : identifier.replaceAll("[^\\p{L}\\p{N}._-]", "_");
            long timestamp = System.currentTimeMillis();
            Path backup;
            do { backup = directory.resolve(safeId + "." + timestamp++); } while (Files.exists(backup) || Files.exists(Path.of(backup + ".old")));
            copy(target, backup);
            DcObject record = new DcObject();
            record.put("resource", key);
            record.put("target", relativePath(target));
            record.put("path", root.toAbsolutePath().normalize().relativize(backup.toAbsolutePath().normalize()).toString().replace('\\', '/'));
            record.put("hash", DlcFileMatch.hash(backup));
            record.put("timestamp", timestamp - 1);
            record.put("old", false);
            data.getObject("backups").put(UUID.randomUUID().toString(), record);
        }
        DcObject installed = new DcObject();
        installed.put("path", relativePath(target));
        installed.put("mode", DlcFileMatch.mode(mode));
        installed.put("hash", DlcFileMatch.hash(!replace && Files.exists(target) ? target : content));
        installed.put("owned", replace || "dlc".equals(kind) || previous != null && previous.get("owned").asBoolean());
        targets.put(targetKey, installed);
        item.put("status", replace ? "installing" : "installed");
        save(root, kind, data);
    }

    public static synchronized List<Path> installedPaths(Path root, String kind, String key) throws IOException {
        DcObject item = read(root, kind).getObject("resources").getObject(key);
        if (item == null || !item.get("active").asBoolean()) return List.of();
        List<Path> paths = new ArrayList<>();
        for (var value : item.getObject("targets").entrySet()) paths.add(resolvePath(value.getValue().asObject().getString("path")));
        return paths;
    }

    public static synchronized void complete(Path root, String kind, String key) throws IOException {
        DcObject data = read(root, kind);
        DcObject item = data.getObject("resources").getObject(key);
        if (item != null) {
            item.put("status", "installed");
            item.put("installedAt", System.currentTimeMillis());
            save(root, kind, data);
        }
    }

    public static synchronized void rekey(Path root, String kind, String oldKey, String newKey) throws IOException {
        if (oldKey.equals(newKey)) return;
        DcObject data = read(root, kind);
        DcObject resources = data.getObject("resources");
        if (!resources.has(oldKey)) return;
        DcObject previous = resources.remove(oldKey).asObject();
        if (resources.has(newKey)) {
            DcObject current = resources.getObject(newKey);
            if (previous.get("active").asBoolean()) {
                DcObject targets = previous.getObject("targets");
                current.getObject("targets").entrySet().forEach(entry -> targets.put(entry.getKey(), entry.getValue()));
                current.put("targets", targets);
            }
        } else resources.put(newKey, previous);
        for (DcValue value : data.getObject("backups").asMap().values()) {
            DcObject backup = value.asObject();
            if (oldKey.equals(backup.getString("resource"))) backup.put("resource", newKey);
        }
        save(root, kind, data);
    }

    public static synchronized boolean restore(Path root, String kind, String key, boolean earliest) throws IOException {
        DcObject data = read(root, kind);
        DcObject resources = data.getObject("resources");
        if (!resources.has(key)) return false;
        DcObject item = resources.getObject(key);
        if (!item.get("active").asBoolean()) { archiveConsumed(root, kind, data); return true; }
        DcObject backups = data.getObject("backups");
        Map<Path, Path> replacements = new LinkedHashMap<>();
        List<Path> removals = new ArrayList<>();
        for (DcValue value : item.getObject("targets").asMap().values()) {
            DcObject installed = value.asObject();
            String targetPath = installed.getString("path");
            Path target = resolvePath(targetPath);
            DcObject selected = null;
            for (DcValue backupValue : backups.asMap().values()) {
                DcObject backup = backupValue.asObject();
                if (!backup.getString("resource").equals(key) || backup.get("old").asBoolean() || !backup.getString("target").equals(targetPath)) continue;
                if (selected == null || (earliest ? backup.get("timestamp").asLong() < selected.get("timestamp").asLong() : backup.get("timestamp").asLong() > selected.get("timestamp").asLong())) selected = backup;
            }
            String mode = installed.has("mode") ? installed.getString("mode") : "hash";
            boolean ownsTarget = installed.get("owned").asBoolean();
            boolean matching = Files.exists(target) && ("name".equals(mode) || installed.getString("hash").equals(DlcFileMatch.hash(target)));
            if (ownsTarget && !matching && "dlc".equals(kind) && "hash".equals(mode)) {
                Path renamed = DlcFileMatch.findByHash(installed.getString("hash"), target.getParent());
                if (renamed != null) removals.add(renamed);
            }
            if (selected != null) {
                Path backup = checkedBackup(root, kind, selected.getString("path"));
                if (!selected.getString("hash").equals(DlcFileMatch.hash(backup))) throw new IOException("Resource backup is damaged: " + backup);
                replacements.put(target, backup);
            } else if (ownsTarget && matching) {
                removals.add(target);
            }
        }
        for (Path target : removals) {
            com.cozooo.dlc_manager.client.update.DlcUpdateJournal.beforeWrite(target);
            delete(target);
        }
        for (var replacement : replacements.entrySet()) {
            com.cozooo.dlc_manager.client.update.DlcUpdateJournal.beforeWrite(replacement.getKey());
            replace(replacement.getValue(), replacement.getKey());
        }
        deleteRecordedDirectories(item);
        for (DcValue backupValue : backups.asMap().values()) {
            DcObject backup = backupValue.asObject();
            if (backup.getString("resource").equals(key)) backup.put("old", true);
        }
        item.put("active", false);
        item.put("status", "removed");
        save(root, kind, data);
        archiveConsumed(root, kind, data);
        return true;
    }

    private static void archiveConsumed(Path root, String kind, DcObject data) throws IOException {
        boolean changed = false;
        for (DcValue value : data.getObject("backups").asMap().values()) {
            DcObject backup = value.asObject();
            String stored = backup.getString("path");
            if (!backup.get("old").asBoolean() || stored.endsWith(".old")) continue;
            Path path = checkedBackup(root, kind, stored);
            Path old = path.resolveSibling(path.getFileName() + ".old");
            if (Files.exists(path)) {
                com.cozooo.dlc_manager.client.update.DlcUpdateJournal.beforeWrite(path);
                com.cozooo.dlc_manager.client.update.DlcUpdateJournal.beforeWrite(old);
                move(path, old);
            }
            backup.put("path", root.toAbsolutePath().normalize().relativize(old).toString().replace('\\', '/'));
            changed = true;
        }
        if (changed) save(root, kind, data);
    }

    public static void reconcileRequired(Path root, Set<String> currentKeys) throws IOException {
        reconcileRequired(root, currentKeys, Set.of());
    }

    public static synchronized void reconcileRequired(Path root, Set<String> currentKeys, Set<String> referencedDownloads) throws IOException {
        DcObject data = read(root, "required");
        archiveConsumed(root, "required", data);
        Set<String> removed = new HashSet<>();
        for (var entry : data.getObject("resources").entrySet()) {
            DcObject item = entry.getValue().asObject();
            if (!currentKeys.contains(entry.getKey()) && !item.getString("config").isBlank() && !Files.exists(resolvePath(item.getString("config")))) removed.add(entry.getKey());
        }
        for (String key : removed) {
            DcObject item = data.getObject("resources").getObject(key);
            restore(root, "required", key, true);
            for (String stored : downloadedPaths(item)) {
                Path source = resolvePath(stored);
                if (!source.startsWith(root.toAbsolutePath().normalize().resolve("downloaded/required"))) throw new IOException("Invalid required resource cache: " + source);
                boolean shared = referencedDownloads.contains(stored) || data.getObject("resources").entrySet().stream().anyMatch(entry -> currentKeys.contains(entry.getKey()) && downloadedPaths(entry.getValue().asObject()).contains(stored));
                if (!shared) delete(source);
            }
        }
    }

    private static Set<String> downloadedPaths(DcObject item) {
        Set<String> paths = new HashSet<>();
        if (item.has("downloads")) for (DcValue path : item.getArray("downloads")) paths.add(path.asString());
        if (item.get("downloaded").asBoolean()) paths.add(item.getString("source"));
        return paths;
    }

    public static synchronized void noteCreatedDirectories(Path root, String kind, String key, List<Path> directories) throws IOException {
        if (directories == null || directories.isEmpty()) return;
        DcObject data = read(root, kind);
        DcObject resources = data.getObject("resources");
        if (!resources.has(key)) return;
        DcObject item = resources.getObject(key);
        Path gameRoot = DlcPaths.gameDir().toAbsolutePath().normalize();
        DcArray created = item.has("createdDirs") ? item.getArray("createdDirs") : new DcArray();
        Set<String> existing = new HashSet<>();
        for (DcValue value : created) existing.add(value.asString());
        boolean changed = false;
        for (Path directory : directories) {
            Path normalized = directory.toAbsolutePath().normalize();
            if (!normalized.startsWith(gameRoot) || normalized.equals(gameRoot)) continue;
            String relative = relativePath(normalized);
            if (existing.add(relative)) {
                created.add(relative);
                changed = true;
            }
        }
        if (!changed) return;
        item.put("createdDirs", created);
        save(root, kind, data);
    }

    private static void deleteRecordedDirectories(DcObject item) {
        if (item == null || !(item.get("createdDirs") instanceof DcArray createdDirs)) return;
        Path gameRoot = DlcPaths.gameDir().toAbsolutePath().normalize();
        List<Path> directories = new ArrayList<>();
        for (DcValue value : createdDirs) directories.add(resolvePath(value.asString()));
        directories.sort(java.util.Comparator.comparingInt(Path::getNameCount).reversed());
        for (Path directory : directories) {
            if (!directory.startsWith(gameRoot) || directory.equals(gameRoot)) continue;
            if (!Files.isDirectory(directory) || Files.isSymbolicLink(directory)) continue;
            try (var children = Files.list(directory)) {
                if (children.findAny().isPresent()) continue;
            } catch (IOException exception) {
                continue;
            }
            try {
                Files.delete(directory);
            } catch (IOException ignored) {
            }
        }
    }


    private static Path checkedBackup(Path root, String kind, String value) throws IOException {
        Path base = root.toAbsolutePath().normalize().resolve("tmp").resolve(kind);
        Path path = root.toAbsolutePath().normalize().resolve(value).normalize();
        if (!path.startsWith(base)) throw new IOException("Invalid resource backup path: " + value);
        return path;
    }

    private static void move(Path source, Path target) throws IOException {
        Path parent = target.toAbsolutePath().normalize().getParent();
        if (parent != null) Files.createDirectories(parent);
        try { Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
        catch (IOException exception) { Files.move(source, target, StandardCopyOption.REPLACE_EXISTING); }
    }

    public static void replace(Path source, Path target) throws IOException {
        Path staging = target.resolveSibling(target.getFileName() + "." + UUID.randomUUID() + ".partial");
        try {
            copy(source, staging);
            delete(target);
            move(staging, target);
        } finally { delete(staging); }
    }

    public static void copy(Path source, Path target) throws IOException {
        com.cozooo.dlc_manager.client.update.DlcUpdateJournal.beforeSyncWrite(target);
        if (Files.isSymbolicLink(source)) throw new IOException("Cannot copy symbolic link: " + source);
        if (Files.isDirectory(source)) {
            Files.createDirectories(target);
            try (var paths = Files.list(source)) { for (Path child : paths.toList()) copy(child, target.resolve(child.getFileName())); }
        } else {
            Files.createDirectories(target.getParent());
            Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public static void delete(Path path) throws IOException {
        if (!Files.exists(path)) return;
        if (Files.isSymbolicLink(path)) throw new IOException("Cannot delete symbolic link: " + path);
        if (Files.isDirectory(path)) {
            try (var paths = Files.list(path)) { for (Path child : paths.toList()) delete(child); }
        }
        Files.delete(path);
    }
}
