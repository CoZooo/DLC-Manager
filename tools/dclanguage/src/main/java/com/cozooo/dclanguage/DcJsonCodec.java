package com.cozooo.dclanguage;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

final class DcJsonCodec {
    private static final int MAX_DEPTH = 128;
    private final String input;
    private int pos;
    private int depth;

    private DcJsonCodec(String input) {
        this.input = Objects.requireNonNull(input, "JSON text");
    }

    static DcValue parse(String json) {
        DcJsonCodec codec = new DcJsonCodec(json);
        codec.skipBom();
        codec.skipWhitespace();
        if (codec.pos >= codec.input.length()) {
            throw codec.error("Empty JSON input");
        }
        DcValue value = codec.parseValue();
        codec.skipWhitespace();
        if (codec.pos < codec.input.length()) {
            throw codec.error("Unexpected trailing content in JSON");
        }
        return value;
    }

    static DcObject parseObject(String json) {
        DcValue value = parse(json);
        if (!(value instanceof DcObject object)) {
            throw new IllegalArgumentException("Expected a JSON object");
        }
        return object;
    }

    static DcObject parseObject(Reader reader) throws IOException {
        Objects.requireNonNull(reader, "JSON reader");
        return parseObject(readAll(reader));
    }

    static DcObject parseObject(InputStream input) throws IOException {
        Objects.requireNonNull(input, "JSON input stream");
        return parseObject(new InputStreamReader(input, StandardCharsets.UTF_8));
    }

    private static String readAll(Reader reader) throws IOException {
        StringBuilder out = new StringBuilder();
        char[] buffer = new char[4096];
        int read;
        while ((read = reader.read(buffer)) >= 0) {
            out.append(buffer, 0, read);
        }
        return out.toString();
    }

    private void skipBom() {
        if (!input.isEmpty() && input.charAt(0) == '\uFEFF') {
            pos = 1;
        }
    }

    private DcValue parseValue() {
        skipWhitespace();
        if (pos >= input.length()) {
            throw error("Unexpected end of JSON input");
        }
        char c = input.charAt(pos);
        return switch (c) {
            case '{' -> parseObject();
            case '[' -> parseArray();
            case '"' -> DcString.quoted(parseString());
            case 't', 'f' -> parseBoolean();
            case 'n' -> parseNull();
            default -> {
                if (c == '-' || (c >= '0' && c <= '9')) {
                    yield parseNumber();
                }
                throw error("Unexpected character '" + c + "' in JSON");
            }
        };
    }

    private DcObject parseObject() {
        if (++depth > MAX_DEPTH) {
            throw error("JSON nesting exceeds " + MAX_DEPTH);
        }
        pos++; // '{'
        DcObject object = new DcObject();
        skipWhitespace();
        if (pos < input.length() && input.charAt(pos) == '}') {
            pos++;
            depth--;
            return object;
        }
        while (true) {
            skipWhitespace();
            if (pos >= input.length() || input.charAt(pos) != '"') {
                throw error("Expected JSON object key string");
            }
            String key = parseString();
            skipWhitespace();
            expect(':');
            DcValue value = parseValue();
            object.put(key, value);
            skipWhitespace();
            if (pos >= input.length()) {
                throw error("Unterminated JSON object");
            }
            char next = input.charAt(pos);
            if (next == '}') {
                pos++;
                depth--;
                return object;
            }
            if (next != ',') {
                throw error("Expected ',' or '}' in JSON object");
            }
            pos++;
        }
    }

    private DcArray parseArray() {
        if (++depth > MAX_DEPTH) {
            throw error("JSON nesting exceeds " + MAX_DEPTH);
        }
        pos++; // '['
        DcArray array = new DcArray();
        skipWhitespace();
        if (pos < input.length() && input.charAt(pos) == ']') {
            pos++;
            depth--;
            return array;
        }
        while (true) {
            array.add(parseValue());
            skipWhitespace();
            if (pos >= input.length()) {
                throw error("Unterminated JSON array");
            }
            char next = input.charAt(pos);
            if (next == ']') {
                pos++;
                depth--;
                return array;
            }
            if (next != ',') {
                throw error("Expected ',' or ']' in JSON array");
            }
            pos++;
        }
    }

    private String parseString() {
        pos++; // '"'
        StringBuilder out = new StringBuilder();
        while (pos < input.length()) {
            char c = input.charAt(pos++);
            if (c == '"') {
                return out.toString();
            }
            if (c < 0x20) {
                throw error("Unescaped control character in JSON string");
            }
            if (c == '\\') {
                if (pos >= input.length()) {
                    throw error("Unterminated escape in JSON string");
                }
                char esc = input.charAt(pos++);
                switch (esc) {
                    case '"' -> out.append('"');
                    case '\\' -> out.append('\\');
                    case '/' -> out.append('/');
                    case 'b' -> out.append('\b');
                    case 'f' -> out.append('\f');
                    case 'n' -> out.append('\n');
                    case 'r' -> out.append('\r');
                    case 't' -> out.append('\t');
                    case 'u' -> out.append(parseUnicodeEscape());
                    default -> throw error("Invalid escape '\\" + esc + "' in JSON string");
                }
            } else {
                out.append(c);
            }
        }
        throw error("Unterminated JSON string");
    }

    private char parseUnicodeEscape() {
        if (pos + 4 > input.length()) {
            throw error("Incomplete unicode escape in JSON string");
        }
        int code = 0;
        for (int i = 0; i < 4; i++) {
            char ch = input.charAt(pos++);
            int digit = Character.digit(ch, 16);
            if (digit < 0) {
                throw error("Invalid unicode escape in JSON string");
            }
            code = (code << 4) | digit;
        }
        return (char) code;
    }

    private DcBoolean parseBoolean() {
        if (input.startsWith("true", pos)) {
            pos += 4;
            return DcBoolean.TRUE;
        }
        if (input.startsWith("false", pos)) {
            pos += 5;
            return DcBoolean.FALSE;
        }
        throw error("Invalid boolean literal in JSON");
    }

    private DcNull parseNull() {
        if (input.startsWith("null", pos)) {
            pos += 4;
            return DcNull.INSTANCE;
        }
        throw error("Invalid null literal in JSON");
    }

    private DcNumber parseNumber() {
        int start = pos;
        if (input.charAt(pos) == '-') {
            pos++;
        }
        if (pos >= input.length()) {
            throw error("Invalid number in JSON");
        }
        if (input.charAt(pos) == '0') {
            pos++;
            if (pos < input.length() && input.charAt(pos) >= '0' && input.charAt(pos) <= '9') {
                throw error("Leading zeros are not allowed in JSON numbers");
            }
        } else if (input.charAt(pos) >= '1' && input.charAt(pos) <= '9') {
            while (pos < input.length() && input.charAt(pos) >= '0' && input.charAt(pos) <= '9') {
                pos++;
            }
        } else {
            throw error("Invalid number in JSON");
        }
        if (pos < input.length() && input.charAt(pos) == '.') {
            pos++;
            if (pos >= input.length() || input.charAt(pos) < '0' || input.charAt(pos) > '9') {
                throw error("Expected digit after decimal point in JSON number");
            }
            while (pos < input.length() && input.charAt(pos) >= '0' && input.charAt(pos) <= '9') {
                pos++;
            }
        }
        if (pos < input.length() && (input.charAt(pos) == 'e' || input.charAt(pos) == 'E')) {
            pos++;
            if (pos < input.length() && (input.charAt(pos) == '+' || input.charAt(pos) == '-')) {
                pos++;
            }
            if (pos >= input.length() || input.charAt(pos) < '0' || input.charAt(pos) > '9') {
                throw error("Expected exponent digit in JSON number");
            }
            while (pos < input.length() && input.charAt(pos) >= '0' && input.charAt(pos) <= '9') {
                pos++;
            }
        }
        String raw = input.substring(start, pos);
        try {
            return DcNumber.parsed(raw);
        } catch (NumberFormatException exception) {
            throw error("JSON number out of range: " + raw);
        }
    }

    private void expect(char expected) {
        if (pos >= input.length() || input.charAt(pos) != expected) {
            throw error("Expected '" + expected + "' in JSON");
        }
        pos++;
    }

    private void skipWhitespace() {
        while (pos < input.length()) {
            char c = input.charAt(pos);
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                pos++;
            } else {
                break;
            }
        }
    }

    private IllegalArgumentException error(String message) {
        return new IllegalArgumentException(message + " at offset " + pos);
    }
}
