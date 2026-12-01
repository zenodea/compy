package dev.compy.term

import org.junit.Assert.assertEquals
import org.junit.Test

class UnderlineColorTest {
    private fun packed(r: Int, g: Int, b: Int) = ((r shr 3 shl 10) or (g shr 3 shl 5) or (b shr 3)) shl UNDERLINE_COLOR_SHIFT

    @Test fun anUnderlineWithNoColorOfItsOwnHasTheTexts() {
        assertEquals(0, underlineColor(0))
        // Every flag below the color, set.
        assertEquals(0, underlineColor(UNDERLINE_COLOR_MASK.inv()))
    }

    @Test fun readsTheColorWhateverElseTheCellHas() {
        assertEquals(0xFFFF0000.toInt(), underlineColor(packed(255, 0, 0)))
        assertEquals(0xFFFFFFFF.toInt(), underlineColor(packed(255, 255, 255) or UNDERLINE_COLOR_MASK.inv()))
        assertEquals(0xFF00FF00.toInt(), underlineColor(packed(0, 255, 0) or 64))
    }

    @Test fun staysWithinAStepOfTheColorAsked() {
        val color = underlineColor(packed(0xF3, 0x8B, 0xA8))
        assertEquals(0xF3.toDouble(), (color shr 16 and 255).toDouble(), 8.0)
        assertEquals(0x8B.toDouble(), (color shr 8 and 255).toDouble(), 8.0)
        assertEquals(0xA8.toDouble(), (color and 255).toDouble(), 8.0)
    }
}
