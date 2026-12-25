package dev.compy.ui.chat

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import dev.compy.PaneDrafts
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatSendTest {
    private val drafts = PaneDrafts()
    private val field = drafts.field("host", "pane", chat = true)

    @Test
    fun unconfirmedSendLeavesTheOriginalTextForRetry() = runBlocking {
        field.setTextAndPlaceCursorAtEnd("  retry me  ")
        assertFalse(drafts.sendChat("host", "pane", attached = false) { false })
        assertEquals("  retry me  ", drafts.get("host", "pane", chat = true))
        assertTrue(drafts.sendChat("host", "pane", attached = false) { it == "retry me" })
        assertEquals("", field.text.toString())
    }

    @Test
    fun returningWhileSendingCannotSendTwiceOrLoseLaterEdits() = runBlocking {
        field.setTextAndPlaceCursorAtEnd("first")
        val ack = CompletableDeferred<Boolean>()
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            drafts.sendChat("host", "pane", attached = false) { ack.await() }
        }
        assertFalse(drafts.sendChat("host", "pane", attached = false) { error("sent twice") })
        drafts.field("host", "pane", chat = true).setTextAndPlaceCursorAtEnd("first ")
        ack.complete(true)
        assertTrue(pending.await())
        assertFalse(drafts.sending("host", "pane", chat = true))
        assertEquals("first ", field.text.toString())
    }

    @Test
    fun aBlankChatCanOnlySendWithAttachments() = runBlocking {
        assertFalse(drafts.sendChat("host", "pane", attached = false) { error("empty send") })
        assertTrue(drafts.sendChat("host", "pane", attached = true) { it.isEmpty() })
    }
}
