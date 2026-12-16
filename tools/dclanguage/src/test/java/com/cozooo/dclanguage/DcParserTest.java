package com.cozooo.dclanguage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DcParserTest {
    @Test void supportsIndentedAndAbsoluteDottedCategories() throws Exception {
        DcObject root = parse("""
            [local]
              [child]
              value = 1
              [global.branch]
              value = 2
              [sibling]
              value = 3
            """);
        assertEquals(1, root.getObject("local").getObject("child").get("value").asInt());
        assertEquals(2, root.getObject("global").getObject("branch").get("value").asInt());
        assertEquals(3, root.getObject("sibling").get("value").asInt());
        assertEquals(1, root.getObject("local").size());
    }

    @Test void quotedNamesKeepDotsAndCommentMarkersLiteral() throws Exception {
        DcObject root = parse("""
            ["namespace.with.dots". child]
            "key = # // space" = "https://example.invalid/#part" // comment
            ['single.quoted']
            'C:\\mods\\name.jar' = true
            """);
        assertEquals("https://example.invalid/#part", root.getObject("namespace.with.dots")
            .getObject("child").get("key = # // space").asString());
        assertTrue(root.getObject("single.quoted").get("C:\\mods\\name.jar").asBoolean());
    }

    @Test void quotedNamesSupportEscapedQuotesAndUnicode() throws Exception {
        DcObject root = parse("[\"a\\\"b\"]\n\"\\u540D\\u5B57\" = \"ok\"\n");
        assertEquals("ok", root.getObject("a\"b").get("名字").asString());
    }

    @Test void bareEntriesAndColonBlocksWorkInAnyCategory() throws Exception {
        DcObject root = parse("""
            [relations]
              "first module.jar"
              detailed:
                [basic]
                identifier = "module"
              "last module.jar"
            [other]
            "flat entry"
            """);
        DcObject relations = root.getObject("relations");
        assertEquals(3, relations.size());
        assertTrue(relations.getObject("first module.jar").isEmpty());
        assertTrue(relations.getObject("last module.jar").isEmpty());
        assertEquals("module", relations.getObject("detailed").getObject("basic").get("identifier").asString());
        assertTrue(root.getObject("other").getObject("flat entry").isEmpty());
    }

    @Test void colonBlocksReturnToTheirParentWhenAssignmentsDedent() throws Exception {
        DcObject root = parse("""
            [preset]
            changelog:
              zh_cn = "变更"
              nested:
                item = true
              en_us = "Changes"
            hidden = false
            next:
              enabled = true
            last = 4
            """);
        DcObject preset = root.getObject("preset");
        assertEquals(4, preset.size());
        assertFalse(preset.get("hidden").asBoolean());
        assertEquals(4, preset.get("last").asInt());
        assertEquals("Changes", preset.getObject("changelog").get("en_us").asString());
        assertTrue(preset.getObject("changelog").getObject("nested").get("item").asBoolean());
        assertTrue(preset.getObject("next").get("enabled").asBoolean());
    }

    @Test void rootColonBlocksAndEmptyValuesRemainDistinct() throws Exception {
        DcObject root = parse("settings:\n  label =\n  option = # empty\nenabled = true\nempty:\n");
        assertEquals("", root.getObject("settings").get("label").asString());
        assertEquals("", root.getObject("settings").get("option").asString());
        assertTrue(root.get("enabled").asBoolean());
        assertTrue(root.getObject("empty").isEmpty());
    }

    @Test void valuesPreserveTypesAndLargeNumbers() throws Exception {
        DcObject root = parse("""
            text = unquoted text
            yes = TRUE
            no = False
            nothing = null
            big = 9007199254740993123456789
            fraction = -1.234567890123456789e-10
            small = +.5
            version = 1.20.1
            """);
        assertEquals("unquoted text", root.get("text").asString());
        assertTrue(root.get("yes").asBoolean());
        assertFalse(root.get("no").asBoolean());
        assertTrue(root.get("nothing").isNull());
        assertEquals(new BigDecimal("9007199254740993123456789"), root.get("big").asBigDecimal());
        assertEquals(new BigDecimal("-1.234567890123456789e-10"), root.get("fraction").asBigDecimal());
        assertEquals(new BigDecimal(".5"), root.get("small").asBigDecimal());
        assertEquals("1.20.1", root.get("version").asString());
    }

    @Test void arraysAndInlineObjectsCanMixSeparatorsAndNestedContainers() throws Exception {
        DcObject root = parse("""
            values = [
              "first" # line comment
              'second', // another comment
              [1, 2,],
              {enabled: true, 'name' = "Object",
               more: {value: null}}
            ]
            empty_array = [# empty
            ]
            empty_object = {// empty
            }
            """);
        DcArray values = root.getArray("values");
        assertEquals(4, values.size());
        assertEquals("second", values.get(1).asString());
        assertEquals(2, values.get(2).asArray().get(1).asInt());
        assertTrue(values.get(3).asObject().get("enabled").asBoolean());
        assertTrue(values.get(3).asObject().getObject("more").get("value").isNull());
        assertTrue(root.getArray("empty_array").isEmpty());
        assertTrue(root.getObject("empty_object").isEmpty());
    }

    @Test void multilineStringsKeepLiteralCommentsQuotesAndEscapes() throws Exception {
        String text = "body = \"\"\"\n# not a comment\n// not a comment\n\\n and \"quoted\" inside\"\"\" # tail\n"
            + "other = '''line one\r\nline two'''\r\n";
        DcObject root = parse(text);
        assertEquals("\n# not a comment\n// not a comment\n\\n and \"quoted\" inside", root.get("body").asString());
        assertEquals("line one\r\nline two", root.get("other").asString());
    }

    @Test void normalStringsDecodeEscapesAndSingleQuotesStayLiteral() throws Exception {
        DcObject root = parse("double = \"a\\nb\\t\\u4F60\\u597D\\\\\\\"\\q\"\nsingle = 'a\\nb\\t'\n");
        assertEquals("a\nb\t你好\\\"\\q", root.get("double").asString());
        assertEquals("a\\nb\\t", root.get("single").asString());
    }

    @Test void repeatedSectionsCanAddFieldsWithoutOverwritingEarlierFields() throws Exception {
        DcParser.Parsed parsed = DcParser.parse("[basic]\none = 1\n[other]\nvalue = 3\n[basic]\ntwo = 2\n");
        assertEquals(2, parsed.root().getObject("basic").size());
        assertEquals(2, parsed.bindings().stream().filter(b -> b.kind() == DcParser.Kind.SECTION && b.path().equals(List.of("basic"))).count());
    }

    @Test void bindingOffsetsPreserveBomCrLfAndMultilineValues() throws Exception {
        String text = "\uFEFF# heading\r\n[basic] // section\r\n  body = \"\"\"a\r\nb\"\"\" # tail\r\n";
        DcParser.Parsed parsed = DcParser.parse(text);
        DcParser.Binding body = parsed.bindings().get(1);
        assertEquals("\r\n", parsed.newline());
        assertEquals(List.of("basic", "body"), body.path());
        assertEquals("\"\"\"a\r\nb\"\"\"", text.substring(body.valueStart(), body.valueEnd()));
        assertTrue(text.substring(body.commentStart(), body.end()).startsWith("# tail"));
        assertEquals("  ", body.indent());
        assertEquals(text.length(), body.end());
        assertEquals(text.length(), parsed.sections().get(List.of("basic")).insertAt);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "[", "[]", "[[array]]", "[a..b]", "[\"unterminated]", "[a] garbage",
        "= 1", "\"\" = 1", "\"bad name = 1", "value = \"unterminated",
        "value = \"ok\" trailing", "value = [1,}", "value = [1,", "value = [1,,2]",
        "value = [\"one\" \"two\"]", "value = {a: 1]", "value = {a:}",
        "value = {a: 1, a: 2}", "value = {a,b: 1}", "value = }", "value = true]",
        "value = {a: [1, 2]", "value = '''unterminated", "value = 1e99999999999"
    })
    void malformedDocumentsProduceParseExceptions(String text) {
        DcParseException error = assertThrows(DcParseException.class, () -> parse(text));
        assertTrue(error.line() >= 1);
        assertTrue(error.column() >= 1);
        assertTrue(error.getMessage().contains("line "));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "name = 1\nname = 2", "[one]\nx = 1\n[one]\nx = 2", "[list]\nentry\nentry",
        "name = 1\n[name]\n", "[basic]\nname = 1\n[other]\n[basic.name.child]\n"
    })
    void duplicateValuesAndCategoryCollisionsAreRejected(String text) {
        assertThrows(DcParseException.class, () -> parse(text));
    }

    @Test void quotedNameErrorsReferToTheOriginalDocument() {
        DcParseException error = assertThrows(DcParseException.class,
            () -> parse("# heading\n[basic]\n\"bad\\u00Q0\" = true\n"));
        assertEquals(3, error.line());
        assertEquals(7, error.column());
    }

    @Test void lineAndColumnHandleCrLfBareCrAndBom() {
        DcParseException crlf = assertThrows(DcParseException.class,
            () -> parse("\uFEFF# heading\r\n[basic]\r\nname = \"ok\" more\r\n"));
        assertEquals(3, crlf.line());
        assertEquals(13, crlf.column());
        DcParseException cr = assertThrows(DcParseException.class,
            () -> parse("a = 1\rnext=[1,}\r"));
        assertEquals(2, cr.line());
        assertEquals(9, cr.column());
        DcParseException bom = assertThrows(DcParseException.class, () -> parse("\uFEFFa = }"));
        assertEquals(1, bom.line());
        assertEquals(5, bom.column());
    }

    @Test void excessiveContainerDepthFailsWithoutOverflow() {
        String text = "value = " + "[".repeat(300) + "0" + "]".repeat(300);
        DcParseException error = assertThrows(DcParseException.class, () -> parse(text));
        assertTrue(error.getMessage().contains("nesting"));
    }

    private static DcObject parse(String text) throws DcParseException {
        return DcParser.parse(text).root();
    }

    @Test
    void deeplyNestedCategoryNamesFailBeforeBuildingAnUnboundedTree() {
        String source = "[" + String.join(".", java.util.Collections.nCopies(300, "category")) + "]\nvalue=1\n";
        assertThrows(DcParseException.class, () -> DcDocuments.readText(source));
    }
}
