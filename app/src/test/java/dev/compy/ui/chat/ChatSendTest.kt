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
    private val field = drafts.field("host", "pane")

    @Test
    fun unconfirmedSendLeavesTheOriginalTextForRetry() = runBlocking {
        field.setTextAndPlaceCursorAtEnd("  retry me  ")
        assertFalse(drafts.sendChat("host", "pane", attached = false) { false })
        assertEquals("  retry me  ", field.text.toString())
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
        drafts.field("host", "pane").setTextAndPlaceCursorAtEnd("first ")
        ack.complete(true)
        assertTrue(pending.await())
        assertFalse(drafts.sending("host", "pane"))
        assertEquals("first ", field.text.toString())
    }

    @Test
    fun replyStaysSeparateUntilSendAndSurvivesRetry() = runBlocking {
        drafts.setReply("host", "pane", "one\n\ntwo")
        assertFalse(drafts.sendChat("host", "pane", attached = false) { error("sent just a quote") })
        field.setTextAndPlaceCursorAtEnd("  reply  ")
        assertFalse(drafts.sendChat("host", "pane", attached = false) { false })
        assertEquals("one\n\ntwo", drafts.reply("host", "pane"))
        assertEquals("  reply  ", field.text.toString())
        assertTrue(drafts.sendChat("host", "pane", attached = false) { it == "> one\n> \n> two\n\nreply" })
        assertEquals(null, drafts.reply("host", "pane"))
        assertEquals("", field.text.toString())
    }

    @Test
    fun acknowledgementDoesNotDropReselectedQuote() = runBlocking {
        drafts.setReply("host", "pane", "same")
        assertTrue(drafts.sendChat("host", "pane", attached = true) {
            drafts.setReply("host", "pane", "same")
            it == "> same\n\n"
        })
        assertEquals("same", drafts.reply("host", "pane"))
    }

    @Test
    fun cancellingAndForgettingRepliesAreScoped() {
        field.setTextAndPlaceCursorAtEnd("draft")
        drafts.setReply("host", "pane", "first")
        drafts.setReply("host", "second", "second")
        drafts.setReply("other", "pane", "other")
        drafts.setReply("host", "pane", null)
        assertEquals("draft", field.text.toString())
        assertEquals(null, drafts.reply("host", "pane"))
        assertEquals("second", drafts.reply("host", "second"))
        drafts.forgetServer("host")
        assertEquals(null, drafts.reply("host", "second"))
        assertEquals("other", drafts.reply("other", "pane"))
    }

    @Test fun quotesDoNotFollowAReusedPaneIntoAnotherChat() = runBlocking {
        val drafts = PaneDrafts()
        val previous = dev.compy.rex.agent.TranscriptFeed.Conversation("rip", "first")
        val next = previous.copy(id = "second")
        drafts.setReply("host", "pane", "old quote", previous)
        assertEquals(null, drafts.reply("host", "pane", next))
        drafts.field("host", "pane", previous).setTextAndPlaceCursorAtEnd("unfinished")
        assertTrue(drafts.field("host", "pane", next).text.isEmpty())
        drafts.field("host", "pane", next).setTextAndPlaceCursorAtEnd("new reply")
        assertTrue(drafts.sendChat("host", "pane", false, next) { it == "new reply" })
        assertEquals("unfinished", drafts.field("host", "pane", previous).text.toString())
        assertEquals("old quote", drafts.reply("host", "pane", previous))
    }

    @Test
    fun aBlankChatCanOnlySendWithAttachments() = runBlocking {
        assertFalse(drafts.sendChat("host", "pane", attached = false) { error("empty send") })
        assertTrue(drafts.sendChat("host", "pane", attached = true) { it.isEmpty() })
    }
}
