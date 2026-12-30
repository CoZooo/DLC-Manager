package com.cozooo.dclanguage;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

final class DcRecovery {
    record Result(DcDocument document, boolean changed) { }

    private final Set<String> entrySections;
    private final StringBuilder kept = new StringBuilder();
    private int cursor;

    private DcRecovery(String[] entrySections) {
        this.entrySections = Set.of(entrySections);
    }

    static Result read(Path path, String[] entrySections) throws IOException {
        var recovery = new DcRecovery(entrySections);
        byte[] bytes = Files.readAllBytes(path);
        String text;
        boolean changed = false;
        try {
            text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException invalidUtf8) {
            text = decodeLines(bytes);
            changed = true;
        }
        var parsed = DcParser.parse(text, recovery);
        if (recovery.cursor == 0) return new Result(new DcDocument(parsed.root(), parsed), changed);
        String cleaned = recovery.kept.append(text, recovery.cursor, text.length()).toString();
        return new Result(DcDocuments.readText(cleaned), true);
    }

    boolean requiresSection(String name) {
        return entrySections.stream().anyMatch(name::equalsIgnoreCase);
    }

    boolean acceptsEntry(List<String> parent, String text, int offset) {
        if (parent.size() != 1 || !requiresSection(parent.get(0))) return true;
        var rule = DcSyntaxRuntime.stringAt(text, offset);
        return rule != null && rule.escaped() && !rule.multiline();
    }

    void skip(String text, int start, int end, String indent) {
        if (start == 0 && text.startsWith("\uFEFF")) start++;
        kept.append(text, cursor, start);
        String line = text.substring(start, end);
        String newline = line.endsWith("\r\n") ? "\r\n" : line.endsWith("\r") ? "\r" : "\n";
        kept.append(DcWriterEngine.retainedComments(line, indent, newline));
        cursor = end;
    }

    private static String decodeLines(byte[] bytes) {
        var decoder = StandardCharsets.UTF_8.newDecoder();
        var text = new StringBuilder();
        int start = 0;
        for (int i = 0; i < bytes.length; i++) {
            if (bytes[i] == '\r' && i + 1 < bytes.length && bytes[i + 1] == '\n') i++;
            if (bytes[i] != '\n' && bytes[i] != '\r' && i + 1 < bytes.length) continue;
            try {
                text.append(decoder.decode(ByteBuffer.wrap(bytes, start, i + 1 - start)));
            } catch (CharacterCodingException invalidLine) {
                decoder.reset();
            }
            start = i + 1;
        }
        return text.toString();
    }
}
