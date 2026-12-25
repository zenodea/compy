package dev.compy.ui.workspace

import dev.compy.rex.FractionRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PaneSwapTest {
    // a | b over a full-width c.
    private val panes = listOf(
        "a" to FractionRect(0f, 0f, 0.5f, 0.5f),
        "b" to FractionRect(0.5f, 0f, 0.5f, 0.5f),
        "c" to FractionRect(0f, 0.5f, 1f, 0.5f),
    )

    @Test
    fun comesInFromTheSideThePaneLiesOn() {
        assertEquals(PaneSwap("a", "b", 1, 0), paneSwap("a", "b", panes))
        assertEquals(PaneSwap("b", "a", -1, 0), paneSwap("b", "a", panes))
        assertEquals(PaneSwap("a", "c", 0, 1), paneSwap("a", "c", panes))
        assertEquals(PaneSwap("c", "b", 0, -1), paneSwap("c", "b", panes))
    }

    @Test
    fun aPaneNoLongerInTheLayoutIsNoSwap() {
        assertNull(paneSwap("gone", "a", panes))
        assertNull(paneSwap("a", "gone", panes))
    }

    @Test
    fun onlyAChangeFromOneFillingPaneToAnotherIsASwap() {
        val swaps = PaneSwaps()
        assertNull(swaps.next(null, panes))
        // Zooming in glides; it isn't a swap.
        assertNull(swaps.next("a", panes))
        val swap = swaps.next("b", panes)
        assertEquals(PaneSwap("a", "b", 1, 0), swap)
        // Kept for as long as b fills the window, so a redraw doesn't play it again or drop it.
        assertEquals(swap, swaps.next("b", panes))
        // Showing every pane again glides back too.
        assertNull(swaps.next(null, panes))
        assertNull(swaps.next("c", panes))
    }

    @Test
    fun panesWithTheSameNameAreNumbered() {
        val map = listOf(
            MapPane("a", FractionRect(0f, 0f, 0.5f, 1f), false),
            MapPane("b", FractionRect(0.5f, 0f, 0.5f, 0.5f), false),
            MapPane("c", FractionRect(0.5f, 0.5f, 0.5f, 0.5f), false),
            MapPane("d", FractionRect(0.2f, 0.2f, 0.3f, 0.3f), true),
        )
        val labels = mapLabels(map, mapOf("a" to "nu", "b" to "vim", "c" to "nu", "d" to " "))
        assertEquals(mapOf("a" to "nu 1", "b" to "vim", "c" to "nu 2", "d" to "Pane"), labels)
    }
}
