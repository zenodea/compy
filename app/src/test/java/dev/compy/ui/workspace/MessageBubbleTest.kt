package dev.compy.ui.workspace

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import dev.compy.PaneDrafts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageBubbleTest {
    @Test fun staysOverTheTargetAndInsideTheSpaceAboveTheKeyboard() {
        val room = IntSize(800, 360)
        val bubble = IntSize(400, 200)
        assertEquals(IntOffset(200, 80), bubbleOffset(Offset(400f, 180f), bubble, room))
        assertEquals(IntOffset.Zero, bubbleOffset(Offset(60f, 70f), bubble, room))
        assertEquals(IntOffset(400, 160), bubbleOffset(Offset(730f, 740f), bubble, room))
    }

    @Test fun draftsAreSeparatePerHostPaneAndEditorAndSurviveReopening() {
        val drafts = PaneDrafts()
        drafts.field("a", "p").setTextAndPlaceCursorAtEnd("unfinished")
        drafts.markSending("a", "p", true)
        assertEquals("unfinished", drafts.field("a", "p").text.toString())
        assertTrue(drafts.sending("a", "p"))
        assertFalse(drafts.sending("a", "p", chat = true))
        assertEquals("", drafts.get("a", "q"))
        assertEquals("", drafts.get("a", "p", chat = true))
        assertEquals("", drafts.get("b", "p"))
        drafts.forgetServer("a")
        assertEquals("", drafts.get("a", "p"))
        assertFalse(drafts.sending("a", "p"))
    }
}
