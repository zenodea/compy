package dev.compy.ui.chat

import dev.compy.rex.agent.ChatEntry
import dev.compy.rex.agent.ChatImage
import dev.compy.rex.agent.ToolResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivityRowsTest {
    private fun tool(key: String) = ChatEntry.Tool(key, key, "Read", "src/main/Agent Chat.kt", null)

    @Test
    fun onlyConsecutiveToolsAreGroupedAndNewestStaysFirst() {
        val newest = tool("6")
        val pending = tool("5")
        val reply = ChatEntry.Assistant("4", "Reply")
        val thinking = ChatEntry.Thinking("3", "Thinking")
        val single = tool("2")
        val user = ChatEntry.User("1", "Question")
        assertEquals(
            listOf(listOf(newest, pending), listOf(reply), listOf(thinking), listOf(single), listOf(user)),
            groupActivity(listOf(newest, pending, reply, thinking, single, user)),
        )
        assertTrue(groupActivity(emptyList()).isEmpty())
    }

    @Test
    fun pendingFailedAndImageResultsRemainVisibleEvenForUnsavedImages() {
        val call = tool("1")
        assertFalse(call.canCollapse())
        assertFalse(call.copy(result = ToolResult(false, "failed")).canCollapse())
        assertFalse(call.copy(result = ToolResult(true, "", listOf(ChatImage(0L, 0, 10)))).canCollapse())
        assertFalse(call.copy(result = ToolResult(true, "", listOf(null))).canCollapse())
        assertTrue(call.copy(result = ToolResult(true, "done")).canCollapse())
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
