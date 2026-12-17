package dev.compy.term

import dev.compy.rex.stream.SavedTerminal

/**
 * A terminal's whole text, scrollback and screen, read once into memory for copy mode to move
 * over. A row keeps only up to its last character. An empty cell is 0 and the second half of a
 * wide character is -1.
 */
internal class CopyBuffer(override val cols: Int, private val text: Array<IntArray>, private val wraps: BooleanArray) : CopyGrid {
    override val rows: Int get() = text.size
    override fun cp(x: Int, y: Int): Int = text[y].let { if (x < it.size) maxOf(it[x], 0) else 0 }
    override fun spacer(x: Int, y: Int): Boolean = text[y].let { x < it.size && it[x] == SPACER }
    override fun wrapped(y: Int): Boolean = wraps[y]

    companion object {
        const val SPACER = -1

        /** One row of a rendered frame as this buffer keeps it. */
        fun row(cells: IntArray, at: Int, cols: Int, extras: IntArray): IntArray {
            var last = cols - 1
            while (last >= 0 && cells[at + last * GhosttyTerminal.CELL_INTS] == 0 && cells[at + last * GhosttyTerminal.CELL_INTS + 3] and GhosttyTerminal.FLAG_SPACER == 0) last--
            return IntArray(last + 1) { x ->
                val cp = cells[at + x * GhosttyTerminal.CELL_INTS]
                when {
                    cells[at + x * GhosttyTerminal.CELL_INTS + 3] and GhosttyTerminal.FLAG_SPACER != 0 -> SPACER
                    // Several codepoints drawn as one character: the first stands for it.
                    cp < 0 -> extras.getOrElse(-cp) { 0 }
                    else -> cp
                }
            }
        }
    }
}

/**
 * Copy mode on one pane: a copy of its terminal that holds still while the live one goes on
 * taking output, every row of that copy in memory, and where the cursor and the selection are.
 * The copy is what the pane shows until copy mode is left, so nothing moves under the cursor.
 */
internal class CopySession private constructor(val terminal: GhosttyTerminal, grid: CopyBuffer, private val screenRows: Int, start: CopyPoint, top: Int) {
    val source = SavedTerminal(terminal)
    val mode = CopyMode(grid, start, top, screenRows)
    private val maxTop = maxOf(0, grid.rows - screenRows)

    /** The first row the copy shows, as far as this knows. The view corrects it after a scroll by hand. */
    var offset = top

    private fun scrollTo(top: Int) {
        val to = top.coerceIn(0, maxTop)
        if (to != offset) {
            terminal.scroll(to - offset)
            offset = to
        }
    }

    /**
     * Makes the copy show what the mode says: its selection, and the rows from the mode's top.
     * The engine takes a selection's ends as places on screen, so each end is scrolled into
     * view to be set, and then the view is put back.
     */
    fun show() = synchronized(terminal.lock) {
        val selection = mode.selection()
        if (selection == null) {
            terminal.clearSelection()
        } else {
            scrollTo(selection.start.y - screenRows / 2)
            terminal.selectRange(selection.start.x, selection.start.y - offset, selection.start.x, selection.start.y - offset)
            scrollTo(selection.end.y - screenRows / 2)
            terminal.extendSelection(selection.end.x, selection.end.y - offset)
            terminal.selectionRectangle(selection.rectangle)
        }
        scrollTo(mode.top)
    }

    /** What is selected, as text, or null with nothing selected. */
    fun selectedText(): String? = if (mode.selection() == null) null else terminal.selectionText()?.takeIf { it.isNotEmpty() }

    fun close() = terminal.close()

    companion object {
        /**
         * Starts copy mode on a copy of [live], with the cursor where the terminal's is and the
         * same rows in view. Null when the terminal can't be copied just now, which happens while
         * it is half way through taking in an update.
         */
        fun start(live: GhosttyTerminal): CopySession? {
            val bytes = live.snapshot() ?: return null
            val copy = GhosttyTerminal.fromSnapshot(bytes, bytes.size) ?: return null
            try {
                synchronized(copy.lock) {
                    // Where the live terminal is looking, which a copy doesn't keep.
                    val liveTop: Int
                    val cursorX: Int
                    val cursorY: Int
                    synchronized(live.lock) {
                        live.render(true, 0)
                        liveTop = live.meta[GhosttyTerminal.META_SCROLL_OFFSET]
                        cursorX = live.meta[GhosttyTerminal.META_CURSOR_X]
                        cursorY = live.meta[GhosttyTerminal.META_CURSOR_Y]
                    }
                    copy.render(true, 0)
                    val cols = copy.meta[GhosttyTerminal.META_COLS]
                    val screen = copy.meta[GhosttyTerminal.META_ROWS]
                    if (cols <= 0 || screen <= 0) return fail(copy)
                    val total = maxOf(copy.meta[GhosttyTerminal.META_SCROLL_TOTAL], screen)
                    val text = ArrayList<IntArray>(total)
                    val wraps = ArrayList<Boolean>(total)
                    // From the first line of the scrollback, a screen at a time.
                    copy.scroll(-total)
                    while (true) {
                        copy.render(true, 0)
                        val at = copy.meta[GhosttyTerminal.META_SCROLL_OFFSET]
                        if (at > text.size) return fail(copy)
                        for (r in text.size - at until screen) {
                            val first = r * cols * GhosttyTerminal.CELL_INTS
                            text += CopyBuffer.row(copy.cells, first, cols, copy.extras)
                            wraps += copy.cells[first + 3] and GhosttyTerminal.FLAG_WRAPS != 0
                        }
                        if (at + screen >= total || text.size >= total) break
                        copy.scroll(screen)
                    }
                    val grid = CopyBuffer(cols, text.toTypedArray(), wraps.toBooleanArray())
                    val bottom = maxOf(0, grid.rows - screen)
                    val top = liveTop.coerceIn(0, bottom)
                    // The copy is at its last screen now. Scrolling by hand is counted from here.
                    val session = CopySession(copy, grid, screen, CopyPoint(cursorX.coerceAtLeast(0), top + cursorY.coerceIn(0, screen - 1)), top)
                    session.offset = copy.meta[GhosttyTerminal.META_SCROLL_OFFSET]
                    session.show()
                    return session
                }
            } catch (e: Exception) {
                return fail(copy)
            }
        }

        private fun fail(copy: GhosttyTerminal): CopySession? {
            copy.close()
            return null
        }
    }
}

/**
 * What copy mode is doing, as a bar over the pane shows it: the kind of selection there is, or
 * null for none yet, whether a search is being typed, and the mode's own short note.
 */
data class CopyState(val selection: CopyKind?, val searching: Boolean, val status: String) {
    companion object {
        fun of(mode: CopyMode) = CopyState(if (mode.anchor != null) mode.kind else null, mode.searching, mode.status())
    }
}
