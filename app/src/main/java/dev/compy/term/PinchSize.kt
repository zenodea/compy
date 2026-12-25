package dev.compy.term

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * How pinching steps a terminal's text size: in quarters of a point, each step felt as a light
 * tick and each whole size as a firmer one, with a small note of the size and the grid it gives.
 */
internal object PinchSize {
    const val STEP = 0.25f

    /** The size a pinch has reached from [current], on the quarter steps, or null while it is still short of the next. */
    fun next(current: Float, pinched: Float, min: Float, max: Float): Float? {
        val raw = pinched.coerceIn(min, max)
        if (abs(raw - current) < STEP) return null
        val stepped = ((raw / STEP).roundToInt() * STEP).coerceIn(min, max)
        return stepped.takeIf { it != current }
    }

    fun isWhole(size: Float) = size == size.roundToInt().toFloat()

    /** What the note says, such as "14 sp · 48×20". */
    fun label(size: Float, cols: Int, rows: Int): String {
        val shown = if (isWhole(size)) size.roundToInt().toString() else size.toString().trimEnd('0')
        return if (cols > 0 && rows > 0) "$shown sp · $cols×$rows" else "$shown sp"
    }
}
