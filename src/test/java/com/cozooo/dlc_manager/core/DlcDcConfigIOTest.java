package com.cozooo.dlc_manager.core;

import com.cozooo.dclanguage.DcObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DlcDcConfigIOTest {
    @TempDir
    Path tempDir;

    @Test
    void writeAppendsDcExtensionAndRemovesOriginal() throws Exception {
        Path original = tempDir.resolve("entry.json");
        Files.writeString(original, "{}");
        DcObject object = new DcObject();
        object.put("name", "Entry");

        assertTrue(DlcDcConfigIO.write(original, object, DlcDcConfigIO.Layout.GENERIC));

        Path target = tempDir.resolve("entry.json.dc");
        assertTrue(Files.exists(target));
        assertFalse(Files.exists(original));
        DcObject read = DlcDcConfigIO.read(target, DlcDcConfigIO.Layout.GENERIC);
        assertNotNull(read);
        assertEquals("Entry", read.get("name").asString());
    }

    @Test
    void structuredInfoWriteStripsDownloadKeys() {
        Path target = tempDir.resolve("info").resolve("entry.dc");
        DcObject object = new DcObject();
        object.put("name", "Entry");
        object.put("priority", "modrinth");
        object.put("directUrl", "https://example.com/file.jar");

        assertTrue(DlcDcConfigIO.write(target, object, DlcDcConfigIO.Layout.DLC_STRUCTURED));

        DcObject read = DlcDcConfigIO.read(target, DlcDcConfigIO.Layout.DLC_STRUCTURED);
        assertNotNull(read);
        assertEquals("Entry", read.get("name").asString());
        assertFalse(read.has("priority"));
        assertFalse(read.has("directUrl"));
    }

    @Test
    void readRejectsNonDcFiles() throws Exception {
        Path json = tempDir.resolve("entry.json");
        Files.writeString(json, "name = \"Entry\"");

        assertFalse(DlcDcConfigIO.isDc(json));
        assertEquals(null, DlcDcConfigIO.read(json, DlcDcConfigIO.Layout.GENERIC));
    }
}
