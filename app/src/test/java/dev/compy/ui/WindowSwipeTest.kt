package dev.compy.ui

import dev.compy.WindowKey
import dev.compy.rex.WindowView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowSwipeTest {
    @Test fun verticalAndDiagonalScrollCannotArmActions() {
        assertFalse(horizontalIntent(-124f, 396f))
        assertFalse(horizontalIntent(120f, -120f))
        assertFalse(horizontalIntent(0f, 0f))
        assertTrue(horizontalIntent(-120f, 15f))
        assertTrue(horizontalIntent(120f, -15f))
    }

    @Test fun pinsOnlyReorderTheirOwnSessionAndPreserveOrderWithinEachGroup() {
        val windows = listOf("a", "b", "c", "d").map { WindowView(it, it, null, null, emptyList()) }
        val pins = setOf("d", "b").map { WindowKey("host", "session", it).pinId }.toSet()
        assertEquals(listOf("b", "d", "a", "c"), windows.pinnedFirst("host", "session", pins).map { it.id })
        assertEquals(windows, windows.pinnedFirst("other", "session", pins))
        assertEquals(windows, windows.pinnedFirst("host", "other", pins))
        assertEquals(listOf("a", "b", "c", "d"), windows.map { it.id })
    }
}
