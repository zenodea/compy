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
            TurnPart.Start, TurnPart.Through, TurnPart.SteerEnd), turnParts(groupActivity(turns)))
        assertEquals(listOf(TurnPart.Start, TurnPart.Through, TurnPart.Through, TurnPart.Through,
            TurnPart.Through, TurnPart.Reply, TurnPart.Start, TurnPart.Through, TurnPart.SteerEnd),
            turnParts(turns.map { listOf(it) }))
    }

    @Test
    fun steeringBranchesFromActivityButFollowUpAfterReplyStartsFresh() {
        val entries = listOf(ChatEntry.User("a", "check"), tool("b"), ChatEntry.Thinking("c", "reading"),
            ChatEntry.User("d", "also check tests"), tool("e"), ChatEntry.Assistant("f", "done"),
            ChatEntry.User("g", "next"), tool("h"))
        val parts = listOf(TurnPart.Start, TurnPart.Through, TurnPart.Steer, TurnPart.Through,
            TurnPart.Reply, TurnPart.Start, TurnPart.ActivityEnd)
        assertEquals(parts, turnParts(groupActivity(entries)))
        assertEquals(parts.drop(1), turnParts(groupActivity(entries.drop(1)), partial = true))
        assertEquals(TurnPart.Steer, turnParts(entries.map { listOf(it) })[3])
    }

    @Test
    fun compactionKeepsTheSameTurnAcrossTwoSeparateToolGroups() {
        val compact = ChatEntry.Notice("c", "Conversation compacted")
        val entries = listOf(ChatEntry.User("u", "check"), tool("a"), tool("b"), compact,
            tool("d"), tool("e"), ChatEntry.Assistant("f", "done"), ChatEntry.User("g", "next"))
        assertEquals(listOf(TurnPart.Start, TurnPart.Through, TurnPart.Compaction, TurnPart.Through,
            TurnPart.Reply, TurnPart.None), turnParts(groupActivity(entries)))
        assertEquals(listOf(TurnPart.None, TurnPart.None), turnParts(groupActivity(listOf(compact, tool("d")))))
    }

    @Test
    fun partialTurnKeepsTheSameLineAsItsPromptLoads() {
        val user = ChatEntry.User("u", "check")
        val visible = listOf(tool("a"), ChatEntry.Assistant("b", "checking"),
            ChatEntry.Notice("c", ChatEntry.Notice.COMPACTED), tool("d"), ChatEntry.Assistant("e", "done"))
        val partial = turnParts(groupActivity(visible), partial = true)
        assertEquals(listOf(TurnPart.Through, TurnPart.Through, TurnPart.Compaction,
            TurnPart.Through, TurnPart.Reply), partial)
        assertEquals(listOf(TurnPart.Start) + partial, turnParts(groupActivity(listOf(user) + visible)))
        assertEquals(listOf(TurnPart.Reply, TurnPart.None),
            turnParts(groupActivity(listOf(visible.last(), user)), partial = true))
        assertEquals(listOf(TurnPart.Stop, TurnPart.None),
            turnParts(groupActivity(listOf(ChatEntry.Notice("n", "Interrupted"), tool("z"))), partial = true))
    }

    @Test
    fun noLineCrossesAnUnrelatedMessageOrStartsBeforeTheFirstPromptOfCompleteHistory() {
        val turns = listOf(tool("a"), ChatEntry.Assistant("b", "partial"), ChatEntry.User("c", "first"),
            ChatEntry.User("d", "second"), ChatEntry.Notice("e", "Compacted"), ChatEntry.Assistant("f", "new"))
        assertEquals(listOf(TurnPart.None, TurnPart.None, TurnPart.Start, TurnPart.SteerEnd,
            TurnPart.None, TurnPart.None), turnParts(groupActivity(turns)))
    }

    @Test
    fun consecutiveSteersAndCompactionShareOneLineEvenBeforeTheNextTool() {
        val turns = listOf(ChatEntry.User("1", "start"), ChatEntry.User("2", "also"), tool("3"),
            ChatEntry.Notice("4", ChatEntry.Notice.COMPACTED), ChatEntry.User("5", "left"),
            ChatEntry.User("6", "right"))
        val parts = listOf(TurnPart.Start, TurnPart.Steer, TurnPart.Through, TurnPart.Compaction, TurnPart.Steer)
        assertEquals(parts + TurnPart.SteerEnd, turnParts(groupActivity(turns)))
        assertEquals(parts + TurnPart.Steer + TurnPart.Reply,
            turnParts(groupActivity(turns + ChatEntry.Assistant("7", "done"))))
    }

    @Test
    fun aPromptNeedsANextItemAndAStandaloneToolEndsAtItsMarker() {
        val prompt = ChatEntry.User("1", "start")
        assertEquals(listOf(TurnPart.None), turnParts(groupActivity(listOf(prompt))))
        for (activity in listOf(listOf(tool("2")), listOf(tool("2"), tool("3")))) {
            assertEquals(listOf(TurnPart.Start, TurnPart.ActivityEnd), turnParts(groupActivity(listOf(prompt) + activity)))
        }
    }

    @Test
    fun abortedGenerationEndsTheLineBeforeANewPrompt() {
        val failure = tool("2").copy(result = ToolResult(false, "command failed"))
        val turns = listOf(ChatEntry.User("1", "start"), failure)
        val next = ChatEntry.User("4", "try again")
        assertEquals(TurnPart.SteerEnd, turnParts(groupActivity(turns + next)).last())
        for (reason in listOf(ChatEntry.Notice.INTERRUPTED, ChatEntry.Notice.FAILED)) {
            val stopped = turns + ChatEntry.Notice("3", reason)
            val parts = listOf(TurnPart.Start, TurnPart.Through, TurnPart.Stop)
            assertEquals(parts, turnParts(groupActivity(stopped)))
            assertEquals(parts + TurnPart.None, turnParts(groupActivity(stopped + next)))
        }
    }

    @Test
    fun gapsPreserveContinuityAndTheLineEndsAtTheLatestReply() {
        val turns = listOf(ChatEntry.User("1", "start"), ChatEntry.Notice("2", ChatEntry.Notice.OMITTED),
            ChatEntry.Assistant("3", "reply"))
        assertEquals(listOf(TurnPart.Start, TurnPart.Gap, TurnPart.Reply), turnParts(groupActivity(turns)))
        val explicit = ChatEntry.User("4", "another thing", steering = true)
        assertEquals(TurnPart.SteerEnd, turnParts(groupActivity(turns + explicit)).last())
        assertEquals(TurnPart.None, turnParts(groupActivity(turns + explicit.copy(steering = false))).last())
        assertEquals(TurnPart.SteerEnd, turnParts(listOf(listOf(explicit)), partial = true).single())
        val progress = ChatEntry.Assistant("5", "progress", commentary = true)
        val steer = ChatEntry.User("6", "also check this")
        assertEquals(TurnPart.SteerEnd, turnParts(groupActivity(turns.take(1) + progress + steer)).last())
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
