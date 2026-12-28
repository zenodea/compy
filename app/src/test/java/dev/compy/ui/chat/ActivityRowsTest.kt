package dev.compy.ui.chat

import dev.compy.rex.agent.ChatEntry
import dev.compy.rex.agent.ChatImage
import dev.compy.rex.agent.ToolResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivityRowsTest {
    private fun tool(key: String) = ChatEntry.Tool(key, key, "Read", "src/main/Agent Chat.kt", null)

    @Test
    fun thinkingAndToolsStayInOrderBetweenMessages() {
        val newest = tool("6")
        val pending = tool("5")
        val reply = ChatEntry.Assistant("4", "Reply")
        val thinking = ChatEntry.Thinking("3", "Thinking")
        val single = tool("2")
        val user = ChatEntry.User("1", "Question")
        assertEquals(
            listOf(listOf(user), listOf(single, thinking), listOf(reply), listOf(pending, newest)),
            groupActivity(listOf(user, single, thinking, reply, pending, newest)),
        )
        assertTrue(groupActivity(emptyList()).isEmpty())
    }

    @Test
    fun failureImagesAndPendingCallsFoldTogetherButNotAcrossNotices() {
        val run = listOf(
            tool("1").copy(result = ToolResult(false, "failed")),
            ChatEntry.Thinking("2", "Retry"),
            tool("3").copy(result = ToolResult(true, "", listOf(ChatImage(0L, 0, 10)))),
            tool("4"),
        )
        val notice = ChatEntry.Notice("5", "Stopped")
        val last = tool("6")
        assertEquals(listOf(run, listOf(notice), listOf(last)), groupActivity(run + notice + last))
    }

    @Test
    fun oneRailPerPromptWhetherActivityIsGroupedOrSplit() {
        val turns = listOf(ChatEntry.User("a", "check"), ChatEntry.Assistant("b", "Checking"),
            ChatEntry.Thinking("c", "looking"), tool("d"), tool("e"), ChatEntry.Assistant("f", "done"),
            ChatEntry.User("g", "more"), tool("h"), ChatEntry.User("i", "waiting"))
        assertEquals(listOf(TurnPart.Start, TurnPart.Through, TurnPart.Through, TurnPart.Reply,
            TurnPart.Start, TurnPart.ActivityEnd, TurnPart.None), turnParts(groupActivity(turns)))
        assertEquals(listOf(TurnPart.Start, TurnPart.Through, TurnPart.Through, TurnPart.Through,
            TurnPart.Through, TurnPart.Reply, TurnPart.Start, TurnPart.ActivityEnd, TurnPart.None),
            turnParts(turns.map { listOf(it) }))
    }

    @Test
    fun noLineCrossesAnUnrelatedMessageOrStartsInPartialHistory() {
        val turns = listOf(tool("a"), ChatEntry.Assistant("b", "partial"), ChatEntry.User("c", "first"),
            ChatEntry.User("d", "second"), ChatEntry.Notice("e", "Compacted"), ChatEntry.Assistant("f", "new"))
        assertTrue(turnParts(groupActivity(turns)).all { it == TurnPart.None })
    }

    @Test
    fun fileLabelsKeepTheFilenameWithoutShorteningOtherArguments() {
        val call = tool("1")
        assertEquals("Agent Chat.kt", toolLabel(call))
        assertEquals("a.txt", toolLabel(call.copy(name = "write_file", summary = "C:\\dir\\a.txt")))
        assertEquals("/", toolLabel(call.copy(summary = "/")))
        assertEquals("cat /tmp/a", toolLabel(call.copy(name = "Shell", summary = "cat /tmp/a")))
        assertEquals("https://example.org/a", toolLabel(call.copy(name = "WebFetch", summary = "https://example.org/a")))
    }
}
