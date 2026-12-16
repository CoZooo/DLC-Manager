package com.cozooo.dclanguage;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DcValueAndRenameTest {
    @Test
    void stringQuoteMetadataDistinguishesQuotedAndBareValuesWhileEqualByValue() throws Exception {
        DcDocument document = DcDocuments.readText("""
            [basic]
            quotedDouble = "fabric"
            quotedSingle = '1.20.1'
            bareWord = fabric
            empty =
            array = ["1.0.x", 1.0.x, 'exact']
            """);
        DcObject basic = document.category("basic");
        assertTrue(basic.getDcString("quotedDouble").quoted());
        assertTrue(basic.getDcString("quotedSingle").quoted());
        assertFalse(basic.getDcString("bareWord").quoted());
        assertTrue(basic.getDcString("bareWord").isBare());
        assertFalse(basic.getDcString("empty").quoted());
        assertEquals("", basic.getString("empty"));
        assertEquals(DcString.quoted("fabric"), DcString.bare("fabric"));
        assertEquals(DcString.quoted("fabric").hashCode(), DcString.bare("fabric").hashCode());

        DcArray array = basic.getArray("array");
        assertEquals(3, array.size());
        assertTrue(((DcString) array.get(0)).quoted());
        assertFalse(((DcString) array.get(1)).quoted());
        assertTrue(((DcString) array.get(2)).quoted());

        DcObject copied = document.toObject();
        assertFalse(copied.getObject("basic").getDcString("bareWord").quoted());
        assertTrue(copied.getObject("basic").getDcString("quotedDouble").quoted());
    }

    @Test
    void numberEqualityAndHashCodeFollowBigDecimalCompareTo() {
        DcNumber a = DcNumber.of(new BigDecimal("1.0"));
        DcNumber b = DcNumber.of(1);
        DcNumber c = DcNumber.of(new BigDecimal("1.000"));
        DcNumber zeroA = DcNumber.parsed("-0.0");
        DcNumber zeroB = DcNumber.of(0);

        assertEquals(a, b);
        assertEquals(b, c);
        assertEquals(a.hashCode(), b.hashCode());
        assertEquals(b.hashCode(), c.hashCode());
        assertEquals(zeroA, zeroB);
        assertEquals(zeroA.hashCode(), zeroB.hashCode());
        assertEquals("1.000", c.raw());
    }

    @Test
    void renameKeyLosslesslyRewritesFieldNamesAndPreservesCommentsFormattingAndValueChanges() throws Exception {
        String source = "\uFEFF# header\r\n[BaSiC] // section\r\n"
            + "  File_Name   =   'before.jar'  # keep comment\r\n"
            + "  description = \"\"\"\r\n  file_name = \"inside_triple\"\r\n\"\"\"\r\n";
        DcDocument document = DcDocuments.readText(source);
        assertTrue(document.renameKey("basic", "file_name", "source"));
        String renamedOnly = document.toText();
        assertEquals(source.replace("File_Name", "source"), renamedOnly);
        assertEquals("before.jar", DcDocuments.readText(renamedOnly).getString("basic", "source"));
        assertNull(DcDocuments.readText(renamedOnly).get("basic", "File_Name"));

        DcDocument modified = DcDocuments.readText(source);
        assertTrue(modified.renameKey("basic", "file_name", "source"));
        modified.set("basic", "source", "after.jar");
        assertEquals(
            source.replace("File_Name", "source").replace("'before.jar'", "'after.jar'"),
            modified.toText()
        );
    }

    @Test
    void renameKeySupportsChainedRenamesQuotedNamesBareEntriesAndRejectsCollisions() throws Exception {
        DcDocument document = DcDocuments.readText("""
            old = 1 # one
            other = 2
            [entries]
            'quoted.entry' # bare entry
            """);
        assertTrue(document.renameKey(List.of(), "old", "temp"));
        assertTrue(document.renameKey(List.of(), "temp", "fresh"));
        assertTrue(document.renameKey(List.of("entries"), "quoted.entry", "clean_entry"));
        String written = document.toText();
        assertEquals("""
            fresh = 1 # one
            other = 2
            [entries]
            clean_entry # bare entry
            """, written);

        assertThrows(IllegalArgumentException.class, () -> document.renameKey(List.of(), "fresh", "other"));
        assertFalse(document.renameKey(List.of(), "missing", "next"));
        assertFalse(document.renameKey("missingSection", "a", "b"));
    }

    @Test
    void jsonCodecRejectsMalformedJsonAndHandlesUnicodeSurrogates() {
        DcObject parsed = DcJsonCodec.parseObject("{\"emoji\":\"\\uD83D\\uDE00\",\"nums\":[0,-12.5e2,true,false,null]}");
        assertEquals("😀", parsed.getString("emoji"));
        assertEquals(DcNumber.of(-1250), parsed.getArray("nums").get(1));

        for (String bad : List.of("", "123", "{a:1}", "{\"a\":01}", "{\"a\":1,}", "{\"a\":\"\n\"}", "{\"a\":1} trailing")) {
            assertThrows(IllegalArgumentException.class, () -> DcJsonCodec.parseObject(bad), bad);
        }
    }
}
