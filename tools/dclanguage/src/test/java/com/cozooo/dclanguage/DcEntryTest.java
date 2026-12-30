package com.cozooo.dclanguage;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class DcEntryTest {
    @Test
    void freshEntriesAreDistinctAndAlwaysDoubleQuoted() throws Exception {
        var document = DcDocuments.create();
        var names = List.of("path:/A", "path:/a", "path:C:\\my folder\\文件", "part#one", "a//b",
            "name=1", "ends:", "ends,", "[group]", "two\nlines", "has\"quote", " spaces ", "path:/A");
        assertSame(document, document.setEntries("items", names));
        var expected = names.stream().distinct().toList();
        assertEquals(expected, List.copyOf(document.entryNames("items")));
        String written = document.toText();
        assertEquals(expected.size() + 1, written.lines().count());
        assertTrue(written.lines().skip(1).allMatch(line -> line.startsWith("\"") && line.endsWith("\"")));
        assertTrue(written.startsWith("[items]\n\"path:/A\"\n\"path:/a\"\n\"path:C:\\\\my folder\\\\文件\"\n"));
        assertEquals(expected, List.copyOf(DcDocuments.readText(written).entryNames("items")));
        assertEquals(written, document.toText(DcWriteOptions.NORMALIZE));
    }

    @Test
    void updatesOnlyRealEntriesAndLeavesFormattingIntact() throws Exception {
        String start = "\uFEFF[Items] # group\r\n  value = {} # object\r\n  'x' # retained\r\n";
        String end = "\r\n[Items.empty]\r\n[other]\r\n  title = 'unchanged'\r\n";
        var document = DcDocuments.readText(start + "  old, # keep comment\r\n" + end);
        assertEquals(List.of("x", "old"), List.copyOf(document.entryNames("items")));
        document.setEntries("items", List.of("x", "old"));
        String quoted = start.replace("'x'", "\"x\"");
        assertEquals(quoted + "  \"old\", # keep comment\r\n" + end, document.toText());
        document.setEntries("items", List.of("x", "new#id", "path:/a"));
        assertEquals(quoted + "  # keep comment\r\n  \"new#id\"\r\n  \"path:/a\"\r\n" + end, document.toText());
        for (var option : DcWriteOptions.values()) {
            var result = DcDocuments.readText(document.toText(option));
            assertEquals(List.of("x", "new#id", "path:/a"), List.copyOf(result.entryNames("items")));
            assertEquals(document.toObject(), result.toObject());
        }
    }

    @Test
    void rejectsCollisionsWithoutRemovingExistingData() throws Exception {
        String source = "[entries]\nfirst\nother = 1\ninline = {}\n[entries.child]\n";
        var document = DcDocuments.readText(source);
        for (String invalid : List.of("", "other", "inline", "child")) {
            assertThrows(IllegalArgumentException.class, () -> document.setEntries("entries", List.of("new", invalid)));
            assertEquals(source, document.toText());
        }
        document.setEntries("entries", List.of());
        assertEquals(source.replace("first\n", ""), document.toText());
        assertTrue(document.entryNames("entries").isEmpty());
    }

    @Test
    void appendingToImplicitParentsKeepsNestedAndInlineObjectsVerbatim() throws Exception {
        for (String source : List.of("items = { x: 1 } # inline\n", "[items.child] # nested\n  x = 1\n")) {
            var document = DcDocuments.readText(source);
            document.setEntries("items", List.of("path:/additional"));
            assertEquals(source + "[items]\n\"path:/additional\"\n", document.toText());
            assertEquals(Set.of("path:/additional"), DcDocuments.readText(document.toText()).entryNames("items"));
        }
    }

    @Test
    void addsToAnEmptySectionAndCreatesMissingSections() throws Exception {
        var document = DcDocuments.readText("[items]\n[other]\nx = true");
        assertEquals(Set.of(), document.entryNames("new.list"));
        document.setEntries("items", List.of("one"));
        document.setEntries("new.list", List.of("two"));
        assertEquals("[items]\n\"one\"\n[other]\nx = true\n[\"new.list\"]\n\"two\"\n", document.toText());
        document.renameKey("items", "one", "a#b");
        assertEquals(Set.of("a#b"), DcDocuments.readText(document.toText()).entryNames("items"));
    }
}
