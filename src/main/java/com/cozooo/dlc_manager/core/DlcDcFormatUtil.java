package com.cozooo.dlc_manager.core;

import com.cozooo.dclanguage.DcArray;
import com.cozooo.dclanguage.DcCategoryHeader;
import com.cozooo.dclanguage.DcDocument;
import com.cozooo.dclanguage.DcDocuments;
import com.cozooo.dclanguage.DcObject;
import com.cozooo.dclanguage.DcString;
import com.cozooo.dclanguage.DcValue;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.DosFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class DlcDcFormatUtil {
    private static final Logger LOGGER = Logger.getLogger(DlcDcFormatUtil.class.getName());
    public static final String DC_EXTENSION = ".dc";
    public static final String FOLDER_METADATA_FILE_NAME = "_metadata.dc";
    private static final Set<String> DOWNLOAD_KEYS = Set.of(
        "modrinth_projectid", "modrinth_versionid", "curseforge_projectid", "curseforge_fileid", "directurl", "priority"
    );

    private DlcDcFormatUtil() {
    }

    public static boolean isDcName(String name) {
        if (name == null) {
            return false;
        }
        return name.toLowerCase(Locale.ROOT).endsWith(DC_EXTENSION);
    }

    public static Path toDcPath(Path path) {
        if (path == null) {
            return null;
        }
        String fileName = path.getFileName() == null ? path.toString() : path.getFileName().toString();
        if (isDcName(fileName)) {
            return path;
        }
        String base = stripConfigExtension(fileName);
        Path parent = path.getParent();
        if (parent == null) {
            return Path.of(base + DC_EXTENSION);
        }
        return parent.resolve(base + DC_EXTENSION);
    }

    public static Path resolveConfigPath(Path dir, String baseName) {
        if (dir == null || baseName == null || baseName.isBlank()) {
            return null;
        }
        return dir.resolve(baseName + DC_EXTENSION);
    }

    public static String stripConfigExtension(String name) {
        if (name == null) {
            return "";
        }
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(DC_EXTENSION)) {
            return name.substring(0, name.length() - DC_EXTENSION.length());
        }
        return name;
    }

    public static DcObject read(Path path) {
        if (path == null || !Files.exists(path)) return null;
        try {
            return readNode(readStructuredDocument(path).root());
        } catch (IOException | IllegalArgumentException ignored) {
            return null;
        }
    }

    public static String write(DcObject ordered) {
        if (ordered == null) return "";
        DcObject root = new DcObject();
        updateNode(root, ordered);
        return DcDocuments.writeText(DcDocuments.fromObject(root));
    }

    public static boolean write(Path path, DcObject ordered) {
        return writeDocument(path, ordered, true, false);
    }

    public static boolean writeCanonical(Path path, DcObject ordered) {
        return writeDocument(path, ordered, true, true);
    }

    public static DcObject readGeneric(Path path) {
        var document = readDocument(path);
        return document == null ? null : document.root();
    }

    public static DcDocument readDocument(Path path) {
        if (path == null || !Files.exists(path)) return null;
        try {
            return DcDocuments.read(path);
        } catch (IOException | IllegalArgumentException ignored) {
            return null;
        }
    }

    public static DcValue readElement(Path path) {
        if (path == null || !isDcName(path.getFileName() == null ? null : path.getFileName().toString())) return null;
        return readGeneric(path);
    }

    public static DcObject readObject(Path path) {
        DcValue element = readElement(path);
        return element instanceof DcObject obj ? obj : null;
    }

    public static DcObject readGenericText(String text) {
        if (text == null) return null;
        try {
            return DcDocuments.readText(text).root();
        } catch (IOException | IllegalArgumentException ignored) {
            return null;
        }
    }

    public static String writeGeneric(DcObject obj) {
        return obj == null ? "" : DcDocuments.writeText(DcDocuments.fromObject(obj));
    }

    public static boolean writeGeneric(Path path, DcObject obj) {
        return writeDocument(path, obj, false, false);
    }

    public static boolean writeGenericFresh(Path path, DcObject obj) {
        if (path == null || obj == null) return false;
        try {
            writeDocument(path, DcDocuments.fromObject(obj));
            return true;
        } catch (IOException | IllegalArgumentException | IllegalStateException e) {
            LOGGER.log(Level.WARNING, "Failed to write fresh DC document to " + path + ": " + e.getMessage(), e);
            return false;
        }
    }

    private static boolean writeDocument(Path path, DcObject value, boolean structured, boolean canonicalizeAliases) {
        if (path == null || value == null) return false;
        return editDocument(path, structured, canonicalizeAliases, null, root -> {
            if (structured) {
                DcObject input = value;
                if (canonicalizeAliases) {
                    input = value.deepCopy();
                    DlcDcConfigIO.canonicalizeAliases(input);
                }
                updateNode(root, input, canonicalizeAliases);
            } else {
                root.clear();
                for (var entry : value.entrySet()) root.put(entry.getKey(), entry.getValue().deepCopy());
            }
        });
    }

    public static boolean editRecord(Path path, Consumer<DcObject> edit) {
        return editDocument(path, false, false, null, edit);
    }

    public static void mergeRecord(DcObject root, DcObject changes, String... obsolete) {
        root.keySet().removeIf(key -> {
            for (String alias : obsolete) if (key.equalsIgnoreCase(alias)) return true;
            if (changes.has(key)) return false;
            for (String field : changes.keySet()) if (key.equalsIgnoreCase(field)) return true;
            return false;
        });
        for (var entry : changes.entrySet()) {
            if (entry.getValue().isNull()) root.remove(entry.getKey());
            else root.put(entry.getKey(), entry.getValue());
        }
    }

    static boolean editDocument(Path path, boolean structured, Path seed, Consumer<DcObject> edit) {
        return editDocument(path, structured, false, seed, edit);
    }

    private static boolean editDocument(
        Path path,
        boolean structured,
        boolean canonicalizeAliases,
        Path seed,
        Consumer<DcObject> edit
    ) {
        try {
            DcDocument document = Files.exists(path)
                ? (structured ? readStructuredDocument(path) : DcDocuments.read(path))
                : readDocument(seed);
            if (document == null) document = DcDocuments.create();
            if (structured && canonicalizeAliases) {
                canonicalizeDocumentAliases(document, List.of(), document.root());
            }
            edit.accept(document.root());
            writeDocument(path, document);
            return true;
        } catch (IOException | IllegalArgumentException | IllegalStateException e) {
            LOGGER.log(Level.WARNING, "Failed to write DC document to " + path + ": " + e.getMessage(), e);
            return false;
        }
    }

    public static void writeDocument(Path path, DcDocument document) throws IOException {
        if (path == null) {
            throw new IOException("Target path is null");
        }
        if (document == null) {
            throw new IOException("Document is null");
        }
        try {
            DcDocuments.write(path, document);
        } catch (IOException primaryError) {
            Path target = path.toAbsolutePath().normalize();
            if (Files.isSymbolicLink(target)) {
                try {
                    target = target.toRealPath();
                } catch (IOException ignored) {
                    throw primaryError;
                }
            }
            if (!Files.exists(target) || Files.isDirectory(target)) {
                throw primaryError;
            }
            clearReadOnlyAttribute(target);
            try {
                DcDocuments.write(path, document);
            } catch (IOException retryError) {
                retryError.addSuppressed(primaryError);
                throw retryError;
            }
        }
    }

    private static void clearReadOnlyAttribute(Path target) {
        if (!Files.exists(target)) {
            return;
        }
        try {
            DosFileAttributeView dosView = Files.getFileAttributeView(target, DosFileAttributeView.class);
            if (dosView != null) {
                dosView.setReadOnly(false);
            }
        } catch (IOException | UnsupportedOperationException | SecurityException ignored) {
        }
        try {
            PosixFileAttributeView posixView = Files.getFileAttributeView(target, PosixFileAttributeView.class);
            if (posixView != null) {
                Set<PosixFilePermission> permissions = new HashSet<>(posixView.readAttributes().permissions());
                if (permissions.add(PosixFilePermission.OWNER_WRITE)) {
                    posixView.setPermissions(permissions);
                }
            }
        } catch (IOException | UnsupportedOperationException | SecurityException ignored) {
        }
    }

    private static DcDocument readStructuredDocument(Path path) throws IOException {
        try {
            DcDocument direct = DcDocuments.read(path);
            String text = direct.toText();
            String rewritten = rewriteLegacyHeaders(text);
            return rewritten.equals(text) ? direct : DcDocuments.readText(rewritten);
        } catch (IOException parseError) {
            String text = Files.readString(path, StandardCharsets.UTF_8);
            String rewritten = rewriteLegacyHeaders(text);
            if (rewritten.equals(text)) {
                throw parseError;
            }
            return DcDocuments.readText(rewritten);
        }
    }

    private static String rewriteLegacyHeaders(String text) throws IOException {
        List<DcCategoryHeader> headers = DcDocuments.categoryHeaders(text);
        ArrayDeque<HeaderFrame> frames = new ArrayDeque<>();
        Set<List<String>> branches = new HashSet<>();
        StringBuilder rewritten = new StringBuilder(text.length());
        int copied = 0;
        for (int index = 0; index < headers.size(); index++) {
            DcCategoryHeader header = headers.get(index);
            while (!frames.isEmpty() && frames.peek().indentation() >= header.indentation()) frames.pop();
            HeaderFrame parent = frames.peek();
            List<String> node = parent == null ? List.of() : parent.node();
            List<String> names = header.names();
            String raw = text.substring(header.start(), header.end());
            boolean dependency = names.size() > 1 && names.get(0).equalsIgnoreCase("dependencies");
            boolean nestedHeader = index + 1 < headers.size()
                && headers.get(index + 1).indentation() > header.indentation()
                && headers.get(index + 1).names().size() == 1
                && isSection(headers.get(index + 1).names().get(0));
            boolean quotedPath = raw.indexOf('"') >= 0 || raw.indexOf('\'') >= 0;
            boolean completePath = names.size() > 2 && (quotedPath
                || names.subList(2, names.size()).stream().anyMatch(DlcDcFormatUtil::isSection)
                || branches.stream().anyMatch(branch -> startsWith(names, branch) && names.size() > branch.size()));
            boolean relationChild = parent != null && parent.relation() != null
                && !isSection(names.get(0)) && !dependency;
            String replacement = null;
            String relation = null;
            if (dependency && (names.size() == 2 || !completePath || nestedHeader && !quotedPath)) {
                String identifier = String.join(".", names.subList(1, names.size()));
                node = append(node, names.get(0), identifier);
                branches.add(node);
                replacement = formatHeader(node);
            } else if (relationChild) {
                node = append(node, parent.relation(), String.join(".", names));
                branches.add(node);
                if (header.bracketed()) replacement = formatHeader(node);
            } else if (names.size() > 1) {
                String last = names.get(names.size() - 1);
                if (isSection(last)) {
                    node = List.copyOf(names.subList(0, names.size() - 1));
                    if (node.size() > 1 && node.get(0).equalsIgnoreCase("dependencies")) branches.add(node);
                    if (last.equalsIgnoreCase("dependencies") || last.equalsIgnoreCase("conflicts")) relation = last;
                } else if (names.get(names.size() - 2).equalsIgnoreCase("dependencies")) {
                    node = names;
                    branches.add(node);
                } else {
                    int depth = -1;
                    for (List<String> branch : branches) {
                        if (startsWith(names, branch) && branch.size() > depth) {
                            node = branch;
                            depth = branch.size();
                        }
                    }
                }
            } else if (names.get(0).equalsIgnoreCase("dependencies") || names.get(0).equalsIgnoreCase("conflicts")) {
                relation = names.get(0);
            }
            frames.push(new HeaderFrame(header.indentation(), node, relation));
            if (replacement != null && !replacement.equals(raw)) {
                rewritten.append(text, copied, header.start()).append(replacement);
                copied = header.end();
            }
        }
        return copied == 0 ? text : rewritten.append(text, copied, text.length()).toString();
    }

    private static void canonicalizeDocumentAliases(DcDocument document, List<String> path, DcObject container) {
        if (container == null) {
            return;
        }
        deduplicateContainerAliases(container);
        for (String key : new ArrayList<>(container.keySet())) {
            String canonical = canonicalAliasKey(key);
            if (canonical != null && !canonical.equals(key)) {
                document.renameKey(path, key, canonical);
            }
        }
        for (var entry : new ArrayList<>(container.entrySet())) {
            String key = entry.getKey();
            if (!(entry.getValue() instanceof DcObject child)) {
                continue;
            }
            if (key.equalsIgnoreCase("basic") || key.equalsIgnoreCase("download")) {
                canonicalizeDocumentAliases(document, appendSegment(path, key), child);
            } else if (key.equalsIgnoreCase("dependencies") || key.equalsIgnoreCase("conflicts")) {
                List<String> relationPath = appendSegment(path, key);
                for (var relEntry : new ArrayList<>(child.entrySet())) {
                    if (relEntry.getValue() instanceof DcObject branch) {
                        canonicalizeDocumentAliases(document, appendSegment(relationPath, relEntry.getKey()), branch);
                    }
                }
            }
        }
    }

    private static List<String> appendSegment(List<String> path, String segment) {
        List<String> result = new ArrayList<>(path.size() + 1);
        result.addAll(path);
        result.add(segment);
        return List.copyOf(result);
    }

    private static String canonicalAliasKey(String key) {
        return switch (key.toLowerCase(Locale.ROOT)) {
            case "file_name", "filename" -> "source";
            case "appliedtarget" -> "target";
            case "ishidden" -> "hidden";
            default -> null;
        };
    }

    private static List<String> append(List<String> path, String category, String identifier) {
        List<String> result = new ArrayList<>(path);
        result.add(category);
        result.add(identifier);
        return List.copyOf(result);
    }

    private static boolean startsWith(List<String> path, List<String> prefix) {
        return path.size() >= prefix.size() && path.subList(0, prefix.size()).equals(prefix);
    }

    private static String formatHeader(List<String> path) {
        List<String> names = new ArrayList<>();
        for (String name : path) names.add(name.matches("[A-Za-z_][A-Za-z0-9_-]*") ? name : DcDocuments.writeValue(DcString.quoted(name)));
        return "[" + String.join(".", names) + "]";
    }

    private record HeaderFrame(int indentation, List<String> node, String relation) {
    }

    private static DcObject readNode(DcObject document) {
        DcObject out = new DcObject();
        for (var entry : document.entrySet()) {
            if (!isSection(entry.getKey())) putPreferred(out, entry.getKey(), entry.getValue().deepCopy());
        }
        for (String section : List.of("download", "basic")) {
            DcObject fields = object(document, section);
            if (fields != null) {
                for (var entry : fields.entrySet()) putPreferred(out, entry.getKey(), entry.getValue().deepCopy());
            }
        }
        for (String relation : List.of("dependencies", "conflicts")) {
            DcObject entries = new DcObject();
            collectRelation(get(out, relation), entries);
            collectRelation(get(document, relation), entries);
            put(out, relation, entries.isEmpty() ? DcString.of("") : entries);
        }
        for (String section : List.of("DisplayName", "tip")) {
            DcValue value = get(document, section);
            if (value != null) put(out, section, value.deepCopy());
            else if (get(out, section) == null) out.put(section, new DcObject());
        }
        return out;
    }

    private static void collectRelation(DcValue value, DcObject entries) {
        if (value == null || value.isNull()) return;
        if (value.isScalar()) {
            for (String name : value.asString().split("[,\\n\\r]+")) {
                String trimmed = name.trim();
                if (!trimmed.isEmpty()) entries.put(trimmed, trimmed);
            }
        } else if (value instanceof DcArray array) {
            for (DcValue child : array) collectRelation(child, entries);
        } else if (value instanceof DcObject obj) {
            for (var entry : obj.entrySet()) {
                DcValue child = entry.getValue();
                if (child instanceof DcObject childObj) {
                    entries.put(entry.getKey(), childObj.isEmpty()
                        ? DcString.of(entry.getKey()) : readNode(childObj));
                } else if (child.isNull()) {
                    entries.put(entry.getKey(), entry.getKey());
                } else {
                    collectRelation(child, entries);
                }
            }
        }
    }

    private static void updateNode(DcObject document, DcObject value) {
        updateNode(document, value, false);
    }

    private static void updateNode(DcObject document, DcObject value, boolean canonicalizeAliases) {
        DcObject previous = readNode(document);
        for (var entry : previous.entrySet()) {
            if (get(value, entry.getKey()) == null) removeField(document, entry.getKey());
        }
        if (canonicalizeAliases) {
            deduplicateSiblingAliases(document);
        }
        for (var entry : value.entrySet()) {
            String key = entry.getKey();
            DcValue current = entry.getValue();
            DcValue before = get(previous, key);
            if (before != null && before.equals(current) && actualKey(previous, key).equals(key)) continue;
            if (key.equalsIgnoreCase("dependencies") || key.equalsIgnoreCase("conflicts")) {
                DcObject relation = writeRelation(current, object(document, key), canonicalizeAliases);
                String spelling = actualKey(document, key);
                removeField(document, key);
                if (!relation.isEmpty()) document.put(spelling, relation);
                continue;
            }
            DcObject container = fieldContainer(document, key);
            if (container == null) {
                if (current instanceof DcObject currentObj && !isSection(key)) {
                    container = document;
                } else if (key.equalsIgnoreCase("DisplayName") || key.equalsIgnoreCase("tip")) {
                    if (current instanceof DcObject currentObj && currentObj.isEmpty()) continue;
                    container = document;
                } else {
                    String section = DOWNLOAD_KEYS.contains(key.toLowerCase(Locale.ROOT)) ? "download" : "basic";
                    container = object(document, section);
                    if (container == null) {
                        container = new DcObject();
                        document.put(actualKey(document, section), container);
                    }
                }
            }
            put(container, key, current.deepCopy());
        }
    }

    private static DcObject writeRelation(DcValue value, DcObject original, boolean canonicalizeAliases) {
        DcObject semantic = new DcObject();
        collectRelation(value, semantic);
        DcObject out = new DcObject();
        for (var entry : semantic.entrySet()) {
            DcValue child = entry.getValue();
            DcValue before = original == null ? null : original.get(entry.getKey());
            if (child instanceof DcObject childObj) {
                DcObject branch = before instanceof DcObject beforeObj ? beforeObj.deepCopy() : new DcObject();
                updateNode(branch, childObj, canonicalizeAliases);
                out.put(entry.getKey(), branch);
            } else {
                out.put(entry.getKey(), before != null && (!(before instanceof DcObject beforeObj) || beforeObj.isEmpty())
                    ? before.deepCopy() : new DcObject());
            }
        }
        return out;
    }

    private static DcObject fieldContainer(DcObject document, String key) {
        for (String section : List.of("basic", "download")) {
            DcObject fields = object(document, section);
            if (fields != null && get(fields, key) != null) return fields;
        }
        return !key.equalsIgnoreCase("basic") && !key.equalsIgnoreCase("download") && get(document, key) != null ? document : null;
    }

    private static void removeField(DcObject document, String key) {
        for (String section : List.of("basic", "download")) {
            DcObject fields = object(document, section);
            if (fields != null) fields.remove(actualKey(fields, key));
        }
        if (!key.equalsIgnoreCase("basic") && !key.equalsIgnoreCase("download")) document.remove(actualKey(document, key));
    }

    private static boolean isSection(String key) {
        return key.equalsIgnoreCase("basic") || key.equalsIgnoreCase("download")
            || key.equalsIgnoreCase("dependencies") || key.equalsIgnoreCase("conflicts")
            || key.equalsIgnoreCase("DisplayName") || key.equalsIgnoreCase("tip");
    }

    private static DcObject object(DcObject value, String key) {
        DcValue found = get(value, key);
        return found instanceof DcObject obj ? obj : null;
    }

    private static DcValue get(DcObject value, String key) {
        return value.get(actualKey(value, key));
    }

    private static void put(DcObject value, String key, DcValue element) {
        String existing = actualKey(value, key);
        if (existing.equals(key)) {
            value.put(key, element);
            return;
        }
        DcObject rebuilt = new DcObject();
        for (var entry : value.entrySet()) {
            if (entry.getKey().equals(existing)) rebuilt.put(key, element);
            else rebuilt.put(entry.getKey(), entry.getValue());
        }
        value.clear();
        rebuilt.entrySet().forEach(entry -> value.put(entry.getKey(), entry.getValue()));
    }

    private static void putPreferred(DcObject value, String key, DcValue element) {
        String existing = actualKey(value, key);
        if (!existing.equals(key) && aliasRank(existing) < aliasRank(key)) {
            return;
        }
        put(value, key, element);
    }

    private static void deduplicateSiblingAliases(DcObject document) {
        deduplicateContainerAliases(document);
        for (String section : List.of("basic", "download")) {
            DcObject fields = object(document, section);
            if (fields != null) deduplicateContainerAliases(fields);
        }
    }

    private static void deduplicateContainerAliases(DcObject container) {
        List<String> keys = new ArrayList<>(container.keySet());
        java.util.Map<String, String> bestByCanonical = new java.util.HashMap<>();
        for (String key : keys) {
            String canonical = canonicalAliasKey(key);
            if (canonical == null) {
                String lower = key.toLowerCase(Locale.ROOT);
                if (lower.equals("source") || lower.equals("target") || lower.equals("hidden")) {
                    canonical = lower;
                }
            }
            if (canonical == null) continue;
            String existing = bestByCanonical.get(canonical);
            if (existing == null || aliasRank(key) < aliasRank(existing)) {
                bestByCanonical.put(canonical, key);
            }
        }
        for (String key : keys) {
            String canonical = canonicalAliasKey(key);
            if (canonical == null) continue;
            String best = bestByCanonical.get(canonical);
            if (best != null && !best.equals(key)) {
                container.remove(key);
            }
        }
    }

    private static int aliasRank(String key) {
        return switch (key.toLowerCase(Locale.ROOT)) {
            case "source", "target", "hidden" -> 0;
            case "file_name", "appliedtarget", "ishidden" -> 1;
            case "filename" -> 2;
            default -> Integer.MAX_VALUE;
        };
    }

    private static String actualKey(DcObject value, String key) {
        if (value.has(key)) return key;
        for (String candidate : value.keySet()) if (candidate.equalsIgnoreCase(key)) return candidate;
        java.util.List<String> aliases = switch (key.toLowerCase(Locale.ROOT)) {
            case "source", "file_name", "filename" -> java.util.List.of("source", "file_name", "filename");
            case "target", "appliedtarget" -> java.util.List.of("target", "appliedTarget");
            case "hidden", "ishidden" -> java.util.List.of("hidden", "isHidden");
            default -> java.util.List.of();
        };
        for (String alias : aliases) {
            for (String candidate : value.keySet()) if (candidate.equalsIgnoreCase(alias)) return candidate;
        }
        return key;
    }
}
