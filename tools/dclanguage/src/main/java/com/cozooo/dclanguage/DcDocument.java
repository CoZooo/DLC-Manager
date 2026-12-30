package com.cozooo.dclanguage;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class DcDocument {
    private final DcObject root;
    final DcObject original;
    final DcParser.Parsed source;
    final Set<List<String>> sectionPaths = new LinkedHashSet<>();
    final Set<String> entrySections = new LinkedHashSet<>();
    final Map<List<String>, List<String>> renamedFrom = new LinkedHashMap<>();
    private final Set<DcObject> entries = Collections.newSetFromMap(new IdentityHashMap<>());
    private boolean caseSensitive;

    public DcDocument(DcObject root) { this(Objects.requireNonNull(root).deepCopy(), null); }

    DcDocument(DcObject root, DcParser.Parsed source) {
        this.root = root;
        this.original = root.deepCopy();
        this.source = source;
        if (source != null) {
            for (var binding : source.bindings()) {
                if (binding.kind() == DcParser.Kind.ENTRY && !source.sections().containsKey(binding.path())) {
                    entries.add(valueAt(root, binding.path()).asObject());
                }
            }
        }
    }

    boolean isEntry(DcValue value) {
        return value instanceof DcObject object && object.isEmpty() && entries.contains(object);
    }

    public Set<String> entryNames(String category) {
        DcObject section = category(category);
        if (section == null) return Set.of();
        Set<String> names = new LinkedHashSet<>();
        for (var field : section.entrySet()) {
            if (isEntry(field.getValue())) names.add(field.getKey());
        }
        return Collections.unmodifiableSet(names);
    }

    public DcDocument setEntries(String category, Collection<String> names) {
        if (category == null || category.isBlank()) throw new IllegalArgumentException("Category name is blank");
        String key = actualKey(root, category, caseSensitive);
        DcObject section = root.getObject(key);
        if (section == null && root.has(key)) throw new IllegalArgumentException("Category is a value: " + key);
        Set<String> requested = new LinkedHashSet<>(Objects.requireNonNull(names));
        for (String name : requested) {
            if (name == null || name.isEmpty()) throw new IllegalArgumentException("Entry name is empty");
            if (section != null && section.has(name) && !isEntry(section.get(name))) {
                throw new IllegalArgumentException("Entry collides with a field or category: " + name);
            }
        }
        if (section == null) {
            section = new DcObject();
            root.put(key, section);
        }
        section.entrySet().removeIf(field -> {
            if (!isEntry(field.getValue()) || requested.contains(field.getKey())) return false;
            entries.remove(field.getValue());
            return true;
        });
        for (String name : requested) {
            if (section.has(name)) continue;
            DcObject entry = new DcObject();
            entries.add(entry);
            section.put(name, entry);
        }
        entrySections.add(key);
        if (source != null && !original.has(key)) sectionPaths.add(List.of(key));
        return this;
    }

    public DcDocument asSection(String... path) {
        Objects.requireNonNull(path, "Category path");
        if (path.length == 0) throw new IllegalArgumentException("Category path is empty");
        List<String> actual = new ArrayList<>();
        DcObject object = root;
        for (String part : path) {
            if (part == null || part.isBlank()) throw new IllegalArgumentException("Category name is blank");
            String key = actualKey(object, part, caseSensitive);
            DcValue value = object.get(key);
            if (!(value instanceof DcObject childObject)) {
                throw new IllegalArgumentException("Category is missing or is not an object: " + String.join(".", path));
            }
            actual.add(key);
            object = childObject;
        }
        sectionPaths.add(List.copyOf(actual));
        return this;
    }

    public DcObject root() { return root; }
    public DcObject toObject() { return root.deepCopy(); }
    public DcDocument caseSensitive(boolean enabled) { caseSensitive = enabled; return this; }
    public boolean caseSensitive() { return caseSensitive; }
    public DcObject category(String... path) { return objectAt(root, List.of(path), caseSensitive); }
    public DcObject category(DcCategory category) { return objectAt(root, category.path(), category.caseSensitive()); }
    public DcValue get(String category, String field) { return get(List.of(category), field); }

    public DcValue get(List<String> category, String field) {
        DcObject object = objectAt(root, category, caseSensitive);
        return object == null ? null : find(object, field, caseSensitive);
    }

    public <T> T get(DcCategory category, DcField<T> field) {
        DcObject object = category(category);
        DcValue value = object == null ? null : find(object, field.name(), category.caseSensitive());
        return value == null ? field.defaultValue() : field.type().decode(value);
    }

    public String getString(String category, String field) {
        DcValue value = get(category, field);
        return value == null ? null : DcTypes.STRING.decode(value);
    }

    public DcDocument set(String category, String field, DcValue value) { return setAt(List.of(category), field, value, caseSensitive); }
    public DcDocument set(List<String> category, String field, DcValue value) { return setAt(category, field, value, caseSensitive); }
    public DcDocument set(String category, String field, String value) { return set(category, field, DcValue.of(value)); }
    public DcDocument set(String category, String field, boolean value) { return set(category, field, DcBoolean.of(value)); }
    public DcDocument set(String category, String field, Number value) { return set(category, field, DcValue.of(value)); }
    public <T> DcDocument set(DcCategory category, DcField<T> field, T value) { return setAt(category.path(), field.name(), field.type().encode(value), category.caseSensitive()); }

    public boolean renameKey(String category, String oldKey, String newKey) {
        return renameKey(category == null || category.isEmpty() ? List.of() : List.of(category), oldKey, newKey);
    }

    public boolean renameKey(List<String> categoryPath, String oldKey, String newKey) {
        Objects.requireNonNull(categoryPath, "Category path");
        Objects.requireNonNull(oldKey, "Old key");
        Objects.requireNonNull(newKey, "New key");
        if (newKey.isBlank()) throw new IllegalArgumentException("Field name is blank");
        List<String> resolvedCategory = new ArrayList<>(categoryPath.size());
        DcObject object = root;
        for (String part : categoryPath) {
            if (part == null || part.isBlank()) throw new IllegalArgumentException("Category name is blank");
            String actualPart = actualKey(object, part, caseSensitive);
            DcValue child = object.get(actualPart);
            if (!(child instanceof DcObject childObject)) {
                return false;
            }
            resolvedCategory.add(actualPart);
            object = childObject;
        }
        String actualOld = actualKey(object, oldKey, caseSensitive);
        if (!object.has(actualOld)) {
            return false;
        }
        if (actualOld.equals(newKey)) {
            return true;
        }
        String colliding = actualKey(object, newKey, caseSensitive);
        if (object.has(colliding) && !colliding.equals(actualOld)) {
            throw new IllegalArgumentException("Target key already exists: " + newKey);
        }
        object.renameKey(actualOld, newKey);
        List<String> oldPath = DcParser.append(resolvedCategory, actualOld);
        List<String> newPath = DcParser.append(resolvedCategory, newKey);
        remapRenamedPaths(oldPath, newPath);
        return true;
    }

    private void remapRenamedPaths(List<String> oldPath, List<String> newPath) {
        List<String> origin = renamedFrom.remove(oldPath);
        if (origin == null) origin = oldPath;
        if (!origin.equals(newPath)) {
            renamedFrom.put(newPath, origin);
        }
        List<Map.Entry<List<String>, List<String>>> updates = new ArrayList<>();
        var iterator = renamedFrom.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            List<String> current = entry.getKey();
            if (current.size() > oldPath.size() && current.subList(0, oldPath.size()).equals(oldPath)) {
                List<String> rebound = new ArrayList<>(newPath.size() + current.size() - oldPath.size());
                rebound.addAll(newPath);
                rebound.addAll(current.subList(oldPath.size(), current.size()));
                updates.add(Map.entry(List.copyOf(rebound), entry.getValue()));
                iterator.remove();
            }
        }
        for (var entry : updates) {
            if (!entry.getKey().equals(entry.getValue())) {
                renamedFrom.put(entry.getKey(), entry.getValue());
            }
        }
    }

    public DcDocument remove(String category, String field) { return remove(List.of(category), field); }

    public DcDocument remove(List<String> category, String field) {
        DcObject object = objectAt(root, category, caseSensitive);
        if (object != null) object.remove(actualKey(object, field, caseSensitive));
        return this;
    }

    public DcDocument remove(DcCategory category, DcField<?> field) {
        DcObject object = category(category);
        if (object != null) object.remove(actualKey(object, field.name(), category.caseSensitive()));
        return this;
    }

    private DcDocument setAt(List<String> path, String field, DcValue value, boolean exact) {
        if (field == null || field.isBlank()) throw new IllegalArgumentException("Field name is blank");
        DcObject object = root;
        for (String part : path) {
            if (part == null || part.isBlank()) throw new IllegalArgumentException("Category name is blank");
            String actual = actualKey(object, part, exact);
            DcValue existing = object.get(actual);
            if (existing != null && !(existing instanceof DcObject)) throw new IllegalArgumentException("Category is a value: " + part);
            if (existing == null) object.put(actual, new DcObject());
            object = object.getObject(actual);
        }
        object.put(actualKey(object, field, exact), value == null ? DcNull.INSTANCE : value.deepCopy());
        return this;
    }

    public String toText() { return DcDocuments.writeText(this); }
    public String toText(DcWriteOptions options) { return DcDocuments.writeText(this, options); }

    static DcValue find(DcObject object, String key) { return find(object, key, false); }
    private static DcValue find(DcObject object, String key, boolean exact) { return object.get(actualKey(object, key, exact)); }
    static String actualKey(DcObject object, String key) { return actualKey(object, key, false); }

    private static String actualKey(DcObject object, String key, boolean exact) {
        Objects.requireNonNull(key);
        if (exact) return key;
        String match = null;
        for (String candidate : object.keySet()) {
            if (!candidate.equalsIgnoreCase(key)) continue;
            if (match != null) throw new IllegalArgumentException("Ambiguous keys differing only in case: " + key);
            match = candidate;
        }
        return match == null ? key : match;
    }

    static DcObject objectAt(DcObject object, List<String> path) { return objectAt(object, path, false); }

    private static DcObject objectAt(DcObject object, List<String> path, boolean exact) {
        for (String part : path) {
            DcValue value = find(object, part, exact);
            if (!(value instanceof DcObject childObject)) return null;
            object = childObject;
        }
        return object;
    }

    static DcValue valueAt(DcObject root, List<String> path) {
        DcValue value = root;
        for (String part : path) {
            if (!(value instanceof DcObject obj)) return null;
            value = obj.get(part);
            if (value == null) return null;
        }
        return value;
    }
}
