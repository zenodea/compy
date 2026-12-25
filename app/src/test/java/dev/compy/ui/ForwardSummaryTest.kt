package dev.compy.ui

import dev.compy.rex.ForwardInfo
import dev.compy.rex.ForwardState
import dev.compy.rex.ForwardTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ForwardSummaryTest {
    private fun forward(port: Int, state: ForwardState = ForwardState.Open) =
        ForwardInfo("s|localhost|$port", "s", ForwardTarget("localhost", port), port, state, 0)

    @Test
    fun noForwardsSayNothing() {
        assertNull(forwardSummary(emptyList()))
    }

    @Test
    fun theForwardedPortsAreNamed() {
        assertEquals("Forwarding port 3000", forwardSummary(listOf(forward(3000))))
        assertEquals("Forwarding ports 3000, 5173", forwardSummary(listOf(forward(5173), forward(3000))))
        assertEquals("Forwarding ports 1, 2, 3, 4…", forwardSummary((1..6).map { forward(it) }))
    }

    @Test
    fun aDroppedConnectionIsMentioned() {
        assertEquals("Forwarding port 3000, reconnecting…", forwardSummary(listOf(forward(3000, ForwardState.Reconnecting("gone")))))
    }
}
