package dev.compy.term

import dev.compy.rex.RexKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Renux's copy mode tests, case for case, so the port moves the cursor exactly as the original does. */
class CopyModeTest {
    private class Fixture(val text: List<String>, var wrap: Int? = null) : CopyGrid {
        override val cols = 16
        override val rows get() = text.size
        override fun cp(x: Int, y: Int) = text[y].getOrNull(x)?.code ?: 0
        override fun spacer(x: Int, y: Int) = false
        override fun wrapped(y: Int) = wrap == y
    }

    private fun CopyMode.type(text: String) = text.forEach { key(CopyKey.Typed(it.code)) }
    private fun CopyMode.press(c: Char) = key(CopyKey.Typed(c.code))

    @Test
    fun countsWordsPunctuationBigWordsAndBoundedMotions() {
        val m = CopyMode(Fixture(listOf("  one,two three", "second", "", "last")), CopyPoint(), 0, 2)
        m.move(CopyMotion.FirstNonblank)
        assertEquals(2, m.cursor.x)
        m.move(CopyMotion.WordForward)
        assertEquals(5, m.cursor.x)
        m.move(CopyMotion.WordEnd)
        assertEquals(8, m.cursor.x)
        m.move(CopyMotion.BigWordBackward)
        assertEquals(2, m.cursor.x)
        m.move(CopyMotion.BigWordEnd)
        assertEquals(8, m.cursor.x)
        m.move(CopyMotion.WordForward)
        assertEquals(10, m.cursor.x)
        m.press('2')
        m.press('j')
        assertEquals(2, m.cursor.y)
        assertEquals(1, m.top)
        m.move(CopyMotion.ParagraphDown)
        assertEquals(3, m.cursor.y)
        m.move(CopyMotion.ParagraphUp)
        assertEquals(2, m.cursor.y)
        m.move(CopyMotion.Top)
        m.move(CopyMotion.Left)
        assertEquals(0, m.cursor.x)
        m.digit(1)
        m.digit(0)
        m.move(CopyMotion.Down)
        assertEquals(3, m.cursor.y)
    }

    @Test
    fun wrappedLinesLineSelectionsRectanglesAndSwappingEnds() {
        val m = CopyMode(Fixture(listOf("0123456789abcdef", "continuation", "next"), wrap = 0), CopyPoint(4, 0), 0, 2)
        m.select(CopyKind.Line)
        m.move(CopyMotion.LineEnd)
        val s = m.selection()!!
        assertEquals(CopyPoint(), s.start)
        assertEquals(CopyPoint(15, 1), s.end)
        m.move(CopyMotion.LineStart)
        assertEquals(CopyPoint(), m.cursor)
        m.select(CopyKind.Rectangle)
        m.move(CopyMotion.Down)
        m.swap()
        assertEquals(CopyPoint(4, 0), m.cursor)
        assertTrue(m.selection()!!.rectangle)
        m.select(CopyKind.Rectangle)
        assertNull(m.selection())
    }

    @Test
    fun searchDirectionsRepeatCancelMissingMatchesFindAndTillRepeat() {
        val m = CopyMode(Fixture(listOf("a-b-c-b-d-b", "search needle", "needle again")), CopyPoint(), 0, 2)
        m.press('f')
        m.press('b')
        assertEquals(2, m.cursor.x)
        m.press(';')
        assertEquals(6, m.cursor.x)
        m.press(',')
        assertEquals(2, m.cursor.x)
        m.moveCursorTo(CopyPoint())
        m.press('t')
        m.press('b')
        assertEquals(1, m.cursor.x)
        m.press(';')
        assertEquals(5, m.cursor.x)
        m.press('/')
        m.type("needle")
        m.key(CopyKey.Enter)
        assertEquals(CopyPoint(7, 1), m.cursor)
        m.press('n')
        assertEquals(2, m.cursor.y)
        m.press('N')
        assertEquals(1, m.cursor.y)
        m.startSearch(true)
        m.press('x')
        m.key(CopyKey.Escape)
        assertEquals("needle", m.query)
        m.startSearch(true)
        m.press('x')
        m.key(CopyKey.Enter)
        assertTrue(m.notFound)
        assertEquals("not found", m.status())
    }

    @Test
    fun wideCellsAreOneCursorStopAndScreenAndPageMotionsClamp() {
        val wide = object : CopyGrid {
            override val cols = 5
            override val rows = 20
            override fun cp(x: Int, y: Int) = if (x == 1) 0x754c else 'x'.code
            override fun spacer(x: Int, y: Int) = x == 2
            override fun wrapped(y: Int) = false
        }
        val m = CopyMode(wide, CopyPoint(), 0, 6)
        m.move(CopyMotion.Right)
        m.move(CopyMotion.Right)
        assertEquals(3, m.cursor.x)
        m.move(CopyMotion.Left)
        assertEquals(1, m.cursor.x)
        m.move(CopyMotion.ScreenBottom)
        assertEquals(5, m.cursor.y)
        m.move(CopyMotion.HalfDown)
        assertEquals(8, m.cursor.y)
        assertEquals(3, m.top)
        m.move(CopyMotion.PageDown)
        assertEquals(14, m.cursor.y)
        m.move(CopyMotion.Bottom)
        assertEquals(19, m.cursor.y)
        m.move(CopyMotion.ScreenTop)
        assertEquals(14, m.cursor.y)
        m.move(CopyMotion.ScreenMiddle)
        assertEquals(17, m.cursor.y)
        m.key(CopyKey.PageUp)
        assertEquals(11, m.cursor.y)
        m.key(CopyKey.PageDown)
        assertEquals(17, m.cursor.y)
    }

    @Test
    fun newlinesDelimitWordsButSoftWrapsDoNot() {
        val f = Fixture(listOf("abcdefghijklmnop", "qrstuvwxyz", "", "next q"))
        val m = CopyMode(f, CopyPoint(), 0, 2)
        m.move(CopyMotion.WordForward)
        assertEquals(CopyPoint(0, 1), m.cursor)
        m.move(CopyMotion.WordBackward)
        assertEquals(CopyPoint(), m.cursor)
        f.wrap = 0
        m.move(CopyMotion.WordEnd)
        assertEquals(CopyPoint(9, 1), m.cursor)
        m.moveCursorTo(CopyPoint(8, 2))
        m.move(CopyMotion.FirstNonblank)
        assertEquals(CopyPoint(0, 2), m.cursor)
        m.digit(1)
        m.move(CopyMotion.Bottom)
        assertEquals(CopyPoint(), m.cursor)
        m.move(CopyMotion.Bottom)
        m.press('f')
        // The character after f is the one to find, even when it is q.
        assertEquals(CopyResult.Stay, m.press('q'))
        assertEquals(5, m.cursor.x)
    }

    @Test
    fun reverseSearchWrapsBackspaceEditsAndTheLeavingKeysDoWhatTheySay() {
        val m = CopyMode(Fixture(listOf("one needle", "middle", "needle last")), CopyPoint(), 0, 2)
        m.press('?')
        m.type("needlex")
        assertEquals("?needlex", m.status())
        m.key(CopyKey.Backspace)
        m.key(CopyKey.Enter)
        assertEquals(CopyPoint(0, 2), m.cursor)
        m.press('n')
        assertEquals(CopyPoint(4, 0), m.cursor)
        m.press('N')
        assertEquals(CopyPoint(0, 2), m.cursor)
        assertEquals(CopyResult.Yank, m.press('D'))
        assertEquals(CopyPoint(10, 2), m.selection()!!.end)
        assertEquals(CopyResult.Yank, m.key(CopyKey.Enter))
        assertEquals(CopyResult.Yank, m.press('y'))
        assertEquals(CopyResult.Exit, m.press('q'))
        assertEquals(CopyResult.Exit, m.key(CopyKey.Escape))
    }

    @Test
    fun followsAHandScrollAndATap() {
        val m = CopyMode(Fixture(List(40) { "row $it" }), CopyPoint(0, 39), 30, 10)
        m.scrolledTo(5)
        assertEquals(5, m.top)
        // The cursor comes into view with the rows, on the nearest one.
        assertEquals(14, m.cursor.y)
        m.scrolledTo(100)
        assertEquals(30, m.top)
        m.moveCursorTo(CopyPoint(99, 99))
        assertEquals(CopyPoint(15, 39), m.cursor)
    }

    @Test
    fun readsKeysFromTheKeyboardAndTheKeyBar() {
        assertEquals(CopyKey.Escape, CopyKey.of(RexKey("escape")))
        assertEquals(CopyKey.Left, CopyKey.of(RexKey("arrow_left")))
        assertEquals(CopyKey.PageDown, CopyKey.of(RexKey("page_down")))
        assertEquals(CopyKey.Ctrl('v'), CopyKey.of(RexKey("key_v", mods = "ctrl")))
        assertEquals(CopyKey.Ctrl('u'), CopyKey.of(RexKey("key_u", mods = "shift+ctrl")))
        assertEquals(CopyKey.Typed('$'.code), CopyKey.of(RexKey("digit_4", mods = "shift", text = "$")))
        assertEquals(CopyKey.Typed('V'.code), CopyKey.of(RexKey("key_v", mods = "shift")))
        assertEquals(CopyKey.Typed('j'.code), CopyKey.of(RexKey("key_j")))
        assertEquals(CopyKey.Typed('7'.code), CopyKey.of(RexKey("digit_7")))
        // A key coming back up does nothing, and neither does one copy mode has no use for.
        assertNull(CopyKey.of(RexKey("key_j", action = "release")))
        assertNull(CopyKey.of(RexKey("f5")))
        assertEquals(CopyMotion.HalfUp, CopyMode.motionFor(CopyKey.Ctrl('u')))
        assertEquals(CopyMotion.BigWordEnd, CopyMotion.of("WORD_end"))
        assertNull(CopyMotion.of("sideways"))
    }
}
