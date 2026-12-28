package dev.compy.ui.chat

import androidx.compose.ui.graphics.Color
import dev.compy.rex.agent.ChatEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatReadingTest {
    @Test fun promptJumpsSkipActivityAndStopAtEitherEnd() {
        val prompts = listOf(0, 3, 8)
        assertEquals(8 to null, promptNeighbors(prompts, Int.MAX_VALUE))
        assertEquals(3 to null, promptNeighbors(prompts, 8))
        assertEquals(0 to 8, promptNeighbors(prompts, 3))
        assertEquals(3 to 8, promptNeighbors(prompts, 5))
        assertEquals(null to 3, promptNeighbors(prompts, 0))
        assertEquals(null to null, promptNeighbors(emptyList(), 0))
    }

    @Test fun searchSelectionSurvivesOlderPagesAndNewerMatches() {
        val selected = ChatMatches(listOf("b", "a")).move(1)
        val live = selected.refresh(listOf("c", "b", "a", "older"))
        assertEquals("a", live.current)
        assertEquals(2, live.at)
        assertEquals("b", live.move(-1).current)
        assertEquals("older", live.move(1).move(1).current)
        assertEquals("c", live.refresh(listOf("c")).current)
        assertEquals(null, live.refresh(emptyList()).move(1).current)
    }

    @Test fun readingPositionTracksAnEntryAcrossLargePrependsAndFolding() {
        val steps = listOf(ChatEntry.Thinking("a", "one"), ChatEntry.Thinking("b", "two"))
        val page = List(500) { ChatEntry.User("$it", "older") }
        val entries = page + steps + ChatEntry.Assistant("reply", "done")
        assertEquals(501 to 37, entries.map { listOf(it) }.readingPosition("b", 37))
        val grouped = groupActivity(entries)
        assertEquals(500 to 37, grouped.readingPosition("a", 37))
        assertEquals(500 to 0, grouped.readingPosition("b", 37))
        assertEquals(501 to 37, grouped.readingPosition("reply", 37))
        assertEquals(null, grouped.readingPosition("missing", 37))
    }

    @Test fun countOnlyNewMessagesNotHistoryOrActivity() {
        val entries = listOf(ChatEntry.Assistant("4", "done"), ChatEntry.Thinking("3", "wait"),
            ChatEntry.User("2", "go"), ChatEntry.Assistant("1", "old"), ChatEntry.User("0", "older"))
        assertEquals(2, unreadMessages(entries, "1"))
        assertEquals(0, unreadMessages(entries, "unknown"))
        assertEquals(0, unreadMessages(entries, null))
    }

    @Test fun commandsUseOnlyRecentUserCommandNames() {
        val entries = listOf(ChatEntry.User("1", "/model secret"), ChatEntry.Assistant("2", "/clear"),
            ChatEntry.User("3", "/tmp/file"), ChatEntry.User("4", "/compact instructions"), ChatEntry.User("5", "/model"))
        assertEquals(listOf("/model", "/compact"), recentCommands(entries, "/"))
        assertEquals(listOf("/compact"), recentCommands(entries, "/co"))
        assertEquals(emptyList<String>(), recentCommands(entries, "/model "))
    }

    @Test fun diffHighlightPreservesOriginalAndSkipsFileHeaders() {
        val patch = "--- a/path\n+++ b/path\n-old\n+new\n unchanged\n"
        val result = diffLines(patch, Color.Green, Color.Red)
        assertEquals(patch, result.text)
        assertEquals(listOf("-old", "+new"), result.spanStyles.map { patch.substring(it.start, it.end) })
    }

    @Test fun sentReplyOnlyFoldsTheLeadingQuote() {
        val quote = "one\n\n> nested"
        val body = "reply\n\nmore"
        assertEquals(SentReply(quote, body), sentReply(quotedReply(quote) + body))
        assertEquals(null, sentReply("plain\n\n> text"))
        assertEquals(null, sentReply("> prompt\noutput\n\nmore"))
        assertEquals(null, sentReply("> prompt"))
    }

    @Test fun quoteKeepsParagraphsAndSeparatesExistingDraft() {
        assertEquals("> one\n> \n> two\n\nreply", quotedReply("one\n\ntwo") + "reply")
    }
}
