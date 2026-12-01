package dev.compy.term

/**
 * An underline's own color (SGR 58) sits in a cell's flags above everything else, five bits to a
 * channel with red on top. The native side packs it there, so a cell stays four numbers.
 */
internal const val UNDERLINE_COLOR_SHIFT = 17
internal const val UNDERLINE_COLOR_MASK = -1 shl UNDERLINE_COLOR_SHIFT

/** The color a program gave a cell's underline, or 0 when the underline has the text's color. */
internal fun underlineColor(flags: Int): Int {
    val packed = flags ushr UNDERLINE_COLOR_SHIFT
    if (packed == 0) return 0
    // Five bits spread over eight, so the brightest stays the brightest.
    fun channel(shift: Int): Int = ((packed shr shift) and 31).let { (it shl 3) or (it shr 2) }
    return (0xFF shl 24) or (channel(10) shl 16) or (channel(5) shl 8) or channel(0)
}
