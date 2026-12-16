package com.cozooo.dlc_manager.client.update;

import com.cozooo.dclanguage.DcObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DlcUpdateDcParserTest {
    @Test
    void parsesUpdateDcSectionsAndDeleteArray() {
        DcObject object = DlcUpdateDcParser.parse("""
            [update]
            base_old = "1.0.0"
            base_new = "1.1.0"

            [del]
            "mods/old.jar"
            "config/old.toml"
            """);

        assertNotNull(object);
        assertEquals("1.0.0", object.getObject("update").get("base_old").asString());
        assertEquals("1.1.0", object.getObject("update").get("base_new").asString());
        assertEquals("mods/old.jar", object.getArray("del").get(0).asString());
        assertEquals("config/old.toml", object.getArray("del").get(1).asString());
    }

    @Test
    void parsesNestedObjectsMultilineStringsAndJsonArrays() {
        DcObject object = DlcUpdateDcParser.parse("""
            [preset]
            enable = [
              "mods/a.jar",
              "config/a.toml"
            ]
            changelog:
              zh_cn = \"\"\"
            第一行
            第二行\"\"\"
            hidden = false
            """);

        assertNotNull(object);
        DcObject preset = object.getObject("preset");
        assertEquals("mods/a.jar", preset.getArray("enable").get(0).asString());
        assertEquals("\n第一行\n第二行", preset.getObject("changelog").get("zh_cn").asString());
        assertTrue(!preset.get("hidden").asBoolean());
    }
    @Test
    void nestedDeleteListsAndTrailingCommasRemainSupported() {
        DcObject object = DlcUpdateDcParser.parse("""
            [update]
              [del]
              "mods/old.jar",
              "config/old.toml",
            [extra]
            preserved = {"vendor": 42}
            """);
        assertNotNull(object);
        assertEquals(2, object.getObject("update").getArray("del").size());
        assertEquals("mods/old.jar", object.getObject("update").getArray("del").get(0).asString());
        assertEquals(42, object.getObject("extra").getObject("preserved").get("vendor").asInt());
    }

    @Test
    void malformedUpdatesAreRejectedWithoutPartialParsing() {
        org.junit.jupiter.api.Assertions.assertNull(DlcUpdateDcParser.parse("[update]\nname = \"unterminated\n"));
    }

}
