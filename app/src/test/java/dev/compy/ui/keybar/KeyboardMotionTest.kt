package dev.compy.ui.keybar

import org.junit.Assert.assertEquals
import org.junit.Test

class KeyboardMotionTest {
    @Test fun openingAndClosingUseTheSamePixelsAndStopAtTheNavigationBar() {
        val positions = listOf(0, 30, 60, 260, 460, 660, 860)
        val expected = listOf(0, 0, 0, 32, 64, 96, 128)
        assertEquals(expected, positions.map { visibleKeyHeight(128, it, 60, 0, 860) })
        assertEquals(expected, positions.map { visibleKeyHeight(128, it, 60, 860, 0) })
    }

    @Test fun noCorrectionWhenChangingKeyboardHeightOrOpeningWithoutAnimation() {
        assertEquals(128, visibleKeyHeight(128, 500, 60, 420, 860))
        assertEquals(128, visibleKeyHeight(128, 860, 60, 0, 0))
        assertEquals(0, visibleKeyHeight(128, 0, 0, 0, 0))
    }
}
