package com.cozooo.dclanguage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DcRecoveryTest {
    @TempDir Path directory;

    @Test
    void strictIgnoreAndCleanHaveSeparateEffects() throws Exception {
        Path file = directory.resolve("entries.dc");
        String header = "\uFEFF# note\r\n[items]\r\n";
        String first = "path:/a\r\n";
        String tail = "\"second#part\"\r\n[other]\r\nlist = [\r\n 1, 2\r\n]\r\n";
        String source = header + first + "path:/a # duplicate\r\n\"unfinished\r\n[invalid\r\n" + tail;
        Files.writeString(file, source);
        assertThrows(DcParseException.class, () -> DcDocuments.read(file));
        var ignored = DcDocuments.readIgnoringInvalidEntries(file);
        assertEquals(List.of("path:/a", "second#part"), List.copyOf(ignored.entryNames("items")));
        assertEquals(source, Files.readString(file));
        var cleaned = DcDocuments.readAndCleanInvalidEntries(file);
        assertEquals(ignored.toObject(), cleaned.toObject());
        assertEquals(header + first + "# duplicate\r\n" + tail, Files.readString(file));
        assertEquals(cleaned.toObject(), DcDocuments.read(file).toObject());
    }

    @Test
    void sectionRequirementsApplyOnlyToNamedRootFields() throws Exception {
        Path file = directory.resolve("lists.dc");
        String old = "items = [\n  'old', # preserve\n]\n";
        String rest = "other = ['unchanged']\n[items]\n\"first\"\n[more]\nitems = 12\n";
        Files.writeString(file, old);
        assertEquals(old, DcDocuments.readAndCleanInvalidEntries(file).toText());
        Files.writeString(file, old + rest);
        assertEquals(List.of("first"), List.copyOf(DcDocuments.readIgnoringInvalidEntries(file, "items").entryNames("items")));
        assertEquals(old + rest, Files.readString(file));
        DcDocuments.readAndCleanInvalidEntries(file, "items");
        assertEquals("# preserve\n" + rest, Files.readString(file));
        String inline = "items = {future: 1}\n[items]\n\"first\"\n";
        Files.writeString(file, inline);
        assertEquals(inline, DcDocuments.readAndCleanInvalidEntries(file, "items").toText());
        assertEquals(inline, Files.readString(file));
    }

    @Test
    void aQuotedListRejectsBareAndLiteralEntriesOnlyInTheNamedSections() throws Exception {
        Path file = directory.resolve("quoted.dc");
        String rest = "option = true\n[other]\nbare\n'literal'\n";
        String text = "[items]\nsame\n'wrong'\n\"same\" # keep\n[paths]\npath:/old\n\"path:/new\"\n" + rest;
        Files.writeString(file, text);
        var ignored = DcDocuments.readIgnoringInvalidEntries(file, "items", "paths");
        assertEquals(List.of("same"), List.copyOf(ignored.entryNames("items")));
        assertEquals(List.of("path:/new"), List.copyOf(ignored.entryNames("paths")));
        assertEquals(List.of("bare", "literal"), List.copyOf(ignored.entryNames("other")));
        assertEquals(text, Files.readString(file));
        DcDocuments.readAndCleanInvalidEntries(file, "items", "paths");
        assertEquals("[items]\n\"same\" # keep\n[paths]\n\"path:/new\"\n" + rest, Files.readString(file));
    }

    @Test
    void anInvalidStatementDoesNotClaimTheNextValidFieldOrConsumeOtherLines() throws Exception {
        Path file = directory.resolve("partial.dc");
        Files.writeString(file, "[items]\nbad = [\nbad = 2\nnext\n[other]\nvalue = 3\n");
        var result = DcDocuments.readAndCleanInvalidEntries(file);
        assertEquals("[items]\nbad = 2\nnext\n[other]\nvalue = 3\n", result.toText());
    }

    @Test
    void malformedUtf8IsDiscardedByPhysicalLineOnly() throws Exception {
        Path file = directory.resolve("encoding.dc");
        try (var out = Files.newOutputStream(file)) {
            out.write("[items]\r\na\r\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            out.write(0xff);
            out.write("\r\nb".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        byte[] before = Files.readAllBytes(file);
        assertEquals("[items]\r\na\r\nb", DcDocuments.readIgnoringInvalidEntries(file).toText());
        assertArrayEquals(before, Files.readAllBytes(file));
        DcDocuments.readAndCleanInvalidEntries(file);
        assertEquals("[items]\r\na\r\nb", Files.readString(file));
    }
}
