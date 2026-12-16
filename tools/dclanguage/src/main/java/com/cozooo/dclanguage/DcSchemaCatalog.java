package com.cozooo.dclanguage;

import com.cozooo.dclanguage.generated.DcGeneratedSyntax;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.net.URI;
import java.util.*;
import java.util.regex.Pattern;

public final class DcSchemaCatalog {
    public record Field(String name, String type, boolean required, String description, List<String> enumValues, DcObject constraints, DcValue defaultValue) {
        public Field {
            enumValues = List.copyOf(enumValues);
            constraints = constraints == null ? new DcObject() : constraints.deepCopy();
            defaultValue = defaultValue == null ? null : defaultValue.deepCopy();
        }
    }
    public record Category(List<String> path, boolean required, String description, List<Field> fields) {
        public Category { path = List.copyOf(path); fields = List.copyOf(fields); }
    }
    public record Profile(String id, String description, List<String> filePatterns, List<Category> categories) {
        public Profile { filePatterns = List.copyOf(filePatterns); categories = List.copyOf(categories); }
    }

    private final List<Profile> profiles;
    private final String definitionHash;
    private final Profile suggestions;
    private final String bareKeyPattern;

    private DcSchemaCatalog(DcObject definition) {
        definitionHash = string(definition, "definitionHash", "");
        DcObject syntax = definition.getObject("syntax") != null ? definition.getObject("syntax") : new DcObject();
        bareKeyPattern = string(syntax, "bareKeyPattern", DcGeneratedSyntax.BARE_KEY_PATTERN);
        List<Profile> loaded = new ArrayList<>();
        for (DcValue value : array(definition, "profiles")) {
            DcObject profile = value.asObject();
            List<Category> categories = new ArrayList<>();
            categories(array(profile, "categories"), List.of(), categories);
            loaded.add(new Profile(string(profile, "id", ""), string(profile, "description", ""), strings(array(profile, "filePatterns")), categories));
        }
        profiles = List.copyOf(loaded);
        Map<List<String>, LinkedHashMap<String, Field>> fieldsByPath = new LinkedHashMap<>();
        Map<List<String>, String> descriptions = new LinkedHashMap<>();
        for (Profile profile : profiles) for (Category category : profile.categories()) {
            descriptions.putIfAbsent(category.path(), category.description());
            var fields = fieldsByPath.computeIfAbsent(category.path(), ignored -> new LinkedHashMap<>());
            for (Field field : category.fields()) fields.putIfAbsent(field.name().toLowerCase(Locale.ROOT), field);
        }
        List<Category> categories = new ArrayList<>();
        for (var entry : fieldsByPath.entrySet()) categories.add(new Category(entry.getKey(), false, descriptions.get(entry.getKey()), List.copyOf(entry.getValue().values())));
        suggestions = new Profile("", "Available DC fields", List.of(), categories);
    }

    public static DcSchemaCatalog fromObject(DcObject definition) { return new DcSchemaCatalog(Objects.requireNonNull(definition)); }
    public static DcSchemaCatalog fromJson(String json) { return fromObject(DcJsonCodec.parseObject(json)); }
    public static DcSchemaCatalog fromJson(Reader reader) throws IOException { return fromObject(DcJsonCodec.parseObject(reader)); }
    public static DcSchemaCatalog fromJson(InputStream input) throws IOException { return fromObject(DcJsonCodec.parseObject(input)); }

    public static DcSchemaCatalog loadDefault() {
        try (var input = DcSchemaCatalog.class.getResourceAsStream("/com/cozooo/dclanguage/language-definition.json")) {
            if (input == null) throw new IllegalStateException("Generated DC language definition is missing");
            DcSchemaCatalog catalog = fromJson(input);
            if (!catalog.definitionHash().equals(DcGeneratedSyntax.DEFINITION_SHA256)) {
                throw new IllegalStateException("Generated DC schema does not match the parser definition");
            }
            return catalog;
        } catch (IOException exception) {
            throw new IllegalStateException("Cannot read generated DC language definition", exception);
        }
    }

    public List<Profile> profiles() { return profiles; }
    public Profile suggestions() { return suggestions; }
    public String definitionHash() { return definitionHash; }
    public String bareKeyPattern() { return bareKeyPattern; }
    public Profile profile(String id) { return profiles.stream().filter(value -> value.id().equals(id)).findFirst().orElse(null); }

    public Profile select(String uri, DcObject values, String requested) {
        if (requested != null && !requested.isBlank()) {
            Profile selected = profile(requested);
            if (selected == null) throw new IllegalArgumentException("Unknown DC profile: " + requested);
            return selected;
        }
        String path = uri == null ? "" : uri;
        try { String parsed = URI.create(path).getPath(); if (parsed != null) path = parsed; } catch (IllegalArgumentException ignored) { }
        path = path.replace('\\', '/').toLowerCase(Locale.ROOT);
        Profile selected = null;
        int best = -1;
        for (Profile profile : profiles) {
            for (String pattern : profile.filePatterns()) {
                if (!glob(pattern.toLowerCase(Locale.ROOT)).matcher(path).matches()) continue;
                int weight = pattern.replace("*", "").replace("?", "").length();
                if (weight > best) { best = weight; selected = profile; }
            }
        }
        if (selected != null) return selected;
        int bestScore = 0;
        boolean tied = false;
        if (values != null) for (Profile profile : profiles) {
            int score = 0;
            for (Category category : profile.categories()) {
                DcObject object = DcDocument.objectAt(values, category.path());
                if (object == null) continue;
                for (Field field : category.fields()) if (DcDocument.find(object, field.name()) != null) score++;
            }
            if (score > bestScore) { bestScore = score; selected = profile; tied = false; }
            else if (score > 0 && score == bestScore) tied = true;
        }
        return selected != null && !tied ? selected : profile("generic");
    }

    public DcLanguage language(Profile profile) { return language(profile, null); }

    public DcLanguage language(Profile profile, DcObject values) {
        DcLanguage language = DcLanguages.create();
        if (profile == null) return language;
        Map<List<String>, DcCategory> categories = new LinkedHashMap<>();
        categories.put(List.of(), language.rootCategory());
        List<Category> ordered = new ArrayList<>();
        for (Category category : profile.categories()) {
            for (List<String> path : expand(category.path(), values, 0, List.of())) {
                DcObject object = values == null ? null : DcDocument.objectAt(values, path);
                List<Field> fields = new ArrayList<>();
                for (Field field : category.fields()) {
                    if (!field.name().equals("*")) fields.add(field);
                    else if (object != null) for (String name : object.keySet()) {
                        if (category.fields().stream().anyMatch(explicit -> explicit.name().equalsIgnoreCase(name))) continue;
                        fields.add(new Field(name, field.type(), false, field.description(), field.enumValues(), field.constraints(), field.defaultValue()));
                    }
                }
                ordered.add(new Category(path, category.required(), category.description(), fields));
            }
        }
        ordered.sort(Comparator.comparingInt(value -> value.path().size()));
        for (Category category : ordered) {
            DcCategory current = language.rootCategory();
            List<String> path = new ArrayList<>();
            for (String segment : category.path()) {
                path.add(segment);
                List<String> key = List.copyOf(path);
                DcCategory next = categories.get(key);
                if (next == null) {
                    next = language.registerCategory(current, segment, path.size() == category.path().size() && category.required());
                    categories.put(key, next);
                }
                current = next;
            }
            for (Field field : category.fields()) {
                DcType<DcValue> type = new DcType<>(field.type(), value -> accepts(field, value), DcValue::deepCopy, DcValue::deepCopy);
                DcField<DcValue> rule = new DcField<>(field.name(), type).check(value -> constraintIssue(field, value) == null, "Value does not satisfy the declared constraints");
                if (field.defaultValue() != null) rule = rule.defaultValue(field.defaultValue());
                language.addField(current, rule, field.required());
            }
        }
        return language;
    }

    public Field field(Profile profile, List<String> path, String name) {
        Category category = category(profile, path);
        if (category == null) return null;
        return category.fields().stream().filter(field -> field.name().equalsIgnoreCase(name)).findFirst()
            .orElseGet(() -> category.fields().stream().filter(field -> field.name().equals("*")).findFirst().orElse(null));
    }

    public Category category(Profile profile, List<String> path) {
        if (profile == null) return null;
        return profile.categories().stream().filter(category -> samePath(category.path(), path)).findFirst().orElse(null);
    }

    private static boolean samePath(List<String> first, List<String> second) {
        if (first.size() != second.size()) return false;
        for (int index = 0; index < first.size(); index++) if (!first.get(index).equals("*") && !first.get(index).equalsIgnoreCase(second.get(index))) return false;
        return true;
    }

    private static List<List<String>> expand(List<String> pattern, DcObject object, int index, List<String> prefix) {
        if (index == pattern.size()) return List.of(prefix);
        String part = pattern.get(index);
        List<List<String>> paths = new ArrayList<>();
        Collection<String> names = part.equals("*") ? object == null ? List.of() : object.keySet() : List.of(part);
        for (String name : names) {
            DcValue child = object == null ? null : DcDocument.find(object, name);
            List<String> path = new ArrayList<>(prefix); path.add(name);
            paths.addAll(expand(pattern, child instanceof DcObject obj ? obj : null, index + 1, List.copyOf(path)));
        }
        return paths;
    }

    private static boolean accepts(Field field, DcValue value) {
        boolean accepted = Arrays.stream(field.type().split("\\|")).anyMatch(type -> acceptsType(type.trim().toLowerCase(Locale.ROOT), value));
        if (!accepted || field.enumValues().isEmpty()) return accepted;
        return value.isScalar() && field.enumValues().contains(value.asString());
    }

    private static boolean acceptsType(String type, DcValue value) {
        if (type.endsWith("[]")) return value instanceof DcArray arr && arr.asList().stream().allMatch(item -> acceptsType(type.substring(0, type.length() - 2), item));
        return switch (type) {
            case "any", "value" -> true;
            case "null" -> value.isNull();
            case "string", "enum" -> value.isString();
            case "boolean", "bool" -> value.isBoolean();
            case "number" -> value.isNumber();
            case "integer", "int" -> value instanceof DcNumber num && num.isIntegral();
            case "array", "list" -> value.isArray();
            case "object", "localized" -> value.isObject();
            default -> false;
        };
    }

    private static String constraintIssue(Field field, DcValue value) {
        DcObject constraints = field.constraints();
        if (value instanceof DcNumber num) {
            DcValue min = constraints.get("min");
            if (min != null && min.isNumber() && num.value().compareTo(min.asBigDecimal()) < 0) return "min";
            DcValue max = constraints.get("max");
            if (max != null && max.isNumber() && num.value().compareTo(max.asBigDecimal()) > 0) return "max";
        }
        if (value instanceof DcString str) {
            String text = str.value();
            DcValue pattern = constraints.get("pattern");
            if (pattern != null && pattern.isString() && !Pattern.compile(pattern.asString()).matcher(text).matches()) return "pattern";
            DcValue minLength = constraints.get("minLength");
            if (minLength != null && minLength.isNumber() && text.codePointCount(0, text.length()) < minLength.asInt()) return "minLength";
            DcValue maxLength = constraints.get("maxLength");
            if (maxLength != null && maxLength.isNumber() && text.codePointCount(0, text.length()) > maxLength.asInt()) return "maxLength";
        }
        return null;
    }

    private static void categories(DcArray values, List<String> parent, List<Category> output) {
        for (DcValue value : values) {
            DcObject category = value.asObject();
            List<String> path = category.has("path") && category.get("path").isArray() ? strings(category.getArray("path")) : new ArrayList<>(parent);
            if (!category.has("path")) path.add(string(category, "name", ""));
            List<Field> fields = new ArrayList<>();
            for (DcValue item : array(category, "fields")) {
                DcObject field = item.asObject();
                DcObject constraints = field.getObject("constraints");
                fields.add(new Field(
                    string(field, "name", ""),
                    string(field, "type", "any"),
                    bool(field, "required"),
                    string(field, "description", ""),
                    strings(array(field, "enumValues")),
                    constraints != null ? constraints : new DcObject(),
                    field.get("defaultValue")
                ));
            }
            output.add(new Category(path, bool(category, "required"), string(category, "description", ""), fields));
            categories(array(category, "categories"), path, output);
        }
    }

    private static Pattern glob(String pattern) {
        StringBuilder expression = new StringBuilder("^(?:.*/)?");
        for (int index = 0; index < pattern.length(); index++) {
            char next = pattern.charAt(index);
            if (next == '*' && index + 1 < pattern.length() && pattern.charAt(index + 1) == '*') {
                index++;
                if (index + 1 < pattern.length() && pattern.charAt(index + 1) == '/') { index++; expression.append("(?:.*/)?"); }
                else expression.append(".*");
            } else if (next == '*') expression.append("[^/]*");
            else if (next == '?') expression.append("[^/]");
            else expression.append(Pattern.quote(String.valueOf(next)));
        }
        return Pattern.compile(expression.append('$').toString());
    }

    private static DcArray array(DcObject object, String name) {
        DcValue value = object.get(name);
        return value instanceof DcArray arr ? arr : new DcArray();
    }

    private static List<String> strings(DcArray values) {
        List<String> result = new ArrayList<>();
        for (DcValue value : values) result.add(value.asString());
        return result;
    }

    private static String string(DcObject object, String name, String fallback) {
        DcValue value = object.get(name);
        return value != null && !value.isNull() ? value.asString() : fallback;
    }

    private static boolean bool(DcObject object, String name) {
        DcValue value = object.get(name);
        return value instanceof DcBoolean b && b.value();
    }
}
