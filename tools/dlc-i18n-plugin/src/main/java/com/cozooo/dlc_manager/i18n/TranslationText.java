package com.cozooo.dlc_manager.i18n;

import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.util.Optional;

final class TranslationText {
    private TranslationText() {}

    static Optional<String> decode(String raw) {
        if (raw.length() < 2 || !raw.startsWith("\"") || !raw.endsWith("\"")) return Optional.empty();
        try {
            return Optional.of(JsonParser.parseString(raw).getAsString());
        } catch (JsonParseException ignored) {
            return Optional.empty();
        }
    }

    static String encode(String text) {
        return new JsonPrimitive(text).toString();
    }

    static String propertyValue(String text) {
        String escaped = text.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r")
                .replace("\t", "\\t").replace("\f", "\\f");
        if (escaped.startsWith(" ")) escaped = "\\u0020" + escaped.substring(1);
        if (escaped.endsWith(" ")) escaped = escaped.substring(0, escaped.length() - 1) + "\\u0020";
        return escaped;
    }
}
