package com.cozooo.dlc_manager.ui.components

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import com.cozooo.dlc_manager.platform.PlatformDesktop
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.DlcFonts
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import kotlinx.coroutines.launch
import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.Link
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text as MdText
import org.commonmark.node.ThematicBreak
import org.commonmark.parser.Parser

data class RichTextStyle(
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strikethrough: Boolean = false,
    val code: Boolean = false,
    val headingLevel: Int = 0,
    val colorHex: String? = null,
    val link: String? = null,
)

data class RichTextRun(
    val text: String,
    val style: RichTextStyle = RichTextStyle(),
)

object RichTextParser {
    private val markdownParser: Parser = Parser.builder()
        .extensions(listOf(StrikethroughExtension.create()))
        .build()

    fun parseMarkdown(text: String?): List<RichTextRun> {
        if (text.isNullOrBlank()) return emptyList()
        val document = markdownParser.parse(text)
        val runs = mutableListOf<RichTextRun>()
        var node = document.firstChild
        var first = true
        while (node != null) {
            if (!first) runs += RichTextRun("\n")
            appendBlock(runs, node)
            first = false
            node = node.next
        }
        return runs
    }

    fun parseFormatted(text: String?): List<RichTextRun> {
        if (text.isNullOrEmpty()) return emptyList()
        val runs = mutableListOf<RichTextRun>()
        appendFormatted(runs, text, RichTextStyle())
        return runs
    }

    private fun appendBlock(runs: MutableList<RichTextRun>, node: Node) {
        when (node) {
            is Paragraph -> appendInlineChildren(runs, node, RichTextStyle())
            is Heading -> appendInlineChildren(runs, node, RichTextStyle(bold = true, headingLevel = node.level))
            is BlockQuote -> {
                runs += RichTextRun("> ", RichTextStyle(colorHex = "#667085"))
                appendInlineChildren(runs, node, RichTextStyle())
            }
            is ThematicBreak -> runs += RichTextRun("----------------", RichTextStyle(colorHex = "#667085"))
            is BulletList -> appendList(runs, node, ordered = false, start = 1)
            is OrderedList -> appendList(runs, node, ordered = true, start = node.startNumber)
            else -> appendInlineChildren(runs, node, RichTextStyle())
        }
    }

    private fun appendList(runs: MutableList<RichTextRun>, node: Node, ordered: Boolean, start: Int) {
        var index = start
        var item = node.firstChild
        var first = true
        while (item != null) {
            if (item is ListItem) {
                if (!first) runs += RichTextRun("\n")
                runs += RichTextRun(if (ordered) "$index. " else "• ")
                appendListItem(runs, item)
                index++
                first = false
            }
            item = item.next
        }
    }

    private fun appendListItem(runs: MutableList<RichTextRun>, item: Node) {
        var child = item.firstChild
        var first = true
        while (child != null) {
            if (!first) runs += RichTextRun("\n")
            if (child is Paragraph) {
                appendInlineChildren(runs, child, RichTextStyle())
            } else {
                appendBlock(runs, child)
            }
            first = false
            child = child.next
        }
    }

    private fun appendInlineChildren(runs: MutableList<RichTextRun>, parent: Node, style: RichTextStyle) {
        var child = parent.firstChild
        while (child != null) {
            appendInline(runs, child, style)
            child = child.next
        }
    }

    private fun appendInline(runs: MutableList<RichTextRun>, node: Node, style: RichTextStyle) {
        when (node) {
            is MdText -> appendMarkdownText(runs, node.literal, style)
            is Emphasis -> appendInlineChildren(runs, node, style.copy(italic = true))
            is StrongEmphasis -> appendInlineChildren(runs, node, style.copy(bold = true))
            is Strikethrough -> appendInlineChildren(runs, node, style.copy(strikethrough = true))
            is Link -> appendInlineChildren(
                runs,
                node,
                style.copy(underline = true, colorHex = "#2563eb", link = node.destination),
            )
            is Code -> runs += RichTextRun(
                node.literal,
                style.copy(code = true, italic = false, colorHex = "#596579"),
            )
            is SoftLineBreak, is HardLineBreak -> runs += RichTextRun("\n", style)
            else -> appendInlineChildren(runs, node, style)
        }
    }

    private fun appendMarkdownText(runs: MutableList<RichTextRun>, text: String?, style: RichTextStyle) {
        if (text.isNullOrEmpty()) return
        var pos = 0
        var underline = false
        var idx = text.indexOf("++")
        while (idx >= 0) {
            appendFormatted(runs, text.substring(pos, idx), if (underline) style.copy(underline = true) else style)
            underline = !underline
            pos = idx + 2
            idx = text.indexOf("++", pos)
        }
        appendFormatted(runs, text.substring(pos), if (underline) style.copy(underline = true) else style)
    }

    private fun appendFormatted(runs: MutableList<RichTextRun>, text: String?, baseStyle: RichTextStyle) {
        if (text.isNullOrEmpty()) return
        val buffer = StringBuilder()
        var style = baseStyle
        var inheritBase = true
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if ((ch == '§' || ch == '&') && i + 1 < text.length) {
                val marker = text[i + 1].lowercaseChar()
                if (marker == 'x' && isMinecraftLongHexColor(text, i, ch)) {
                    flushRun(runs, buffer, style)
                    style = (if (inheritBase) baseStyle else RichTextStyle()).copy(colorHex = "#" + minecraftLongHex(text, i))
                    i += 14
                    continue
                }
                if (marker == '#' && i + 7 < text.length && isHexColor(text, i + 2)) {
                    flushRun(runs, buffer, style)
                    style = (if (inheritBase) baseStyle else RichTextStyle()).copy(colorHex = "#" + text.substring(i + 2, i + 8))
                    i += 8
                    continue
                }
                val code = formatCode(marker)
                if (code != null) {
                    flushRun(runs, buffer, style)
                    when (code) {
                        is FormatCode.Reset -> {
                            inheritBase = false
                            style = RichTextStyle()
                        }
                        is FormatCode.ColorCode -> {
                            style = (if (inheritBase) baseStyle else RichTextStyle()).copy(colorHex = code.hex)
                        }
                        FormatCode.Bold -> style = style.copy(bold = true)
                        FormatCode.Italic -> style = style.copy(italic = true)
                        FormatCode.Underline -> style = style.copy(underline = true)
                        FormatCode.Strikethrough -> style = style.copy(strikethrough = true)
                    }
                    i += 2
                    continue
                }
            }
            buffer.append(ch)
            i++
        }
        flushRun(runs, buffer, style)
    }

    private fun flushRun(runs: MutableList<RichTextRun>, buffer: StringBuilder, style: RichTextStyle) {
        if (buffer.isNotEmpty()) {
            runs += RichTextRun(buffer.toString(), style)
            buffer.setLength(0)
        }
    }

    private fun isHexColor(text: String, start: Int): Boolean {
        if (start + 6 > text.length) return false
        return (start until start + 6).all { isHexDigit(text[it]) }
    }

    private fun isMinecraftLongHexColor(text: String, start: Int, prefix: Char): Boolean {
        if (start + 13 >= text.length || text[start + 1].lowercaseChar() != 'x') return false
        return (0 until 6).all { idx ->
            val markerIndex = start + 2 + idx * 2
            text[markerIndex] == prefix && isHexDigit(text[markerIndex + 1])
        }
    }

    private fun minecraftLongHex(text: String, start: Int): String = buildString(6) {
        for (i in 0 until 6) append(text[start + 3 + i * 2])
    }

    private fun isHexDigit(c: Char): Boolean =
        c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'

    private sealed interface FormatCode {
        data class ColorCode(val hex: String) : FormatCode
        data object Bold : FormatCode
        data object Italic : FormatCode
        data object Underline : FormatCode
        data object Strikethrough : FormatCode
        data object Reset : FormatCode
    }

    private fun formatCode(code: Char): FormatCode? = when (code.lowercaseChar()) {
        '0' -> FormatCode.ColorCode("#000000")
        '1' -> FormatCode.ColorCode("#0000AA")
        '2' -> FormatCode.ColorCode("#00AA00")
        '3' -> FormatCode.ColorCode("#00AAAA")
        '4' -> FormatCode.ColorCode("#AA0000")
        '5' -> FormatCode.ColorCode("#AA00AA")
        '6' -> FormatCode.ColorCode("#FFAA00")
        '7' -> FormatCode.ColorCode("#AAAAAA")
        '8' -> FormatCode.ColorCode("#555555")
        '9' -> FormatCode.ColorCode("#5555FF")
        'a' -> FormatCode.ColorCode("#55FF55")
        'b' -> FormatCode.ColorCode("#55FFFF")
        'c' -> FormatCode.ColorCode("#FF5555")
        'd' -> FormatCode.ColorCode("#FF55FF")
        'e' -> FormatCode.ColorCode("#FFFF55")
        'f' -> FormatCode.ColorCode("#FFFFFF")
        'l' -> FormatCode.Bold
        'o' -> FormatCode.Italic
        'n' -> FormatCode.Underline
        'm' -> FormatCode.Strikethrough
        'r' -> FormatCode.Reset
        else -> null
    }
}

private fun parseHexColorOrNull(hex: String?): Color? {
    if (hex == null || hex.length != 7 || !hex.startsWith('#')) return null
    val rgb = hex.substring(1).toIntOrNull(16) ?: return null
    return Color(0xFF000000L or rgb.toLong())
}

fun List<RichTextRun>.toAnnotatedString(
    defaultColor: Color = Color.Unspecified,
    onLinkClick: ((String) -> Unit)? = null,
): AnnotatedString = buildAnnotatedString {
    for (run in this@toAnnotatedString) {
        val st = run.style
        val decoration = when {
            st.underline && st.strikethrough -> TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough))
            st.underline -> TextDecoration.Underline
            st.strikethrough -> TextDecoration.LineThrough
            else -> TextDecoration.None
        }
        val headingSize = when (st.headingLevel) {
            1 -> 17.sp
            2 -> 15.sp
            3 -> 14.sp
            else -> androidx.compose.ui.unit.TextUnit.Unspecified
        }
        val span = SpanStyle(
            color = parseHexColorOrNull(st.colorHex) ?: defaultColor,
            fontWeight = if (st.bold || st.headingLevel > 0) FontWeight.SemiBold else FontWeight.Normal,
            fontStyle = if (st.italic) FontStyle.Italic else FontStyle.Normal,
            fontFamily = if (st.code) DlcFonts.mono else null,
            fontSize = headingSize,
            textDecoration = decoration,
        )
        val linkUrl = st.link
        if (!linkUrl.isNullOrBlank() && onLinkClick != null) {
            val linkAnnotation = LinkAnnotation.Clickable(
                tag = "link",
                styles = TextLinkStyles(style = span.copy(color = DlcColors.Accent, textDecoration = TextDecoration.Underline)),
            ) { onLinkClick(linkUrl) }
            pushLink(linkAnnotation)
            append(run.text)
            pop()
        } else {
            val start = length
            append(run.text)
            addStyle(span, start, length)
        }
    }
}

@Composable
fun DlcFormattedText(
    text: String?,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalDlcTextStyles.current.body,
    color: Color = style.color,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    onLinkClick: ((String) -> Unit)? = null,
) {
    val raw = text.orEmpty()
    if (raw.indexOf('§') < 0 && raw.indexOf('&') < 0) {
        Text(
            text = raw,
            modifier = modifier,
            style = style.copy(color = color),
            maxLines = maxLines,
            overflow = overflow,
        )
        return
    }
    val annotated = remember(raw, color, onLinkClick) {
        RichTextParser.parseFormatted(raw).toAnnotatedString(color, onLinkClick)
    }
    Text(
        text = annotated,
        modifier = modifier,
        style = style.copy(color = color),
        maxLines = maxLines,
        overflow = overflow,
    )
}

@Composable
fun DlcMarkdownText(
    text: String?,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalDlcTextStyles.current.body,
    color: Color = style.color,
    onLinkClick: ((String) -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val handler: (String) -> Unit = onLinkClick ?: { url -> scope.launch { PlatformDesktop.openUrl(url) } }
    val annotated = remember(text, color) {
        RichTextParser.parseMarkdown(text).toAnnotatedString(color, handler)
    }
    Text(
        text = annotated,
        modifier = modifier,
        style = style.copy(color = color),
    )
}
