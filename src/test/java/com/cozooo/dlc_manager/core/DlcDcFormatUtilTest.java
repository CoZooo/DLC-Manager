package com.cozooo.dlc_manager.core;

import com.cozooo.dclanguage.DcArray;
import com.cozooo.dclanguage.DcDocument;
import com.cozooo.dclanguage.DcDocuments;
import com.cozooo.dclanguage.DcObject;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DlcDcFormatUtilTest {
    @Test
    void recognizesAndConvertsDcPaths() {
        assertTrue(DlcDcFormatUtil.isDcName("example.dc"));
        assertTrue(DlcDcFormatUtil.isDcName("example.DC"));
        assertFalse(DlcDcFormatUtil.isDcName("example.json"));
        assertFalse(DlcDcFormatUtil.isDcName(null));

        assertEquals("example", DlcDcFormatUtil.stripConfigExtension("example.dc"));
        assertEquals("example", DlcDcFormatUtil.stripConfigExtension("example"));
        assertEquals("", DlcDcFormatUtil.stripConfigExtension(null));
        assertEquals(Path.of("folder", "example.json.dc"), DlcDcFormatUtil.toDcPath(Path.of("folder", "example.json")));
        assertEquals(Path.of("folder", "example.DC"), DlcDcFormatUtil.toDcPath(Path.of("folder", "example.DC")));
        assertEquals(Path.of("folder", "version.dc"), DlcDcFormatUtil.resolveConfigPath(Path.of("folder"), "version"));
        assertNull(DlcDcFormatUtil.resolveConfigPath(null, "version"));
    }

    @Test
    void readGenericTextParsesScalarsNestedSectionsAndDottedSections() {
        DcObject object = DlcDcFormatUtil.readGenericText("""
            name = "Example"
            enabled = true
            count = 3

            [server]
            host = "127.0.0.1"

            [client.ui]
            scale = 2
            """);

        assertNotNull(object);
        assertEquals("Example", object.get("name").asString());
        assertTrue(object.get("enabled").asBoolean());
        assertEquals(3, object.get("count").asInt());
        assertEquals("127.0.0.1", object.getObject("server").get("host").asString());
        assertEquals(2, object.getObject("client").getObject("ui").get("scale").asInt());
    }

    @Test
    void writeGenericFormatsVerticalPresetArrays() {
        DcObject object = new DcObject();
        DcArray enable = new DcArray();
        enable.add("mods/a.jar");
        enable.add("config/a.toml");
        object.put("enable", enable);
        DcArray conflicts = new DcArray();
        conflicts.add("mods/b.jar");
        object.put("conflicts", conflicts);

        String written = DlcDcFormatUtil.writeGeneric(object);

        assertTrue(written.contains("enable = ["));
        assertTrue(written.contains("\"mods/a.jar\""));
        assertTrue(written.contains("conflicts = ["));
    }

    @Test
    void readGenericTextSupportsMultilineStringsAndComments() {
        DcObject object = DlcDcFormatUtil.readGenericText("""
            title = "Visible" # ignored comment
            body = \"\"\"
            line1
            line2\"\"\"
            """);

        assertNotNull(object);
        assertEquals("Visible", object.get("title").asString());
        assertEquals("\nline1\nline2", object.get("body").asString());
    }

    @Test
    void renameKeyPreservesCommentsAndFormatting() throws Exception {
        String source = "# ui settings\n[ui]\n# show on first launch\nShowOnFirstRun = true # keep inline\nWaitingTime = 5\n";
        DcDocument document = DcDocuments.readText(source);
        assertTrue(document.renameKey("ui", "ShowOnFirstRun", "showOnFirstRun"));
        String updated = document.toText();
        assertEquals(source.replace("ShowOnFirstRun", "showOnFirstRun"), updated);
    }

    @Test
    void structuredRelationsMoveOutOfBasicAndSupportBranches() throws Exception {
        String source = """
            [download]
            directUrl = "https://example.com/mod.jar"

            [basic]
            identifier = "MainMod"
            file_name = "main.jar"
            dependencies = ["legacy_dep"]
            conflicts = "legacy_conflict"

            [dependencies]
            "identifier_dep"
            "mods/path-dep.jar"

            [dependencies.mod1]
              [download]
              directUrl = "https://example.com/mod1.jar"

              [basic]
              identifier = "mod1"
              file_name = "mod1.jar"

            [conflicts]
            "identifier_conflict"
            "mods/path-conflict.jar"
            """;
        Path path = Files.createTempFile("dc-format-util-test", ".dc");
        Files.writeString(path, source);

        DcObject structured = DlcDcFormatUtil.read(path);

        assertNotNull(structured);
        DcObject dependencies = structured.getObject("dependencies");
        assertNotNull(dependencies);
        assertEquals("legacy_dep", dependencies.get("legacy_dep").asString());
        assertEquals("identifier_dep", dependencies.get("identifier_dep").asString());
        assertEquals("mods/path-dep.jar", dependencies.get("mods/path-dep.jar").asString());
        assertEquals("mod1", dependencies.getObject("mod1").get("identifier").asString());
        DcObject conflicts = structured.getObject("conflicts");
        assertEquals("legacy_conflict", conflicts.get("legacy_conflict").asString());
        assertEquals("identifier_conflict", conflicts.get("identifier_conflict").asString());

        String written = DlcDcFormatUtil.write(structured);
        assertFalse(written.contains("dependencies ="));
        assertFalse(written.contains("conflicts ="));
        assertTrue(written.contains("[dependencies]"));
        assertTrue(DlcDcFormatUtil.readGenericText(written).getObject("dependencies").has("identifier_dep"));
        assertTrue(written.contains("[dependencies.mod1]"));
        assertTrue(written.contains("[conflicts]"));
    }
}
