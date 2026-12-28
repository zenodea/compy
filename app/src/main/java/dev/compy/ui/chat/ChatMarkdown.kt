package dev.compy.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import java.net.URI

/** The parts of Markdown agents write: paragraphs, headings, lists, code blocks and tables. */
internal sealed interface MdBlock {
    data class Paragraph(val text: String) : MdBlock
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Item(val marker: String, val depth: Int, val text: String, val checked: Boolean? = null) : MdBlock
    data class Code(val text: String, val language: String = "") : MdBlock
    data class Quote(val text: String) : MdBlock
    data class Table(val rows: List<List<String>>, val alignment: List<TextAlign>) : MdBlock
    data object Rule : MdBlock
}

private val HEADING = Regex("""^(#{1,6})\s+(.*)$""")
private val CLOSING_HASHES = Regex("""\s#+$""")
private val ITEM = Regex("""^(\s*)([-*+]|\d{1,9}[.)])\s+(.*)$""")
private val TASK = Regex("""^\[([ xX])]\s+(.*)$""")
private val SETEXT = Regex("""=+|-+""")
private val DIVIDER = Regex(""":?-+:?""")
private val PIPE = Regex("""(?<!\\)\|""")

private fun cells(line: String) = line.trim().removePrefix("|").removeSuffix("|").split(PIPE).map { it.trim() }

private fun isRule(line: String): Boolean {
    val mark = line.firstOrNull() ?: return false
    return mark in "*-_" && line.all { it == mark || it.isWhitespace() } && line.count { it == mark } >= 3
}

internal fun markdownBlocks(source: String): List<MdBlock> {
    val out = mutableListOf<MdBlock>()
    val paragraph = mutableListOf<String>()
    fun flush() {
        if (paragraph.isNotEmpty()) out += MdBlock.Paragraph(paragraph.joinToString("\n"))
        paragraph.clear()
    }
    val lines = source.lines()
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trimStart()
        val divider = if ('|' in line && i + 1 < lines.size && '|' in lines[i + 1] && '-' in lines[i + 1]) {
            cells(lines[i + 1]).takeIf { row -> row.all { DIVIDER.matches(it) } && row.size == cells(line).size }
        } else null
        when {
            trimmed.startsWith("```") || trimmed.startsWith("~~~") -> {
                flush()
                val fence = trimmed.takeWhile { it == trimmed.first() }
                val language = trimmed.drop(fence.length).trim().substringBefore(' ')
                val start = ++i
                while (i < lines.size) {
                    val end = lines[i].trim()
                    if (end.length >= fence.length && end.all { it == fence.first() }) break
                    i++
                }
                out += MdBlock.Code(lines.subList(start, i).joinToString("\n"), language)
            }
            divider != null -> {
                flush()
                val rows = mutableListOf(cells(line))
                i += 2
                while (i < lines.size && '|' in lines[i]) rows += cells(lines[i++])
                val align = divider.map {
                    when {
                        !it.endsWith(':') -> TextAlign.Start
                        it.startsWith(':') -> TextAlign.Center
                        else -> TextAlign.End
                    }
                }
                out += MdBlock.Table(rows, align)
                continue
            }
            line.isBlank() -> flush()
            paragraph.isNotEmpty() && SETEXT.matches(trimmed.trimEnd()) -> {
                out += MdBlock.Heading(if (trimmed.first() == '=') 1 else 2, paragraph.joinToString(" "))
                paragraph.clear()
            }
            isRule(trimmed) -> {
                flush()
                out += MdBlock.Rule
            }
            HEADING.matches(trimmed) -> {
                flush()
                val m = HEADING.find(trimmed)!!
                val title = m.groupValues[2].trimEnd().replace(CLOSING_HASHES, "").trimEnd()
                out += MdBlock.Heading(m.groupValues[1].length, title)
            }
            ITEM.matches(line) -> {
                flush()
                val m = ITEM.find(line)!!
                val marker = m.groupValues[2].let { if (it.first().isDigit()) it else "•" }
                val text = m.groupValues[3]
                val task = TASK.matchEntire(text)
                val depth = m.groupValues[1].replace("\t", "    ").length / 2
                val body = buildString {
                    append(task?.groupValues?.get(2) ?: text)
                    while (i + 1 < lines.size) {
                        val next = lines[i + 1]
                        if (!next.startsWith("  ") || next.isBlank() || ITEM.matches(next) || isRule(next.trimStart())) break
                        if (next.trimStart().first() in "#>`~|") break
                        append(' ').append(next.trim())
                        i++
                    }
                }
                out += MdBlock.Item(marker, depth.coerceAtMost(5), body, task?.let { it.groupValues[1] != " " })
            }
            trimmed.startsWith(">") -> {
                flush()
                val quote = mutableListOf<String>()
                while (i < lines.size && lines[i].trimStart().startsWith('>')) quote += lines[i++].trimStart().drop(1).trim()
                out += MdBlock.Quote(quote.joinToString("\n"))
                continue
            }
            else -> paragraph += line
        }
        i++
    }
    flush()
    return out
}

/** Chat shows a compact monospace table. Don't let one long cell pad every row by thousands of spaces. */
internal fun MdBlock.Table.aligned(): String {
    val widths = IntArray(rows.maxOfOrNull { it.size } ?: 0)
    rows.forEach { row -> row.forEachIndexed { i, c -> widths[i] = maxOf(widths[i], c.length.coerceAtMost(64)) } }
    return rows.joinToString("\n") { row ->
        row.mapIndexed { i, c -> c.padEnd(widths[i]) }.joinToString("  ").trimEnd()
    }
}

/** True when the character at [at] is part of a name, where an underscore is only an underscore. */
private fun insideWord(text: String, at: Int) = at in text.indices && (text[at].isLetterOrDigit() || text[at] == '_')

private fun webUrl(url: String): Boolean {
    if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return false
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    return !uri.host.isNullOrBlank() && uri.userInfo == null
}

private fun linkStyles(color: Color) = TextLinkStyles(SpanStyle(color = color, textDecoration = TextDecoration.Underline))

// Match before Markdown emphasis can consume underscores in a URL. Keep balanced
// parentheses (wiki pages), IPv6 brackets, fragments and query parameters intact.
private val bareWeb = Regex("""(?i)(?<![\p{L}\p{N}_/@])(?:https?://|www\.)[^\s<>"'`]+""")

private fun AnnotatedString.Builder.appendWebLink(raw: String, color: Color) {
    var label = raw.trimEnd('.', ',', ';', ':', '!', '?', '*', '”', '’', '。', '，')
    for ((open, close) in listOf('(' to ')', '[' to ']', '{' to '}')) {
        if (!label.endsWith(close)) continue
        val extra = label.count { it == close } - label.count { it == open }
        if (extra > 0) label = label.dropLast(minOf(extra, label.length - label.trimEnd(close).length))
    }
    val url = if (label.startsWith("www.", true)) "https://$label" else label
    if (webUrl(url)) withLink(LinkAnnotation.Url(url, linkStyles(color))) { append(label) } else append(label)
    append(raw.substring(label.length))
}

/** Preserve literal text in sent messages, code and tool output. */
internal fun linkedText(text: String, color: Color): AnnotatedString = buildAnnotatedString {
    var at = 0
    for (match in bareWeb.findAll(text)) {
        append(text.substring(at, match.range.first))
        appendWebLink(match.value, color)
        at = match.range.last + 1
    }
    append(text.substring(at))
}

/** A link can contain balanced parentheses, as many wiki URLs do. */
private fun linkEnd(text: String, start: Int): Int {
    var depth = 1
    for (i in start until minOf(text.length, start + 4096)) {
        when (text[i]) {
            '(' -> depth++
            ')' -> if (--depth == 0) return i
            '\n' -> return -1
        }
    }
    return -1
}

/** Only web links leave the app. The document reader can also resolve its own internal destinations. */
internal fun inlineMarkdown(
    text: String,
    codeBackground: Color,
    linkColor: Color,
    localLink: ((String) -> (() -> Unit)?)? = null,
): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c == 'h' || c == 'H' || c == 'w' || c == 'W') {
            val match = bareWeb.matchAt(text, i)
            if (match != null) {
                appendWebLink(match.value, linkColor)
                i = match.range.last + 1
                continue
            }
        }
        when {
            c == '\\' && i + 1 < text.length && text[i + 1] in "\\`*_[]|~!" -> {
                append(text[i + 1])
                i += 2
                continue
            }
            c == '`' -> {
                val end = text.indexOf('`', i + 1)
                if (end > i) {
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground)) { append(linkedText(text.substring(i + 1, end), linkColor)) }
                    i = end + 1
                    continue
                }
            }
            text.startsWith("~~", i) || text.startsWith("**", i) || (text.startsWith("__", i) && !insideWord(text, i - 1)) -> {
                val mark = text.substring(i, i + 2)
                val end = text.indexOf(mark, i + 2)
                // Underscores inside a name, such as foo__bar__baz, aren't emphasis.
                if (end > i + 2 && (c != '_' || !insideWord(text, end + 2))) {
                    val style = if (c == '~') SpanStyle(textDecoration = TextDecoration.LineThrough) else SpanStyle(fontWeight = FontWeight.SemiBold)
                    withStyle(style) { append(inlineMarkdown(text.substring(i + 2, end), codeBackground, linkColor, localLink)) }
                    i = end + 2
                    continue
                }
            }
            (c == '*' || c == '_') && i + 1 < text.length && !text[i + 1].isWhitespace() &&
                !insideWord(text, i - 1) -> {
                val end = text.indexOf(c, i + 1)
                // An underscore with more of the name after it, as in _private_var, isn't a closer.
                if (end > i + 1 && !text[end - 1].isWhitespace() && (c == '*' || !insideWord(text, end + 1))) {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(linkedText(text.substring(i + 1, end), linkColor)) }
                    i = end + 1
                    continue
                }
            }
            c == '[' || text.startsWith("![", i) -> {
                val image = c == '!'
                val start = i + if (image) 2 else 1
                // Never capture an earlier [x] or arr[0] as part of a later link.
                var close = start
                while (close < text.length && text[close] !in "[]\n") close++
                val end = if (text.startsWith("](", close)) linkEnd(text, close + 2) else -1
                if (end > close) {
                    val label = text.substring(start, close)
                    val url = text.substring(close + 2, end).trim().substringBefore(' ')
                    val styles = linkStyles(linkColor)
                    when {
                        // Remote image URLs are never requested or opened, even on tap.
                        image -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(label.ifBlank { "Image" }) }
                        webUrl(url) -> withLink(LinkAnnotation.Url(url, styles)) { append(inlineMarkdown(label, codeBackground, linkColor).text) }
                        else -> {
                            val action = localLink?.invoke(url)
                            if (action == null) append(label)
                            else withLink(LinkAnnotation.Clickable(url, styles) { action() }) { append(label) }
                        }
                    }
                    i = end + 1
                    continue
                }
            }
        }
        append(c)
        i++
    }
}

/** Style existing diff lines only; never infer a patch from tool output. */
internal fun diffLines(text: String, added: Color, removed: Color): AnnotatedString = buildAnnotatedString {
    append(text)
    var start = 0
    for (line in text.splitToSequence('\n')) {
        val color = when {
            line.startsWith("+++ ") || line.startsWith("--- ") -> null
            line.startsWith('+') -> added
            line.startsWith('-') -> removed
            else -> null
        }
        if (color != null) addStyle(SpanStyle(background = color), start, start + line.length)
        start += line.length + 1
    }
}

@Composable
internal fun highlightMatch(text: AnnotatedString, query: String): AnnotatedString {
    val wanted = query.trim()
    if (wanted.isEmpty()) return text
    val scheme = MaterialTheme.colorScheme
    val mark = SpanStyle(background = scheme.tertiaryContainer, color = scheme.onTertiaryContainer)
    return buildAnnotatedString {
        append(text)
        var at = text.text.indexOf(wanted, ignoreCase = true)
        while (at >= 0) {
            addStyle(mark, at, at + wanted.length)
            at = text.text.indexOf(wanted, at + wanted.length, ignoreCase = true)
        }
    }
}

@Composable
internal fun MarkdownText(source: String, color: Color, modifier: Modifier = Modifier, highlight: String = "") {
    val blocks = remember(source) { markdownBlocks(source) }
    val scheme = MaterialTheme.colorScheme
    val codeBg = scheme.surfaceContainerHighest
    val body = MaterialTheme.typography.bodyMedium
    @Composable fun formatted(text: String) = highlightMatch(inlineMarkdown(text, codeBg, scheme.primary), highlight)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEach { block ->
            when (block) {
                MdBlock.Rule -> HorizontalDivider()
                is MdBlock.Paragraph -> Text(formatted(block.text), style = body, color = color)
                is MdBlock.Heading -> Text(
                    formatted(block.text),
                    style = if (block.level <= 2) MaterialTheme.typography.titleSmall else MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = color,
                )
                is MdBlock.Item -> Row(Modifier.padding(start = (block.depth * 14).dp)) {
                    val marker = block.checked?.let { if (it) "☑" else "☐" } ?: block.marker
                    Text(marker, Modifier.width(if (marker == "•") 14.dp else 22.dp), style = body, color = scheme.onSurfaceVariant)
                    Text(formatted(block.text), style = body, color = color)
                }
                is MdBlock.Code, is MdBlock.Table -> Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(codeBg)) {
                    val text = if (block is MdBlock.Code) block.text else (block as MdBlock.Table).aligned()
                    val styled = if (block is MdBlock.Code && block.language.lowercase() in listOf("diff", "patch")) {
                        diffLines(text, scheme.primary.copy(alpha = 0.16f), scheme.error.copy(alpha = 0.16f))
                    } else linkedText(text, scheme.primary)
                    Text(
                        highlightMatch(styled, highlight),
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            // Room on the right, so the copy button doesn't sit on the first line.
                            .padding(start = 10.dp, top = 8.dp, end = 34.dp, bottom = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = color,
                        softWrap = false,
                    )
                    androidx.compose.foundation.text.selection.DisableSelection {
                        CopyButton(text, Modifier.align(androidx.compose.ui.Alignment.TopEnd).padding(2.dp))
                    }
                }
                is MdBlock.Quote -> Text(
                    formatted(block.text),
                    Modifier.padding(start = 10.dp),
                    style = body,
                    fontStyle = FontStyle.Italic,
                    color = scheme.onSurfaceVariant,
                )
            }
        }
    }
}
