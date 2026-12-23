package com.cozooo.dlc_manager.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RichTextParserTest {
    @Test
    fun parsesMinecraftLegacyAndHexColorCodes() {
        val runs = RichTextParser.parseFormatted("§c§lAlert§r &#12abefBlue §x§f§f§0§0§8§8Pink")
        assertEquals("Alert", runs[0].text)
        assertEquals("#FF5555", runs[0].style.colorHex)
        assertTrue(runs[0].style.bold)

        assertEquals(" ", runs[1].text)
        assertFalse(runs[1].style.bold)
        assertEquals(null, runs[1].style.colorHex)

        assertEquals("Blue ", runs[2].text)
        assertEquals("#12abef", runs[2].style.colorHex)

        assertEquals("Pink", runs[3].text)
        assertEquals("#ff0088", runs[3].style.colorHex)
    }

    @Test
    fun parsesMarkdownFeaturesAndLinks() {
        val runs = RichTextParser.parseMarkdown("# Title\n\n**bold** *italic* ~~gone~~ ++under++ `code` [site](https://example.com)")
        val titleRun = runs.first { it.text == "Title" }
        assertEquals(1, titleRun.style.headingLevel)
        assertTrue(titleRun.style.bold)

        assertTrue(runs.any { it.text == "bold" && it.style.bold })
        assertTrue(runs.any { it.text == "italic" && it.style.italic })
        assertTrue(runs.any { it.text == "gone" && it.style.strikethrough })
        assertTrue(runs.any { it.text == "under" && it.style.underline })
        assertTrue(runs.any { it.text == "code" && it.style.code })
        assertTrue(runs.any { it.text == "site" && it.style.link == "https://example.com" })
    }

    @Test
    fun parsesListsAndBlockQuotes() {
        val runs = RichTextParser.parseMarkdown("> quote\n\n- one\n- two")
        val combined = runs.joinToString("") { it.text }
        assertTrue(combined.contains("> quote"))
        assertTrue(combined.contains("• one"))
        assertTrue(combined.contains("• two"))
    }
}
