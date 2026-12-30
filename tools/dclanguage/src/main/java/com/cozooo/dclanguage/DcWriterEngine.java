package com.cozooo.dclanguage;

import static com.cozooo.dclanguage.generated.DcGeneratedSyntax.*;
import static com.cozooo.dclanguage.DcSyntaxRuntime.*;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

class DcWriterEngine {
    private final DcDocument document;
    private final String text;
    private final String newline;
    private final Map<List<String>, DcParser.Binding> values = new LinkedHashMap<>();
    private final List<Edit> edits = new ArrayList<>();
    private final Map<List<String>, DcValue> originals = new LinkedHashMap<>();
    private final Map<List<String>, DcValue> updated = new LinkedHashMap<>();
    private final Set<DcParser.Binding> deleted = new HashSet<>();
    private final Map<List<String>, Map<String, DcValue>> additions = new LinkedHashMap<>();
    private final Set<List<String>> forcedSections = new HashSet<>();
    private final Map<List<String>, DcObject> sectionAdditions = new LinkedHashMap<>();
    private final Map<List<String>, List<String>> activeRenames = new LinkedHashMap<>();
    private final Map<List<String>, List<String>> renamedTo = new LinkedHashMap<>();
    private final Map<List<String>, String> renamedBindings = new LinkedHashMap<>();

    protected DcWriterEngine(DcDocument document) {
        this.document = document;
        this.text = document.source.text();
        this.newline = document.source.newline();
        for (List<String> path : document.sectionPaths) {
            if (!hasSectionHeader(path)) forcedSections.add(path);
        }
        for (DcParser.Binding binding : document.source.bindings()) {
            if (binding.kind() == DcParser.Kind.SECTION) continue;
            values.put(binding.path(), binding);
            try {
                DcValue original = binding.kind() == DcParser.Kind.ENTRY ? new DcObject()
                    : DcParser.parse("value " + TOKEN_ASSIGNMENT + " " + text.substring(binding.valueStart(), binding.valueEnd())).root().get("value");
                originals.put(binding.path(), original);
                updated.put(binding.path(), original.deepCopy());
            } catch (DcParseException exception) { throw new IllegalStateException("Cannot read recorded value", exception); }
        }
        initRenames();
    }

    private void initRenames() {
        for (var entry : document.renamedFrom.entrySet()) {
            List<String> newPath = entry.getKey();
            List<String> oldPath = entry.getValue();
            if (newPath.isEmpty() || oldPath.isEmpty()) continue;
            if (!parentPath(newPath).equals(parentPath(oldPath))) continue;
            DcParser.Binding binding = values.get(oldPath);
            if (binding == null || binding.keyStart() < 0 || binding.keyEnd() < binding.keyStart()) continue;
            if (hasChildBindings(oldPath) || touchesForcedSection(newPath) || touchesForcedSection(oldPath)) continue;
            if (DcDocument.valueAt(document.original, oldPath) == null) continue;
            if (DcDocument.valueAt(document.root(), newPath) == null) continue;
            if (DcDocument.valueAt(document.root(), oldPath) != null) continue;
            if (renamedTo.containsKey(oldPath)) continue;
            activeRenames.put(newPath, oldPath);
            renamedTo.put(oldPath, newPath);
        }
    }

    private boolean hasChildBindings(List<String> path) {
        for (DcParser.Binding binding : document.source.bindings()) {
            if (binding.path().size() > path.size() && startsWith(binding.path(), path)) return true;
        }
        return false;
    }

    private boolean touchesForcedSection(List<String> path) {
        for (List<String> section : forcedSections) {
            if (startsWith(section, path) || startsWith(path, section)) return true;
        }
        return false;
    }

    static String preserve(DcDocument document) {
        if (document.entrySections.isEmpty() && document.sectionPaths.isEmpty() && document.renamedFrom.isEmpty() && DcValues.same(document.original, document.root())) {
            return document.source.text();
        }
        DcWriterEngine writer = new DcWriterEngine(document);
        if (document.entrySections.isEmpty() && writer.forcedSections.isEmpty() && writer.activeRenames.isEmpty() && DcValues.same(document.original, document.root())) {
            return document.source.text();
        }
        writer.compare(List.of(), document.original, document.root());
        return writer.apply();
    }

    private void compare(List<String> path, DcValue previous, DcValue current) {
        if (forcedSections.contains(path)) {
            remove(path);
            sectionAdditions.put(path, current.asObject());
            return;
        }
        boolean requestedBelow = forcedSections.stream().anyMatch(section -> startsWith(section, path));
        boolean renamesBelow = activeRenames.keySet().stream().anyMatch(renamed -> startsWith(renamed, path))
            || renamedTo.keySet().stream().anyMatch(renamed -> startsWith(renamed, path));
        if (DcValues.same(previous, current) && !requestedBelow && !renamesBelow) return;
        if (previous == null) {
            if (requestedBelow && current instanceof DcObject obj) {
                for (var entry : obj.entrySet()) compare(DcParser.append(path, entry.getKey()), null, entry.getValue());
            } else add(path, current);
            return;
        }
        if (current == null) { remove(path); return; }
        if (requestedBelow && !previous.isObject() && current instanceof DcObject obj) {
            remove(path);
            for (var entry : obj.entrySet()) compare(DcParser.append(path, entry.getKey()), null, entry.getValue());
            return;
        }
        if (previous instanceof DcObject prevObj && current instanceof DcObject currObj) {
            for (var entry : prevObj.entrySet()) {
                List<String> childPath = DcParser.append(path, entry.getKey());
                if (renamedTo.containsKey(childPath)) continue;
                compare(childPath, entry.getValue(), currObj.get(entry.getKey()));
            }
            for (var entry : currObj.entrySet()) {
                List<String> childPath = DcParser.append(path, entry.getKey());
                List<String> origin = activeRenames.get(childPath);
                if (origin != null) {
                    renamedBindings.put(origin, entry.getKey());
                    if (!DcValues.same(originals.get(origin), entry.getValue())) {
                        updated.put(origin, entry.getValue().deepCopy());
                        removeBindings(origin, false);
                    }
                    continue;
                }
                if (!prevObj.has(entry.getKey())) compare(childPath, null, entry.getValue());
            }
            return;
        }
        if (values.containsKey(path)) {
            updated.put(path, current.deepCopy());
            removeBindings(path, false);
            return;
        }
        List<String> owner = owner(path, true);
        if (owner != null) {
            updateOwned(owner, path, current);
            removeBindings(path, true);
        } else {
            remove(path);
            add(path, current);
        }
    }

    private void remove(List<String> path) {
        removeBindings(path, true);
        List<String> owner = owner(path, true);
        if (owner != null) updateOwned(owner, path, null);
    }

    private void removeBindings(List<String> path, boolean includeSelf) {
        for (DcParser.Binding binding : document.source.bindings()) {
            if (!startsWith(binding.path(), path)) continue;
            if (!includeSelf && binding.path().equals(path) && binding.kind() != DcParser.Kind.SECTION) continue;
            if (!deleted.add(binding)) continue;
            int start = binding.start() == 0 && text.startsWith("\uFEFF") ? 1 : binding.start();
            String comments = retainedComments(text.substring(start, binding.end()), binding.indent());
            edits.add(new Edit(start, binding.end(), comments));
        }
    }

    private void add(List<String> path, DcValue value) {
        List<String> owner = document.isEntry(value) ? null : owner(path, false);
        if (owner != null) { updateOwned(owner, path, value); return; }
        List<String> parent = path.subList(0, path.size() - 1);
        additions.computeIfAbsent(parent, ignored -> new LinkedHashMap<>()).put(last(path), value);
    }

    private List<String> owner(List<String> path, boolean existing) {
        List<String> owner = null;
        for (var entry : originals.entrySet()) {
            List<String> candidate = entry.getKey();
            if (candidate.size() >= path.size() || !startsWith(path, candidate) || deleted.contains(values.get(candidate))) continue;
            List<String> relative = path.subList(candidate.size(), path.size());
            DcValue value = entry.getValue();
            if (!(value instanceof DcObject objectValue)) continue;
            if (existing) {
                if (DcDocument.valueAt(objectValue, relative) == null) continue;
            } else {
                List<String> parent = path.subList(0, path.size() - 1);
                boolean hasSection = document.source.sections().keySet().stream()
                    .anyMatch(section -> section.size() >= candidate.size() && startsWith(parent, section));
                if (hasSection) continue;
            }
            if (owner == null || candidate.size() > owner.size()) owner = candidate;
        }
        return owner;
    }

    private void updateOwned(List<String> owner, List<String> path, DcValue value) {
        DcObject object = updated.get(owner).asObject();
        for (int i = owner.size(); i < path.size() - 1; i++) {
            String name = path.get(i);
            if (!object.has(name)) object.put(name, new DcObject());
            object = object.getObject(name);
        }
        if (value == null) object.remove(last(path));
        else object.put(last(path), value.deepCopy());
    }

    private void replaceValues() {
        for (var entry : updated.entrySet()) {
            List<String> path = entry.getKey();
            DcParser.Binding binding = values.get(path);
            if (deleted.contains(binding)) continue;
            String renamedKey = renamedBindings.get(path);
            boolean valueChanged = !DcValues.same(originals.get(path), entry.getValue());
            boolean listEntry = binding.kind() == DcParser.Kind.ENTRY && path.size() == 2
                && document.entrySections.contains(path.get(0)) && !document.source.sections().containsKey(path);
            if (renamedKey == null && !valueChanged && !listEntry) continue;
            DcValue current = entry.getValue();
            if (binding.kind() == DcParser.Kind.VALUE) {
                int start = binding.start() == 0 && text.startsWith("\uFEFF") ? 1 : binding.start();
                if (!valueChanged) {
                    edits.add(new Edit(binding.keyStart(), binding.keyEnd(), formatKey(renamedKey)));
                } else {
                    String raw = text.substring(binding.valueStart(), binding.valueEnd());
                    String value = formatValue(current, raw);
                    String comments = retainedComments(raw, binding.indent());
                    String head = renamedKey == null
                        ? text.substring(start, binding.valueStart())
                        : text.substring(start, binding.keyStart())
                            + formatKey(renamedKey)
                            + text.substring(binding.keyEnd(), binding.valueStart());
                    edits.add(new Edit(start, binding.valueEnd(), comments + head + value));
                }
            } else {
                if (!valueChanged && current instanceof DcObject obj && obj.isEmpty()) {
                    String name = renamedKey != null ? renamedKey : last(path);
                    String formatted = listEntry ? quote(name) : formatKey(name);
                    if (!text.substring(binding.keyStart(), binding.keyEnd()).equals(formatted)) {
                        edits.add(new Edit(binding.keyStart(), binding.keyEnd(), formatted));
                    }
                } else {
                    String keyText = formatKey(renamedKey != null ? renamedKey : last(binding.path()));
                    String replacement = binding.indent() + keyText + " " + TOKEN_ASSIGNMENT + " " + formatValue(current, "");
                    int end = binding.commentStart() < 0 ? contentEnd(binding.end()) : binding.commentStart();
                    if (binding.commentStart() >= 0) replacement += " ";
                    int start = binding.start() == 0 && text.startsWith("\uFEFF") ? 1 : binding.start();
                    edits.add(new Edit(start, end, replacement));
                }
            }
        }
    }

    private String apply() {
        replaceValues();
        Map<Integer, StringBuilder> insertions = new TreeMap<>();
        for (var entry : additions.entrySet()) {
            List<String> path = entry.getKey();
            DcParser.Section section = document.source.sections().get(path);
            boolean existing = section != null && (path.isEmpty() || !insideRemoval(section.headerEnd));
            int offset = existing ? section.insertAt : text.length();
            StringBuilder addition = insertions.computeIfAbsent(offset, ignored -> new StringBuilder());
            if (!existing) {
                appendHeaderPath(addition, path, newline);
            }
            String indent = existing ? section.indent() : sectionIndent(path);
            String entryIndent = existing && section.bodyIndent == null && hasSectionHeader(path) ? section.headerIndent : indent;
            for (var value : entry.getValue().entrySet()) {
                String lineIndent = document.isEntry(value.getValue()) ? entryIndent : indent;
                writeField(addition, document, value, lineIndent, newline);
            }
        }
        for (var entry : sectionAdditions.entrySet()) {
            StringBuilder section = new StringBuilder();
            if (!policy("allowDottedCategories") && entry.getKey().size() > 1) {
                appendHeaderPath(section, entry.getKey().subList(0, entry.getKey().size() - 1), "\n");
            }
            writeObject(section, document, entry.getValue(), entry.getKey());
            StringBuilder addition = insertions.computeIfAbsent(text.length(), ignored -> new StringBuilder());
            if (!addition.isEmpty()) addition.append(newline);
            addition.append(section.toString().replace("\n", newline));
        }
        for (var entry : insertions.entrySet()) {
            String prefix = entry.getKey() > 0 && text.charAt(entry.getKey() - 1) != '\n' && text.charAt(entry.getKey() - 1) != '\r' && text.charAt(entry.getKey() - 1) != '\uFEFF' ? newline : "";
            edits.add(new Edit(entry.getKey(), entry.getKey(), prefix + entry.getValue()));
        }
        edits.sort(Comparator.comparingInt(Edit::start).thenComparingInt(Edit::end));
        StringBuilder result = new StringBuilder();
        int cursor = 0;
        for (Edit edit : edits) {
            if (edit.start() < cursor) throw new IllegalStateException("Overlapping document changes");
            result.append(text, cursor, edit.start()).append(edit.value());
            cursor = edit.end();
        }
        return result.append(text, cursor, text.length()).toString();
    }

    private static void appendHeaderPath(StringBuilder out, List<String> path, String newline) {
        if (policy("allowDottedCategories")) {
            out.append(TOKEN_CATEGORY_OPEN).append(formatPath(path)).append(TOKEN_CATEGORY_CLOSE).append(newline);
        } else {
            for (int index = 0; index < path.size(); index++) {
                out.append(" ".repeat(index * integer("indentWidth"))).append(TOKEN_CATEGORY_OPEN)
                    .append(formatKey(path.get(index))).append(TOKEN_CATEGORY_CLOSE).append(newline);
            }
        }
    }

    private static String sectionIndent(List<String> path) {
        return policy("allowDottedCategories") || path.isEmpty() ? "" : " ".repeat((path.size() - 1) * integer("indentWidth"));
    }

    private boolean hasSectionHeader(List<String> path) {
        for (DcParser.Binding binding : document.source.bindings()) {
            if (binding.kind() != DcParser.Kind.SECTION || !binding.path().equals(path)) continue;
            int start = binding.start();
            if (start == 0 && text.startsWith("\uFEFF")) start++;
            while (start < binding.end() && Character.isWhitespace(text.charAt(start))) start++;
            if (start < binding.end() && text.startsWith(TOKEN_CATEGORY_OPEN, start)) return true;
        }
        return false;
    }

    private boolean insideRemoval(int offset) {
        return edits.stream().anyMatch(edit -> edit.start() < offset && offset < edit.end());
    }

    private int contentEnd(int end) {
        if (end > 0 && text.charAt(end - 1) == '\n') end--;
        if (end > 0 && text.charAt(end - 1) == '\r') end--;
        return end;
    }

    private String retainedComments(String source, String indent) {
        return retainedComments(source, indent, newline);
    }

    static String retainedComments(String source, String indent, String newline) {
        StringBuilder comments = new StringBuilder();
        for (int i = 0; i < source.length();) {
            if (stringAt(source, i) != null) {
                int end = quotedEnd(source, i);
                i = end < 0 ? source.length() : end;
            } else if (commentAt(source, i)) {
                int end = i;
                while (end < source.length() && source.charAt(end) != '\r' && source.charAt(end) != '\n') end++;
                comments.append(indent).append(source, i, end).append(newline);
                i = end;
            } else i++;
        }
        return comments.toString();
    }

    static String normalize(DcDocument document) {
        StringBuilder out = new StringBuilder();
        writeObject(out, document, document.root(), List.of());
        return out.toString();
    }

    private static void writeObject(StringBuilder out, DcDocument document, DcObject object, List<String> path) {
        boolean qualified = policy("allowDottedCategories");
        String indent = sectionIndent(path);
        if (!path.isEmpty()) {
            if (!out.isEmpty()) out.append('\n');
            String header = qualified ? formatPath(path) : formatKey(last(path));
            out.append(indent).append(TOKEN_CATEGORY_OPEN).append(header).append(TOKEN_CATEGORY_CLOSE).append('\n');
        }
        for (var entry : object.entrySet()) {
            if (!entry.getValue().isObject() || document.isEntry(entry.getValue())) {
                writeField(out, document, entry, indent, "\n");
            }
        }
        for (var entry : object.entrySet()) {
            if (entry.getValue() instanceof DcObject child && !document.isEntry(child)) {
                writeObject(out, document, child, DcParser.append(path, entry.getKey()));
            }
        }
    }

    private static void writeField(StringBuilder out, DcDocument document, Map.Entry<String, DcValue> field, String indent, String newline) {
        out.append(indent);
        if (document.isEntry(field.getValue())) {
            out.append(quote(field.getKey()));
        } else {
            out.append(formatKey(field.getKey())).append(" ").append(TOKEN_ASSIGNMENT).append(" ")
                .append(formatValue(field.getValue(), ""));
        }
        out.append(newline);
    }

    static String formatValue(DcValue value, String original) {
        if (value == null || value.isNull()) { requireType("null"); return NULL_LITERAL; }
        if (value instanceof DcBoolean bool) { requireType("boolean"); return bool.value() ? TRUE_LITERAL : FALSE_LITERAL; }
        if (value instanceof DcNumber num) {
            requireType("number");
            String number = num.raw();
            if (!number.matches(NUMBER_PATTERN)) number = num.value().toString();
            if (!number.matches(NUMBER_PATTERN)) throw new IllegalStateException("Number does not match the generated number rule");
            return number;
        }
        if (value instanceof DcString str) {
            requireType("string");
            return DcSyntaxRuntime.quote(str.value(), original);
        }
        if (value instanceof DcArray array) {
            requireType("array");
            return array.asList().stream().map(item -> formatValue(item, ""))
                .collect(Collectors.joining(TOKEN_ITEM_SEPARATOR + " ", TOKEN_ARRAY_OPEN, TOKEN_ARRAY_CLOSE));
        }
        requireType("object");
        return value.asObject().entrySet().stream()
            .map(entry -> quote(entry.getKey()) + TOKEN_OBJECT_SEPARATOR + " " + formatValue(entry.getValue(), ""))
            .collect(Collectors.joining(TOKEN_ITEM_SEPARATOR + " ", TOKEN_OBJECT_OPEN, TOKEN_OBJECT_CLOSE));
    }

    private static void requireType(String type) {
        if (!VALUE_TYPES.contains(type)) throw new IllegalStateException("Value type is disabled: " + type);
    }

    static String formatHeader(List<String> path) {
        if (path.isEmpty()) throw new IllegalArgumentException("A category header needs a path");
        StringBuilder header = new StringBuilder();
        appendHeaderPath(header, path, "\n");
        return header.substring(0, header.length() - 1);
    }

    private static String formatPath(List<String> path) { return path.stream().map(DcWriterEngine::formatKey).collect(Collectors.joining(TOKEN_CATEGORY_SEPARATOR)); }
    static String formatKey(String key) { return key.matches(BARE_KEY_PATTERN) ? key : quote(key); }
    private static String quote(String value) { return DcSyntaxRuntime.quote(value, ""); }
    private static String last(List<String> path) { return path.get(path.size() - 1); }
    private static List<String> parentPath(List<String> path) { return path.subList(0, path.size() - 1); }
    private static boolean startsWith(List<String> path, List<String> prefix) { return path.size() >= prefix.size() && path.subList(0, prefix.size()).equals(prefix); }
    private record Edit(int start, int end, String value) { }
}
