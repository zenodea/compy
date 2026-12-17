package dev.compy.term

import dev.compy.term.TerminalLinks.Segment

/**
 * Finds file paths in terminal text, the rules ported from Renux's. It is careful on purpose:
 * on a phone a tap near a path opens it, so a word taken for a path by mistake steals a tap.
 * Only these count: `/a/b`, `/a/b.txt`, `~/…`, `./…`, `../…`, and `dir/file.ext`, each with
 * an optional `:line` or `:line:column` after it. A bare `README.md` or `and/or` doesn't.
 */
object TerminalPaths {
    /** A path as written, without the line after it, which is kept apart in [line] and [column]. */
    data class Found(val path: String, val line: Int?, val column: Int?, val segments: List<Segment>)

    /** The longest line looked through, so a screen of one endless line costs no more than this. */
    private const val MAX_LINE = 16384
    private const val MAX_PATH = 1024
    private val TRAILING = charArrayOf(',', ';', ':', ')', ']', '}', '.', '*', '"', '\'', '`')
    private val LEADING = charArrayOf('(', '[', '*', '<')
    private val QUOTES = charArrayOf('\'', '"', '`')
    /** Characters a shell would read as something else, which a path written in passing doesn't have. */
    private val NOT_IN_PATH = charArrayOf('"', '\'', '`', '<', '>', '|', '*', '?', '$', ';', '&', '=', '{', '}', '\\')

    /**
     * Every path on screen. [rows] holds one string per screen row with one character per
     * column, and [wraps] says which rows carry on into the next, which joins them into one line.
     */
    fun find(rows: List<String>, wraps: List<Boolean>): List<Found> {
        val found = mutableListOf<Found>()
        var first = 0
        while (first < rows.size) {
            var last = first
            while (last + 1 < rows.size && wraps.getOrElse(last) { false }) last++
            if (rows.subList(first, last + 1).any { '/' in it }) findInLine(rows, first, last, found)
            first = last + 1
        }
        return found
    }

    private fun findInLine(rows: List<String>, first: Int, last: Int, out: MutableList<Found>) {
        val line = StringBuilder()
        for (y in first..last) {
            if (line.length + rows[y].length > MAX_LINE) return
            line.append(rows[y])
        }
        var i = 0
        while (i < line.length) {
            while (i < line.length && (line[i].isWhitespace() || line[i] in LEADING)) i++
            if (i == line.length) break
            val quoted = line[i] in QUOTES
            val delimiter = line[i]
            if (quoted) {
                // A quote with no partner on the line is an apostrophe, not the start of a name.
                if (line.indexOf(delimiter, i + 1) < 0) {
                    i++
                    continue
                }
                i++
            }
            val start = i
            while (i < line.length && (if (quoted) line[i] != delimiter else !line[i].isWhitespace())) i++
            var end = i
            if (quoted && i < line.length) i++
            var lineNo: Int? = null
            var column: Int? = null
            var written = end
            if (!quoted) {
                while (end > start && line[end - 1] in TRAILING) end--
                written = end
                // Compiler-style path:line[:column], and a range of lines as coding agents write
                // it, path:line-line. No path here has a colon of its own, so the first one ends
                // the path, and the line after it is kept.
                val colon = line.indexOf(':', start).takeIf { it in start until end }
                if (colon != null && colon > start) {
                    val numbers = line.substring(colon + 1, end)
                    if (numbers.isNotEmpty() && numbers[0].isDigit() && numbers.all { it.isDigit() || it == ':' || it == '-' }) {
                        val parts = numbers.split(':')
                        lineNo = parts[0].takeWhile { it.isDigit() }.take(9).toIntOrNull()
                        column = parts.getOrNull(1)?.takeWhile { it.isDigit() }?.take(9)?.toIntOrNull()
                        end = colon
                    }
                }
            }
            if (end > start) {
                val text = line.substring(start, end)
                if (candidate(text)) out += Found(text, lineNo, column, segments(rows, first, last, start, written))
            }
        }
    }

    /** The cells from [start] up to [end] of a line made of rows [first] to [last], row by row. */
    private fun segments(rows: List<String>, first: Int, last: Int, start: Int, end: Int): List<Segment> {
        val out = mutableListOf<Segment>()
        var offset = 0
        for (y in first..last) {
            val from = maxOf(start, offset)
            val to = minOf(end, offset + rows[y].length)
            if (to > from) out += Segment(y, from - offset, to - offset - 1)
            offset += rows[y].length
        }
        return out
    }

    /** Whether [text], already cut from its line and without a line number, is plainly a path. */
    fun candidate(text: String): Boolean {
        if (text.length < 2 || text.length > MAX_PATH) return false
        if (':' in text || text.startsWith("www.") || text.startsWith("-")) return false
        if (text.any { it < ' ' || it in NOT_IN_PATH }) return false
        if (text.startsWith("~/")) return text.length > 2
        if (text.startsWith("./") || text.startsWith("../")) return text.trimEnd('/') !in setOf(".", "..")
        if ('/' !in text) return false
        val parts = text.trimEnd('/').split('/')
        // Two slashes in a row are a web address without its scheme, or a typo, not a path.
        if (parts.drop(1).any { it.isEmpty() }) return false
        if (text.startsWith("/")) {
            // A lone /word is more often a command, as in "/help", than a folder at the root.
            return parts.size > 2 || hasExtension(parts.last())
        }
        return hasExtension(parts.last())
    }

    /** True for `name.ext`, with a short extension of letters and digits and a name that isn't a number. */
    private fun hasExtension(name: String): Boolean {
        val dot = name.lastIndexOf('.')
        if (dot < 0) return false
        // A dotfile such as .gitignore names a file too.
        if (dot == 0) return name.length > 1 && name.drop(1).all { it.isLetterOrDigit() || it == '-' || it == '_' }
        val ext = name.substring(dot + 1)
        if (ext.isEmpty() || ext.length > 12 || !ext.all { it.isLetterOrDigit() }) return false
        // 1/2.5 is a sum, not a file.
        return name.substring(0, dot).any { !it.isDigit() && it != '.' }
    }

    /** A path and the line it names, out of a program's link to a file. */
    data class FileLink(val path: String, val line: Int?)

    /**
     * What a link made by a program points at, when that is a file and not an address on the web:
     * a `file://` address, or a bare path such as `src/main.zig#L42` or `src/main.zig:42`, which
     * coding agents link the files they mention by. Null for anything with another scheme.
     */
    fun fromHref(href: String): FileLink? {
        var rest = href
        if (rest.startsWith("file://", ignoreCase = true)) {
            rest = rest.substring(7)
            // Past the host, which is empty or this machine's name.
            val slash = rest.indexOf('/')
            if (slash < 0) return null
            rest = rest.substring(slash)
        } else if (hasScheme(rest)) {
            return null
        }
        var line: Int? = null
        val hash = rest.indexOf('#')
        if (hash >= 0) {
            // #L42 and #L42-L50, as code hosts write them.
            line = rest.substring(hash + 1).trimStart('L', 'l').takeWhile { it.isDigit() }.take(9).toIntOrNull()
            rest = rest.substring(0, hash)
        }
        val query = rest.indexOf('?')
        if (query >= 0) rest = rest.substring(0, query)
        val colon = rest.indexOf(':')
        if (colon >= 0) {
            val after = rest.substring(colon + 1)
            val digits = after.takeWhile { it.isDigit() }
            if (digits.isEmpty() || after.any { !it.isDigit() && it != ':' && it != '-' }) return null
            line = digits.take(9).toIntOrNull()
            rest = rest.substring(0, colon)
        }
        val path = decode(rest) ?: return null
        if (path.isEmpty() || path.any { it == ':' || it == '\n' || it == '\u0000' }) return null
        return FileLink(path, line)
    }

    /** %20 and the like read back into the characters they stand for; null when they aren't UTF-8. */
    private fun decode(text: String): String? {
        if ('%' !in text) return text
        val bytes = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val byte = if (c == '%' && i + 2 < text.length) text.substring(i + 1, i + 3).takeIf { s -> s.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' } }?.toInt(16) else null
            if (byte != null) {
                bytes.write(byte)
                i += 3
            } else {
                bytes.write(c.toString().toByteArray(Charsets.UTF_8))
                i++
            }
        }
        val decoded = bytes.toByteArray()
        return runCatching {
            Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(decoded)).toString()
        }.getOrNull()
    }

    /** Whether a link starts with a scheme, as https: and mailto: do. A name followed by a line number, as in main.zig:42, isn't one. */
    private fun hasScheme(href: String): Boolean {
        val colon = href.indexOf(':')
        if (colon < 2 || colon + 1 >= href.length || href[colon + 1].isDigit()) return false
        if (!href[0].isLetter()) return false
        return href.substring(0, colon).all { it.isLetterOrDigit() || it == '+' || it == '-' || it == '.' }
    }
}
