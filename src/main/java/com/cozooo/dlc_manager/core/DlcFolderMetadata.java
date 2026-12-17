package com.cozooo.dlc_manager.core;

import com.cozooo.dclanguage.DcArray;
import com.cozooo.dclanguage.DcDocuments;
import com.cozooo.dclanguage.DcNumber;
import com.cozooo.dclanguage.DcObject;
import com.cozooo.dclanguage.DcString;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;

public final class DlcFolderMetadata {
    public static final String FILE_NAME = DlcDcFormatUtil.FOLDER_METADATA_FILE_NAME;
    private static final Entry DEFAULT = new Entry(0, Map.of());
    private final List<Path> roots;
    private final Path gameDir;
    private final Map<Path, Map<String, Entry>> cache = new HashMap<>();

    public record Entry(int priority, Map<String, String> displayNames) {
        public Entry { displayNames = Map.copyOf(displayNames); }
        public String displayName(String folder, String language) {
            String value = displayNames.get(language == null ? "" : language.toLowerCase(Locale.ROOT));
            if (value == null || value.isBlank()) value = displayNames.get("en_us");
            return value == null || value.isBlank() ? folder : value;
        }
    }
    private record Segment(String name, Entry metadata) { }
    private record Key(String path, List<Segment> segments) { }
    public record Group(String key, String path, String label, List<DlcItem> items) {
        public boolean isRoot() { return path.isEmpty(); }
    }
    public record Grouped<T>(String key, String path, String label, List<T> items) {
        public boolean isRoot() { return path.isEmpty(); }
    }

    public DlcFolderMetadata(List<Path> roots, Path gameDir) {
        this.roots = roots.stream().map(path -> path.toAbsolutePath().normalize())
            .sorted(Comparator.comparingInt(Path::getNameCount).reversed()).toList();
        this.gameDir = gameDir.toAbsolutePath().normalize();
    }

    public List<Group> group(List<DlcItem> items, String language) {
        List<Grouped<DlcItem>> grouped = groupBy(items, DlcItem::getSourcePath, DlcItem::getGroupDirectory, language);
        List<Group> result = new ArrayList<>(grouped.size());
        for (Grouped<DlcItem> group : grouped) {
            result.add(new Group(group.key(), group.path(), group.label(), group.items()));
        }
        return List.copyOf(result);
    }

    public <T> List<Grouped<T>> groupBy(List<T> items, Function<T, Path> sourcePathOf, Function<T, Path> groupDirOf, String language) {
        Map<Key, List<T>> grouped = new LinkedHashMap<>();
        if (items != null) {
            for (T item : items) {
                Path source = sourcePathOf == null ? null : sourcePathOf.apply(item);
                Path groupDirectory = groupDirOf == null ? null : groupDirOf.apply(item);
                grouped.computeIfAbsent(key(source, groupDirectory), ignored -> new ArrayList<>()).add(item);
            }
        }
        List<Key> keys = new ArrayList<>(grouped.keySet());
        keys.sort(DlcFolderMetadata::compare);
        List<Grouped<T>> result = new ArrayList<>();
        for (Key key : keys) {
            String label = String.join("/", key.segments().stream()
                .map(segment -> segment.metadata().displayName(segment.name(), language)).toList());
            result.add(new Grouped<>(identity(key), key.path(), label, List.copyOf(grouped.get(key))));
        }
        return List.copyOf(result);
    }

    public Map<String, Entry> load(Path directory) {
        Path normalized = directory.toAbsolutePath().normalize();
        return cache.computeIfAbsent(normalized, path -> {
            DcObject object = DlcDcConfigIO.read(path.resolve(FILE_NAME), DlcDcConfigIO.Layout.GENERIC);
            if (object == null) return Map.of();
            Map<String, Entry> entries = new LinkedHashMap<>();
            for (var folder : object.entrySet()) {
                if (!(folder.getValue() instanceof DcObject values)) continue;
                int priority = 0;
                var raw = DlcDcConfigIO.getIgnoreCase(values, "priority");
                if (raw instanceof DcNumber number) {
                    try { priority = number.bigDecimalValue().intValueExact(); }
                    catch (ArithmeticException | NumberFormatException ignored) { }
                }
                Map<String, String> names = new TreeMap<>();
                for (var name : values.entrySet()) {
                    if (name.getKey().regionMatches(true, 0, "DisplayName.", 0, 12)
                        && name.getValue() instanceof DcString str)
                        names.put(name.getKey().substring(12).toLowerCase(Locale.ROOT), str.value());
                }
                entries.put(folder.getKey(), new Entry(priority, names));
            }
            return Map.copyOf(entries);
        });
    }

    private Key key(Path source, Path groupDirectory) {
        if (source == null) return new Key("", List.of());
        Path normalized = source.toAbsolutePath().normalize();
        Path root = roots.stream().filter(normalized::startsWith).findFirst().orElse(null);
        Path directory = groupDirectory == null ? normalized.getParent() : groupDirectory.toAbsolutePath().normalize();
        if (directory == null) return new Key("", List.of());
        if (root == null) {
            try {
                String relative = gameDir.relativize(directory).toString().replace('\\', '/');
                return new Key(relative, directorySegments(relative));
            } catch (IllegalArgumentException ignored) {
                return new Key("", List.of());
            }
        }
        boolean remote = directory.startsWith(root.resolve("remote")) || directory.startsWith(root.resolve("downloaded/DLCs"));
        Path origin = directory.startsWith(root.resolve("remote")) ? root.resolve("remote")
            : directory.startsWith(root.resolve("downloaded/DLCs")) ? root.resolve("downloaded/DLCs") : root;
        if (!directory.startsWith(origin)) return new Key("", List.of());
        Path relative = origin.relativize(directory);
        List<Segment> segments = new ArrayList<>();
        Path parent = Path.of("");
        if (!relative.toString().isEmpty()) for (Path part : relative) {
            String name = part.toString();
            Entry local = load(root.resolve(parent)).get(name);
            Entry downloaded = load(root.resolve("remote").resolve(parent)).get(name);
            Entry selected = local != null && downloaded != null && !local.equals(downloaded)
                ? (remote ? downloaded : local) : local != null ? local : downloaded;
            segments.add(new Segment(name, selected == null ? DEFAULT : selected));
            parent = parent.resolve(part);
        }
        return new Key(relative.toString().replace('\\', '/'), List.copyOf(segments));
    }

    private static List<Segment> directorySegments(String path) {
        if (path.isEmpty()) return List.of();
        return java.util.Arrays.stream(path.split("/")).map(name -> new Segment(name, DEFAULT)).toList();
    }

    private static int compare(Key left, Key right) {
        for (int index = 0; index < Math.min(left.segments().size(), right.segments().size()); index++) {
            Segment a = left.segments().get(index), b = right.segments().get(index);
            int priority = Integer.compare(a.metadata().priority(), b.metadata().priority());
            if (priority != 0) return priority;
            int name = a.name().compareTo(b.name());
            if (name != 0) return name;
        }
        int depth = Integer.compare(left.segments().size(), right.segments().size());
        return depth != 0 ? depth : identity(left).compareTo(identity(right));
    }

    private static String identity(Key key) {
        DcArray values = new DcArray();
        values.add(key.path());
        for (Segment segment : key.segments()) {
            DcObject metadata = new DcObject();
            metadata.put("priority", segment.metadata().priority());
            DcObject names = new DcObject();
            new TreeMap<>(segment.metadata().displayNames()).forEach(names::put);
            metadata.put("DisplayName", names);
            values.add(metadata);
        }
        return DcDocuments.writeValue(values);
    }
}
