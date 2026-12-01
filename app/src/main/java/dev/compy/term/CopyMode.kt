package dev.compy.term

import dev.compy.rex.RexKey

/** The cells copy mode moves over: a terminal's whole scrollback and screen, held still. */
interface CopyGrid {
    val cols: Int
    val rows: Int

    /** The character at a cell, or 0 for an empty one. */
    fun cp(x: Int, y: Int): Int

    /** Whether a cell is the second half of a wide character, which the cursor never rests on. */
    fun spacer(x: Int, y: Int): Boolean

    /** Whether row [y]'s line carries on into the row below it. */
    fun wrapped(y: Int): Boolean
}

data class CopyPoint(val x: Int = 0, val y: Int = 0)

/** What is selected, both ends included. For a rectangle the ends are opposite corners. */
data class CopySelection(val start: CopyPoint, val end: CopyPoint, val rectangle: Boolean)

enum class CopyKind { Character, Line, Rectangle }

/** The motions, under the names Rex's `pane.copy_mode.move` action takes. */
enum class CopyMotion(val action: String) {
    Left("left"), Right("right"), Up("up"), Down("down"),
    WordForward("word_forward"), WordBackward("word_backward"), WordEnd("word_end"),
    BigWordForward("WORD_forward"), BigWordBackward("WORD_backward"), BigWordEnd("WORD_end"),
    LineStart("line_start"), FirstNonblank("first_nonblank"), LineEnd("line_end"),
    ScreenTop("screen_top"), ScreenMiddle("screen_middle"), ScreenBottom("screen_bottom"),
    HalfUp("half_up"), HalfDown("half_down"), PageUp("page_up"), PageDown("page_down"),
    Top("top"), Bottom("bottom"), ParagraphUp("paragraph_up"), ParagraphDown("paragraph_down");

    companion object {
        fun of(action: String?): CopyMotion? = entries.firstOrNull { it.action == action }
    }
}

/** A key as copy mode takes it. */
sealed interface CopyKey {
    data class Typed(val cp: Int) : CopyKey
    data class Ctrl(val letter: Char) : CopyKey
    data object Escape : CopyKey
    data object Enter : CopyKey
    data object Backspace : CopyKey
    data object Left : CopyKey
    data object Right : CopyKey
    data object Up : CopyKey
    data object Down : CopyKey
    data object Home : CopyKey
    data object End : CopyKey
    data object PageUp : CopyKey
    data object PageDown : CopyKey

    companion object {
        /** Reads a key from the keyboard or the key bar. Null for one copy mode has no use for, such as a key's release. */
        fun of(key: RexKey): CopyKey? {
            if (key.action == "release") return null
            val ctrl = "ctrl" in key.mods.split('+')
            if (ctrl && key.key.startsWith("key_") && key.key.length == 5) return Ctrl(key.key[4])
            return when (key.key) {
                "escape" -> Escape
                "enter" -> Enter
                "backspace" -> Backspace
                "arrow_left" -> Left
                "arrow_right" -> Right
                "arrow_up" -> Up
                "arrow_down" -> Down
                "home" -> Home
                "end" -> End
                "page_up" -> PageUp
                "page_down" -> PageDown
                else -> when {
                    ctrl -> null
                    key.text.isNotEmpty() -> Typed(key.text.codePointAt(0))
                    key.key.startsWith("key_") && key.key.length == 5 -> Typed((if ("shift" in key.mods.split('+')) key.key[4].uppercaseChar() else key.key[4]).code)
                    key.key.startsWith("digit_") && key.key.length == 7 -> Typed(key.key[6].code)
                    key.key == "space" -> Typed(' '.code)
                    else -> null
                }
            }
        }
    }
}

enum class CopyResult { Stay, Exit, Yank }

/**
 * Selecting with the keyboard, in Vim's keys, over a grid that holds still. This is Renux's copy
 * mode, rule for rule, so the same keys do the same thing in both apps. It knows nothing of the
 * screen: [top] is the first row in view and [height] how many are, and the view follows them.
 */
class CopyMode(private val g: CopyGrid, cursor: CopyPoint, top: Int, height: Int) {
    var cursor = cursor
        private set
    var anchor: CopyPoint? = null
        private set
    var kind = CopyKind.Character
        private set
    var top = top
        private set
    val height = maxOf(1, height)
    private var count = 0

    private class Find(val cp: Int, val backward: Boolean, val till: Boolean)

    private var pendingFind: Find? = null
    private var lastFind: Find? = null
    private var findCount = 1

    /** Whether a search is being typed, in [query]. */
    var searching = false
        private set
    var backward = false
        private set
    private val typedQuery = ArrayList<Int>()
    val query: String get() = buildString { typedQuery.forEach { appendCodePoint(it) } }
    private var savedCursor = CopyPoint()
    private var savedQuery = emptyList<Int>()
    private var savedBackward = false
    var notFound = false
        private set

    init {
        clamp()
    }

    private fun cp(p: CopyPoint): Int = g.cp(p.x, p.y).let { if (it == 0) ' '.code else it }
    private fun spacer(p: CopyPoint) = g.spacer(p.x, p.y)

    private fun clamp() {
        var x = cursor.x.coerceIn(0, g.cols - 1)
        val y = cursor.y.coerceIn(0, g.rows - 1)
        while (x > 0 && g.spacer(x, y)) x--
        cursor = CopyPoint(x, y)
        if (y < top) top = y
        if (y >= top + height) top = y - height + 1
        top = top.coerceIn(0, maxOf(0, g.rows - height))
    }

    /** The view was scrolled by hand to show the rows from [newTop]: the cursor comes along if it was left behind. */
    fun scrolledTo(newTop: Int) {
        top = newTop.coerceIn(0, maxOf(0, g.rows - height))
        cursor = cursor.copy(y = cursor.y.coerceIn(top, minOf(g.rows - 1, top + height - 1)))
        clamp()
    }

    /** Puts the cursor on a cell, as a tap on it does. */
    fun moveCursorTo(p: CopyPoint) {
        cursor = p
        clamp()
    }

    private fun takeCount(): Int = maxOf(1, count).also { count = 0 }

    fun digit(d: Int) {
        count = minOf(MAX_COUNT.toLong(), count * 10L + d).toInt()
    }

    /** A digit as a key: part of a count, except a first 0, which goes to the start of the line. */
    fun countDigit(d: Int) {
        if (d == 0 && count == 0) move(CopyMotion.LineStart) else digit(d.coerceIn(0, 9))
    }

    /** The next cell that isn't a spacer, forward or backward across rows. Null at the grid's end. */
    private fun step(from: CopyPoint, backward: Boolean): CopyPoint? {
        var x = from.x
        var y = from.y
        while (true) {
            if (backward) {
                if (x > 0) {
                    x--
                } else if (y > 0) {
                    y--
                    x = g.cols - 1
                } else {
                    return null
                }
            } else {
                if (x + 1 < g.cols) {
                    x++
                } else if (y + 1 < g.rows) {
                    y++
                    x = 0
                } else {
                    return null
                }
            }
            if (!g.spacer(x, y)) return CopyPoint(x, y)
        }
    }

    /** 0 for blank, 1 for what makes up a word, 2 for punctuation. A [big] word is anything not blank. */
    private fun category(cp: Int, big: Boolean): Int = when {
        cp == 0 || cp == ' '.code || cp == '\t'.code -> 0
        big || cp >= 128 || cp.toChar().isLetterOrDigit() || cp == '_'.code -> 1
        else -> 2
    }

    private fun word(backward: Boolean, end: Boolean, big: Boolean) {
        var p = cursor
        if (backward || end) p = step(p, backward) ?: return
        var cat = category(cp(p), big)
        if (!backward && !end) {
            while (category(cp(p), big) == cat) {
                val y = p.y
                val next = step(p, false)
                if (next == null) {
                    cursor = p
                    return
                }
                p = next
                if (p.y != y && !g.wrapped(y)) break
            }
        }
        while (category(cp(p), big) == 0) {
            val next = step(p, backward)
            if (next == null) {
                cursor = p
                return
            }
            p = next
        }
        if (backward || end) {
            cat = category(cp(p), big)
            while (true) {
                val next = step(p, backward) ?: break
                if (category(cp(next), big) != cat) break
                if (next.y != p.y && !g.wrapped(minOf(next.y, p.y))) break
                p = next
            }
        }
        cursor = p
    }

    private fun lineStart(y: Int): Int {
        var row = y
        while (row > 0 && g.wrapped(row - 1)) row--
        return row
    }

    private fun lineEnd(y: Int): Int {
        var row = y
        while (row + 1 < g.rows && g.wrapped(row)) row++
        return row
    }

    private fun lastColumn(y: Int): Int {
        var x = g.cols - 1
        while (x > 0 && (g.spacer(x, y) || cp(CopyPoint(x, y)) == ' '.code)) x--
        return x
    }

    private fun blank(y: Int): Boolean = (0 until g.cols).all { cp(CopyPoint(it, y)) == ' '.code }

    fun move(motion: CopyMotion) {
        val counted = count > 0
        val n = takeCount()
        val maxY = g.rows - 1
        fun far(a: Int, b: Int): Int = minOf(Int.MAX_VALUE.toLong(), a.toLong() * b).toInt()
        fun plus(a: Int, b: Int): Int = minOf(Int.MAX_VALUE.toLong(), a.toLong() + b).toInt()
        when (motion) {
            CopyMotion.Up -> cursor = cursor.copy(y = maxOf(0, cursor.y - n))
            CopyMotion.Down -> cursor = cursor.copy(y = minOf(maxY, plus(cursor.y, n)))
            CopyMotion.HalfUp, CopyMotion.PageUp -> {
                val amount = far(n, if (motion == CopyMotion.HalfUp) maxOf(1, height / 2) else height)
                cursor = cursor.copy(y = maxOf(0, cursor.y - amount))
                top = maxOf(0, top - amount)
            }
            CopyMotion.HalfDown, CopyMotion.PageDown -> {
                val amount = far(n, if (motion == CopyMotion.HalfDown) maxOf(1, height / 2) else height)
                cursor = cursor.copy(y = minOf(maxY, plus(cursor.y, amount)))
                top = minOf(maxOf(0, g.rows - height), plus(top, amount))
            }
            CopyMotion.Top -> cursor = CopyPoint(0, minOf(maxY, n - 1))
            CopyMotion.Bottom -> cursor = CopyPoint(0, if (!counted) maxY else minOf(maxY, n - 1))
            CopyMotion.ScreenTop -> cursor = cursor.copy(y = minOf(maxY, top + minOf(n - 1, height - 1)))
            CopyMotion.ScreenMiddle -> cursor = cursor.copy(y = minOf(maxY, top + height / 2))
            CopyMotion.ScreenBottom -> cursor = cursor.copy(y = minOf(maxY, top + height - minOf(n, height)))
            CopyMotion.LineStart, CopyMotion.FirstNonblank -> {
                cursor = CopyPoint(0, lineStart(cursor.y))
                if (motion == CopyMotion.FirstNonblank) {
                    var p = cursor
                    val last = lineEnd(p.y)
                    while (cp(p) == ' '.code) {
                        p = step(p, false) ?: break
                        if (p.y > last) break
                    }
                    if (p.y <= last && cp(p) != ' '.code) cursor = p
                }
            }
            CopyMotion.LineEnd -> {
                val y = lineEnd(minOf(maxY, plus(cursor.y, n - 1)))
                cursor = CopyPoint(lastColumn(y), y)
            }
            else -> repeat(n) {
                when (motion) {
                    CopyMotion.Left -> if (cursor.x > 0) {
                        var x = cursor.x - 1
                        while (x > 0 && g.spacer(x, cursor.y)) x--
                        cursor = cursor.copy(x = x)
                    }
                    CopyMotion.Right -> step(cursor, false)?.takeIf { it.y == cursor.y }?.let { cursor = it }
                    CopyMotion.WordForward, CopyMotion.BigWordForward -> word(false, false, motion == CopyMotion.BigWordForward)
                    CopyMotion.WordBackward, CopyMotion.BigWordBackward -> word(true, false, motion == CopyMotion.BigWordBackward)
                    CopyMotion.WordEnd, CopyMotion.BigWordEnd -> word(false, true, motion == CopyMotion.BigWordEnd)
                    CopyMotion.ParagraphUp, CopyMotion.ParagraphDown -> {
                        val back = motion == CopyMotion.ParagraphUp
                        var y = cursor.y
                        while (true) {
                            if (back) {
                                if (y == 0) break
                                y--
                            } else {
                                if (y == maxY) break
                                y++
                            }
                            if (blank(y)) break
                        }
                        cursor = CopyPoint(0, y)
                    }
                    else -> Unit
                }
            }
        }
        clamp()
    }

    /** Starts a selection of [kind] at the cursor, changes the kind of the one there is, or with the same kind again removes it. */
    fun select(kind: CopyKind) {
        if (anchor != null && this.kind == kind) {
            anchor = null
        } else {
            if (anchor == null) anchor = cursor
            this.kind = kind
        }
        count = 0
    }

    fun swap() {
        val a = anchor ?: return
        anchor = cursor
        cursor = a
        clamp()
    }

    fun selection(): CopySelection? {
        var a = anchor ?: return null
        var b = cursor
        if (kind == CopyKind.Line) {
            if (a.y > b.y) a = b.also { b = a }
            a = CopyPoint(0, lineStart(a.y))
            b = CopyPoint(g.cols - 1, lineEnd(b.y))
        }
        return CopySelection(a, b, kind == CopyKind.Rectangle)
    }

    fun startSearch(backward: Boolean) {
        savedCursor = cursor
        savedQuery = typedQuery.toList()
        savedBackward = this.backward
        typedQuery.clear()
        this.backward = backward
        searching = true
        notFound = false
    }

    private fun matches(start: CopyPoint): Boolean {
        var p = start
        for ((i, want) in typedQuery.withIndex()) {
            if (cp(p) != want) return false
            if (i + 1 < typedQuery.size) {
                val y = p.y
                p = step(p, false) ?: return false
                if (p.y != y && !g.wrapped(y)) return false
            }
        }
        return true
    }

    fun searchAgain(reverse: Boolean) {
        val n = takeCount()
        if (typedQuery.isEmpty()) return
        val back = backward != reverse
        val cells = g.rows.toLong() * g.cols
        repeat(n) {
            var p = cursor
            var found = false
            var visited = 0L
            while (visited < cells) {
                p = step(p, back) ?: if (back) CopyPoint(g.cols - 1, g.rows - 1) else CopyPoint()
                if (!spacer(p) && matches(p)) {
                    cursor = p
                    found = true
                    break
                }
                visited++
            }
            notFound = !found
            if (!found) {
                clamp()
                return
            }
        }
        clamp()
    }

    fun findAgain(reverse: Boolean) {
        val f = lastFind ?: return
        findChar(Find(f.cp, f.backward != reverse, f.till), takeCount(), repeat = true)
    }

    private fun findChar(f: Find, n: Int, repeat: Boolean) {
        var p = cursor
        // A till-motion stops beside its target; repeating must pass that target first.
        if (repeat && f.till) p = step(p, f.backward) ?: p
        val first = lineStart(p.y)
        val last = lineEnd(p.y)
        repeat(n) {
            var found = false
            while (true) {
                p = step(p, f.backward) ?: break
                if (p.y < first || p.y > last) break
                if (cp(p) == f.cp) {
                    found = true
                    break
                }
            }
            if (!found) return
        }
        if (f.till) p = step(p, !f.backward) ?: p
        cursor = p
        clamp()
    }

    /** Waits for the character to find in the line: [till] stops one short of it. */
    fun startFind(backward: Boolean, till: Boolean) {
        pendingFind = Find(0, backward, till)
        findCount = takeCount()
    }

    /** Copies from the cursor to the end of its line: sets that selection, for the caller to copy. */
    fun selectToLineEnd() {
        anchor = cursor
        kind = CopyKind.Character
        move(CopyMotion.LineEnd)
    }

    fun key(key: CopyKey): CopyResult {
        if (searching) {
            when (key) {
                CopyKey.Escape -> {
                    searching = false
                    cursor = savedCursor
                    typedQuery.clear()
                    typedQuery += savedQuery
                    backward = savedBackward
                    notFound = false
                }
                CopyKey.Enter -> {
                    searching = false
                    searchAgain(false)
                }
                CopyKey.Backspace -> if (typedQuery.isNotEmpty()) typedQuery.removeAt(typedQuery.lastIndex)
                is CopyKey.Typed -> if (key.cp >= 32 && key.cp != 127 && typedQuery.size < MAX_QUERY) typedQuery += key.cp
                else -> Unit
            }
            clamp()
            return CopyResult.Stay
        }
        if (key == CopyKey.Escape) return CopyResult.Exit
        pendingFind?.let { pending ->
            pendingFind = null
            if (key is CopyKey.Typed && key.cp >= 32) {
                val f = Find(key.cp, pending.backward, pending.till)
                lastFind = f
                findChar(f, findCount, repeat = false)
            }
            return CopyResult.Stay
        }
        val ch = (key as? CopyKey.Typed)?.cp?.takeIf { it in 0..0xFFFF }?.toChar()
        if (ch == 'q') return CopyResult.Exit
        if (ch != null && ch in '0'..'9' && (ch != '0' || count > 0)) {
            digit(ch - '0')
            return CopyResult.Stay
        }
        motionFor(key)?.let {
            move(it)
            return CopyResult.Stay
        }
        when {
            ch == 'v' -> select(CopyKind.Character)
            ch == 'V' -> select(CopyKind.Line)
            key == CopyKey.Ctrl('v') -> select(CopyKind.Rectangle)
            ch == 'o' -> swap()
            ch == 'y' || key == CopyKey.Enter -> return CopyResult.Yank
            ch == 'D' -> {
                selectToLineEnd()
                return CopyResult.Yank
            }
            ch == '/' || ch == '?' -> startSearch(ch == '?')
            ch == 'n' || ch == 'N' -> searchAgain(ch == 'N')
            ch == ';' || ch == ',' -> findAgain(ch == ',')
            ch == 'f' || ch == 'F' || ch == 't' || ch == 'T' -> startFind(backward = ch == 'F' || ch == 'T', till = ch == 't' || ch == 'T')
        }
        return CopyResult.Stay
    }

    /** What to show of the mode's state: the search being typed, a count, the kind of selection. */
    fun status(): String = when {
        searching -> (if (backward) "?" else "/") + query
        notFound -> "not found"
        count > 0 -> "COPY $count"
        pendingFind != null -> "COPY find…"
        anchor != null -> when (kind) {
            CopyKind.Character -> "COPY · select"
            CopyKind.Line -> "COPY · lines"
            CopyKind.Rectangle -> "COPY · block"
        }
        else -> "COPY"
    }

    companion object {
        const val MAX_COUNT = 100_000
        const val MAX_QUERY = 256

        fun motionFor(key: CopyKey): CopyMotion? = when (key) {
            CopyKey.Left -> CopyMotion.Left
            CopyKey.Right -> CopyMotion.Right
            CopyKey.Up -> CopyMotion.Up
            CopyKey.Down -> CopyMotion.Down
            CopyKey.Home -> CopyMotion.LineStart
            CopyKey.End -> CopyMotion.LineEnd
            CopyKey.PageUp -> CopyMotion.PageUp
            CopyKey.PageDown -> CopyMotion.PageDown
            is CopyKey.Ctrl -> when (key.letter) {
                'u' -> CopyMotion.HalfUp
                'd' -> CopyMotion.HalfDown
                'b' -> CopyMotion.PageUp
                'f' -> CopyMotion.PageDown
                else -> null
            }
            is CopyKey.Typed -> when (key.cp.takeIf { it in 0..0x7F }?.toChar()) {
                'h' -> CopyMotion.Left
                'l' -> CopyMotion.Right
                'j' -> CopyMotion.Down
                'k' -> CopyMotion.Up
                'w' -> CopyMotion.WordForward
                'b' -> CopyMotion.WordBackward
                'e' -> CopyMotion.WordEnd
                'W' -> CopyMotion.BigWordForward
                'B' -> CopyMotion.BigWordBackward
                'E' -> CopyMotion.BigWordEnd
                '0' -> CopyMotion.LineStart
                '^' -> CopyMotion.FirstNonblank
                '$' -> CopyMotion.LineEnd
                'H' -> CopyMotion.ScreenTop
                'M' -> CopyMotion.ScreenMiddle
                'L' -> CopyMotion.ScreenBottom
                'g' -> CopyMotion.Top
                'G' -> CopyMotion.Bottom
                '{' -> CopyMotion.ParagraphUp
                '}' -> CopyMotion.ParagraphDown
                else -> null
            }
            else -> null
        }
    }
}
