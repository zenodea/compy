package dev.compy.term

import kotlinx.serialization.Serializable

/**
 * A theme the person imported, as it is saved. Colors are 0xFFRRGGBB, or 0 where the file didn't
 * say. [palette] holds only the colors the file set, by index.
 */
@Serializable
data class ImportedTheme(
    val id: String,
    val name: String,
    val foreground: Int,
    val background: Int,
    val cursor: Int = 0,
    val cursorText: Int = 0,
    val selectionBackground: Int = 0,
    val selectionForeground: Int = 0,
    val palette: Map<Int, Int> = emptyMap(),
)

/**
 * Reads terminal themes from Ghostty theme files and iTerm `.itermcolors` files. Both arrive from
 * outside, so nothing here trusts them: sizes are bounded, and the plist is read by a small reader
 * of its own that never fetches or expands anything a file declares.
 */
object ThemeImport {
    /** Far more than any real theme, which is a few kilobytes. */
    const val MAX_BYTES = 256 * 1024
    const val MAX_NAME = 60

    sealed interface Result {
        data class Ok(val theme: ImportedTheme) : Result
        data class Failed(val message: String) : Result
    }

    /** Reads [text] as whichever of the two kinds it is. [name] is the theme's name, such as its file's. */
    fun parse(text: String, name: String, id: String): Result {
        if (text.length > MAX_BYTES) return Result.Failed("That file is too large to be a theme")
        val body = text.removePrefix("﻿").trimStart()
        if (body.isEmpty()) return Result.Failed("That's empty")
        if (body.startsWith("bplist")) return Result.Failed("That iTerm file is saved in binary. Export it from iTerm as XML.")
        if ('\u0000' in body) return Result.Failed("That doesn't look like a Ghostty or iTerm theme")
        val looksLikeXml = body.startsWith("<")
        val parsed = if (looksLikeXml) parseItermColors(body) else parseGhostty(body)
        return when (parsed) {
            is Parsed.Failed -> Result.Failed(parsed.message)
            is Parsed.Colors -> {
                val fg = parsed.values[FG]
                val bg = parsed.values[BG]
                if (fg == null || bg == null) {
                    return Result.Failed("That theme has no ${if (bg == null) "background" else "foreground"} color")
                }
                Result.Ok(
                    ImportedTheme(
                        id = id,
                        name = cleanName(name),
                        foreground = fg,
                        background = bg,
                        cursor = parsed.values[CURSOR] ?: 0,
                        cursorText = parsed.values[CURSOR_TEXT] ?: 0,
                        selectionBackground = parsed.values[SELECTION_BG] ?: 0,
                        selectionForeground = parsed.values[SELECTION_FG] ?: 0,
                        palette = parsed.palette.toMap(),
                    ),
                )
            }
        }
    }

    /** A file's name made into a theme's: no extension, no control characters, not too long. */
    fun cleanName(raw: String): String {
        val base = raw.substringAfterLast('/').removeSuffix(".itermcolors").removeSuffix(".conf").removeSuffix(".txt")
        val clean = base.filter { !it.isISOControl() }.trim().take(MAX_NAME)
        return clean.ifEmpty { "Imported theme" }
    }

    private const val FG = "fg"
    private const val BG = "bg"
    private const val CURSOR = "cursor"
    private const val CURSOR_TEXT = "cursor-text"
    private const val SELECTION_BG = "selection-bg"
    private const val SELECTION_FG = "selection-fg"

    private sealed interface Parsed {
        class Colors(val values: Map<String, Int>, val palette: Map<Int, Int>) : Parsed
        class Failed(val message: String) : Parsed
    }

    private val GHOSTTY_KEYS = mapOf(
        "foreground" to FG,
        "background" to BG,
        "cursor-color" to CURSOR,
        "cursor-text" to CURSOR_TEXT,
        "selection-background" to SELECTION_BG,
        "selection-foreground" to SELECTION_FG,
    )

    /**
     * Ghostty's `key = value` lines. Other settings a file carries, such as fonts, are skipped,
     * since a theme file is a config file and may hold anything Ghostty reads.
     */
    private fun parseGhostty(text: String): Parsed {
        val values = HashMap<String, Int>()
        val palette = HashMap<Int, Int>()
        var recognised = 0
        var lineNumber = 0
        for (raw in text.lineSequence()) {
            lineNumber++
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val eq = line.indexOf('=')
            if (eq <= 0) return Parsed.Failed("Line $lineNumber isn't a Ghostty theme setting")
            val key = line.substring(0, eq).trim()
            val value = line.substring(eq + 1).trim().removeSurrounding("\"")
            if (key == "palette") {
                val at = value.indexOf('=')
                val index = if (at > 0) value.substring(0, at).trim().toIntOrNull() else null
                if (index == null || index !in 0..255) return Parsed.Failed("Line $lineNumber has a palette entry Compy can't read")
                val color = hexColor(value.substring(at + 1)) ?: return Parsed.Failed("Line $lineNumber: \"${short(value.substring(at + 1))}\" isn't a color")
                palette[index] = color
                recognised++
                continue
            }
            val slot = GHOSTTY_KEYS[key] ?: continue
            val color = hexColor(value) ?: return Parsed.Failed("Line $lineNumber: \"${short(value)}\" isn't a color")
            values[slot] = color
            recognised++
        }
        if (recognised == 0) return Parsed.Failed("That doesn't look like a Ghostty or iTerm theme")
        return Parsed.Colors(values, palette)
    }

    /** `#rrggbb`, `rrggbb`, `#rgb` or `rgb`, as 0xFFRRGGBB. */
    internal fun hexColor(raw: String): Int? {
        val s = raw.trim().removePrefix("#")
        if (s.isEmpty() || s.any { Character.digit(it, 16) < 0 }) return null
        val rgb = when (s.length) {
            6 -> s.toInt(16)
            3 -> {
                val r = Character.digit(s[0], 16)
                val g = Character.digit(s[1], 16)
                val b = Character.digit(s[2], 16)
                (r * 17 shl 16) or (g * 17 shl 8) or (b * 17)
            }
            else -> return null
        }
        return rgb or OPAQUE
    }

    private const val OPAQUE = 0xFF shl 24

    private fun short(s: String) = s.trim().take(24)

    private val ITERM_KEYS = mapOf(
        "Foreground Color" to FG,
        "Background Color" to BG,
        "Cursor Color" to CURSOR,
        "Cursor Text Color" to CURSOR_TEXT,
        "Selection Color" to SELECTION_BG,
        "Selected Text Color" to SELECTION_FG,
    )

    /**
     * An iTerm color preset: a plist dictionary of names such as "Ansi 1 Color" or "Background
     * Color", each a dictionary of red, green and blue parts from 0 to 1. Newer iTerm writes
     * " (Dark)" and " (Light)" copies too; the plain one wins, then the dark one.
     */
    private fun parseItermColors(text: String): Parsed {
        val root = when (val read = Plist.read(text)) {
            is Plist.Read.Failed -> return Parsed.Failed(read.message)
            is Plist.Read.Ok -> read.root
        }
        val top = root as? Plist.Dict ?: return Parsed.Failed("That doesn't look like a Ghostty or iTerm theme")
        val values = HashMap<String, Int>()
        val palette = HashMap<Int, Int>()
        fun colorOf(name: String): Int? {
            val entry = (top.map[name] ?: top.map["$name (Dark)"]) as? Plist.Dict ?: return null
            fun part(key: String): Double? {
                val v = (entry.map[key] as? Plist.Value)?.text?.trim() ?: return null
                return v.toDoubleOrNull()?.takeIf { !it.isNaN() }
            }
            val r = part("Red Component") ?: return null
            val g = part("Green Component") ?: return null
            val b = part("Blue Component") ?: return null
            fun byte(x: Double) = (x.coerceIn(0.0, 1.0) * 255 + 0.5).toInt()
            return OPAQUE or (byte(r) shl 16) or (byte(g) shl 8) or byte(b)
        }
        for ((name, slot) in ITERM_KEYS) colorOf(name)?.let { values[slot] = it }
        for (i in 0 until 16) colorOf("Ansi $i Color")?.let { palette[i] = it }
        if (values.isEmpty() && palette.isEmpty()) return Parsed.Failed("That doesn't look like a Ghostty or iTerm theme")
        return Parsed.Colors(values, palette)
    }
}

/**
 * Just enough of Apple's XML property lists to read a color preset: dictionaries, arrays, and
 * values kept as their text. A document type is skipped but one that declares entities is refused,
 * so nothing a file defines is ever expanded or fetched. Size and depth are bounded.
 */
internal object Plist {
    sealed interface Node
    class Dict(val map: Map<String, Node>) : Node
    class Array(val items: List<Node>) : Node
    class Value(val text: String) : Node

    sealed interface Read {
        class Ok(val root: Node) : Read
        class Failed(val message: String) : Read
    }

    private const val MAX_DEPTH = 16
    private const val MAX_NODES = 20_000

    private class Malformed(message: String) : Exception(message)

    fun read(text: String): Read = try {
        Read.Ok(Reader(text).document())
    } catch (e: Malformed) {
        Read.Failed(e.message ?: "That file couldn't be read")
    }

    private class Reader(val s: String) {
        var i = 0
        var nodes = 0

        fun document(): Node {
            skipProlog()
            val open = tag() ?: throw Malformed("That file has no property list in it")
            if (open.name != "plist" || open.closing) throw Malformed("That doesn't look like a Ghostty or iTerm theme")
            if (open.empty) throw Malformed("That property list is empty")
            val root = node(1)
            skipSpace()
            val close = tag()
            if (close == null || close.name != "plist" || !close.closing) throw Malformed("That property list doesn't end properly")
            return root
        }

        /** Skips the XML declaration, comments and the document type before the first element. */
        fun skipProlog() {
            while (true) {
                skipSpace()
                when {
                    s.startsWith("<?", i) -> skipPast("?>")
                    s.startsWith("<!--", i) -> skipPast("-->")
                    s.startsWith("<!DOCTYPE", i) || s.startsWith("<!doctype", i) -> {
                        val end = s.indexOf('>', i)
                        if (end < 0) throw Malformed("That file ends too soon")
                        // An internal subset is where entities are declared. Presets never have one.
                        if (s.substring(i, end).contains('[')) throw Malformed("That file declares entities, which Compy won't read")
                        i = end + 1
                    }
                    else -> return
                }
            }
        }

        fun skipPast(end: String) {
            val at = s.indexOf(end, i)
            if (at < 0) throw Malformed("That file ends too soon")
            i = at + end.length
        }

        fun skipSpace() {
            while (i < s.length) {
                if (s[i].isWhitespace()) {
                    i++
                } else if (s.startsWith("<!--", i)) {
                    skipPast("-->")
                } else {
                    return
                }
            }
        }

        class Tag(val name: String, val closing: Boolean, val empty: Boolean)

        /** Reads the tag at the current place, or null at the end. Attributes are skipped. */
        fun tag(): Tag? {
            skipSpace()
            if (i >= s.length) return null
            if (s[i] != '<') throw Malformed("That file has text where a tag should be")
            if (s.startsWith("<!", i) || s.startsWith("<?", i)) throw Malformed("That file has markup Compy won't read")
            val end = s.indexOf('>', i)
            if (end < 0) throw Malformed("That file ends too soon")
            var inner = s.substring(i + 1, end).trim()
            i = end + 1
            val closing = inner.startsWith("/")
            if (closing) inner = inner.substring(1)
            val empty = inner.endsWith("/")
            if (empty) inner = inner.dropLast(1)
            val name = inner.trim().takeWhile { !it.isWhitespace() }
            if (name.isEmpty()) throw Malformed("That file has an empty tag")
            return Tag(name, closing, empty)
        }

        fun node(depth: Int): Node {
            if (depth > MAX_DEPTH) throw Malformed("That file is nested too deeply")
            if (++nodes > MAX_NODES) throw Malformed("That file is too large to be a theme")
            val open = tag() ?: throw Malformed("That file ends too soon")
            if (open.closing) throw Malformed("That file has a tag closed before it was opened")
            return when (open.name) {
                "dict" -> if (open.empty) Dict(emptyMap()) else dict(depth)
                "array" -> if (open.empty) Array(emptyList()) else array(depth)
                "true", "false" -> {
                    if (!open.empty) expectClose(open.name)
                    Value(open.name)
                }
                else -> Value(if (open.empty) "" else text(open.name))
            }
        }

        fun dict(depth: Int): Dict {
            val map = LinkedHashMap<String, Node>()
            while (true) {
                val t = tag() ?: throw Malformed("That file ends too soon")
                if (t.closing) {
                    if (t.name != "dict") throw Malformed("That file closes a ${t.name} inside a dict")
                    return Dict(map)
                }
                if (t.name != "key") throw Malformed("That file has a ${t.name} where a key should be")
                val key = if (t.empty) "" else text("key")
                map[key] = node(depth + 1)
            }
        }

        fun array(depth: Int): Array {
            val items = ArrayList<Node>()
            while (true) {
                skipSpace()
                if (s.startsWith("</", i)) {
                    val t = tag()
                    if (t?.name != "array") throw Malformed("That file closes a ${t?.name} inside an array")
                    return Array(items)
                }
                items += node(depth + 1)
            }
        }

        fun expectClose(name: String) {
            val t = tag()
            if (t == null || !t.closing || t.name != name) throw Malformed("That file doesn't close its $name")
        }

        /** The text up to the closing tag, with the five standard escapes and numeric ones undone. */
        fun text(name: String): String {
            val end = s.indexOf('<', i)
            if (end < 0) throw Malformed("That file ends too soon")
            val raw = s.substring(i, end)
            i = end
            expectClose(name)
            return unescape(raw)
        }

        fun unescape(raw: String): String {
            if ('&' !in raw) return raw
            val out = StringBuilder(raw.length)
            var k = 0
            while (k < raw.length) {
                val c = raw[k]
                if (c != '&') {
                    out.append(c)
                    k++
                    continue
                }
                val semi = raw.indexOf(';', k)
                if (semi < 0 || semi - k > 10) throw Malformed("That file has a broken escape")
                val entity = raw.substring(k + 1, semi)
                when {
                    entity == "amp" -> out.append('&')
                    entity == "lt" -> out.append('<')
                    entity == "gt" -> out.append('>')
                    entity == "quot" -> out.append('"')
                    entity == "apos" -> out.append('\'')
                    entity.startsWith("#x") || entity.startsWith("#X") -> {
                        val cp = entity.substring(2).toIntOrNull(16)
                        if (cp == null || !Character.isValidCodePoint(cp)) throw Malformed("That file has a broken escape")
                        out.appendCodePoint(cp)
                    }
                    entity.startsWith("#") -> {
                        val cp = entity.substring(1).toIntOrNull()
                        if (cp == null || !Character.isValidCodePoint(cp)) throw Malformed("That file has a broken escape")
                        out.appendCodePoint(cp)
                    }
                    else -> throw Malformed("That file uses an entity Compy won't expand")
                }
                k = semi + 1
            }
            return out.toString()
        }
    }
}
