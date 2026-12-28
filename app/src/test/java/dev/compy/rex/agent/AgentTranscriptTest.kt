package dev.compy.rex.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import dev.compy.rex.files.summary
import dev.compy.rex.long

class AgentTranscriptTest {
    private fun parse(vararg lines: String): List<ChatEntry> {
        val p = ClaudeTranscriptParser()
        return joinResults(lines.flatMapIndexed { i, line -> p.parse(line, "0+$i") })
    }

    @Test fun readsTypedMessagesAndReplies() {
        val entries = parse(
            """{"type":"user","message":{"role":"user","content":"fix the login page"}}""",
            """{"type":"assistant","message":{"content":[{"type":"thinking","thinking":"Look at auth"},{"type":"text","text":"On it."}]}}""",
        )
        assertEquals(
            listOf(
                ChatEntry.User("0+0", "fix the login page"),
                ChatEntry.Thinking("0+1:0", "Look at auth"),
                ChatEntry.Assistant("0+1:1", "On it."),
            ),
            entries,
        )
    }

    @Test fun putsResultsOnTheirCalls() {
        val entries = parse(
            """{"type":"assistant","message":{"content":[{"type":"tool_use","id":"t1","name":"Bash","input":{"command":"ls -la","description":"List files"}}]}}""",
            """{"type":"user","message":{"content":[{"type":"tool_result","tool_use_id":"t1","content":"a\nb"}]}}""",
        )
        val tool = entries.single() as ChatEntry.Tool
        assertEquals("Bash", tool.name)
        assertEquals("ls -la", tool.summary)
        assertEquals(ToolResult(ok = true, output = "a\nb"), tool.result)
    }

    @Test fun onlyMatchesAnOutstandingCallWithANonblankId() {
        fun tool(key: String, id: String) = ChatEntry.Tool(key, id, "read", "", null)
        fun result(key: String, id: String) = ResultEntry(key, id, ToolResult(true, key))
        val entries = joinResults(listOf(
            result("orphan", "a"), tool("first", "a"), tool("malformed", ""), result("bad", ""),
            tool("second", "b"), result("one", "b"), tool("third", "b"), result("two", "b"),
        ))
        assertEquals(listOf(null, null, "one", "two"), entries.map { (it as ChatEntry.Tool).result?.output })
    }

    @Test fun dropsResultsWhoseCallWasNotRead() {
        assertTrue(parse("""{"type":"user","message":{"content":[{"type":"tool_result","tool_use_id":"old","content":"x"}]}}""").isEmpty())
    }

    @Test fun hidesHousekeepingAndSubagents() {
        val entries = parse(
            """{"type":"user","message":{"content":"<system-reminder>internal</system-reminder>"}}""",
            """{"type":"user","isMeta":true,"message":{"content":"meta"}}""",
            """{"type":"assistant","isSidechain":true,"message":{"content":[{"type":"text","text":"subagent"}]}}""",
            """{"type":"user","message":{"content":"<command-name>/model</command-name><command-args></command-args>"}}""",
            """not json""",
        )
        assertTrue(entries.isEmpty())
    }

    @Test fun showsSlashCommandsAsTyped() {
        val entries = parse("""{"type":"user","message":{"content":"<command-name>/review</command-name><command-args>auth.ts</command-args>"}}""")
        assertEquals(listOf(ChatEntry.User("0+0", "/review auth.ts")), entries)
    }

    @Test fun notesCompactionAndOmittedLines() {
        val entries = parse(
            """{"type":"system","subtype":"compact_boundary"}""",
            """{"type":"compy-omitted","bytes":9000000}""",
        )
        assertEquals(listOf("Conversation compacted", "A message too large to show was left out"), entries.map { (it as ChatEntry.Notice).text })
    }

    @Test fun readsMessagesTakenInMidTurn() {
        val entries = parse("""{"type":"attachment","attachment":{"type":"queued_command","origin":{"kind":"human"},"prompt":"also check signup"}}""")
        assertEquals(listOf(ChatEntry.User("0+0", "also check signup", steering = true)), entries)
        assertEquals(entries, decodeChat(encodeChat(entries)))
        assertTrue(parse("""{"type":"attachment","attachment":{"type":"queued_command","origin":{"kind":"agent"},"prompt":"other"}}""").isEmpty())
    }

    @Test fun interruptionMarkersAreNotPromptsOrToolFailures() {
        val entries = parse(
            """{"type":"user","message":{"content":"[Request interrupted by user]"}}""",
            """{"type":"user","message":{"content":"try again"}}""",
            """{"type":"user","isMeta":true,"message":{"content":[{"type":"text","text":"[Request interrupted by user for tool use]"}]}}""",
            """{"type":"user","message":{"content":"Explain [Request interrupted by user]"}}""",
            """{"type":"user","message":{"content":[{"type":"tool_result","is_error":true,"content":"[Request interrupted by user]"}]}}""",
        )
        assertEquals(listOf("Interrupted", "try again", "Interrupted", "Explain [Request interrupted by user]"), entries.map { it.searchText() })
        assertEquals(2, entries.filterIsInstance<ChatEntry.Notice>().size)
    }

    @Test fun keepsWhereImagesAre() {
        val entries = parse(
            """{"type":"assistant","message":{"content":[{"type":"tool_use","id":"r1","name":"Read","input":{"file_path":"/tmp/a.png"}}]}}""",
            """{"type":"user","message":{"content":[{"type":"tool_result","tool_use_id":"r1","content":[{"type":"image","source":{"type":"base64","data":"","compy_blob":{"offset":4096,"index":1,"bytes":900},"media_type":"image/png"}}]}]}}""",
            """{"type":"user","message":{"content":[{"type":"text","text":"like this"},{"type":"image","source":{"type":"base64","media_type":"image/png","data":""}}]}}""",
        )
        val tool = entries[0] as ChatEntry.Tool
        assertEquals(listOf(ChatImage(4096, 1, 900)), tool.result?.images)
        assertEquals("", tool.result?.output)
        // Sent by an older compy.lua, which didn't say where the image was.
        assertEquals(ChatEntry.User("0+2", "like this", listOf(null)), entries[1])
    }
}

class CodexTranscriptTest {
    private fun read(vararg lines: String): List<ChatEntry> {
        val parser = CodexTranscriptParser()
        return joinResults(lines.flatMapIndexed { i, line -> parser.parse(line, "k$i") })
    }

    private fun item(body: String) = """{"timestamp":"t","ordinal":1,"type":"event_msg","payload":{"type":"item_completed","item":$body}}"""
    private fun response(body: String) = """{"timestamp":"t","ordinal":1,"type":"response_item","payload":$body}"""

    @Test
    fun abortedTurnIsInterrupted() {
        val entries = read("""{"type":"event_msg","payload":{"type":"turn_aborted"}}""")
        assertEquals(listOf(ChatEntry.Notice("k0", ChatEntry.Notice.INTERRUPTED)), entries)
    }

    @Test
    fun readsWhatWasSaidOnce() {
        val entries = read(
            // Context added for the model goes in as the user's turn, and isn't something the person typed.
            response("""{"type":"message","role":"user","content":[{"type":"input_text","text":"# AGENTS.md instructions"}]}"""),
            item("""{"type":"UserMessage","id":"u1","content":[{"type":"text","text":"fix the build"}]}"""),
            item("""{"type":"AgentMessage","id":"m1","content":[{"type":"Text","text":"Done."}],"phase":"final_answer"}"""),
            response("""{"type":"message","id":"m1","role":"assistant","content":[{"type":"output_text","text":"Done."}]}"""),
        )
        assertEquals(listOf(ChatEntry.User("k1", "fix the build"), ChatEntry.Assistant("k2", "Done.")), entries)
    }

    @Test
    fun theSameWordsSaidAgainAreShownAgain() {
        val entries = read(
            item("""{"type":"AgentMessage","id":"m1","content":[{"type":"Text","text":"Done."}]}"""),
            response("""{"type":"message","id":"m1","role":"assistant","content":[{"type":"output_text","text":"Done."}]}"""),
            item("""{"type":"UserMessage","id":"u2","content":[{"type":"text","text":"again"}]}"""),
            item("""{"type":"AgentMessage","id":"m2","content":[{"type":"Text","text":"Done."}]}"""),
            response("""{"type":"message","id":"m2","role":"assistant","content":[{"type":"output_text","text":"Done."}]}"""),
            // With no ids to go by, the pair is still told by its two kinds of record.
            item("""{"type":"AgentMessage","content":[{"type":"Text","text":"Done."}]}"""),
            response("""{"type":"message","role":"assistant","content":[{"type":"output_text","text":"Done."}]}"""),
            // A version that writes only one kind of record says the same thing twice in a row.
            item("""{"type":"AgentMessage","content":[{"type":"Text","text":"Done."}]}"""),
            item("""{"type":"AgentMessage","content":[{"type":"Text","text":"Done."}]}"""),
        )
        assertEquals(listOf("Done.", "again", "Done.", "Done.", "Done.", "Done."), entries.map {
            when (it) {
                is ChatEntry.Assistant -> it.text
                is ChatEntry.User -> it.text
                else -> "?"
            }
        })
    }

    @Test
    fun joinsCodexPairsInTranscriptOrderEvenWhenBackfilling() {
        val parser = CodexTranscriptParser()
        val reply = response("""{"type":"message","role":"assistant","content":"Done"}""")
        val message = item("""{"type":"AgentMessage","content":"Done"}""")
        val newer = parser.parse(reply, "3") + parser.parse(item("""{"type":"ContextCompaction"}"""), "4")
        val older = parser.parse("""{"type":"compacted"}""", "1") + parser.parse(message, "2")
        val live = parser.parse(item("""{"type":"UserMessage","content":"Again"}"""), "5") + parser.parse(reply, "6")
        assertEquals(listOf("1", "2", "4", "5", "6"), joinResults(older + newer + live).map { it.key })
    }

    @Test
    fun doesNotDeduplicateAcrossTurnsOrConflictingIds() {
        val entries = read(
            item("""{"type":"AgentMessage","id":"first","content":"Done"}"""),
            response("""{"type":"message","id":"second","role":"assistant","content":"Done"}"""),
            item("""{"type":"UserMessage","content":"Again"}"""),
            item("""{"type":"AgentMessage","content":"Done"}"""),
        )
        assertEquals(listOf("Done", "Done", "Again", "Done"), entries.map { it.searchText() })
    }

    @Test
    fun omittedCompactionAloneStillMarksTheBoundary() {
        val entries = read("""{"type":"compy-omitted","was":"compacted"}""")
        assertEquals(listOf(ChatEntry.Notice("k0", ChatEntry.Notice.COMPACTED)), entries)
    }

    @Test
    fun showsACommandWithItsOutput() {
        val entries = read(
            // The wrapper every command goes through is left out; the command itself is an item.
            response("""{"type":"custom_tool_call","name":"exec","call_id":"c1","input":"const r = await run()"}"""),
            response("""{"type":"custom_tool_call_output","call_id":"c1","output":[{"type":"input_text","text":"Script completed"}]}"""),
            item("""{"type":"CommandExecution","id":"e1","command":["/bin/zsh","-lc","ls -la"],"aggregated_output":"total 0","exit_code":0}"""),
            item("""{"type":"CommandExecution","id":"e2","command":["/bin/zsh","-lc","false"],"aggregated_output":"","exit_code":1}"""),
        )
        assertEquals(2, entries.size)
        val first = entries[0] as ChatEntry.Tool
        assertEquals("Shell", first.name)
        assertEquals("ls -la", first.summary)
        assertEquals(ToolResult(true, "total 0"), first.result)
        assertEquals(false, (entries[1] as ChatEntry.Tool).result?.ok)
    }

    @Test
    fun keepsExitStatusWithoutOutputAndDistinguishesShellArguments() {
        val entries = read(
            item("""{"type":"CommandExecution","command":["bash","-c","exit 1","arg"],"exit_code":1}"""),
            item("""{"type":"CommandExecution","command":["bad"],"status":"failed","aggregated_output":"error"}"""),
            item("""{"type":"CommandExecution","command":["sleep","1"]}"""),
        ).filterIsInstance<ChatEntry.Tool>()
        assertEquals("exit 1", entries.first().summary)
        assertEquals(listOf(ToolResult(false, ""), ToolResult(false, "error"), null), entries.map { it.result })
    }

    @Test
    fun joinsAFunctionCallToItsOutput() {
        val entries = read(
            response("""{"type":"function_call","name":"shell","call_id":"c1","arguments":"{\"command\":[\"bash\",\"-lc\",\"make test\"]}"}"""),
            response("""{"type":"function_call_output","call_id":"c1","output":"{\"output\":\"2 failed\",\"metadata\":{\"exit_code\":2}}"}"""),
        )
        val tool = entries.single() as ChatEntry.Tool
        assertEquals("bash -lc make test", tool.summary)
        assertEquals(ToolResult(false, "2 failed"), tool.result)
    }

    @Test
    fun readsOlderVersionsThatWroteEventsAlone() {
        val entries = read(
            """{"type":"event_msg","payload":{"type":"user_message","message":"hello"}}""",
            """{"type":"event_msg","payload":{"type":"agent_reasoning","text":"Thinking it over"}}""",
            """{"type":"event_msg","payload":{"type":"agent_message","message":"Hi!"}}""",
            response("""{"type":"message","role":"assistant","content":[{"type":"output_text","text":"Hi!"}]}"""),
        )
        assertEquals(listOf(ChatEntry.User("k0", "hello"), ChatEntry.Thinking("k1", "Thinking it over"), ChatEntry.Assistant("k2", "Hi!")), entries)
    }

    @Test
    fun saysOnceThatItCompactedAndSkipsTheLongRecord() {
        val entries = read(
            item("""{"type":"ContextCompaction","id":"x"}"""),
            """{"type":"compy-omitted","bytes":2000000,"was":"compacted"}""",
            item("""{"type":"ContextCompaction","id":"y"}"""),
            item("""{"type":"FileChange","id":"f","changes":{"/a/b/main.rs":{"type":"add"}},"status":"completed","stdout":"Success"}"""),
        )
        assertEquals("Conversation compacted", (entries[0] as ChatEntry.Notice).text)
        assertEquals(2, entries.size)
        assertEquals("main.rs", (entries[1] as ChatEntry.Tool).summary)
    }
}

class RipTranscriptTest {
    @Test fun cancelledParallelToolsEndTheTurnOnceButOrdinaryFailuresDoNot() {
        val parser = requireNotNull(transcriptParser("rip"))
        fun result(key: String, output: String, failed: Boolean = true) = parser.parse(
            """{"type":"message","message":{"role":"toolResult","toolCallId":"$key","isError":$failed,"content":[{"type":"text","text":"$output"}]}}""", key)
        val stops = joinResults(result("a", "Operation aborted") + result("b", "partial\\n\\nCommand aborted"))
        assertEquals(listOf(ChatEntry.Notice("a:stop", "Interrupted")), stops)
        assertTrue(joinResults(result("c", "command failed") + result("d", "Operation aborted", false)).isEmpty())
    }

    @Test fun onlyRecognizedCommentaryIsAnInterimReply() {
        val parser = requireNotNull(transcriptParser("rip"))
        val line = """{"type":"message","message":{"role":"assistant","content":[{"type":"text","text":"Checking","textSignature":"{\"v\":1,\"id\":\"m\",\"phase\":\"commentary\"}"}]}}"""
        fun interim(raw: String) = (parser.parse(raw, "k").single() as ChatEntry.Assistant).commentary
        assertTrue(interim(line))
        assertFalse(interim(line.replace("commentary", "final_answer")))
        assertFalse(interim(line.replace("{\\\"v", "opaque")))
        val codex = """{"type":"response_item","payload":{"type":"message","role":"assistant","phase":"commentary","content":[{"type":"output_text","text":"Checking"}]}}"""
        assertTrue((CodexTranscriptParser().parse(codex, "m").single() as ChatEntry.Assistant).commentary)
    }

    @Test fun hideTeamNotificationsWithoutHidingUserTextOrPiExtensions() {
        val rip = requireNotNull(transcriptParser("rip"))
        val team = """{"type":"custom_message","customType":"chat","display":true,"details":{"from":"worker"},"content":[{"type":"text","text":"[chat #3 completed by worker]"}]}"""
        assertTrue(rip.parse(team, "1").isEmpty())
        assertTrue(rip.parse(team.replace("worker", "you"), "2").single() is ChatEntry.Notice)
        assertTrue(rip.parse(team.replace("\"chat\"", "\"note\""), "3").single() is ChatEntry.Notice)
        assertTrue(PiTranscriptParser().parse(team, "4").single() is ChatEntry.Notice)
        val prompt = """{"type":"message","message":{"role":"user","content":"[chat #3 completed by worker]"}}"""
        assertTrue(rip.parse(prompt, "5").single() is ChatEntry.User)
    }

    @Test fun ripIsSelectableAndReadsPiMessages() {
        assertTrue("rip" in CHAT_AGENT_NAMES)
        val parser = requireNotNull(transcriptParser("rip"))
        val line = """{"type":"message","message":{"role":"assistant","content":[{"type":"text","text":"Done"}]}}"""
        assertEquals(listOf(ChatEntry.Assistant("1:0", "Done")), parser.parse(line, "1"))
    }
}

class PiTranscriptTest {
    @Test fun assistantStopReasonsSurviveEmptyAndPartialMessages() {
        for (agent in listOf("pi", "rip")) {
            val parser = transcriptParser(agent)!!
            fun message(body: String) = parser.parse("""{"type":"message","message":$body}""", "k")
            assertEquals(
                listOf(ChatEntry.Assistant("k:0", "partial"), ChatEntry.Notice("k:stop", "Interrupted")),
                message("""{"role":"assistant","content":[{"type":"text","text":"partial"}],"stopReason":"aborted"}"""),
            )
            assertEquals(listOf(ChatEntry.Notice("k:stop", "Generation failed")),
                message("""{"role":"assistant","stopReason":"error","errorMessage":"private details"}"""))
            assertEquals(listOf(ChatEntry.Notice("k:stop", "Interrupted")),
                message("""{"role":"assistant","stopReason":"aborted","content":[]}"""))
            assertTrue(message("""{"role":"toolResult","isError":true,"stopReason":"error"}""").single() is ResultEntry)
        }
    }

    private fun read(vararg lines: String): List<ChatEntry> {
        val parser = PiTranscriptParser()
        return joinResults(lines.flatMapIndexed { i, line -> parser.parse(line, "k$i") })
    }

    @Test
    fun readsAConversationWithATool() {
        val entries = read(
            """{"type":"session","version":3,"id":"s","timestamp":"t","cwd":"/tmp"}""",
            """{"type":"message","id":"1","parentId":null,"message":{"role":"system","content":"","sections":{}}}""",
            """{"type":"message","id":"2","parentId":"1","message":{"role":"user","content":[{"type":"text","text":"list the files"}]}}""",
            """{"type":"message","id":"3","parentId":"2","message":{"role":"assistant","content":[{"type":"thinking","thinking":"","thinkingSignature":"x"},{"type":"text","text":"Looking."},{"type":"toolCall","id":"call_1|fc_1","name":"bash","arguments":{"command":"ls"}}]}}""",
            """{"type":"message","id":"4","parentId":"3","message":{"role":"toolResult","toolCallId":"call_1|fc_1","toolName":"bash","content":[{"type":"text","text":"a.txt"}],"isError":false}}""",
            """{"type":"model_change","id":"5","parentId":"4","provider":"p","modelId":"m"}""",
        )
        assertEquals(3, entries.size)
        assertEquals(ChatEntry.User("k2", "list the files"), entries[0])
        assertEquals(ChatEntry.Assistant("k3:1", "Looking."), entries[1])
        val tool = entries[2] as ChatEntry.Tool
        assertEquals("bash", tool.name)
        assertEquals("ls", tool.summary)
        assertEquals(ToolResult(true, "a.txt"), tool.result)
    }

    @Test
    fun keepsStringToolOutputAndSkipsMalformedBlocks() {
        val entries = read(
            """{"type":"message","message":{"role":"assistant","content":[null,0,{"type":"toolCall","id":"a","name":"bash"}]}}""",
            """{"type":"message","message":{"role":"toolResult","toolCallId":"a","content":"failed","isError":true}}""",
        )
        assertEquals(ToolResult(false, "failed"), (entries.single() as ChatEntry.Tool).result)
    }

    @Test
    fun marksAFailedToolAndFindsItsPicture() {
        val entries = read(
            """{"type":"message","message":{"role":"assistant","content":[{"type":"toolCall","id":"c","name":"read","arguments":{"path":"shot.png"}}]}}""",
            """{"type":"message","message":{"role":"toolResult","toolCallId":"c","content":[{"type":"text","text":"Read image"},{"type":"image","data":"","compy_blob":{"offset":120,"index":1,"bytes":4000},"mimeType":"image/png"}],"isError":true}}""",
        )
        val result = (entries.single() as ChatEntry.Tool).result!!
        assertEquals(false, result.ok)
        assertEquals("Read image", result.output)
        assertEquals(listOf(ChatImage(120, 1, 4000)), result.images)
    }

    @Test
    fun showsCompactionAndWhatExtensionsDisplay() {
        val entries = read(
            """{"type":"compaction","id":"1","summary":"…"}""",
            """{"type":"custom_message","customType":"note","content":"Subagent finished\nwith details","display":true}""",
            """{"type":"custom_message","customType":"note","content":"hidden","display":false}""",
            """{"type":"custom","customType":"state","data":{}}""",
        )
        assertEquals(listOf("Conversation compacted", "Subagent finished"), entries.map { (it as ChatEntry.Notice).text })
    }
}

class SavedChatTest {
    @Test fun legacyUsersAreNotSteering() {
        val saved = """[{"type":"user","key":"k","text":"hello"}]"""
        assertEquals(listOf(ChatEntry.User("k", "hello", steering = false)), decodeChat(saved.toByteArray()))
    }

    private val entries = listOf(
        ChatEntry.User("1", "Fix the build", listOf(ChatImage(10, 1, 400), null)),
        ChatEntry.Thinking("2", "Looking at the Makefile"),
        ChatEntry.Tool("3", "c1", "Shell", "make build", "make build -j4", ToolResult(false, "error: count undeclared")),
        ChatEntry.Assistant("4", "It was a missing declaration."),
        ChatEntry.Notice("5", "Conversation compacted"),
    )

    @Test
    fun aConversationComesBackAsItWasSaved() {
        assertEquals(entries, decodeChat(encodeChat(entries)))
        assertEquals(null, decodeChat("not a conversation".toByteArray()))
    }

    @Test
    fun aLongConversationKeepsItsEnd() {
        val long = (1..100).map { ChatEntry.Assistant("$it", "x".repeat(1000)) }
        val kept = newestWithin(long, 10_000)
        assertEquals("100", kept.last().key)
        assertTrue(kept.size in 5..10)
        // Even one entry over the limit is kept, rather than saving nothing.
        assertEquals(1, newestWithin(long, 10).size)
        assertEquals(entries, newestWithin(entries, 1_000_000))
    }

    @Test
    fun searchLooksThroughWhatEachEntrySays() {
        assertEquals(listOf(0, 2), chatMatches(entries, "BUILD"))
        assertEquals(listOf(2), chatMatches(entries, "undeclared"))
        assertEquals(listOf(4), chatMatches(entries, " compacted "))
        assertEquals(emptyList<Int>(), chatMatches(entries, "   "))
        assertEquals(emptyList<Int>(), chatMatches(entries, "nowhere"))
    }
}
