package dev.compy.term

import kotlin.math.pow

/**
 * The arithmetic behind the selection's handles, kept apart from the view so it can be tested.
 *
 * A handle is drawn like Android's own: a round body hanging below the line, with a square corner
 * whose point sits on the selection's end. The start's body hangs to the left of its point and the
 * end's to the right, unless that would put it past the edge of the view, where it turns around.
 */
internal object SelectionHandles {
    /** Whether a handle's body hangs to the left of its point, given where the point is on screen. */
    fun hangsLeft(start: Boolean, pointX: Float, bodyWidth: Float, viewWidth: Float): Boolean =
        if (start) pointX - bodyWidth >= 0f else pointX + bodyWidth > viewWidth

    /**
     * The handle's color: the app's accent, made lighter or darker only as far as it takes to stand
     * out against the terminal's background. A dark accent on a black terminal would be lost.
     */
    fun color(accent: Int, background: Int): Int {
        val bg = background or OPAQUE
        val base = accent or OPAQUE
        val towardWhite = luminance(bg) < 0.5
        var color = base
        var step = 0
        while (contrast(color, bg) < MIN_CONTRAST && step < 10) {
            step++
            color = blend(base, if (towardWhite) WHITE else BLACK, step / 10f)
        }
        return color
    }

    /** How far apart two colors are in brightness, from 1 (the same) to 21 (black on white). */
    fun contrast(a: Int, b: Int): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    private fun luminance(color: Int): Double {
        fun channel(shift: Int): Double {
            val c = ((color shr shift) and 0xFF) / 255.0
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }

    private fun blend(from: Int, to: Int, t: Float): Int {
        fun mix(shift: Int): Int {
            val a = (from shr shift) and 0xFF
            val b = (to shr shift) and 0xFF
            return (a + (b - a) * t).toInt().coerceIn(0, 255) shl shift
        }
        return OPAQUE or mix(16) or mix(8) or mix(0)
    }

    private const val OPAQUE = 0xFF000000.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val BLACK = 0xFF000000.toInt()
    /** What a graphic needs to be seen clearly, by the usual accessibility rule. */
    private const val MIN_CONTRAST = 3.0
}
