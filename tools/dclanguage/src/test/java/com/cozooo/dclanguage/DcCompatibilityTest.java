package com.cozooo.dclanguage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DcCompatibilityTest {
    @ParameterizedTest(name = "{0} retains all values and original formatting")
    @ValueSource(strings = {"remote", "relations", "history", "state", "update", "notice"})
    void readsExistingSyntaxAndRoundTripsIt(String name) throws Exception {
        String text = fixture(name + ".dc");
        DcObject expected = DcJsonCodec.parseObject(fixture(name + ".json"));
        DcDocument document = DcDocuments.readText(text);

        assertEquals(expected, document.toObject());
        assertEquals(text, DcDocuments.writeText(document));
        assertEquals(expected, DcDocuments.readText(
            DcDocuments.writeText(document, DcWriteOptions.NORMALIZE)).toObject());
    }

    @Test
    void changesOneKnownFieldWithoutRemovingUnknownValuesOrFormatting() throws Exception {
        String text = fixture("remote.dc");
        DcDocument document = DcDocuments.readText(text);
        DcObject vendor = document.category("basic").getObject("vendor").deepCopy();

        document.set("basic", "mode", "name");
        String written = DcDocuments.writeText(document);

        assertEquals(text.replace("mode = \"hash\"", "mode = \"name\""), written);
        DcDocument reread = DcDocuments.readText(written);
        assertEquals(vendor, reread.category("basic").getObject("vendor"));
        assertTrue(reread.get("basic", "optional").isNull());
        assertEquals("主要内容", reread.getString("DisplayName", "zh_cn"));
    }

    @Test
    void mutableHistoryRootPreservesResourceIdentityAndUnchangedTargets() throws Exception {
        String text = fixture("history.dc");
        DcDocument document = DcDocuments.readText(text);
        DcObject snapshot = document.toObject();
        DcObject backup = document.root().getObject("backups")
            .getObject("original.1791500000000");

        backup.put("old", true);
        backup.put("path", "tmp/required/required.example.1791500000000.old");
        String written = DcDocuments.writeText(document);
        DcDocument reread = DcDocuments.readText(written);

        assertEquals(text.replace("old = false", "old = true")
            .replace("path = \"tmp/required/required.example.1791500000000\"",
                "path = \"tmp/required/required.example.1791500000000.old\""), written);
        assertEquals(snapshot.get("resources"), reread.root().get("resources"));
        assertFalse(snapshot.getObject("backups")
            .getObject("original.1791500000000").get("old").asBoolean());
        assertTrue(reread.root().getObject("backups")
            .getObject("original.1791500000000").get("old").asBoolean());
    }

    @Test
    void editingNestedDependencyDoesNotMoveSiblingRelations() throws Exception {
        String text = fixture("relations.dc");
        DcDocument document = DcDocuments.readText(text);

        document.category("dependencies", "extra", "dependencies", "library.with.dots", "tip")
            .put("en_us", "Updated nested dependency");
        String written = DcDocuments.writeText(document);

        assertEquals(text.replace("Nested dependency", "Updated nested dependency"), written);
        DcDocument reread = DcDocuments.readText(written);
        assertEquals(document.toObject(), reread.toObject());
        assertNotNull(reread.category("conflicts", "mods/old.jar"));
        assertNotNull(reread.category("dependencies", "mods/path-dep.jar"));
    }

    @Test
    void noticeTitleEditKeepsMultilineHtmlAndLiteralTextUntouched() throws Exception {
        String text = fixture("notice.dc");
        DcDocument document = DcDocuments.readText(text);

        document.set("Title", "en_us", "Information");
        String written = DcDocuments.writeText(document);

        assertEquals(text.replace("Release notes", "Information"), written);
        assertEquals(document.toObject(), DcDocuments.readText(written).toObject());
    }

    private static String fixture(String name) throws IOException {
        try (InputStream input = DcCompatibilityTest.class.getResourceAsStream("/compatibility/" + name)) {
            if (input == null) throw new IOException("Missing compatibility fixture: " + name);
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
