package dev.compy.ui.files

import androidx.compose.ui.graphics.Color
import dev.compy.rex.files.extensionOf
import dev.compy.ui.chat.MdBlock
import dev.compy.ui.chat.aligned
import dev.compy.ui.chat.inlineMarkdown
import dev.compy.ui.chat.markdownBlocks
import java.net.URI

private val MARKDOWN_EXTENSIONS = setOf("md", "markdown", "mdown", "mkd")
private val SOFT_BREAK = Regex("""(?<!  )(?<!\\)\n[ \t]*""")

internal fun isMarkdown(name: String): Boolean = extensionOf(name) in MARKDOWN_EXTENSIONS

/** Decode once, before checking the path. Only an explicit tap can open another remote document. */
internal fun documentDestination(url: String): String? {
    if (url.length !in 1..4096) return null
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    if (uri.isAbsolute || uri.rawAuthority != null || uri.rawQuery != null) return null
    val path = uri.path ?: return null
    val fragment = uri.fragment.orEmpty()
    if (path.any { it.isISOControl() || it in "\\:#?" } || fragment.any { it.isISOControl() }) return null
    if (path.isEmpty()) return if (fragment.isEmpty()) null else "#$fragment"
    if (path.startsWith('/') || path.startsWith('~') || path != path.trim() || !isMarkdown(path)) return null
    return if (fragment.isEmpty()) path else "$path#$fragment"
}

private fun slug(text: String) = text.trim().lowercase().filter { it.isLetterOrDigit() || it in " -_" }.replace(' ', '-')

/** Parsing runs off the UI thread. Keys keep the visible paragraph in place when earlier text changes. */
internal class MarkdownLayout(val source: String) {
    val blocks = markdownBlocks(source).flatMap { block ->
        when (block) {
            is MdBlock.Table -> {
                // A huge, sparse or uneven grid could compose thousands of cells. Keep it readable as text.
                val compact = block.rows.size.toLong() * block.rows.maxOf { it.size } > 192 ||
                    block.rows.any { row -> row.any { it.length > 1024 } }
                if (compact) chunks(block.aligned()).map { MdBlock.Code(it) } else listOf(block)
            }
            is MdBlock.Code -> chunks(block.text).map { block.copy(text = it) }
            is MdBlock.Paragraph -> chunks(block.text.replace(SOFT_BREAK, " ").replace("\\\n", "\n")).map { MdBlock.Paragraph(it) }
            is MdBlock.Quote -> chunks(block.text).map { MdBlock.Quote(it) }
            is MdBlock.Item -> chunks(block.text).mapIndexed { i, text -> if (i == 0) block.copy(text = text) else MdBlock.Paragraph(text) }
            is MdBlock.Heading -> chunks(block.text).mapIndexed { i, text -> if (i == 0) block.copy(text = text) else MdBlock.Paragraph(text) }
            MdBlock.Rule -> listOf(block)
        }
    }
    private val anchors = mutableMapOf<String, Int>()
    val keys = LongArray(blocks.size)

    init {
        val occurrences = mutableMapOf<Int, Int>()
        val suffixes = mutableMapOf<String, Int>()
        blocks.forEachIndexed { index, block ->
            val hash = block.hashCode()
            val count = occurrences.getOrDefault(hash, 0)
            occurrences[hash] = count + 1
            keys[index] = (hash.toLong() shl 32) or count.toLong()
            if (block is MdBlock.Heading) {
                val label = inlineMarkdown(block.text, Color.Transparent, Color.Transparent).text
                val base = slug(label)
                var suffix = suffixes.getOrDefault(base, 0)
                var id = base
                while (id in anchors) id = "$base-${++suffix}"
                suffixes[base] = suffix
                anchors[id] = index
            }
        }
    }

    fun headingIndex(heading: String): Int? = anchors[slug(heading.removePrefix("#"))]
}

/** Bound each Android text layout, preferring line breaks and never cutting a surrogate pair. */
private fun chunks(text: String): List<String> = buildList {
    var start = 0
    var lines = 0
    var newline = -1
    for (i in text.indices) {
        if (text[i] == '\n') {
            lines++
            newline = i
        }
        if (lines >= 128 || i - start >= 4096) {
            val end = when {
                newline > start -> newline + 1
                text[i].isLowSurrogate() -> i - 1
                else -> i
            }
            add(text.substring(start, end))
            start = end
            lines = 0
        }
    }
    if (start < text.length || isEmpty()) add(text.substring(start))
}
