package dev.compy.term

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelectionHandlesTest {
    @Test fun startHangsLeftUnlessAtTheEdge() {
        assertTrue(SelectionHandles.hangsLeft(start = true, pointX = 200f, bodyWidth = 58f, viewWidth = 1000f))
        assertFalse(SelectionHandles.hangsLeft(start = true, pointX = 30f, bodyWidth = 58f, viewWidth = 1000f))
    }

    @Test fun endHangsRightUnlessAtTheEdge() {
        assertFalse(SelectionHandles.hangsLeft(start = false, pointX = 200f, bodyWidth = 58f, viewWidth = 1000f))
        assertTrue(SelectionHandles.hangsLeft(start = false, pointX = 980f, bodyWidth = 58f, viewWidth = 1000f))
    }

    @Test fun aClearAccentIsKept() {
        val light = 0xFFAAC7FF.toInt()
        assertEquals(light, SelectionHandles.color(light, 0xFF000000.toInt()))
    }

    @Test fun aDarkAccentIsLightenedOnABlackTerminal() {
        val dark = 0xFF1B3A6B.toInt()
        val shown = SelectionHandles.color(dark, 0xFF000000.toInt())
        assertTrue(SelectionHandles.contrast(shown, 0xFF000000.toInt()) >= 3.0)
    }

    @Test fun aLightAccentIsDarkenedOnAWhiteTerminal() {
        val pale = 0xFFE0E8FF.toInt()
        val shown = SelectionHandles.color(pale, 0xFFFFFFFF.toInt())
        assertTrue(SelectionHandles.contrast(shown, 0xFFFFFFFF.toInt()) >= 3.0)
    }

    @Test fun contrastOfBlackOnWhiteIsTwentyOne() {
        assertEquals(21.0, SelectionHandles.contrast(0xFF000000.toInt(), 0xFFFFFFFF.toInt()), 0.01)
    }
}
