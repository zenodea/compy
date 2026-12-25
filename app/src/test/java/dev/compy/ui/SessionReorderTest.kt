package dev.compy.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionReorderTest {
    // Three sessions on screen: a is 100 tall, b 300 (it has windows), c 100.
    private val slots = listOf(SessionSlot("a", 0f, 100f), SessionSlot("b", 100f, 400f), SessionSlot("c", 400f, 500f))
    private val order = listOf("a", "b", "c")

    @Test
    fun staysPutUntilTheMiddleOfANeighbourIsPassed() {
        // a's middle at 240 hasn't passed b's middle at 250.
        assertNull(reorderStep(order, slots, "a", 240f))
        assertEquals(listOf("b", "a", "c"), reorderStep(order, slots, "a", 260f))
    }

    @Test
    fun movesUpPastTheOneAbove() {
        assertNull(reorderStep(order, slots, "c", 260f))
        assertEquals(listOf("a", "c", "b"), reorderStep(order, slots, "c", 240f))
    }

    @Test
    fun waitsWhileTheListStillShowsTheOldOrder() {
        // Swapped to b, a, c, but the list hasn't been laid out again yet.
        assertNull(reorderStep(listOf("b", "a", "c"), slots, "a", 450f))
    }

    @Test
    fun judgesOnlyBySessionsOnScreen() {
        // d is scrolled out of sight; with nothing below c on screen, c can't move down.
        val withHidden = listOf("a", "b", "c", "d")
        assertNull(reorderStep(withHidden, slots, "c", 900f))
        assertEquals(listOf("a", "c", "b", "d"), reorderStep(withHidden, slots, "c", 200f))
    }

    @Test
    fun ignoresASessionThatIsGone() {
        assertNull(reorderStep(order, slots, "x", 0f))
    }
}
