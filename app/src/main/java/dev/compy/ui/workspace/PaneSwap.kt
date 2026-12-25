package dev.compy.ui.workspace

import dev.compy.rex.FractionRect
import kotlin.math.abs
import kotlin.math.sign

/**
 * One pane taking another's place while one pane fills the window: by a swipe, from the map, or
 * by a zoom moved elsewhere. [dx] and [dy] are -1, 0 or 1, the way the new pane lies from the
 * old one in the layout, which is the side it comes in from.
 */
internal data class PaneSwap(val from: String, val to: String, val dx: Int, val dy: Int)

/**
 * The swap between the pane filling the window before and the one filling it now. Null when
 * either is missing from the layout, as for a pane that was closed, which leaves the way closed
 * panes do. Panes in a row come in from the side, panes in a column from above or below.
 */
internal fun paneSwap(from: String, to: String, panes: List<Pair<String, FractionRect>>): PaneSwap? {
    val a = panes.firstOrNull { it.first == from }?.second ?: return null
    val b = panes.firstOrNull { it.first == to }?.second ?: return null
    val x = (b.x + b.w / 2) - (a.x + a.w / 2)
    val y = (b.y + b.h / 2) - (a.y + a.h / 2)
    return if (abs(x) >= abs(y)) PaneSwap(from, to, x.sign.toInt(), 0) else PaneSwap(from, to, 0, y.sign.toInt())
}

/** Remembers which pane filled the window, to tell a change from one pane to another from a zoom in or out. */
internal class PaneSwaps {
    private var last: String? = null
    private var current: PaneSwap? = null

    /** The swap that brought [zoomed], kept for as long as it fills the window; null with every pane shown. */
    fun next(zoomed: String?, panes: List<Pair<String, FractionRect>>): PaneSwap? {
        if (zoomed != last) {
            val before = last
            last = zoomed
            current = if (zoomed != null && before != null) paneSwap(before, zoomed, panes) else null
        }
        return current
    }
}
