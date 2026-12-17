package dev.compy.ui.workspace

import dev.compy.term.CopyGrid
import dev.compy.term.CopyKey
import dev.compy.term.CopyKind
import dev.compy.term.CopyMode
import dev.compy.term.CopyPoint
import dev.compy.term.CopyState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The bar's buttons are copy mode's own keys; these check that what it shows follows the mode. */
class CopyModeBarTest {
    private object Grid : CopyGrid {
        val text = listOf("one two three", "four five")
        override val cols = 16
        override val rows get() = text.size
        override fun cp(x: Int, y: Int) = text[y].getOrNull(x)?.code ?: 0
        override fun spacer(x: Int, y: Int) = false
        override fun wrapped(y: Int) = false
    }

    private fun mode() = CopyMode(Grid, CopyPoint(), 0, 2)
    private fun CopyMode.press(c: Char) = key(CopyKey.Typed(c.code))

    @Test
    fun eachButtonLightsItsKindAndASecondTapDropsIt() {
        val m = mode()
        assertNull(CopyState.of(m).selection)
        m.press('v')
        assertEquals(CopyKind.Character, CopyState.of(m).selection)
        m.press('V')
        assertEquals(CopyKind.Line, CopyState.of(m).selection)
        m.key(CopyKey.Ctrl('v'))
        assertEquals(CopyKind.Rectangle, CopyState.of(m).selection)
        m.key(CopyKey.Ctrl('v'))
        assertNull(CopyState.of(m).selection)
    }

    @Test
    fun theNoteSaysWhatTheKeysWaitFor() {
        val m = mode()
        assertEquals("Tap the text to move the cursor, then start a selection", copyNote(CopyState.of(m)))
        m.press('v')
        assertEquals("Tap where the selection should end", copyNote(CopyState.of(m)))
        m.press('3')
        assertEquals("Times: 3", copyNote(CopyState.of(m)))
        m.key(CopyKey.Escape)
        m.press('/')
        assertTrue(CopyState.of(m).searching)
        assertEquals("Type what to search for", copyNote(CopyState.of(m)))
        m.press('f')
        assertEquals("Search: f", copyNote(CopyState.of(m)))
    }

    @Test
    fun aSearchWithNoMatchSaysSo() {
        val m = mode()
        m.press('/')
        "zzz".forEach { m.press(it) }
        m.key(CopyKey.Enter)
        val state = CopyState.of(m)
        assertFalse(state.searching)
        assertEquals("Not found", copyNote(state))
    }
}
