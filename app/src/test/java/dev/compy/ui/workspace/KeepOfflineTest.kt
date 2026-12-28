package dev.compy.ui.workspace

import dev.compy.rex.agent.ChatEntry
import dev.compy.rex.agent.TranscriptFeed
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeepOfflineTest {
    @Test
    fun refreshWaitsForBothEndsButAllowsPermanentlyTrimmedHistory() {
        val chat = TranscriptFeed.State(
            status = TranscriptFeed.Status.Live,
            conversation = TranscriptFeed.Conversation("pi", "chat"),
            entries = listOf(ChatEntry.User("1", "hello")),
        )
        assertFalse(chat.copy(hasOlder = true).canRefreshOffline(null))
        assertFalse(chat.copy(pendingTail = true).canRefreshOffline(null))
        assertFalse(chat.copy(trimmed = true, historyBlocked = true).canRefreshOffline(null))
        assertFalse(chat.copy(entries = emptyList()).canRefreshOffline(null))
        assertFalse(chat.canRefreshOffline(chat))
        assertTrue(chat.copy(trimmed = true).canRefreshOffline(chat))
        assertTrue(chat.canRefreshOffline(null))
    }
}
