package dev.compy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnreadWindowsTest {
    private val marks = UnreadWindows()
    private val first = WindowKey("host", "session", "1")

    @Test
    fun clearsOnlyOnReturnToWindow() {
        marks.visit(first)
        marks.toggle(first)
        marks.visit(first)
        assertTrue(first in marks)
        marks.visit(first.copy(windowId = "2"))
        assertTrue(first in marks)
        marks.visit(first)
        assertFalse(first in marks)
    }

    @Test
    fun returningFromThePhoneListCountsEvenForTheSameWindow() {
        marks.visit(first)
        marks.toggle(first)
        marks.leave()
        assertTrue(first in marks)
        marks.visit(first)
        assertFalse(first in marks)
    }

    @Test
    fun marksAreLocalAndScopedToServerAndSession() {
        marks.toggle(first)
        assertFalse(first in UnreadWindows())
        marks.visit(first.copy(serverId = "other"))
        marks.visit(first.copy(sessionId = "other"))
        assertTrue(first in marks)
        marks.toggle(first)
        assertFalse(first in marks)
    }
}
