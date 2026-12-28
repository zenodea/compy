package dev.compy.term

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RenderNode
import android.net.Uri
import android.os.SystemClock
import android.text.InputType
import android.view.ActionMode
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.EdgeEffect
import android.widget.OverScroller
import dev.compy.rex.RexKey
import dev.compy.rex.stream.TerminalSession
import dev.compy.rex.stream.TerminalSource
import dev.compy.ui.common.Haptics
import dev.compy.term.GhosttyTerminal.Companion.FLAG_BOLD
import dev.compy.term.GhosttyTerminal.Companion.FLAG_FAINT
import dev.compy.term.GhosttyTerminal.Companion.FLAG_INVERSE
import dev.compy.term.GhosttyTerminal.Companion.FLAG_INVISIBLE
import dev.compy.term.GhosttyTerminal.Companion.FLAG_ITALIC
import dev.compy.term.GhosttyTerminal.Companion.FLAG_OVERLINE
import dev.compy.term.GhosttyTerminal.Companion.FLAG_SELECTED
import dev.compy.term.GhosttyTerminal.Companion.FLAG_SPACER
import dev.compy.term.GhosttyTerminal.Companion.FLAG_STRIKE
import dev.compy.term.GhosttyTerminal.Companion.FLAG_UNDERLINE
import dev.compy.term.GhosttyTerminal.Companion.FLAG_WIDE
import dev.compy.term.GhosttyTerminal.Companion.UNDERLINE_MASK
import dev.compy.term.GhosttyTerminal.Companion.UNDERLINE_SHIFT
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** The terminal receives one key per code point, not per UTF-16 code unit. */
internal inline fun editComposition(old: String, new: String, backspace: () -> Unit, type: (String) -> Unit) {
    val common = old.commonPrefixWith(new).length
    repeat(old.codePointCount(common, old.length)) { backspace() }
    if (common < new.length) type(new.substring(common))
}

/** Center the selected rows in the visible part of the grid. For a tall match show its start. */
internal fun matchLift(start: Int, end: Int, rowHeight: Float, room: Float, overflow: Float): Float {
    val spare = room - (end - start + 1) * rowHeight
    return (start * rowHeight - max(0f, spare / 2)).coerceIn(0f, overflow)
}

/**
 * Draws a terminal and turns touch, keyboard and input-method events into terminal input. It
 * holds no connection of its own; [Host] sends everything to the server.
 */
@SuppressLint("ViewConstructor")
class TerminalView(context: Context, private val fonts: () -> TerminalFonts) : View(context), TerminalSession.Listener {

    interface Host {
        fun sendKey(key: RexKey)
        fun sendText(text: String)
        fun paste(text: String)
        /** Pastes what the clipboard holds: its text, or a picture or file sent to the terminal's machine. */
        fun pasteClipboard() { clipboardText()?.let { paste(it) } }
        fun sendMouse(action: String, button: String?, col: Int, row: Int)
        fun sendWheel(lines: Float, col: Int, row: Int)
        /** Modifiers latched on the key bar, consumed by the next key. */
        fun consumeStickyMods(): Int
        fun onTapped()
        /** The grid that fits this view at the current font size. */
        fun onGridMeasured(cols: Int, rows: Int, cellW: Int, cellH: Int)
        /** The view's size stopped counting, so a size on its way to the server should not be sent. */
        fun onGridHeld() = Unit
        fun onFontSizeChanged(sizeSp: Float)
        fun copyText(text: String)
        fun clipboardText(): String?
        fun openUrl(url: String)
        /** Opens a file or folder the terminal named, as written there: absolute, from `~`, or relative. */
        fun openPath(path: String) = Unit
        /** Hands text to another app through Android's share sheet. */
        fun shareText(text: String)
        fun showMessage(text: String)
        /** Pictures the keyboard sent, such as one from its clipboard, while [keep] holds the right to read them. */
        fun insertContent(uris: List<Uri>, keep: Any): Boolean = false
    }

    var host: Host? = null
    var interactive = true
        set(value) {
            val was = field
            field = value
            if (!value) paneFocused = false
            // Sizes aren't reported while this is off, so one that changed meanwhile was missed.
            if (value && !was) {
                reportGrid()
                invalidate()
            } else if (!value && was) removeCallbacks(imageFrame)
        }
    /**
     * The height this view has with the keyboard away, or 0 to go by its own. The keyboard makes
     * a pane shorter on the phone, and that is not a change of size for the terminal: it keeps
     * the rows it has with the keyboard away, and the view shows as many of them as fit, moved
     * up so the cursor stays in sight. The pane works the height out as it lays itself out.
     */
    var fullHeight: () -> Int = { 0 }
    private val sizeHeight: Int get() = fullHeight().let { if (it > 0) it else height }

    // How far the grid is moved up while it is taller than the view, and how far it could be.
    private var lift = 0f
    private var liftRoom = 0f
    /** Where the person dragged it to, until they type or jump again. */
    private var userLift: Float? = null
    private var followMatch = false
    private var aboveLatest = false

    /**
     * Whether the terminal follows this view's size. Null leaves it to [interactive], which is
     * right for a pane showing its terminal. A pane showing its chat sets it itself: the terminal
     * under the chat can't be typed into, but it still has the pane's size.
     */
    var sizing: Boolean? = null
        set(value) {
            val was = reportsSize
            field = value
            if (reportsSize && !was) reportGrid() else if (!reportsSize && was) host?.onGridHeld()
        }
    private val reportsSize get() = sizing ?: interactive

    /**
     * True for a saved pane, which can be scrolled, searched and copied from but has nothing to
     * type into: no keyboard comes up, and scrolling always moves through its own history.
     */
    var readOnly = false

    /** Only the active pane can own Android input focus. Moving it doesn't request the IME. */
    var paneFocused = false
        set(value) {
            if (field == value) return
            field = value
            isFocusable = value
            isFocusableInTouchMode = value
            if (value && (!isAttachedToWindow || !requestFocus())) {
                // AndroidView can supply the active pane before its first layout.
                post { if (isAttachedToWindow && paneFocused) requestFocus() }
            }
            invalidate()
        }
    private val canType get() = paneFocused && interactive && !readOnly

    private var session: TerminalSource? = null
    private var boundTerminal: GhosttyTerminal? = null

    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.density * resources.configuration.fontScale

    var fontSizeSp = 13f
        set(value) {
            val clamped = value.coerceIn(MIN_FONT, MAX_FONT)
            if (field != clamped) {
                field = clamped
                measureCell()
                reportGrid()
                invalidate()
            }
        }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG)
    private val fillPaint = Paint()
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rect = RectF()
    private val path = Path()

    /** A cell's size, in whole pixels so that every cell edge, line and cursor is sharp. */
    private var cellW = 8f
    private var cellH = 16f
    private var baseline = 12f
    /** How much glyphs are stretched sideways so that one character is exactly one cell wide. */
    private var stretch = 1f
    /** Changes whenever the font or its size does, so rows drawn with the old one aren't reused. */
    private var styleGeneration = 0

    /** How the person set the terminal to look and behave. */
    var look = TerminalLook()
        set(value) {
            if (field == value) return
            val resized = field.lineHeight != value.lineHeight || field.letterSpacing != value.letterSpacing ||
                field.ligatures != value.ligatures
            if (field.cursorStyle != value.cursorStyle || field.cursorBlink != value.cursorBlink) cursorDefaultsStale = true
            field = value
            styleGeneration++
            if (resized) {
                measureCell()
                reportGrid()
            }
            invalidate()
        }

    /** What a pane shows before its terminal arrives: the theme's background, not a flash of black. */
    var emptyColor = Color.BLACK
        set(value) {
            if (field != value) {
                field = value
                if (!haveFrame) invalidate()
            }
        }

    /** Told when the view starts or stops showing history, for a button that goes back to the newest line. */
    var onScrolledUp: ((Boolean) -> Unit)? = null
    private var scrolledUp = false

    /** True when the program accepts a paste as one piece, so its line breaks don't run anything. */
    val bracketedPaste: Boolean get() = meta[GhosttyTerminal.META_BRACKETED] != 0

    private val meta = IntArray(GhosttyTerminal.META_COUNT)
    private var cells = IntArray(0)
    private val extras = IntArray(8192)
    private var haveFrame = false
    private var chars = CharArray(512)

    // Pictures a program drew, as of the frame held here, and their bitmaps while they are on screen.
    private var images = IntArray(0)
    private var imageCount = 0
    /** True when one of them goes under the text, which changes the order the rows are drawn in. */
    private var imagesUnderText = false
    private val pictures = HashMap<Long, GhosttyTerminal.Picture>()
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var drewImage = false
    private val imageFrame = Runnable { invalidate() }

    /** Keeps text clear of the pane's rounded corners. */
    private val padding = Math.round(8 * density).toFloat()

    /** Extra room above the text, in pixels, so a pane's drag handle doesn't cover the first line. */
    var topSpace = 0f
        set(value) {
            if (field != value) {
                field = value
                reportGrid()
                invalidate()
            }
        }
    private val padTop get() = padding + Math.round(topSpace)

    // Where the last frame put the grid, which touches are measured against.
    private var drawScale = 1f
    private var originX = padding
    private var originY = padding

    /**
     * How far the text sits below its rows' usual place, in pixels of the grid: from 0 up to one
     * row. The engine scrolls by whole rows, and this is the rest, so scrolling follows the finger.
     */
    private var scrollFrac = 0f
    private var touching = false
    private val rowNodes = RowNodes()
    /** The engine's count of the frame held here, and how many lines above the screen it was asked for. */
    private var seenFrame = -1L
    private var wantAbove = 1
    private var gotAbove = 1

    // Selection, in viewport cells.
    private var selecting = false
    private var selStartX = 0
    private var selStartY = 0
    private var selEndX = 0
    private var selEndY = 0
    private var draggingHandle = 0
    private var actionMode: ActionMode? = null

    /**
     * The app's haptics, so what the terminal vibrates for follows "Vibrate on touch". The screen
     * showing the terminal hands them over; until it does only the phone's own setting applies.
     */
    var haptics = Haptics(this) { true }

    /** The app's accent color, which the selection's handles are drawn in. */
    var accent = 0xFF6750A4.toInt()
        set(value) {
            if (field != value) {
                field = value
                if (selecting) invalidate()
            }
        }

    /**
     * When true this terminal keeps another device's size. Pinching then zooms the picture and
     * dragging pans it, because the font size wouldn't change what fits.
     */
    var keepSize = false
        set(value) {
            if (field != value) {
                field = value
                zoom = 1f
                panX = 0f
                panY = 0f
                invalidate()
            }
        }
    private var zoom = 1f
    private var panX = 0f
    private var panY = 0f

    private var links: List<TerminalLinks.Link> = emptyList()
    private var linksStale = false
    private var linksPending = false
    private var lastOffset = -1
    private var searchActive = false
    private val highlights = IntArray(128 * 5)

    private var sizeChangedAt = 0L
    /** The grid last asked for, which the terminal has until the server answers. */
    private var wantCols = 0
    private var wantRows = 0
    private var lastCols = 0
    private var lastRows = 0
    private var reflowedAt = 0L
    private var scrollRemainder = 0f
    // The stretch Android's own lists give at either end of what can be scrolled.
    private val edgeTop = EdgeEffect(context)
    private val edgeBottom = EdgeEffect(context)
    private val scroller = OverScroller(context)
    private var lastFlingY = 0
    private var scrollbarVisibleUntil = 0L
    private var blinkOn = true
    /** When the cursor last moved or a key was sent, from which it blinks, so it shows while typing. */
    private var blinkFrom = 0L
    private var lastCursorX = -1
    private var lastCursorY = -1

    init {
        measureCell()
        interactive = true
        // A picture from the keyboard goes to the pane's machine as a file, and its path is typed.
        setOnReceiveContentListener(arrayOf("image/*")) { _, payload ->
            if (!canType || !isFocused) return@setOnReceiveContentListener payload
            val clip = payload.clip
            val uris = (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
            if (uris.isNotEmpty() && host?.insertContent(uris, payload) == true) null else payload
        }
    }

    fun bind(newSession: TerminalSource?) {
        if (copy != null) {
            // In copy mode the pane shows its copy, and is still this session's pane.
            if (copyLive === newSession) return
            // Given another terminal altogether: the copy was of the old one.
            dropCopy()
        }
        if (session === newSession) return
        show(newSession)
    }

    /** Draws from [newSession] from now on. */
    private fun show(newSession: TerminalSource?) {
        removeCallbacks(imageFrame)
        session?.removeListener(this)
        session = newSession
        boundTerminal = null
        haveFrame = false
        scrollFrac = 0f
        links = emptyList()
        dropImages()
        // A terminal that arrives at another device's size is about to be fitted to this one.
        sizeChangedAt = SystemClock.uptimeMillis()
        newSession?.addListener(this)
        invalidate()
    }

    override fun onTerminalChanged() {
        postInvalidateOnAnimation()
    }

    private fun measureCell() {
        textPaint.typeface = fonts().regular
        textPaint.textSize = fontSizeSp * scaledDensity
        textPaint.textScaleX = 1f
        textPaint.letterSpacing = 0f
        textPaint.fontFeatureSettings = if (look.ligatures) null else "'liga' 0, 'calt' 0"
        // Monospace fonts have fractional advances. Measuring a long run and dividing gives the
        // real one, and stretching glyphs by under a pixel then makes each cell a whole number of
        // pixels wide, so text, lines and backgrounds all land on the same pixel grid.
        val natural = textPaint.measureText(RULER) / RULER.length
        val extra = look.letterSpacing * density
        cellW = max(1f, Math.round(natural + extra).toFloat())
        // Extra room between letters is split to either side of each one, which keeps a
        // character in the middle of its wider cell.
        if (extra != 0f && textPaint.textSize > 0f) textPaint.letterSpacing = extra / textPaint.textSize
        stretch = 1f
        // Twice, since the stretch may or may not apply to the room between letters as well.
        repeat(2) {
            val advance = textPaint.measureText(RULER) / RULER.length
            if (advance > 0f) stretch *= cellW / advance
            textPaint.textScaleX = stretch
        }
        val fm = textPaint.fontMetrics
        val height = max(1f, ceil(fm.descent - fm.ascent))
        cellH = max(1f, Math.round(height * look.lineHeight).toFloat())
        // Taller rows keep the text in their middle.
        baseline = Math.round(-fm.ascent) + floor((cellH - height) / 2)
        styleGeneration++
    }

    /** Call after the font changes. */
    fun fontsChanged() {
        measureCell()
        reportGrid()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // Keyboard clipping changes the view height, not the grid. Only a new grid needs a fit wait.
        reportGrid()
    }

    private fun reportGrid() {
        if (width <= 0 || height <= 0 || !reportsSize) return
        val avail = width - padding * 2
        val availH = sizeHeight - padding - padTop
        val cols = max(2, floor(avail / cellW).toInt())
        val rows = max(1, floor(availH / cellH).toInt())
        if (cols != wantCols || rows != wantRows) {
            wantCols = cols
            wantRows = rows
            sizeChangedAt = SystemClock.uptimeMillis()
        }
        host?.onGridMeasured(cols, rows, Math.round(cellW), Math.round(cellH))
    }

    /**
     * True while the terminal is still the size it had before this view changed, and the server
     * has been asked to fit it. The keyboard sliding in is the usual case. The text keeps its size
     * meanwhile instead of shrinking to fit and growing back a moment later.
     */
    private fun awaitingFit(cols: Int, rows: Int): Boolean {
        if (!interactive || keepSize) return false
        val since = SystemClock.uptimeMillis() - sizeChangedAt
        if (since < SIZE_SETTLE_MS) return true
        return wantCols > 0 && (cols != wantCols || rows != wantRows) && since < FIT_WAIT_MS
    }

    private fun scale(cols: Int, rows: Int): Float {
        if (cols <= 0 || rows <= 0 || width <= 0 || height <= 0) return 1f
        if (awaitingFit(cols, rows)) return 1f
        val w = cols * cellW + padding * 2
        val h = rows * cellH + padding + padTop
        // By the height with the keyboard away: a keyboard covers rows, it doesn't shrink them.
        val fit = min(width / w, sizeHeight / h)
        return min(1f, fit) * zoom
    }

    /**
     * How far up the grid is moved while it is taller than the view, which is what a keyboard
     * does to it: the last row with anything on it sits at the bottom, the cursor stays in
     * sight, and a drag moves it to show the rows above. Or how far down it is moved while it is
     * shorter and waiting to be fitted, when lines from history are about to fill the room above
     * it, so nothing jumps when the server's answer arrives.
     */
    private fun gridShift(cols: Int, rows: Int, s: Float, defaultFg: Int, defaultBg: Int, hasMatch: Boolean): Float {
        aboveLatest = false
        val room = height - padding - padTop
        val over = rows * cellH * s - room
        val cursorY = meta[GhosttyTerminal.META_CURSOR_Y]
        val cursorShown = meta[GhosttyTerminal.META_CURSOR_VISIBLE] != 0 && cursorY in 0 until rows
        if (over > 0.5f) {
            liftRoom = over
            // The last row a program drew on, which for an agent is the line under its input.
            var last = rows - 1
            while (last > 0 && rowHash(last, cols, defaultFg, defaultBg) == 0L) last--
            if (cursorShown) last = max(last, cursorY)
            var up = ((last + 1) * cellH * s - room).coerceIn(0f, over)
            // The cursor wins when it and that last row can't both be seen.
            if (cursorShown && cursorY * cellH * s < up) up = cursorY * cellH * s
            // Search scrolls the full grid, not the smaller part above the keyboard. The selected
            // match is first in the native highlights. Keep tracking it while the keyboard moves.
            val target = userLift ?: when {
                followMatch && hasMatch -> matchLift(highlights[1], highlights[3], cellH * s, room, over)
                rowsUp() > 0 -> 0f // A jump to a prompt puts it at the top of the grid.
                else -> up
            }
            // A zoomed view pans as well, and the two together stop at the grid's last row.
            lift = target.coerceAtMost(max(0f, over - panY))
            aboveLatest = userLift != null && lift + panY < up - 0.5f
            return lift
        }
        lift = 0f
        liftRoom = 0f
        userLift = null
        if (!awaitingFit(cols, rows)) return 0f
        val history = meta[GhosttyTerminal.META_SCROLL_TOTAL] > meta[GhosttyTerminal.META_SCROLL_LEN]
        val atBottom = !cursorShown || cursorY >= rows - 1
        return if (history && atBottom && meta[GhosttyTerminal.META_ALT] == 0) over else 0f
    }

    private val fitWaitOver = Runnable { invalidate() }

    private fun clampPan() {
        val s = scale(meta[GhosttyTerminal.META_COLS], meta[GhosttyTerminal.META_ROWS])
        val w = meta[GhosttyTerminal.META_COLS] * cellW * s + padding * 2
        val h = meta[GhosttyTerminal.META_ROWS] * cellH * s + padding + padTop
        panX = panX.coerceIn(0f, max(0f, w - width))
        panY = panY.coerceIn(0f, max(0f, h - height))
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) invalidate() else removeCallbacks(imageFrame)
    }

    override fun onDraw(canvas: Canvas) {
        removeCallbacks(imageFrame)
        val terminal = session?.terminal
        if (terminal == null) {
            canvas.drawColor(if (haveFrame) meta[GhosttyTerminal.META_BG] else emptyColor)
            return
        }
        val isNew = terminal !== boundTerminal
        boundTerminal = terminal
        // Another terminal numbers its pictures from the start again.
        if (isNew) dropImages()
        if (isNew || cursorDefaultsStale) {
            cursorDefaultsStale = false
            terminal.setCursorDefaults(look.defaultCursorShape, look.cursorBlink)
        }
        // A live preview has no sizing override. A terminal hidden under chat does, and copy mode is frozen.
        val animateImages = (interactive || sizing == null) && copy == null && isShown && windowVisibility == VISIBLE
        val nextImageAt: Long
        val changed = synchronized(terminal.lock) {
            nextImageAt = if (animateImages) terminal.tickImages(SystemClock.uptimeMillis()) else 0L
            terminal.render(isNew || !haveFrame || wantAbove != gotAbove, wantAbove)
            // Another view of this terminal may have taken the change, so go by the frame's number.
            val updated = terminal.frame != seenFrame || isNew || !haveFrame
            if (updated) {
                seenFrame = terminal.frame
                gotAbove = wantAbove
                terminal.meta.copyInto(meta)
                val needed = GhosttyTerminal.cellsNeeded(meta[GhosttyTerminal.META_COLS], meta[GhosttyTerminal.META_ROWS], meta[GhosttyTerminal.META_ABOVE])
                if (cells.size < needed) cells = IntArray(needed)
                terminal.cells.copyInto(cells, 0, 0, min(needed, terminal.cells.size))
                terminal.extras.copyInto(extras, 0, 0, meta[GhosttyTerminal.META_EXTRAS_LEN])
                takeImages(terminal)
                loadImages(terminal)
                haveFrame = true
            }
            updated
        }
        if (!haveFrame) {
            canvas.drawColor(emptyColor)
            return
        }
        val cols = meta[GhosttyTerminal.META_COLS]
        val rows = meta[GhosttyTerminal.META_ROWS]
        val defaultBg = meta[GhosttyTerminal.META_BG]
        val defaultFg = meta[GhosttyTerminal.META_FG]
        val now = SystemClock.uptimeMillis()
        copy?.let { c ->
            // Scrolled by hand: the cursor comes along, as it does in an editor.
            val shownTop = meta[GhosttyTerminal.META_SCROLL_OFFSET]
            if (c.terminal === terminal && shownTop != c.offset) {
                c.offset = shownTop
                if (shownTop != c.mode.top) {
                    c.mode.scrolledTo(shownTop)
                    c.show()
                    invalidate()
                }
            }
        }
        if (changed) {
            // Links are found a moment after the text settles, not for every frame of output.
            // Ones found before the view scrolled would be underlined in the wrong place.
            if (meta[GhosttyTerminal.META_SCROLL_OFFSET] != lastOffset) links = emptyList()
            lastOffset = meta[GhosttyTerminal.META_SCROLL_OFFSET]
            linksStale = true
            if (!linksPending) {
                linksPending = true
                postDelayed(findLinks, LINK_DELAY_MS)
            }
            // A cursor that just moved is shown at once, whatever the blink was doing.
            val cx = meta[GhosttyTerminal.META_CURSOR_X]
            val cy = meta[GhosttyTerminal.META_CURSOR_Y]
            if (cx != lastCursorX || cy != lastCursorY) blinkFrom = now
            lastCursorX = cx
            lastCursorY = cy
        }
        if (selecting) {
            // The engine keeps a selection on its text, so its ends are read back every frame.
            val before = selStartY * 31 + selEndY
            readSelection()
            if (changed || before != selStartY * 31 + selEndY) updateActionMode()
        }
        readThemeColors()
        canvas.drawColor(defaultBg)
        // Soften the moment text rewraps to a new size, instead of letting it snap.
        if ((cols != lastCols || rows != lastRows) && lastCols != 0) reflowedAt = now
        lastCols = cols
        lastRows = rows
        val sinceReflow = now - reflowedAt
        val softening = interactive && sinceReflow < REFLOW_FADE_MS
        if (softening) {
            val t = sinceReflow.toFloat() / REFLOW_FADE_MS
            canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), (190 + 65 * t).toInt())
            postInvalidateOnAnimation()
        }
        blinkOn = ((now - blinkFrom) / blinkMs) % 2 == 0L

        // With nothing above the screen there is nothing to show part of.
        if (meta[GhosttyTerminal.META_ABOVE] == 0) scrollFrac = 0f
        val rowsUp = rowsUp()
        if (rowsUp == 0 && scrollFrac > 0f && !touching && scroller.isFinished) {
            // Back at the newest line: let the last part of a row slide away, so the screen's
            // bottom row and the cursor are whole again.
            scrollFrac -= max(scrollFrac * 0.4f, 1f)
            if (scrollFrac < 0.5f) scrollFrac = 0f
            postInvalidateOnAnimation()
        }

        val waiting = awaitingFit(cols, rows)
        val s = scale(cols, rows)
        drawScale = s
        originX = padding - panX
        val matches = if (searchActive) terminal.searchHighlights(highlights) else 0
        val shift = gridShift(cols, rows, s, defaultFg, defaultBg, matches > 0 && highlights[4] != 0)
        originY = padTop - panY - shift
        val up = (rowsUp > 0 || aboveLatest) && !appOwnsScroll
        if (up != scrolledUp) {
            scrolledUp = up
            // Not from inside a draw, where the screen it changes is already being built.
            post { onScrolledUp?.invoke(up) }
        }
        // A grid moved down leaves room above it, which the lines just above the screen fill:
        // the same lines the fitted terminal is about to show there.
        val gapRows = if (shift < 0f) ceil(-shift / (cellH * s)).toInt() else 0
        if (gapRows + 1 != wantAbove) {
            wantAbove = gapRows + 1
            invalidate()
        }
        canvas.save()
        canvas.translate(originX, originY)
        canvas.scale(s, s)
        // A picture under the text goes over the cells' own backgrounds, so those are drawn for
        // every row first. With no such picture each row keeps its background in its recording.
        imageArea.rewind()
        drewImage = false
        drawImages(canvas, IMAGE_UNDER_ALL)
        // The selection as one rounded shape, under every row; the rows leave its cells unpainted.
        drawSelection(canvas, cols, rows, defaultFg)
        if (imagesUnderText) {
            drawRows(canvas, cols, rows, defaultFg, defaultBg, ROW_BACKGROUNDS)
            drawImages(canvas, IMAGE_UNDER_TEXT)
            drawRows(canvas, cols, rows, defaultFg, defaultBg, ROW_TEXT)
        } else {
            drawRows(canvas, cols, rows, defaultFg, defaultBg, ROW_BACKGROUNDS or ROW_TEXT)
        }
        drawImages(canvas, IMAGE_OVER_TEXT)
        if (drewImage && nextImageAt > 0L) {
            postOnAnimationDelayed(imageFrame, max(0L, nextImageAt - SystemClock.uptimeMillis()))
        }
        drawSelectionOverPictures(canvas)
        canvas.translate(0f, scrollFrac)
        drawLinks(canvas, defaultFg)
        drawFlash(canvas, defaultFg)
        if (matches > 0) drawSearchHighlights(canvas, matches, cols)
        drawCursor(canvas, cols, rows, defaultFg, defaultBg)
        drawHandles(canvas, s)
        canvas.restore()
        if (softening) canvas.restore()
        drawScrollbar(canvas)
        drawEdges(canvas)
        drawSizeReadout(canvas)
        // In copy mode the bar under the pane says what the mark would, when there is one.
        val c = copy
        (if (c != null) c.mode.status().takeIf { onCopyChanged == null } else keyHint)?.let { drawCopyChip(canvas, it, defaultFg, defaultBg) }
        if (blinks && interactive) {
            // One pending redraw, at the next change of phase. Every frame used to add its own,
            // each of which drew a frame that added another, so a burst of output left the view
            // redrawing constantly for as long as it stayed open.
            removeCallbacks(blinkRunnable)
            postOnAnimationDelayed(blinkRunnable, blinkMs - (now - blinkFrom) % blinkMs)
        }
        if (waiting) {
            // Draw once more when the wait ends, in case the server never fits the terminal.
            removeCallbacks(fitWaitOver)
            postDelayed(fitWaitOver, max(16L, FIT_WAIT_MS - (now - sizeChangedAt) + 16))
        }
    }

    private val blinkRunnable = Runnable { invalidate() }

    private val blinkMs get() = look.cursorBlinkMs.coerceIn(MIN_BLINK_MS, MAX_BLINK_MS).toLong()

    // The theme's colors for selected text and for the character under a block cursor, which
    // the engine doesn't keep. 0 swaps the text's own colors, as before themes had them.
    private var selectionBg = 0
    private var selectionFg = 0
    private var cursorTextColor = 0
    /** Set when the cursor's usual shape or blink changed, to tell the engine before the next frame. */
    private var cursorDefaultsStale = true

    /** Takes the theme's extra colors. Selection colors are in the row recordings, so a change records them again, once. */
    private fun readThemeColors() {
        val colors = session?.themeColors
        val bg = colors?.selectionBackground ?: 0
        val fg = colors?.selectionForeground ?: 0
        cursorTextColor = colors?.cursorText ?: 0
        if (bg != selectionBg || fg != selectionFg) {
            selectionBg = bg
            selectionFg = fg
            styleGeneration++
        }
    }

    /** Whether the cursor blinks: the person allows it, the program asks for it and this pane has the keyboard. */
    private val blinks get() = look.cursorBlink && meta[GhosttyTerminal.META_CURSOR_BLINK] != 0 && paneFocused

    /** The whole terminal as bytes that can be kept and read back, or null when it can't be taken just now. */
    fun snapshot(): ByteArray? {
        // A fallback contains only the visible screen. Don't replace saved scrollback with it.
        val stream = session as? TerminalSession ?: return null
        val terminal = stream.terminal ?: return null
        if (stream.state != TerminalSession.State.Live || stream.usedFallback) return null
        return terminal.snapshot()?.takeIf { stream.terminal === terminal && !stream.usedFallback }
    }

    /** The pane as a picture, as it looks now, for sharing. Null before it has a size. */
    fun picture(): android.graphics.Bitmap? {
        if (width <= 0 || height <= 0 || !haveFrame) return null
        return runCatching {
            android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888).also { draw(Canvas(it)) }
        }.getOrNull()
    }

    /** Shows the newest line again. */
    fun scrollToBottom() {
        toBottom()
        invalidate()
    }

    private val findLinks = Runnable {
        linksPending = false
        refreshLinks()
        invalidate()
    }

    private fun refreshLinks() {
        if (!linksStale || !haveFrame) return
        linksStale = false
        links = TerminalLinks.find(rowText())
    }

    private fun imageKey(at: Int) = (images[at].toLong() shl 32) or (images[at + 1].toLong() and 0xFFFFFFFFL)

    /**
     * Copies the terminal's pictures, joining the pieces of one that sit side by side. A program
     * that places a picture with placeholder characters gets it back as a piece for each cell, so
     * a preview is hundreds of pieces; joined, it is one for each row and they share no edges
     * across which a line of the background could show.
     */
    private fun takeImages(terminal: GhosttyTerminal) {
        val ints = GhosttyTerminal.IMAGE_INTS
        val count = terminal.imageCount
        if (images.size < count * ints) images = IntArray(count * ints)
        val source = terminal.images
        val theirW = meta[GhosttyTerminal.META_CELL_W]
        // By stack, then picture, then place, so the pieces of a row follow each other.
        val order = if (count < 2) null else (0 until count).sortedWith(
            compareBy<Int> { source[it * ints + 2] }.thenBy { source[it * ints + 13] }.thenBy { source[it * ints] }
                .thenBy { source[it * ints + 1] }.thenBy { source[it * ints + 4] }.thenBy { source[it * ints + 3] },
        )
        var n = 0
        var under = false
        for (k in 0 until count) {
            val from = (order?.get(k) ?: k) * ints
            if (source[from + 2] == IMAGE_UNDER_TEXT) under = true
            val last = (n - 1) * ints
            val joins = n > 0 && theirW > 0 &&
                images[last] == source[from] && images[last + 1] == source[from + 1] &&
                images[last + 2] == source[from + 2] && images[last + 13] == source[from + 13] &&
                images[last + 4] == source[from + 4] && images[last + 6] == source[from + 6] &&
                images[last + 8] == source[from + 8] && images[last + 10] == source[from + 10] &&
                images[last + 12] == source[from + 12] &&
                images[last + 3] * theirW + images[last + 5] + images[last + 7] == source[from + 3] * theirW + source[from + 5] &&
                images[last + 9] + images[last + 11] == source[from + 9]
            if (joins) {
                images[last + 7] += source[from + 7]
                images[last + 11] += source[from + 11]
            } else {
                source.copyInto(images, n * ints, from, from + ints)
                n++
            }
        }
        imageCount = n
        if (under != imagesUnderText) {
            imagesUnderText = under
            // Rows are recorded with or without their backgrounds, so they are all recorded again.
            styleGeneration++
        }
    }

    /**
     * Makes bitmaps for pictures that came on screen and drops those that left, so a program
     * redrawing a picture over and over doesn't pile them up. Called while the terminal is held,
     * since the pixels are read out of it.
     */
    private fun loadImages(terminal: GhosttyTerminal) {
        if (imageCount == 0 && pictures.isEmpty()) return
        val shown = HashSet<Long>()
        for (i in 0 until imageCount) {
            val at = i * GhosttyTerminal.IMAGE_INTS
            val key = imageKey(at)
            if (!shown.add(key) || key in pictures) continue
            // Never fatal: a picture there is no memory for is left out, and the text still shows.
            try {
                terminal.picture(images[at])?.let { pictures[key] = it }
            } catch (_: OutOfMemoryError) {
            }
        }
        val gone = pictures.keys.filter { it !in shown }
        for (key in gone) pictures.remove(key)?.bitmap?.recycle()
    }

    private fun dropImages() {
        for (picture in pictures.values) picture.bitmap.recycle()
        pictures.clear()
        imageCount = 0
    }

    /**
     * Draws the pictures of one layer: under everything, under the text, or over it. A picture's
     * place and size are in pixels of the terminal as it was sized, so they are scaled to this
     * view's cells, and each edge is moved onto a whole pixel so two pieces that meet share it.
     */
    private fun drawImages(canvas: Canvas, layer: Int) {
        if (imageCount == 0) return
        val theirW = meta[GhosttyTerminal.META_CELL_W]
        val theirH = meta[GhosttyTerminal.META_CELL_H]
        val kx = if (theirW > 0) cellW / theirW else 1f
        val ky = if (theirH > 0) cellH / theirH else 1f
        for (i in 0 until imageCount) {
            val at = i * GhosttyTerminal.IMAGE_INTS
            if (images[at + 2] != layer) continue
            val picture = pictures[imageKey(at)] ?: continue
            val left = Math.round(images[at + 3] * cellW + images[at + 5] * kx).toFloat()
            val top = Math.round(images[at + 4] * cellH + images[at + 6] * ky) + scrollFrac
            val right = Math.round(images[at + 3] * cellW + (images[at + 5] + images[at + 7]) * kx).toFloat()
            val bottom = Math.round(images[at + 4] * cellH + (images[at + 6] + images[at + 8]) * ky) + scrollFrac
            if (right <= left || bottom <= top) continue
            // Drawn after the selection, so it is tinted again on top; see drawSelectionOverPictures.
            if (layer != IMAGE_UNDER_ALL) imageArea.addRect(left, top, right, bottom, Path.Direction.CW)
            // The part shown fills that place, which says how large the whole picture is drawn.
            val scaleX = (right - left) / images[at + 11]
            val scaleY = (bottom - top) / images[at + 12]
            val bitmap = picture.bitmap
            val originLeft = left - images[at + 9] * scaleX
            val originTop = top - images[at + 10] * scaleY
            rect.set(
                originLeft, originTop,
                originLeft + bitmap.width * picture.shrink * scaleX, originTop + bitmap.height * picture.shrink * scaleY,
            )
            canvas.save()
            if (canvas.clipRect(left, top, right, bottom)) {
                canvas.drawBitmap(bitmap, null, rect, bitmapPaint)
                drewImage = true
            }
            canvas.restore()
        }
    }

    /** How many rows above the newest line the view is scrolled. */
    private fun rowsUp(): Int =
        max(0, meta[GhosttyTerminal.META_SCROLL_TOTAL] - meta[GhosttyTerminal.META_SCROLL_LEN] - meta[GhosttyTerminal.META_SCROLL_OFFSET])

    /**
     * Draws the rows, and the one above the screen while the view is scrolled part of a row into
     * history. Each row is kept as a recording and only made again when its contents change, so a
     * keystroke lays out one row and scrolling lays out only the row that comes into view.
     */
    private fun drawRows(canvas: Canvas, cols: Int, rows: Int, defaultFg: Int, defaultBg: Int, parts: Int) {
        val first = firstRow()
        if (!canvas.isHardwareAccelerated) {
            for (y in first until rows) {
                val row = if (y < 0) rows - 1 - y else y
                if (rowHash(row, cols, defaultFg, defaultBg) == 0L) continue
                canvas.save()
                canvas.translate(0f, y * cellH + scrollFrac)
                drawRow(canvas, row, cols, defaultFg, defaultBg, parts)
                canvas.restore()
            }
            return
        }
        // Backgrounds by themselves are a few rectangles a row, drawn as they are; the recordings
        // are for the text, which is what costs to lay out.
        if (parts == ROW_BACKGROUNDS) {
            for (y in first until rows) {
                val row = if (y < 0) rows - 1 - y else y
                canvas.save()
                canvas.translate(0f, y * cellH + scrollFrac)
                drawRow(canvas, row, cols, defaultFg, defaultBg, parts)
                canvas.restore()
            }
            return
        }
        rowNodes.begin(rows + meta[GhosttyTerminal.META_ABOVE])
        for (y in first until rows) {
            val row = if (y < 0) rows - 1 - y else y
            val hash = rowHash(row, cols, defaultFg, defaultBg)
            // A row with nothing in it has nothing to draw.
            if (hash == 0L) continue
            var node = rowNodes.reuse(row, hash)
            if (node == null) {
                node = rowNodes.blank()
                node.setPosition(0, 0, ceil(cols * cellW).toInt(), cellH.toInt())
                val recording = node.beginRecording()
                try {
                    drawRow(recording, row, cols, defaultFg, defaultBg, parts)
                } finally {
                    node.endRecording()
                }
                rowNodes.keep(row, hash, node)
            }
            canvas.save()
            canvas.translate(0f, y * cellH + scrollFrac)
            canvas.drawRenderNode(node)
            canvas.restore()
        }
        rowNodes.end()
    }

    /**
     * The first row to draw: 0, or a row above the screen, counted down from -1, while the view
     * is scrolled part of a row into history or the grid sits lower than its usual place.
     */
    private fun firstRow(): Int {
        val gap = max(0f, originY - (padTop - panY)) / drawScale
        val wanted = ceil((gap + scrollFrac) / cellH).toInt()
        return -min(wanted, meta[GhosttyTerminal.META_ABOVE])
    }

    private val selectionPath = Path()
    private val selectionCorners = Path()
    private val selectionRadii = FloatArray(8)
    private val selectionPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    /**
     * Fills the selection behind the text as one shape with every corner rounded: the outside
     * ones, and the inside ones where a line of it reaches further than the next. The rows don't
     * paint a selected cell's background themselves. Filled as one shape, the lines of a
     * selection meet with no seam, also while the view is scrolled part of a row.
     */
    private fun drawSelection(canvas: Canvas, cols: Int, rows: Int, defaultFg: Int) {
        val first = firstRow()
        // The rows above the screen are kept after the screen's own, nearest first.
        fun selected(col: Int, y: Int): Boolean {
            val row = if (y < 0) rows - 1 - y else y
            return cells[(row * cols + col) * CELL + 3] and FLAG_SELECTED != 0
        }
        var any = false
        search@ for (y in first until rows) for (x in 0 until cols) {
            if (selected(x, y)) {
                any = true
                break@search
            }
        }
        selectionShown = any
        if (!any) return
        val shape = SelectionShape.build(cols, first, rows, cellW, cellH, min(cellH * 0.35f, 7f * density), ::selected)
        selectionPath.rewind()
        for (p in shape.pieces) {
            val r = selectionRadii
            r[0] = p.topLeft; r[1] = p.topLeft
            r[2] = p.topRight; r[3] = p.topRight
            r[4] = p.bottomRight; r[5] = p.bottomRight
            r[6] = p.bottomLeft; r[7] = p.bottomLeft
            selectionPath.addRoundRect(p.left, p.top, p.right, p.bottom, r, Path.Direction.CW)
        }
        // Apart from the lines' own shape: they reach a little into it so no gap shows, and
        // where two outlines of one path overlap in opposite directions nothing is filled.
        selectionCorners.rewind()
        for (f in shape.fillets) {
            val into = 0.5f
            selectionCorners.moveTo(f.x - f.dx * into, f.y - f.dy * into)
            selectionCorners.lineTo(f.x + f.dx * f.radius, f.y - f.dy * into)
            selectionCorners.lineTo(f.x + f.dx * f.radius, f.y)
            // A quarter circle that bows in toward the corner.
            selectionCorners.conicTo(f.x, f.y, f.x, f.y + f.dy * f.radius, QUARTER_CIRCLE)
            selectionCorners.lineTo(f.x - f.dx * into, f.y + f.dy * f.radius)
            selectionCorners.close()
        }
        selectionPaint.color = if (selectionBg != 0) selectionBg else defaultFg
        canvas.save()
        canvas.translate(0f, scrollFrac)
        canvas.drawPath(selectionPath, selectionPaint)
        if (shape.fillets.isNotEmpty()) canvas.drawPath(selectionCorners, selectionPaint)
        canvas.restore()
    }

    /** Where pictures that cover the selection were drawn this frame. */
    private val imageArea = Path()
    private var selectionShown = false

    /**
     * A picture is drawn over the selection's shape, which would hide what is selected on it. The
     * shape is laid over the pictures again, see-through, so a selection across one still shows.
     */
    private fun drawSelectionOverPictures(canvas: Canvas) {
        if (!selectionShown || imageArea.isEmpty) return
        canvas.save()
        canvas.clipPath(imageArea)
        canvas.translate(0f, scrollFrac)
        selectionPaint.alpha = SELECTION_OVER_PICTURE_ALPHA
        canvas.drawPath(selectionPath, selectionPaint)
        selectionPaint.alpha = 255
        canvas.restore()
    }

    /** The background a row paints for a cell. A selected cell's is painted by [drawSelection], under every row. */
    private fun paintedBg(i: Int, defaultFg: Int, defaultBg: Int): Int {
        val flags = cells[i + 3]
        return if (flags and FLAG_SELECTED != 0) defaultBg else effectiveBg(cells[i + 1], cells[i + 2], flags, defaultFg, defaultBg)
    }

    /**
     * A fingerprint of everything that decides how a row looks, or 0 for a row that draws nothing.
     */
    private fun rowHash(row: Int, cols: Int, defaultFg: Int, defaultBg: Int): Long {
        var h = HASH_SEED
        fun mix(v: Int) {
            h = (h xor v.toLong()) * HASH_PRIME
        }
        mix(styleGeneration)
        mix(cols)
        mix(defaultFg)
        mix(defaultBg)
        var empty = true
        val from = row * cols * CELL
        var i = from
        val to = from + cols * CELL
        while (i < to) {
            val cp = cells[i]
            val flags = cells[i + 3]
            if (empty && !((cp == 0 || cp == 0x20) && cells[i + 2] == 0 && flags and DRAWN_WHEN_EMPTY == 0)) empty = false
            mix(cp)
            mix(cells[i + 1])
            mix(cells[i + 2])
            mix(flags)
            mix(cells[i + 4])
            if (cp < 0) {
                val at = -cp - 1
                for (k in 1..extras[at]) mix(extras[at + k])
            }
            i += CELL
        }
        if (empty) return 0L
        return if (h == 0L) 1L else h
    }

    /** Draws one row with its top at 0. [row] counts from the top of the frame. */
    private fun drawRow(canvas: Canvas, row: Int, cols: Int, defaultFg: Int, defaultBg: Int, parts: Int) {
        val rowOffset = row * cols * CELL
        // Backgrounds first, so wide glyphs and overhangs aren't clipped by the next cell.
        var x = if (parts and ROW_BACKGROUNDS != 0) 0 else cols
        while (x < cols) {
            val bg = paintedBg(rowOffset + x * CELL, defaultFg, defaultBg)
            if (bg != defaultBg) {
                var end = x + 1
                while (end < cols) {
                    if (paintedBg(rowOffset + end * CELL, defaultFg, defaultBg) != bg) break
                    end++
                }
                fillPaint.color = bg
                canvas.drawRect(x * cellW, 0f, end * cellW, cellH, fillPaint)
                x = end
            } else {
                x++
            }
        }
        x = if (parts and ROW_TEXT != 0) 0 else cols
        while (x < cols) {
            val i = rowOffset + x * CELL
            val cp = cells[i]
            val flags = cells[i + 3]
            val underline = cells[i + 4]
            if (cp == 0 || cp == IMAGE_PLACEHOLDER || flags and FLAG_SPACER != 0 || flags and FLAG_INVISIBLE != 0 ||
                (cp == 0x20 && flags and DECORATIONS == 0)
            ) {
                x++
                continue
            }
            val fg = effectiveFg(cells[i + 1], cells[i + 2], flags, defaultFg, defaultBg)
            val ink = if (flags and FLAG_FAINT != 0) (fg and 0xFFFFFF) or (0x99 shl 24) else fg
            if (cp > 0 && BoxDrawing.handles(cp)) {
                BoxDrawing.draw(canvas, cp, x * cellW, 0f, cellW, cellH, ink)
                drawDecorations(canvas, x, 1, flags, ink, underline)
                x++
                continue
            }
            // Group plain ASCII of one style into a run so it draws in a single call.
            var n = 0
            var end = x
            if (cp in 0x20..0x7E) {
                while (end < cols) {
                    val j = rowOffset + end * CELL
                    val c = cells[j]
                    if (c !in 0x20..0x7E) break
                    val f = cells[j + 3]
                    if (f and RUN_STYLE != flags and RUN_STYLE || cells[j + 4] != underline) break
                    if (effectiveFg(cells[j + 1], cells[j + 2], f, defaultFg, defaultBg) != fg) break
                    if (n >= chars.size) chars = chars.copyOf(chars.size * 2)
                    chars[n++] = c.toChar()
                    end++
                }
            } else {
                end = x + if (flags and FLAG_WIDE != 0) 2 else 1
                n = appendCell(cp)
            }
            setTextStyle(flags, ink)
            if (cp in 0x20..0x7E) {
                canvas.drawText(chars, 0, n, x * cellW, baseline, textPaint)
            } else {
                drawFitted(canvas, n, x * cellW, baseline, (end - x) * cellW)
            }
            drawDecorations(canvas, x, end - x, flags, ink, underline)
            x = end
        }
    }

    /**
     * Draws a symbol inside its cells. Fallback fonts aren't monospaced, so a wide symbol is
     * squeezed to fit and a narrow one is centered, which keeps the grid straight.
     */
    private fun drawFitted(canvas: Canvas, count: Int, left: Float, y: Float, width: Float) {
        val measured = textPaint.measureText(chars, 0, count)
        when {
            measured > width * 1.02f -> {
                textPaint.textScaleX = stretch * width / measured
                canvas.drawText(chars, 0, count, left, y, textPaint)
                textPaint.textScaleX = stretch
            }
            measured > 0f && measured < width * 0.9f -> canvas.drawText(chars, 0, count, left + (width - measured) / 2, y, textPaint)
            else -> canvas.drawText(chars, 0, count, left, y, textPaint)
        }
    }

    /** The screen as one string per row, with one character per column, for finding links. */
    private fun rowText(): List<String> {
        val cols = meta[GhosttyTerminal.META_COLS]
        val rows = meta[GhosttyTerminal.META_ROWS]
        return List(rows) { y ->
            buildString(cols) {
                for (x in 0 until cols) {
                    val cp = cells[(y * cols + x) * CELL]
                    append(if (cp in 0x21..0xFFFF) cp.toChar() else ' ')
                }
            }
        }
    }

    private fun drawLinks(canvas: Canvas, defaultFg: Int) {
        drawLabelledLinks(canvas, defaultFg)
        if (links.isEmpty()) return
        fillPaint.color = (defaultFg and 0xFFFFFF) or (0x80 shl 24)
        val thin = max(1f, Math.round(density * 0.75f).toFloat())
        for (link in links) for (s in link.segments) {
            val y = s.row * cellH + min(baseline + thin * 2, cellH - thin)
            canvas.drawRect(s.start * cellW, y, (s.end + 1) * cellW, y + thin, fillPaint)
        }
    }

    /** Links a program printed with a label: their target isn't on screen, only the cells know. */
    private fun drawLabelledLinks(canvas: Canvas, defaultFg: Int) {
        val cols = meta[GhosttyTerminal.META_COLS]
        val rows = meta[GhosttyTerminal.META_ROWS]
        val thin = max(1f, Math.round(density * 0.75f).toFloat())
        fillPaint.color = (defaultFg and 0xFFFFFF) or (0x80 shl 24)
        for (y in 0 until rows) {
            var x = 0
            while (x < cols) {
                if (cells[(y * cols + x) * CELL + 3] and GhosttyTerminal.FLAG_LINK == 0) {
                    x++
                    continue
                }
                val start = x
                while (x < cols && cells[(y * cols + x) * CELL + 3] and GhosttyTerminal.FLAG_LINK != 0) x++
                val top = y * cellH + min(baseline + thin * 2, cellH - thin)
                canvas.drawRect(start * cellW, top, x * cellW, top + thin, fillPaint)
            }
        }
    }

    private fun drawSearchHighlights(canvas: Canvas, count: Int, cols: Int) {
        for (i in 0 until count) {
            val at = i * 5
            val selected = highlights[at + 4] != 0
            fillPaint.color = if (selected) SEARCH_SELECTED else SEARCH_MATCH
            for (y in highlights[at + 1]..highlights[at + 3]) {
                val from = if (y == highlights[at + 1]) highlights[at] else 0
                val to = if (y == highlights[at + 3]) highlights[at + 2] else cols - 1
                rect.set(from * cellW, y * cellH, (to + 1) * cellW, (y + 1) * cellH)
                canvas.drawRoundRect(rect, 2 * density, 2 * density, fillPaint)
            }
        }
    }

    // Copy mode: selecting with the keyboard, over a copy of the terminal that holds still.

    private var copy: CopySession? = null

    /** The session this pane shows when it isn't in copy mode. */
    private var copyLive: TerminalSource? = null
    private val chipPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    val inCopyMode: Boolean get() = copy != null

    /** Told what copy mode is doing after every key, and null when it ends, for a bar to show and work it by touch. */
    var onCopyChanged: ((CopyState?) -> Unit)? = null

    private fun reportCopy() {
        onCopyChanged?.invoke(copy?.mode?.let { CopyState.of(it) })
    }

    /** What the keyboard's shortcuts are waiting for, shown in the pane's corner: a key mode, or the start of a sequence. */
    var keyHint: String? = null
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    /** The terminal's size in cells: columns, then rows. */
    val grid: Pair<Int, Int> get() = lastCols to lastRows

    /** Copies what is selected by touch, if anything is. */
    fun copySelection(): Boolean {
        if (!selecting) return false
        val text = selectedText()?.takeIf { it.isNotEmpty() } ?: return false
        host?.copyText(text)
        clearSelection()
        return true
    }

    /**
     * Starts copy mode: the pane shows a copy of its terminal as it is now, scrollback and all,
     * and keys move a cursor over it and select, in Vim's keys, until `y` or Enter copies or
     * Escape leaves. False when the terminal couldn't be copied, which a moment later it can.
     */
    fun enterCopyMode(): Boolean {
        if (copy != null) return true
        val live = session ?: return false
        val terminal = live.terminal ?: return false
        clearSelection()
        scroller.forceFinished(true)
        val started = CopySession.start(terminal) ?: return false
        copy = started
        copyLive = live
        show(started.source)
        haptics.toggle(true)
        reportCopy()
        return true
    }

    /** Leaves copy mode and shows the live terminal again, with [yank] copying what was selected first. */
    fun exitCopyMode(yank: Boolean) {
        val c = copy ?: return
        val text = if (yank) c.selectedText() else null
        if (text != null) host?.copyText(text) else haptics.toggle(false)
        val live = copyLive
        dropCopy()
        show(live)
    }

    private fun dropCopy() {
        val was = copy
        copy?.close()
        copy = null
        copyLive = null
        if (was != null) reportCopy()
    }

    /** Gives a key to copy mode. False when the pane isn't in copy mode, and the key is the program's. */
    fun copyKey(key: RexKey): Boolean {
        val c = copy ?: return false
        CopyKey.of(key)?.let { copyDid(c.mode.key(it)) }
        return true
    }

    /** Gives copy mode one of its keys, as a button for it does. False when the pane isn't in copy mode. */
    fun copyPress(key: CopyKey): Boolean {
        val c = copy ?: return false
        copyDid(c.mode.key(key))
        return true
    }

    /** Gives typed text to copy mode, a character at a time. False when the pane isn't in copy mode. */
    fun copyText(text: String): Boolean {
        if (copy == null) return false
        var at = 0
        while (at < text.length) {
            val c = copy ?: break
            val cp = text.codePointAt(at)
            at += Character.charCount(cp)
            copyDid(c.mode.key(if (cp == '\r'.code || cp == '\n'.code) CopyKey.Enter else CopyKey.Typed(cp)))
        }
        return true
    }

    /**
     * Carries out one of Rex's `pane.copy_mode.` actions, named by what follows that prefix.
     * False for one that needs copy mode when the pane isn't in it, or that isn't known.
     */
    fun copyAction(action: String, text: (String) -> String?, flag: (String) -> Boolean, number: (String) -> Int?): Boolean {
        if (action == "enter") return enterCopyMode()
        val mode = copy?.mode ?: return false
        when (action) {
            "exit" -> return true.also { exitCopyMode(yank = false) }
            "yank" -> return true.also { exitCopyMode(yank = true) }
            "copy_to_line_end" -> {
                mode.selectToLineEnd()
                copy?.show()
                return true.also { exitCopyMode(yank = true) }
            }
            "move" -> mode.move(CopyMotion.of(text("motion")) ?: return false)
            "select" -> mode.select(
                when (text("kind")) {
                    null, "character" -> CopyKind.Character
                    "line" -> CopyKind.Line
                    "rectangle" -> CopyKind.Rectangle
                    else -> return false
                },
            )
            "swap_ends" -> mode.swap()
            "search" -> mode.startSearch(flag("backward"))
            "search_again" -> mode.searchAgain(flag("reverse"))
            "find" -> mode.startFind(flag("backward"), flag("till"))
            "find_again" -> mode.findAgain(flag("reverse"))
            "count" -> mode.countDigit(number("digit") ?: return false)
            else -> return false
        }
        copyChanged()
        return true
    }

    private fun copyDid(result: CopyResult) {
        when (result) {
            CopyResult.Stay -> copyChanged()
            CopyResult.Exit -> exitCopyMode(yank = false)
            CopyResult.Yank -> {
                // The selection as the last key left it, which D makes on its way out.
                copy?.show()
                exitCopyMode(yank = true)
            }
        }
    }

    private fun copyChanged() {
        copy?.show()
        invalidate()
        reportCopy()
    }

    /** Copy mode's cursor: the cell it is on, filled and outlined, wherever the terminal's own was. */
    private fun drawCopyCursor(canvas: Canvas, c: CopySession, cols: Int, rows: Int, defaultFg: Int) {
        val x = c.mode.cursor.x
        val y = c.mode.cursor.y - c.offset
        if (x !in 0 until cols || y !in 0 until rows) return
        val wide = x + 1 < cols && cells[(y * cols + x) * CELL + 3] and FLAG_WIDE != 0
        val left = x * cellW
        val top = y * cellH
        val right = left + cellW * (if (wide) 2 else 1)
        fillPaint.color = (defaultFg and 0xFFFFFF) or (0x66 shl 24)
        canvas.drawRect(left, top, right, top + cellH, fillPaint)
        linePaint.color = defaultFg
        linePaint.strokeWidth = max(1f, Math.round(density * 1.5f).toFloat())
        val inset = linePaint.strokeWidth / 2
        canvas.drawRect(left + inset, top + inset, right - inset, top + cellH - inset, linePaint)
    }

    /**
     * Says what the keys wait for, a key mode or the rest of a sequence, or that the pane is in
     * copy mode. It sits in the middle, clear of the buttons in a pane's corners, at the top or
     * the foot of the pane, whichever is further from the cursor, so it stays
     * away from what is being typed.
     */
    private fun drawCopyChip(canvas: Canvas, text: String, defaultFg: Int, defaultBg: Int) {
        chipPaint.textSize = 12f * scaledDensity
        chipPaint.typeface = android.graphics.Typeface.DEFAULT_BOLD
        val padX = 10 * density
        val h = 24 * density
        val w = min(chipPaint.measureText(text) + padX * 2, width - 16 * density)
        val left = (width - w) / 2
        val c = copy
        val cursorRow = if (c != null) c.mode.cursor.y - c.offset else meta[GhosttyTerminal.META_CURSOR_Y] + rowsUp()
        val cursorMiddle = originY + ((cursorRow + 0.5f) * cellH + scrollFrac) * drawScale
        val foot = height - padding
        val top = if (cursorMiddle < (padTop + foot) / 2) foot - h - 8 * density else padTop.toFloat()
        rect.set(left, top, left + w, top + h)
        chipPaint.color = defaultFg
        canvas.drawRoundRect(rect, h / 2, h / 2, chipPaint)
        chipPaint.color = defaultBg
        val shown = android.text.TextUtils.ellipsize(text, android.text.TextPaint(chipPaint), w - padX * 2, android.text.TextUtils.TruncateAt.START).toString()
        canvas.drawText(shown, rect.left + padX, top + h / 2 - (chipPaint.ascent() + chipPaint.descent()) / 2, chipPaint)
    }

    /** Starts or changes a search, jumping to the newest match. Returns how many there are. */
    fun search(query: String): Int {
        val terminal = session?.terminal ?: return 0
        val total = terminal.search(query)
        searchActive = true
        if (total > 0) searchStep(older = true) else followMatch = false
        invalidate()
        return total
    }

    /** Moves between matches. Returns the match's index, counted from the newest, or -1. */
    fun searchStep(older: Boolean): Int {
        val index = session?.terminal?.searchStep(older) ?: -1
        if (index >= 0) {
            resetScroll()
            followMatch = true
        }
        invalidate()
        return index
    }

    fun clearSearch() {
        searchActive = false
        session?.terminal?.searchClear()
        toBottom()
        invalidate()
    }

    /** Scrolls to an earlier or later prompt, which needs shell integration. */
    fun jumpPrompt(delta: Int) {
        session?.terminal?.scrollPrompt(delta)
        resetScroll()
        scrollbarVisibleUntil = SystemClock.uptimeMillis() + 800
        invalidate()
    }

    /** Moves a screenful towards older or newer lines, or sends Page Up or Down to a full-screen program. */
    fun scrollPage(up: Boolean) {
        if (appOwnsScroll) {
            host?.sendKey(RexKey(if (up) "page_up" else "page_down"))
            return
        }
        val terminal = session?.terminal ?: return
        val page = max(1, meta[GhosttyTerminal.META_ROWS] - 1)
        terminal.scroll(if (up) -page else page)
        resetScroll()
        scrollbarVisibleUntil = SystemClock.uptimeMillis() + 800
        invalidate()
    }

    /** Copies the latest command's output. False when the shell doesn't mark command output. */
    fun copyLastOutput(): Boolean {
        val terminal = session?.terminal ?: return false
        if (!terminal.selectLastOutput()) return false
        val text = terminal.selectionText()
        terminal.clearSelection()
        invalidate()
        if (text.isNullOrEmpty()) return false
        host?.copyText(text)
        return true
    }

    /** Every web link and file path on screen, once each, for a list to pick from. */
    fun screenTargets(): List<TapTarget> = tapTargets().distinctBy { it.kind to it.target }

    /** Everything on screen a tap can open. Worked out when asked, which is only on a touch. */
    private fun tapTargets(): List<TapTarget> {
        if (!haveFrame) return emptyList()
        refreshLinks()
        val cols = meta[GhosttyTerminal.META_COLS]
        val rows = meta[GhosttyTerminal.META_ROWS]
        val text = rowText()
        val terminal = session?.terminal
        val known = HashMap<Int, String?>()
        val marked = TapTargets.marked(text, cols) { x, y ->
            val at = y * cols + x
            if (cells[at * CELL + 3] and GhosttyTerminal.FLAG_LINK == 0) {
                null
            } else {
                if (at !in known) known[at] = terminal?.hyperlinkAt(x, y)
                known[at]
            }
        }
        // A saved pane has no machine to open a file on.
        val paths = if (readOnly) {
            emptyList()
        } else {
            TerminalPaths.find(text, List(rows) { y -> cells[y * cols * CELL + 3] and GhosttyTerminal.FLAG_WRAPS != 0 })
        }
        return TapTargets.combine(marked, links, paths).filter { !readOnly || it.kind == TapTarget.Kind.Link }
    }

    /** The target within [reachDp] of a touch, the nearest when there are several. */
    private fun targetNear(x: Float, y: Float, reachDp: Float, markedOnly: Boolean, skipRows: IntRange = IntRange.EMPTY): TapTarget? {
        if (!haveFrame || drawScale <= 0f) return null
        val col = (x - originX) / (cellW * drawScale)
        val row = ((y - originY) / drawScale - scrollFrac) / cellH
        val targets = tapTargets().filter { t -> (!markedOnly || t.marked) && t.segments.none { it.row in skipRows } }
        return TapTargets.nearest(targets, col, row, cellW * drawScale, cellH * drawScale, reachDp * density)
    }

    /**
     * What a tap opens, if anything. A finger is far less exact than a mouse, so a tap near a
     * link or path opens it, rather than bringing up the keyboard the person didn't want.
     *
     * A program that takes the mouse, such as vim, htop or tmux, hears every other tap as a
     * click, and those clicks mean something to it. A phone has no Ctrl to hold for "open this
     * link instead", which is how a desktop terminal decides, so here a tap that lands right on
     * something drawn as a link opens it and isn't passed on, and every other tap goes to the
     * program as before. Paths in plain text aren't drawn as links, so in such a program they
     * stay the program's: a tap on a file name in vim still moves vim's cursor there.
     *
     * While the keyboard is up, a tap on the line being typed moves the cursor, so nothing on
     * that line is opened by it.
     */
    private fun tappedTarget(x: Float, y: Float, typingHere: Boolean): TapTarget? {
        if (wantsMouse) return targetNear(x, y, MOUSE_REACH_DP, markedOnly = true)
        val typingRows = if (typingHere && look.tapMovesCursor && !appOwnsScroll) cursorLineRows() else IntRange.EMPTY
        if (cellY(y) in typingRows) return null
        return targetNear(x, y, TAP_REACH_DP, markedOnly = false, skipRows = typingRows)
    }

    /** The rows of the line the cursor is on, which a long line wraps over several of. */
    private fun cursorLineRows(): IntRange {
        val cols = meta[GhosttyTerminal.META_COLS]
        val rows = meta[GhosttyTerminal.META_ROWS]
        val cy = meta[GhosttyTerminal.META_CURSOR_Y]
        if (meta[GhosttyTerminal.META_CURSOR_VISIBLE] == 0 || cy !in 0 until rows || rowsUp() != 0) return IntRange.EMPTY
        fun wraps(y: Int) = cells[y * cols * CELL + 3] and GhosttyTerminal.FLAG_WRAPS != 0
        var first = cy
        while (first > 0 && wraps(first - 1)) first--
        var last = cy
        while (last + 1 < rows && wraps(last)) last++
        return first..last
    }

    /** Shows which link a tap was taken for, with a light tick, a moment before it opens. */
    private fun openTarget(target: TapTarget) {
        haptics.detent()
        flash(target)
        opening?.let { removeCallbacks(it) }
        val open = Runnable {
            opening = null
            open(target)
        }
        opening = open
        postDelayed(open, OPEN_DELAY_MS)
    }

    private fun open(target: TapTarget) {
        when (target.kind) {
            TapTarget.Kind.Link -> if (TapTargets.isWeb(target.target)) host?.openUrl(target.target)
            TapTarget.Kind.Path -> host?.openPath(target.opens)
        }
    }

    private var flashed: TapTarget? = null
    private var flashedAt = 0L
    private var opening: Runnable? = null
    private var targetMenu: ActionMode? = null

    // A sheet or another app coming up hides the menu, and it shouldn't leave its link lit.
    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) targetMenu?.finish()
    }

    private fun flash(target: TapTarget) {
        flashed = target
        flashedAt = SystemClock.uptimeMillis()
        invalidate()
    }

    /** A soft box over the whole of a link that was just tapped, fading out, or held while its menu is open. */
    private fun drawFlash(canvas: Canvas, defaultFg: Int) {
        val target = flashed ?: return
        val held = targetMenu != null
        val t = if (held) 0f else (SystemClock.uptimeMillis() - flashedAt).toFloat() / FLASH_MS
        if (t >= 1f) {
            flashed = null
            return
        }
        fillPaint.color = (defaultFg and 0xFFFFFF) or ((0x48 * (1f - t * t)).toInt() shl 24)
        val r = 3 * density
        for (s in target.segments) {
            rect.set(s.start * cellW - r, s.row * cellH, (s.end + 1) * cellW + r, (s.row + 1) * cellH)
            canvas.drawRoundRect(rect, r, r, fillPaint)
        }
        if (!held) postInvalidateOnAnimation()
    }

    /** Open, copy or share a held link or path, or select text there as a hold does elsewhere. */
    private fun showTargetMenu(target: TapTarget, col: Int, row: Int) {
        targetMenu?.finish()
        flash(target)
        val written = if (target.line != null) "${target.target}:${target.line}" else target.target
        targetMenu = startActionMode(object : ActionMode.Callback2() {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                menu.add(0, ID_OPEN, 0, "Open").setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                menu.add(0, ID_COPY, 1, if (target.kind == TapTarget.Kind.Path) "Copy path" else "Copy link")
                    .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                menu.add(0, ID_SHARE, 2, "Share").setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
                menu.add(0, ID_SELECT, 3, "Select text").setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
                return true
            }

            override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false

            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                mode.finish()
                when (item.itemId) {
                    ID_OPEN -> openTarget(target)
                    ID_COPY -> host?.copyText(written)
                    ID_SHARE -> host?.shareText(written)
                    ID_SELECT -> {
                        startSelection(col, row)
                        // The whole link or path, not the word under the finger, which stops at its slashes.
                        val first = target.segments.minWithOrNull(compareBy({ it.row }, { it.start }))
                        val last = target.segments.maxWithOrNull(compareBy({ it.row }, { it.end }))
                        if (first != null && last != null) session?.terminal?.selectRange(first.start, first.row, last.end, last.row)
                        draggingHandle = 0
                        readSelection()
                        invalidate()
                        updateActionMode()
                    }
                }
                return true
            }

            override fun onDestroyActionMode(mode: ActionMode) {
                if (targetMenu === mode) targetMenu = null
                // Let the box fade from here, rather than vanish.
                if (flashed === target) flashedAt = SystemClock.uptimeMillis()
                invalidate()
            }

            override fun onGetContentRect(mode: ActionMode, view: View, outRect: android.graphics.Rect) {
                val s = drawScale
                val top = originY + scrollFrac * s
                val first = target.segments.minOf { it.row }
                val last = target.segments.maxOf { it.row }
                outRect.set(
                    (originX + target.segments.minOf { it.start } * cellW * s).toInt(),
                    (top + first * cellH * s).toInt(),
                    (originX + (target.segments.maxOf { it.end } + 1) * cellW * s).toInt(),
                    (top + (last + 1) * cellH * s).toInt(),
                )
            }
        }, ActionMode.TYPE_FLOATING)
    }

    private fun appendCell(cp: Int): Int {
        if (cp > 0) return Character.toChars(cp, chars, 0)
        val at = -cp - 1
        val len = extras[at]
        var n = 0
        if (chars.size < len * 2) chars = CharArray(len * 2)
        for (k in 1..len) n += Character.toChars(extras[at + k], chars, n)
        return n
    }

    private fun setTextStyle(flags: Int, ink: Int) {
        textPaint.typeface = fonts().pick(flags and FLAG_BOLD != 0, flags and FLAG_ITALIC != 0)
        textPaint.color = ink
    }

    /** Underlines, strikes and overlines for [count] cells from column [x], in a row whose top is 0. */
    private fun drawDecorations(canvas: Canvas, x: Int, count: Int, flags: Int, ink: Int, underline: Int = 0) {
        if (flags and DECORATIONS == 0) return
        val thin = max(1f, Math.round(density).toFloat())
        val left = x * cellW
        val right = (x + count) * cellW
        // An underline can have a color of its own, as a spell checker's red wave has. Faint text
        // keeps its underline faint.
        val line = if (underline == 0) ink else (underline and 0xFFFFFF) or (ink and (0xFF shl 24))
        fillPaint.color = line
        if (flags and FLAG_UNDERLINE != 0) {
            // Kept inside the cell, for fonts with little room under the baseline.
            val top = min(baseline + thin, cellH - thin)
            when ((flags and UNDERLINE_MASK) shr UNDERLINE_SHIFT) {
                2 -> {
                    val upper = min(top, cellH - thin * 3)
                    canvas.drawRect(left, upper, right, upper + thin, fillPaint)
                    canvas.drawRect(left, upper + thin * 2, right, upper + thin * 3, fillPaint)
                }
                3 -> {
                    // A wave, one cell long, that reads as different from a plain line.
                    val rise = thin * 1.5f
                    val middle = min(top + rise / 2, cellH - rise / 2 - thin / 2)
                    path.rewind()
                    path.moveTo(left, middle)
                    var at = left
                    while (at < right) {
                        path.rQuadTo(cellW / 4, -rise, cellW / 2, 0f)
                        path.rQuadTo(cellW / 4, rise, cellW / 2, 0f)
                        at += cellW
                    }
                    linePaint.color = line
                    linePaint.strokeWidth = thin
                    canvas.drawPath(path, linePaint)
                }
                4 -> {
                    var at = left
                    while (at < right) {
                        canvas.drawRect(at, top, min(at + thin, right), top + thin, fillPaint)
                        at += thin * 2
                    }
                }
                5 -> {
                    val dash = max(thin * 2, Math.round(cellW / 2).toFloat())
                    var at = left
                    while (at < right) {
                        canvas.drawRect(at, top, min(at + dash, right), top + thin, fillPaint)
                        at += dash + max(thin, Math.round(dash / 2).toFloat())
                    }
                }
                else -> canvas.drawRect(left, top, right, top + thin, fillPaint)
            }
        }
        fillPaint.color = ink
        if (flags and FLAG_STRIKE != 0) {
            val top = Math.round(cellH * 0.55f).toFloat()
            canvas.drawRect(left, top, right, top + thin, fillPaint)
        }
        if (flags and FLAG_OVERLINE != 0) canvas.drawRect(left, 0f, right, thin, fillPaint)
    }

    private fun effectiveBg(fg: Int, bg: Int, flags: Int, defaultFg: Int, defaultBg: Int): Int {
        if (flags and FLAG_SELECTED != 0) return if (selectionBg != 0) selectionBg else defaultFg
        return if (flags and FLAG_INVERSE != 0) (if (fg != 0) fg else defaultFg) else if (bg != 0) bg else defaultBg
    }

    private fun effectiveFg(fg: Int, bg: Int, flags: Int, defaultFg: Int, defaultBg: Int): Int {
        if (flags and FLAG_SELECTED != 0) {
            if (selectionFg != 0) return selectionFg
            if (selectionBg == 0) return defaultBg
        }
        // Selected text in a theme that only colors the selection's background keeps its own color.
        val color = if (flags and FLAG_INVERSE != 0) (if (bg != 0) bg else defaultBg) else if (fg != 0) fg else defaultFg
        if (!look.improveContrast) return color
        return readable(color, effectiveBg(fg, bg, flags, defaultFg, defaultBg))
    }

    // The last few answers, since a screen uses a handful of color pairs over and over.
    private val contrastKeys = LongArray(64)
    private val contrastValues = IntArray(64)

    /**
     * Text too close to its background moves toward black or white until it can be read. Text set
     * to exactly its background's color is hidden on purpose, and stays hidden.
     */
    private fun readable(fg: Int, bg: Int): Int {
        if (fg == bg) return fg
        val key = (fg.toLong() shl 32) or (bg.toLong() and 0xFFFFFFFFL)
        val slot = ((key * HASH_PRIME) ushr 58).toInt()
        if (contrastKeys[slot] == key) return contrastValues[slot]
        val result = Contrast.readable(fg, bg)
        contrastKeys[slot] = key
        contrastValues[slot] = result
        return result
    }

    private fun drawCursor(canvas: Canvas, cols: Int, rows: Int, defaultFg: Int, defaultBg: Int) {
        copy?.let {
            drawCopyCursor(canvas, it, cols, rows, defaultFg)
            return
        }
        if (!interactive || readOnly || meta[GhosttyTerminal.META_CURSOR_VISIBLE] == 0) return
        val x = meta[GhosttyTerminal.META_CURSOR_X]
        val y = meta[GhosttyTerminal.META_CURSOR_Y]
        if (x !in 0 until cols || y !in 0 until rows) return
        val color = meta[GhosttyTerminal.META_CURSOR_COLOR].takeIf { it != 0 } ?: defaultFg
        val i = (y * cols + x) * CELL
        val cp = cells[i]
        val flags = cells[i + 3]
        // On a wide character the cursor covers both of its cells.
        val span = if (flags and FLAG_WIDE != 0 && x + 1 < cols) 2 else 1
        val left = x * cellW
        val top = y * cellH
        val right = left + cellW * span
        val bottom = top + cellH
        val thin = max(1f, Math.round(density * 1.25f).toFloat())
        val bar = max(1f, Math.round(density * look.cursorWidth).toFloat())
        fillPaint.color = color
        val blinkedOff = blinks && !blinkOn
        // The shape the program asked for, or the one set in Compy, which the engine was given as its usual one.
        val style = meta[GhosttyTerminal.META_CURSOR_STYLE]
        if (!paneFocused || style == 3) {
            // Four edges inside the cell, which stay sharp where a stroked outline would blur.
            canvas.drawRect(left, top, right, top + thin, fillPaint)
            canvas.drawRect(left, bottom - thin, right, bottom, fillPaint)
            canvas.drawRect(left, top + thin, left + thin, bottom - thin, fillPaint)
            canvas.drawRect(right - thin, top + thin, right, bottom - thin, fillPaint)
            return
        }
        if (blinkedOff) return
        when (style) {
            0 -> canvas.drawRect(left, top, left + bar, bottom, fillPaint)
            2 -> canvas.drawRect(left, bottom - bar, right, bottom, fillPaint)
            else -> {
                canvas.drawRect(left, top, right, bottom, fillPaint)
                // The character under a block cursor, in the theme's color for it or the background's.
                if (cp == 0 || cp == 0x20 || flags and FLAG_INVISIBLE != 0) return
                val ink = if (cursorTextColor != 0) cursorTextColor else defaultBg
                if (cp > 0 && BoxDrawing.handles(cp)) {
                    BoxDrawing.draw(canvas, cp, left, top, cellW, cellH, ink)
                    return
                }
                val n = appendCell(cp)
                setTextStyle(flags, ink)
                if (cp in 0x20..0x7E) {
                    canvas.drawText(chars, 0, n, left, top + baseline, textPaint)
                } else {
                    drawFitted(canvas, n, left, top + baseline, right - left)
                }
            }
        }
    }

    private fun drawHandles(canvas: Canvas, s: Float) {
        if (!selecting) return
        handlePaint.color = SelectionHandles.color(accent, meta[GhosttyTerminal.META_BG])
        val r = HANDLE_RADIUS_DP * density / s
        val rows = meta[GhosttyTerminal.META_ROWS]
        val (sx, sy, ex, ey) = ordered()
        // An end that has scrolled out of view has no handle to hold.
        if (sy in 0 until rows) drawHandle(canvas, sx * cellW, (sy + 1) * cellH, r, s, start = true)
        if (ey in 0 until rows) drawHandle(canvas, (ex + 1) * cellW, (ey + 1) * cellH, r, s, start = false)
    }

    /** One handle, its point at ([x], [y]) in the grid: the bottom corner of the selection's end. */
    private fun drawHandle(canvas: Canvas, x: Float, y: Float, r: Float, s: Float, start: Boolean) {
        val left = SelectionHandles.hangsLeft(start, originX + x * s, 2 * r * s, width.toFloat())
        val cx = if (left) x - r else x + r
        canvas.drawCircle(cx, y + r, r, handlePaint)
        // The quarter nearest the text is square, which makes the point.
        canvas.drawRect(min(cx, x), y, max(cx, x), y + r, handlePaint)
    }

    // The scroll position marker, which can be held and dragged while it shows.
    private var draggingBar = false
    private var barGrab = 0f
    private var barTop = 0f
    private var barHeight = 0f

    /** Works out where the marker is. False when there is no history to scroll through. */
    private fun placeBar(): Boolean {
        val total = meta[GhosttyTerminal.META_SCROLL_TOTAL]
        val len = meta[GhosttyTerminal.META_SCROLL_LEN]
        if (total <= len || total == 0) return false
        val h = height.toFloat()
        // Tall enough to put a finger on, however long the history is.
        barHeight = min(h, max(h * len / total, BAR_MIN_DP * density))
        barTop = (h - barHeight) * meta[GhosttyTerminal.META_SCROLL_OFFSET] / max(1, total - len)
        return true
    }

    private fun drawScrollbar(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        if (draggingBar) scrollbarVisibleUntil = now + 800
        if (now > scrollbarVisibleUntil || !placeBar()) return
        val w = (if (draggingBar) 5 else 3) * density
        val remaining = scrollbarVisibleUntil - now
        val strength = if (draggingBar) 0xC0 else 0x80
        val alpha = (strength * min(1f, remaining.toFloat() / SCROLLBAR_FADE_MS)).toInt()
        fillPaint.color = (meta[GhosttyTerminal.META_FG] and 0xFFFFFF) or (alpha shl 24)
        rect.set(width - w - 2 * density, barTop, width - 2 * density, barTop + barHeight)
        canvas.drawRoundRect(rect, w, w, fillPaint)
        if (draggingBar) return
        if (remaining > SCROLLBAR_FADE_MS) postInvalidateDelayed(remaining - SCROLLBAR_FADE_MS) else postInvalidateOnAnimation()
    }

    /** True for a touch that lands on the marker while it shows, with room around it for a finger. */
    private fun onBar(x: Float, y: Float): Boolean {
        if (appOwnsScroll || SystemClock.uptimeMillis() > scrollbarVisibleUntil || !placeBar()) return false
        val reach = 12 * density
        return x >= width - BAR_TOUCH_DP * density && y >= barTop - reach && y <= barTop + barHeight + reach
    }

    /** Moves through history as the marker is dragged: its place along the pane is the place in history. */
    private fun dragBarTo(y: Float) {
        val terminal = session?.terminal ?: return
        if (!placeBar()) return
        val range = meta[GhosttyTerminal.META_SCROLL_TOTAL] - meta[GhosttyTerminal.META_SCROLL_LEN]
        val track = height - barHeight
        val part = if (track > 0f) ((y - barGrab) / track).coerceIn(0f, 1f) else 1f
        val target = Math.round(part * range)
        val delta = target - meta[GhosttyTerminal.META_SCROLL_OFFSET]
        if (delta != 0) {
            terminal.scroll(delta)
            // The next frame brings the real position; until then this keeps the marker under the finger.
            meta[GhosttyTerminal.META_SCROLL_OFFSET] = target
            resetScroll()
        }
        invalidate()
    }

    // Input method.

    override fun onCheckIsTextEditor() = canType

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        if (!canType) return null
        // Visible-password mode keeps keyboards from autocorrecting and composing what's typed.
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_ENTER_ACTION or
            EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        // Tells keyboards they may send pictures, which arrive through the listener set up in init.
        outAttrs.contentMimeTypes = receiveContentMimeTypes
        return TerminalInputConnection()
    }

    fun showKeyboard() {
        // The copy bar can request a search in a pane that hasn't been focused yet.
        if (!paneFocused && interactive && copy != null) host?.onTapped()
        if (!canType || !requestFocus()) return
        val imm = context.getSystemService(InputMethodManager::class.java)
        imm.restartInput(this)
        imm.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
    }

    fun hideKeyboard() {
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
    }

    private inner class TerminalInputConnection : BaseInputConnection(this@TerminalView, false) {
        private var composing = ""

        override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
            if (!canType || !isFocused) return false
            replaceComposing(text.toString(), final = true)
            return true
        }

        override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean {
            if (!canType || !isFocused) return false
            replaceComposing(text.toString(), final = false)
            return true
        }

        override fun finishComposingText(): Boolean {
            composing = ""
            return true
        }

        /** Keyboards may rewrite composing text, so send only what differs from before. */
        private fun replaceComposing(new: String, final: Boolean) {
            editComposition(composing, new, { sendPlainKey(RexKey.BACKSPACE) }, ::typed)
            composing = if (final) "" else new
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            if (!canType || !isFocused) return false
            repeat(beforeLength) { sendPlainKey(RexKey.BACKSPACE) }
            repeat(afterLength) { sendPlainKey(RexKey("delete")) }
            return true
        }

        override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int) =
            deleteSurroundingText(beforeLength, afterLength)

        override fun sendKeyEvent(event: KeyEvent): Boolean {
            if (!canType || !isFocused) return false
            when (event.action) {
                KeyEvent.ACTION_DOWN -> this@TerminalView.onKeyDown(event.keyCode, event)
                KeyEvent.ACTION_UP -> this@TerminalView.onKeyUp(event.keyCode, event)
            }
            return true
        }
    }

    /** A jump replaces both the engine scroll and any drag within the keyboard-clipped grid. */
    private fun resetScroll() {
        scroller.forceFinished(true)
        scrollFrac = 0f
        panY = 0f
        userLift = null
        followMatch = false
    }

    /** Back to the newest line, which is where typing happens. */
    private fun toBottom() {
        resetScroll()
        session?.terminal?.scrollToBottom()
    }

    /** Call when something was typed: shows the newest line and the cursor, whatever its blink was doing. */
    private fun typing() {
        toBottom()
        blinkFrom = SystemClock.uptimeMillis()
    }

    private fun sendPlainKey(key: RexKey) {
        if (copyKey(key)) return
        val h = host ?: return
        typing()
        val sticky = h.consumeStickyMods()
        h.sendKey(if (sticky == 0) key else key.copy(mods = RexKey.modsString(sticky), text = ""))
    }

    private fun typed(text: String) {
        if (copyText(text)) return
        val h = host ?: return
        typing()
        h.sendText(text)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val h = host ?: return super.onKeyDown(keyCode, event)
        if (!canType) return super.onKeyDown(keyCode, event)
        val key = KeyMapper.fromEvent(event, 0, if (event.repeatCount > 0) "repeat" else "press")
            ?: return super.onKeyDown(keyCode, event)
        if (copy != null) {
            // Copy mode's keys go to it and not to the program, held modifiers and all.
            if (!isModifierOnly(keyCode)) copyKey(key.copy(action = "press"))
            return true
        }
        if (isModifierOnly(keyCode)) {
            h.sendKey(key)
            return true
        }
        typing()
        val sticky = h.consumeStickyMods()
        h.sendKey(if (sticky == 0) key else KeyMapper.fromEvent(event, sticky, "press") ?: key)
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        val h = host ?: return super.onKeyUp(keyCode, event)
        if (!canType) return super.onKeyUp(keyCode, event)
        val key = KeyMapper.fromEvent(event, 0, "release") ?: return super.onKeyUp(keyCode, event)
        if (copy != null) return true
        h.sendKey(key)
        return true
    }

    private fun isModifierOnly(keyCode: Int) = keyCode == KeyEvent.KEYCODE_SHIFT_LEFT ||
        keyCode == KeyEvent.KEYCODE_SHIFT_RIGHT || keyCode == KeyEvent.KEYCODE_CTRL_LEFT ||
        keyCode == KeyEvent.KEYCODE_CTRL_RIGHT || keyCode == KeyEvent.KEYCODE_ALT_LEFT ||
        keyCode == KeyEvent.KEYCODE_ALT_RIGHT || keyCode == KeyEvent.KEYCODE_META_LEFT ||
        keyCode == KeyEvent.KEYCODE_META_RIGHT

    // Touch.

    private fun cellX(px: Float): Int =
        floor((px - originX) / (cellW * drawScale)).toInt().coerceIn(0, max(0, meta[GhosttyTerminal.META_COLS] - 1))

    private fun cellY(py: Float): Int =
        floor(((py - originY) / drawScale - scrollFrac) / cellH).toInt().coerceIn(0, max(0, meta[GhosttyTerminal.META_ROWS] - 1))

    /** Whether a program in the pane asked for taps and clicks. A saved pane has no program to send them to. */
    private val wantsMouse get() = !readOnly && copy == null && meta[GhosttyTerminal.META_MOUSE] != 0

    // A saved pane has no program left to scroll for it.
    // Nor has the copy that copy mode shows: a drag there moves through its own lines.
    private val appOwnsScroll get() = !readOnly && copy == null && (meta[GhosttyTerminal.META_MOUSE] != 0 || meta[GhosttyTerminal.META_ALT] != 0)

    /**
     * Scrolls by [dy] pixels, positive towards newer lines. False when there was nowhere to go,
     * which ends a fling at either end of the history.
     */
    private fun scrollByPixels(dy: Float, x: Float, y: Float): Boolean {
        followMatch = false
        // With rows hidden behind the keyboard, a drag first moves the grid to show them, in a
        // full-screen program too. Past either end it scrolls as it always does.
        if (liftRoom > 0f) {
            val next = (lift + dy).coerceIn(0f, liftRoom)
            if (abs(next - lift) > 0.01f) {
                userLift = next
                lift = next
                invalidate()
                return true
            }
        }
        if (appOwnsScroll) {
            scrollRemainder += dy / (cellH * drawScale)
            val lines = scrollRemainder.toInt()
            if (lines == 0) return true
            scrollRemainder -= lines
            if (meta[GhosttyTerminal.META_MOUSE] != 0) {
                host?.sendWheel(lines.toFloat(), cellX(x), cellY(y))
            } else {
                // Full-screen programs without mouse support, such as less, scroll with arrow keys.
                val key = if (lines > 0) RexKey.DOWN else RexKey.UP
                repeat(min(abs(lines), MAX_ARROWS_PER_MOVE)) { host?.sendKey(key) }
            }
            return true
        }
        val terminal = session?.terminal ?: return false
        // A stretch at either end gives way first when the finger turns back, as in Android's lists.
        if (touching && relaxEdge(dy, x)) return true
        // The text follows the finger exactly. Whole rows of the distance go to the engine, and
        // what is left over moves the drawing by part of a row.
        val before = scrollFrac
        scrollFrac -= dy / drawScale
        val above = meta[GhosttyTerminal.META_SCROLL_OFFSET]
        val wanted = floor(scrollFrac / cellH).toInt()
        val older = wanted.coerceIn(-rowsUp(), above)
        if (older != 0) {
            terminal.scroll(-older)
            scrollFrac -= older * cellH
            // The next frame brings the real position; until then this keeps further moves right.
            meta[GhosttyTerminal.META_SCROLL_OFFSET] = above - older
        }
        // At the oldest line there is no row above to show part of, and nothing newer than the newest.
        val limit = if (meta[GhosttyTerminal.META_SCROLL_OFFSET] > 0) cellH else 0f
        scrollFrac = scrollFrac.coerceIn(0f, max(0f, limit - 0.01f))
        scrollbarVisibleUntil = SystemClock.uptimeMillis() + 800
        invalidate()
        val moved = older != 0 || scrollFrac != before
        // A finger dragging past either end stretches the text, rather than nothing happening.
        if (!moved && touching && height > 0 && width > 0) {
            if (dy < 0f) edgeTop.onPullDistance(-dy / height, x / width) else edgeBottom.onPullDistance(dy / height, 1f - x / width)
        }
        return moved
    }

    /** Takes back a stretch the finger is moving away from. True when the move went into that. */
    private fun relaxEdge(dy: Float, x: Float): Boolean {
        if (height <= 0 || width <= 0) return false
        val edge = when {
            dy > 0f && edgeTop.distance > 0f -> edgeTop
            dy < 0f && edgeBottom.distance > 0f -> edgeBottom
            else -> return false
        }
        val along = if (edge === edgeTop) x / width else 1f - x / width
        edge.onPullDistance(-abs(dy) / height, along)
        if (edge.distance == 0f) edge.onRelease()
        invalidate()
        return true
    }

    private fun releaseEdges() {
        edgeTop.onRelease()
        edgeBottom.onRelease()
        if (!edgeTop.isFinished || !edgeBottom.isFinished) invalidate()
    }

    /** Draws the stretch at an end, which on Android 12 and later stretches the whole view. */
    private fun drawEdges(canvas: Canvas) {
        if (edgeTop.isFinished && edgeBottom.isFinished) return
        var more = false
        if (!edgeTop.isFinished) {
            edgeTop.setSize(width, height)
            more = edgeTop.draw(canvas)
        }
        if (!edgeBottom.isFinished) {
            canvas.save()
            canvas.translate(width.toFloat(), height.toFloat())
            canvas.rotate(180f)
            edgeBottom.setSize(width, height)
            more = edgeBottom.draw(canvas) || more
            canvas.restore()
        }
        if (more) postInvalidateOnAnimation()
    }

    private var stoppingFling = false
    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean {
            stoppingFling = !scroller.isFinished
            scroller.forceFinished(true)
            return true
        }

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            copy?.let { c ->
                // A tap puts copy mode's cursor where it lands.
                c.mode.moveCursorTo(CopyPoint(cellX(e.x), c.mode.top + cellY(e.y).coerceAtLeast(0)))
                copyChanged()
                // Only to move the keyboard here: copy mode's bar works by touch, so a tap never
                // brings the phone's keyboard up over the text being chosen from.
                if (!paneFocused) host?.onTapped()
                return true
            }
            if (selecting) {
                clearSelection()
                return true
            }
            val col = cellX(e.x)
            val row = cellY(e.y)
            // Read before the tap is passed on, which may be what brings the keyboard up.
            val typingHere = paneFocused && keyboardShown()
            tappedTarget(e.x, e.y, typingHere)?.let {
                openTarget(it)
                return true
            }
            host?.onTapped()
            if (wantsMouse) {
                host?.sendMouse("press", "left", col, row)
                host?.sendMouse("release", "left", col, row)
            } else if (typingHere) {
                moveCursorTo(col, row)
            }
            return true
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            stoppingFling = false
            // Two fingers size the text or go to another pane. They don't scroll.
            if (scaling || selecting || e2.pointerCount > 1) return true
            if (keepSize && zoom > 1f) {
                panX += distanceX
                panY += distanceY
                clampPan()
                invalidate()
                return true
            }
            // Dragging up means moving towards newer lines, so the sign carries straight through.
            scrollByPixels(distanceY, e2.x, e2.y)
            return true
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            // A full-screen program scrolls on with the fling too, by the lines it's sent, as a list would.
            if (scaling || selecting || (keepSize && zoom > 1f)) return true
            lastFlingY = 0
            scroller.fling(0, 0, 0, velocityY.toInt(), 0, 0, -FLING_RANGE, FLING_RANGE)
            postOnAnimation(flingRunnable)
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            // Copy mode has a selection of its own, made with its keys.
            if (scaling || copy != null) return
            haptics.longPress()
            // Holding a link is where a phone offers to copy or share it, so it gets its own menu.
            val target = if (selecting) null else targetNear(e.x, e.y, HOLD_REACH_DP, markedOnly = false)
            if (target != null) showTargetMenu(target, cellX(e.x), cellY(e.y)) else startSelection(cellX(e.x), cellY(e.y))
        }

        /** A second tap selects the word under it. A program that takes the mouse gets the taps itself. */
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (scaling || wantsMouse || copy != null) return false
            haptics.longPress()
            startSelection(cellX(e.x), cellY(e.y))
            doubleTapAt = SystemClock.uptimeMillis()
            doubleTapRow = cellY(e.y)
            return true
        }
    })

    private var doubleTapAt = 0L
    private var doubleTapRow = -1
    /** True while the rest of a touch that already did its work is ignored. */
    private var swallowTouch = false

    /** Selects a whole row, for a third tap. */
    private fun selectLine(row: Int) {
        val terminal = session?.terminal ?: return
        terminal.selectRange(0, row, max(0, meta[GhosttyTerminal.META_COLS] - 1), row)
        selecting = true
        draggingHandle = 0
        readSelection()
        invalidate()
        updateActionMode()
    }

    private fun keyboardShown() = rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime()) == true

    /**
     * Moves the cursor to a tapped place on the line being typed, by sending the arrow keys a
     * keyboard would need. Only on the cursor's own line, which may be wrapped over several rows,
     * and never in a full-screen program, where arrow keys mean something else.
     */
    private fun moveCursorTo(col: Int, row: Int) {
        val h = host ?: return
        if (!look.tapMovesCursor || appOwnsScroll || meta[GhosttyTerminal.META_CURSOR_VISIBLE] == 0 || rowsUp() != 0) return
        val cols = meta[GhosttyTerminal.META_COLS]
        val rows = meta[GhosttyTerminal.META_ROWS]
        val cx = meta[GhosttyTerminal.META_CURSOR_X]
        val cy = meta[GhosttyTerminal.META_CURSOR_Y]
        if (cx !in 0 until cols || cy !in 0 until rows || row !in 0 until rows) return
        for (y in min(row, cy) until max(row, cy)) {
            if (cells[y * cols * CELL + 3] and GhosttyTerminal.FLAG_WRAPS == 0) return
        }
        // A tap past the end of the text goes to its end.
        var end = cols
        while (end > 0 && cells[(row * cols + end - 1) * CELL] == 0) end--
        if (row == cy) end = max(end, cx)
        val from = cy * cols + cx
        val to = row * cols + min(col, min(end, cols - 1))
        if (to == from) return
        // One key for each character between, where a wide character is two cells.
        var steps = 0
        for (i in min(from, to) until max(from, to)) {
            if (cells[i * CELL + 3] and FLAG_SPACER == 0) steps++
        }
        val key = if (to > from) RexKey.RIGHT else RexKey.LEFT
        repeat(min(steps, MAX_CURSOR_STEPS)) { h.sendKey(key) }
        blinkFrom = SystemClock.uptimeMillis()
    }

    private val flingRunnable = object : Runnable {
        override fun run() {
            if (!scroller.computeScrollOffset()) return
            val y = scroller.currY
            val dy = (lastFlingY - y).toFloat()
            val moved = scrollByPixels(dy, width / 2f, height / 2f)
            lastFlingY = y
            if (moved || y == 0) {
                postOnAnimation(this)
            } else {
                // The end of the history takes the fling's speed as a bounce, not a dead stop.
                val speed = abs(scroller.currVelocity).toInt()
                if (dy < 0f) edgeTop.onAbsorb(speed) else if (dy > 0f) edgeBottom.onAbsorb(speed)
                scroller.forceFinished(true)
            }
            // The draw that follows lets a part row at the newest line slide away.
            invalidate()
        }
    }

    private var scaling = false

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            scaling = true
            pinch = TwoFinger.Kind.Undecided
            pinchSpan = detector.currentSpan
            pinchX = detector.focusX
            pinchY = detector.focusY
            return true
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            if (pinch == TwoFinger.Kind.Undecided) {
                // Two fingers also swipe to the next pane, and no swipe keeps them exactly as far
                // apart. Nothing is sized until they are clearly pinching.
                pinch = TwoFinger.classify(detector.focusX - pinchX, detector.focusY - pinchY, detector.currentSpan - pinchSpan, TWO_FINGER_SLOP_DP * density)
                // Counting from here, so the text doesn't jump by what was moved to find out.
                return pinch == TwoFinger.Kind.Pinch
            }
            if (pinch != TwoFinger.Kind.Pinch) return false
            if (keepSize) {
                zoom = (zoom * detector.scaleFactor).coerceIn(1f, MAX_ZOOM)
                clampPan()
                invalidate()
                return true
            }
            val next = PinchSize.next(fontSizeSp, fontSizeSp * detector.scaleFactor, MIN_FONT, MAX_FONT) ?: return false
            fontSizeSp = next
            if (PinchSize.isWhole(next)) haptics.detent() else haptics.fineTick()
            readoutFadeFrom = Long.MAX_VALUE
            invalidate()
            return true
        }

        override fun onScaleEnd(detector: ScaleGestureDetector) {
            // Only a pinch changed the size. Two fingers that tapped or swiped leave the pane's size alone.
            if (!keepSize && pinch == TwoFinger.Kind.Pinch) host?.onFontSizeChanged(fontSizeSp)
            if (readoutFadeFrom == Long.MAX_VALUE) {
                readoutFadeFrom = SystemClock.uptimeMillis() + READOUT_HOLD_MS
                invalidate()
            }
            post { scaling = false }
        }
    })
    private var pinch = TwoFinger.Kind.Undecided
    private var pinchSpan = 0f
    private var pinchX = 0f
    private var pinchY = 0f

    /** While pinching, and a moment after: when the note of the text size starts to fade. 0 for no note. */
    private var readoutFadeFrom = 0L
    private val readoutText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = Color.WHITE
    }
    private val readoutBack = Paint(Paint.ANTI_ALIAS_FLAG)

    /**
     * A small note in the middle of the pane while pinching: the text size and the grid it gives.
     * It lies over the text and never moves it, and fades a moment after the fingers lift, at once
     * when the phone is set to remove animations.
     */
    private fun drawSizeReadout(canvas: Canvas) {
        if (readoutFadeFrom == 0L) return
        val since = SystemClock.uptimeMillis() - readoutFadeFrom
        val fades = android.animation.ValueAnimator.areAnimatorsEnabled()
        val alpha = when {
            since < 0 -> 1f
            fades && since < READOUT_FADE_MS -> 1f - since.toFloat() / READOUT_FADE_MS
            else -> 0f
        }
        if (alpha <= 0f) {
            readoutFadeFrom = 0L
            return
        }
        val cols = if (reportsSize) wantCols else meta[GhosttyTerminal.META_COLS]
        val rows = if (reportsSize) wantRows else meta[GhosttyTerminal.META_ROWS]
        val label = PinchSize.label(fontSizeSp, cols, rows)
        readoutText.textSize = 14 * scaledDensity
        readoutText.alpha = (255 * alpha).toInt()
        readoutBack.color = READOUT_BACK
        readoutBack.alpha = (Color.alpha(READOUT_BACK) * alpha).toInt()
        val w = readoutText.measureText(label) + 32 * density
        val h = 36 * density
        val cx = width / 2f
        val cy = height / 2f
        rect.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
        canvas.drawRoundRect(rect, h / 2, h / 2, readoutBack)
        canvas.drawText(label, cx, cy - (readoutText.ascent() + readoutText.descent()) / 2, readoutText)
        // While the fingers are down every step draws anyway; after, the fade asks for its own frames.
        if (readoutFadeFrom != Long.MAX_VALUE) {
            if (since < 0) postInvalidateDelayed(-since) else postInvalidateOnAnimation()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!interactive) return false
        // Mice and trackpads report real buttons; pass those to programs that want them.
        if (event.isFromSource(android.view.InputDevice.SOURCE_MOUSE) && wantsMouse) {
            return handleRealMouse(event)
        }
        parent?.requestDisallowInterceptTouchEvent(true)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touching = true
                targetMenu?.finish()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                touching = false
                invalidate()
            }
        }
        val ended = event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL
        if (swallowTouch) {
            if (ended) swallowTouch = false
            return true
        }
        if (draggingBar) {
            if (ended) {
                draggingBar = false
                scrollbarVisibleUntil = SystemClock.uptimeMillis() + 800
                invalidate()
            } else if (event.actionMasked == MotionEvent.ACTION_MOVE) {
                dragBarTo(event.y)
            }
            return true
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            if (onBar(event.x, event.y)) {
                scroller.forceFinished(true)
                draggingBar = true
                barGrab = event.y - barTop
                haptics.lift()
                invalidate()
                return true
            }
            // A third tap, soon after the two that selected a word, takes the whole line.
            val row = cellY(event.y)
            if (selecting && row == doubleTapRow && SystemClock.uptimeMillis() - doubleTapAt < TRIPLE_TAP_MS) {
                doubleTapAt = 0L
                selectLine(row)
                swallowTouch = true
                cancelGestures(event)
                return true
            }
        }
        scaleDetector.onTouchEvent(event)
        if (selecting && handleSelectionDrag(event)) {
            // The detector saw this touch start and won't see it end. Left waiting, it would
            // call the still finger a long press a moment later and select all over again.
            if (ended) cancelGestures(event)
            return true
        }
        // A tap to stop motion isn't a click, nor the first tap of a double tap. Still allow a
        // finger that keeps moving to take over the scroll and fling again.
        if (stoppingFling && event.actionMasked == MotionEvent.ACTION_UP) cancelGestures(event)
        else gestures.onTouchEvent(event)
        if (ended) {
            scrollRemainder = 0f
            releaseEdges()
            draggingHandle = 0
            if (selecting) updateActionMode()
        }
        return true
    }

    /** Tells the gesture detector that a touch it was following is over, so it stops its timers. */
    private fun cancelGestures(event: MotionEvent) {
        val cancel = MotionEvent.obtain(event)
        cancel.action = MotionEvent.ACTION_CANCEL
        gestures.onTouchEvent(cancel)
        cancel.recycle()
    }

    private var mouseButton = "left"

    private fun handleRealMouse(event: MotionEvent): Boolean {
        val col = cellX(event.x)
        val row = cellY(event.y)
        val button = when {
            event.isButtonPressed(MotionEvent.BUTTON_SECONDARY) -> "right"
            event.isButtonPressed(MotionEvent.BUTTON_TERTIARY) -> "middle"
            else -> "left"
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                mouseButton = button
                host?.sendMouse("press", button, col, row)
            }
            MotionEvent.ACTION_MOVE -> host?.sendMouse("motion", button, col, row)
            // No button is pressed any more by now, so release the one that went down.
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> host?.sendMouse("release", mouseButton, col, row)
        }
        return true
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (interactive && event.actionMasked == MotionEvent.ACTION_SCROLL) {
            val lines = -event.getAxisValue(MotionEvent.AXIS_VSCROLL) * 3
            scrollByPixels(lines * cellH * drawScale, event.x, event.y)
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    // Selection.

    private data class Ordered(val sx: Int, val sy: Int, val ex: Int, val ey: Int)

    private fun ordered(): Ordered =
        if (selStartY < selEndY || (selStartY == selEndY && selStartX <= selEndX)) {
            Ordered(selStartX, selStartY, selEndX, selEndY)
        } else {
            Ordered(selEndX, selEndY, selStartX, selStartY)
        }

    private val selectionBounds = IntArray(4)

    /** Reads where the selection's ends are now. A row above the screen is negative; one below is past its last. */
    private fun readSelection() {
        val terminal = session?.terminal ?: return
        if (!terminal.selectionBounds(selectionBounds)) return
        selStartX = selectionBounds[0]
        selStartY = selectionBounds[1]
        selEndX = selectionBounds[2]
        selEndY = selectionBounds[3]
    }

    private fun startSelection(x: Int, y: Int) {
        val terminal = session?.terminal ?: return
        selStartX = x
        selStartY = y
        selEndX = x
        selEndY = y
        terminal.selectRange(x, y, x, y)
        selecting = true
        // Grow to the word under the finger when there is one; otherwise a single cell is selected.
        terminal.selectWord(x, y)
        // The finger is still down, and dragging on from here moves the selection's end.
        terminal.grabSelection(first = false)
        readSelection()
        grabDx = 0f
        grabDy = 0f
        draggingHandle = 2
        invalidate()
        updateActionMode()
    }

    private var dragX = 0f
    private var dragY = 0f
    /** From the finger to the character a held handle points at. */
    private var grabDx = 0f
    private var grabDy = 0f
    private var edgeDirection = 0
    private var edgeScrolling = false

    /** Moves the held end of the selection under the finger, and scrolls while the finger rests at an edge. */
    private fun dragSelectionTo(px: Float, py: Float) {
        val terminal = session?.terminal ?: return
        dragX = px
        dragY = py
        val before = listOf(selStartX, selStartY, selEndX, selEndY)
        terminal.extendSelection(cellX(px), cellY(py))
        readSelection()
        if (before != listOf(selStartX, selStartY, selEndX, selEndY)) haptics.textStep()
        invalidate()
        val top = max(0f, originY)
        val bottom = min(height.toFloat(), originY + meta[GhosttyTerminal.META_ROWS] * cellH * drawScale)
        val zone = cellH * drawScale * 1.2f
        edgeDirection = when {
            py < top + zone && meta[GhosttyTerminal.META_SCROLL_OFFSET] > 0 && !appOwnsScroll -> -1
            py > bottom - zone && rowsUp() > 0 && !appOwnsScroll -> 1
            else -> 0
        }
        if (edgeDirection != 0 && !edgeScrolling) {
            edgeScrolling = true
            postDelayed(edgeScroll, EDGE_SCROLL_MS)
        }
    }

    private val edgeScroll = object : Runnable {
        override fun run() {
            val terminal = session?.terminal
            if (terminal == null || draggingHandle == 0 || edgeDirection == 0) {
                edgeScrolling = false
                return
            }
            scrollFrac = 0f
            terminal.scroll(edgeDirection)
            terminal.extendSelection(cellX(dragX), cellY(dragY))
            scrollbarVisibleUntil = SystemClock.uptimeMillis() + 800
            invalidate()
            postDelayed(this, EDGE_SCROLL_MS)
        }
    }

    private fun handleSelectionDrag(event: MotionEvent): Boolean {
        val s = drawScale
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val (sx, sy, ex, ey) = ordered()
                val rows = meta[GhosttyTerminal.META_ROWS]
                val reach = HANDLE_TOUCH_DP * density / 2
                val radius = HANDLE_RADIUS_DP * density
                // Each handle's point, and the middle of its round body, which is what a finger takes.
                val startPx = originX + sx * cellW * s
                val endPx = originX + (ex + 1) * cellW * s
                val startPy = originY + ((sy + 1) * cellH + scrollFrac) * s
                val endPy = originY + ((ey + 1) * cellH + scrollFrac) * s
                fun bodyX(px: Float, start: Boolean) =
                    if (SelectionHandles.hangsLeft(start, px, 2 * radius, width.toFloat())) px - radius else px + radius
                fun distance(px: Float, py: Float, row: Int, start: Boolean): Float {
                    if (row !in 0 until rows) return Float.MAX_VALUE
                    val dx = abs(event.x - bodyX(px, start))
                    val dy = abs(event.y - (py + radius))
                    return if (dx < reach && dy < reach) dx + dy else Float.MAX_VALUE
                }
                val toStart = distance(startPx, startPy, sy, start = true)
                val toEnd = distance(endPx, endPy, ey, start = false)
                draggingHandle = when {
                    toEnd < Float.MAX_VALUE && toEnd <= toStart -> 2
                    toStart < Float.MAX_VALUE -> 1
                    else -> 0
                }
                if (draggingHandle != 0) {
                    // The finger holds the body, below and beside the point. What moves is the
                    // character the point is on, so the text under the finger isn't what counts.
                    val half = cellW * s / 2
                    grabDx = (if (draggingHandle == 1) startPx + half else endPx - half) - event.x
                    grabDy = (if (draggingHandle == 1) startPy else endPy) - cellH * s / 2 - event.y
                    // The opposite end stays on its text while this one follows the finger.
                    session?.terminal?.grabSelection(first = draggingHandle == 1)
                    return true
                }
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (draggingHandle == 0) return false
                dragSelectionTo(event.x + grabDx, event.y + grabDy)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val was = draggingHandle
                draggingHandle = 0
                edgeDirection = 0
                updateActionMode()
                return was != 0
            }
        }
        return false
    }

    fun clearSelection() {
        selecting = false
        session?.terminal?.clearSelection()
        actionMode?.finish()
        actionMode = null
        invalidate()
    }

    private fun selectedText() = session?.terminal?.selectionText()

    private fun updateActionMode() {
        if (!selecting) return
        val mode = actionMode
        if (mode != null) {
            mode.invalidateContentRect()
            return
        }
        actionMode = startActionMode(object : ActionMode.Callback2() {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                menu.add(0, ID_COPY, 0, android.R.string.copy).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                menu.add(0, ID_PASTE, 1, android.R.string.paste).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
                menu.add(0, ID_SHARE, 2, "Share").setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
                menu.add(0, ID_OPEN, 2, "Open link").setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
                menu.add(0, ID_OUTPUT, 3, "Copy command output").setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
                return true
            }

            override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false

            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                when (item.itemId) {
                    ID_COPY -> selectedText()?.let { host?.copyText(it) }
                    ID_PASTE -> host?.pasteClipboard()
                    ID_SHARE -> selectedText()?.takeIf { it.isNotEmpty() }?.let { host?.shareText(it) }
                    ID_OUTPUT -> {
                        val terminal = session?.terminal
                        val (sx, sy) = ordered()
                        val row = sy.coerceIn(0, max(0, meta[GhosttyTerminal.META_ROWS] - 1))
                        val text = if (terminal?.selectOutputAt(sx, row) == true) terminal.selectionText() else null
                        if (text.isNullOrEmpty()) {
                            host?.showMessage(NO_OUTPUT_MARKS)
                        } else {
                            host?.copyText(text)
                        }
                    }
                    ID_OPEN -> selectedText()?.trim()?.let { text ->
                        val url = if (text.startsWith("http://") || text.startsWith("https://")) text else "https://$text"
                        host?.openUrl(url)
                    }
                }
                clearSelection()
                return true
            }

            override fun onDestroyActionMode(mode: ActionMode) {
                actionMode = null
                if (selecting) clearSelection()
            }

            override fun onGetContentRect(mode: ActionMode, view: View, outRect: android.graphics.Rect) {
                val s = drawScale
                val (sx, sy, ex, ey) = ordered()
                val left = originX
                val top = originY + scrollFrac * s
                // The part of the selection that is on screen, so the menu stays beside it.
                val last = max(0, meta[GhosttyTerminal.META_ROWS] - 1)
                outRect.set(
                    (left + sx * cellW * s).toInt(),
                    (top + sy.coerceIn(0, last) * cellH * s).toInt(),
                    (left + (ex + 1) * cellW * s).toInt(),
                    // The handles hang below the last line, and a menu put underneath stays off them.
                    (top + (ey.coerceIn(0, last) + 1) * cellH * s + 2 * HANDLE_RADIUS_DP * density).toInt(),
                )
            }
        }, ActionMode.TYPE_FLOATING)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        session?.removeListener(this)
        session = null
        copy?.close()
        copy = null
        copyLive = null
        actionMode?.finish()
        removeCallbacks(imageFrame)
        removeCallbacks(blinkRunnable)
        removeCallbacks(flingRunnable)
        removeCallbacks(fitWaitOver)
        removeCallbacks(findLinks)
        removeCallbacks(edgeScroll)
        opening?.let { removeCallbacks(it) }
        opening = null
        targetMenu?.finish()
        edgeScrolling = false
        linksPending = false
        scroller.forceFinished(true)
        rowNodes.clear()
        dropImages()
    }

    /**
     * The recordings of the rows on screen. A row found again in the next frame, in its old place
     * or on another line after scrolling, is drawn from its recording instead of being laid out again.
     */
    private class RowNodes {
        private var hashes = LongArray(0)
        private var nodes = arrayOfNulls<RenderNode>(0)
        private var oldHashes = LongArray(0)
        private var oldNodes = arrayOfNulls<RenderNode>(0)
        private val spare = ArrayList<RenderNode>()

        /** Starts a frame of [count] rows; the last frame's recordings stay at hand for it. */
        fun begin(count: Int) {
            val h = oldHashes
            val n = oldNodes
            oldHashes = hashes
            oldNodes = nodes
            hashes = if (h.size == count) h else LongArray(count)
            nodes = if (n.size == count) n else arrayOfNulls(count)
            hashes.fill(0L)
            nodes.fill(null)
        }

        /**
         * The last frame's recording of a row with this fingerprint, looking at the same line first.
         * Android empties recordings when it wants memory back, which it does to an app in the
         * background, so one that came back empty counts as missing and the row is drawn again.
         */
        fun reuse(row: Int, hash: Long): RenderNode? {
            var found = -1
            if (row < oldHashes.size && oldHashes[row] == hash && oldNodes[row]?.hasDisplayList() == true) {
                found = row
            } else {
                for (i in oldHashes.indices) {
                    if (oldHashes[i] == hash && oldNodes[i]?.hasDisplayList() == true) {
                        found = i
                        break
                    }
                }
            }
            if (found < 0) return null
            val node = oldNodes[found]
            oldNodes[found] = null
            keep(row, hash, node!!)
            return node
        }

        /** A recording to draw a new row into. */
        fun blank(): RenderNode = spare.removeLastOrNull() ?: RenderNode("row").apply { clipToBounds = false }

        fun keep(row: Int, hash: Long, node: RenderNode) {
            hashes[row] = hash
            nodes[row] = node
        }

        /** Ends a frame: recordings no row used become spares for the rows that change next. */
        fun end() {
            for (i in oldNodes.indices) {
                val node = oldNodes[i] ?: continue
                oldNodes[i] = null
                if (spare.size < MAX_SPARE) spare += node else node.discardDisplayList()
            }
        }

        fun clear() {
            for (node in nodes) node?.discardDisplayList()
            for (node in oldNodes) node?.discardDisplayList()
            for (node in spare) node.discardDisplayList()
            hashes = LongArray(0)
            nodes = arrayOfNulls(0)
            oldHashes = LongArray(0)
            oldNodes = arrayOfNulls(0)
            spare.clear()
        }

        private companion object {
            const val MAX_SPARE = 64
        }
    }

    companion object {
        const val MIN_FONT = 6f
        const val MAX_FONT = 32f
        private const val MAX_ZOOM = 4f
        private const val SIZE_SETTLE_MS = 450L
        /** How long the text keeps its size while the server is asked to fit the terminal. */
        private const val FIT_WAIT_MS = 1500L
        private const val LINK_DELAY_MS = 120L
        /** The character a program writes where a picture goes; the picture is drawn, not this. */
        private const val IMAGE_PLACEHOLDER = 0x10EEEE
        private const val CELL = GhosttyTerminal.CELL_INTS
        // What a picture's third int says about where it goes, lowest first.
        private const val IMAGE_UNDER_ALL = 0
        private const val IMAGE_UNDER_TEXT = 1
        private const val IMAGE_OVER_TEXT = 2
        // The parts of a row to draw.
        private const val ROW_BACKGROUNDS = 1
        private const val ROW_TEXT = 2
        private const val EDGE_SCROLL_MS = 45L
        private const val MAX_CURSOR_STEPS = 400
        private const val RULER = "MMMMMMMMMMMMMMMMMMMMMMMMMMMMMMMM"
        private const val HASH_SEED = -0x340d631b7bdddcdbL
        private const val HASH_PRIME = 0x100000001b3L
        private const val DECORATIONS = FLAG_UNDERLINE or FLAG_STRIKE or FLAG_OVERLINE
        /** What must match for two cells to be drawn in one run of text. */
        private const val RUN_STYLE = FLAG_BOLD or FLAG_ITALIC or FLAG_FAINT or DECORATIONS or UNDERLINE_MASK
        /** Flags that make even an empty cell draw something. */
        private const val DRAWN_WHEN_EMPTY = FLAG_INVERSE or FLAG_SELECTED or DECORATIONS
        private const val REFLOW_FADE_MS = 160L
        private const val SCROLLBAR_FADE_MS = 250L
        private const val MAX_ARROWS_PER_MOVE = 8
        private const val MIN_BLINK_MS = 100
        private const val MAX_BLINK_MS = 2000
        /** Half the width of a handle as drawn. */
        private const val HANDLE_RADIUS_DP = 11f
        /** How long the note of the text size stays after a pinch, and how long it takes to fade. */
        private const val READOUT_HOLD_MS = 450L
        private const val READOUT_FADE_MS = 200L
        private const val READOUT_BACK = 0xE0303033.toInt()
        /** The square around a handle's body that a finger can take it by. */
        private const val HANDLE_TOUCH_DP = 48f
        private const val FLING_RANGE = 200_000
        private const val ID_COPY = 1
        private const val ID_PASTE = 2
        private const val ID_OPEN = 3
        private const val ID_OUTPUT = 4
        private const val ID_SHARE = 5
        private const val ID_SELECT = 6
        /** How far from a link a tap still opens it: about the width of a fingertip's wobble. */
        private const val TAP_REACH_DP = 14f
        /** The same in a program that takes the mouse, where only a tap right on a link opens it. */
        private const val MOUSE_REACH_DP = 3f
        private const val HOLD_REACH_DP = 6f
        /** Long enough to see which link was taken, short enough not to feel slow. */
        private const val OPEN_DELAY_MS = 110L
        private const val FLASH_MS = 380L
        /** How far two fingers move before they are taken to be pinching or swiping. The screen around the pane uses the same. */
        const val TWO_FINGER_SLOP_DP = 16f

        /** How much of the selection's color shows over a picture it crosses. */
        private const val SELECTION_OVER_PICTURE_ALPHA = 0x73

        /** The weight that makes a conic curve a quarter of a circle. */
        private const val QUARTER_CIRCLE = 0.70710677f
        private const val TRIPLE_TAP_MS = 450L
        private const val BAR_MIN_DP = 40f
        private const val BAR_TOUCH_DP = 32f
        private const val SEARCH_MATCH = 0x66F59E0B
        private const val SEARCH_SELECTED = 0xB3F97316.toInt()
        const val NO_OUTPUT_MARKS = "This shell doesn't mark command output. \"Set up prompt jumps\" in the command menu turns that on."
    }
}
