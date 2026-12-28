package dev.compy.rex.agent

import dev.compy.rex.RexError
import dev.compy.rex.imagePart
import dev.compy.rex.ServerConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import dev.compy.rex.ServerConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscriptFeedTest {
    private fun CoroutineScope.feed(read: suspend (Long?, Long?) -> JsonObject) = TranscriptFeed(
        ServerConnection(ServerConfig("host", "http://localhost"), "Host", OkHttpClient(), this, "Compy", "test"),
        "session", "block", read,
    )

    private fun page(start: Long, stop: Long, text: String = "", count: Int = 1, session: String = "conversation",
                     block: String = "block", agent: String = "pi", version: Int = 5) = buildJsonObject {
        put("available", true)
        put("block_id", block)
        put("version", version)
        put("agent", agent)
        put("session", session)
        put("start", start)
        put("stop", stop)
        putJsonArray("lines") {
            if (text.isNotEmpty()) repeat(count) {
                add(JsonPrimitive("""{"type":"message","message":{"role":"user","content":[{"type":"text","text":"$text"}]}}"""))
            }
        }
    }

    @Test fun wrongPaneBlankSessionAndOldHelpersCannotSupplyChats() = runBlocking {
        for (wrong in listOf(page(0, 10, "other", block = "neighbor"), page(0, 10, "other", session = ""),
            page(0, 10, "other", version = 6, session = "/folder/chat.jsonl#"),
            page(0, 10, "other", version = 7, session = "/folder/chat.jsonl#"),
            page(0, 10, "other", version = 4))) {
            val state = feed { _, _ -> wrong }.readAll()
            assertTrue(state.entries.isEmpty())
            assertTrue(state.status == TranscriptFeed.Status.Unverified || state.status == TranscriptFeed.Status.Outdated)
        }
    }

    @Test fun changedAgentOrSessionNeverAppendsToOldTextOrAcceptsAStaleSend() = runBlocking {
        for (next in listOf(page(0, 10, "new", session = "replacement"), page(0, 10, "new", agent = "rip"))) {
            var first = true
            val feed = feed { after, _ ->
                if (first) { first = false; page(0, 10, "old") }
                else if (after == null) next else JsonObject(next + ("start" to JsonPrimitive(10)))
            }
            val previous = feed.readAll().conversation!!
            val error = runCatching { feed.verify(previous) }.exceptionOrNull()
            assertEquals("chat_changed", (error as? RexError)?.code)
            assertEquals(listOf("new"), feed.state.value.entries.map { (it as ChatEntry.User).text })
        }
    }

    @Test fun staleHistoryAndFailedReopensHideThePreviousConversation() = runBlocking {
        val feed = feed { _, before -> if (before == null) page(10, 20, "old") else page(0, 10, "new", session = "changed") }
        assertTrue(feed.readAll().entries.isEmpty())
        var online = true
        val cached = feed { _, _ -> if (online) page(0, 10, "old") else throw RexError("disconnected", "offline", 0) }
        assertEquals(1, cached.readAll().entries.size)
        online = false
        val job = launch(start = CoroutineStart.UNDISPATCHED) { cached.run() }
        assertTrue(cached.state.value.status is TranscriptFeed.Status.Failed)
        assertTrue(cached.state.value.entries.isEmpty())
        job.cancelAndJoin()
    }

    @Test fun runShowsNewestThenBackfillsPastFailuresAndEmptyPages() = runBlocking {
        var attempts = 0
        val feed = feed { after, before ->
            when {
                after != null -> page(after, after)
                before == null -> page(200, 300, "newest")
                before == 200L && attempts++ == 0 -> throw RexError("disconnected", "offline", 0)
                before == 200L -> page(100, 200)
                before == 100L -> page(0, 100, "oldest")
                else -> error("Unexpected offset $before")
            }
        }
        val job = launch(start = CoroutineStart.UNDISPATCHED) { feed.run() }
        try {
            assertEquals(listOf("newest"), feed.state.value.entries.map { (it as ChatEntry.User).text })
            withTimeout(5000) {
                feed.state.first { it.status is TranscriptFeed.Status.Failed }
                feed.nudge()
                val all = feed.state.first { it.status == TranscriptFeed.Status.Live && !it.hasOlder }
                assertEquals(listOf("oldest", "newest"), all.entries.map { (it as ChatEntry.User).text })
            }
        } finally { job.cancelAndJoin() }
    }

    @Test fun hugeImageOnV5PausesOnlyHistoryUntilTheHostUpdates() = runBlocking {
        var version = 5
        var attempts = 0
        val feed = feed { after, before ->
            when {
                before != null -> {
                    attempts++
                    if (version == 5) throw RexError("lua", "compy.lua:203: pattern/input too complex", 0)
                    page(0, before, "photo", version = version)
                }
                after == null -> page(10, 20, "newest")
                after == 20L -> page(20, 30, "live")
                else -> page(after, after, version = version)
            }
        }
        assertTrue(feed.readAll().canUpdateHost)
        val live = feed.readAll()
        assertTrue(live.partial)
        assertEquals(2, live.entries.size)
        assertEquals(1, attempts)
        version = 7
        val recovered = feed.readAll()
        assertFalse(recovered.canUpdateHost)
        assertFalse(recovered.partial)
        assertEquals(listOf("photo", "newest", "live"), recovered.entries.map { (it as ChatEntry.User).text })
    }

    @Test fun cachedOfflineReadDrainsNewerPagesAndDoesNotSpinOnAnUnfinishedRecord() = runBlocking {
        var reads = 0
        val feed = feed { after, _ ->
            reads++
            val chunk = when (after) {
                null -> page(0, 10, "first")
                10L -> page(10, 20, "middle")
                20L -> page(20, 30, "latest")
                else -> page(30, 30)
            }
            JsonObject(chunk + ("size" to JsonPrimitive(if (after == null) 10 else 31)))
        }
        assertFalse(feed.readAll().partial)
        val all = feed.readAll()
        assertEquals(listOf("first", "middle", "latest"), all.entries.map { (it as ChatEntry.User).text })
        assertTrue(all.pendingTail)
        assertTrue(all.partial)
        assertEquals(4, reads)
    }

    @Test fun imageChunksMustMatchTheirOffsetTotalAndLastFlag() {
        fun chunk(offset: Int, done: Boolean) = buildJsonObject {
            put("bytes", 8); put("from", offset); put("done", done); put("data", "AAAA")
        }
        assertEquals("AAAA", imagePart(chunk(0, false), 8, 0))
        assertEquals("AAAA", imagePart(chunk(4, true), 8, 4))
        assertEquals(null, imagePart(chunk(0, false), 8, 4))
        assertEquals(null, imagePart(chunk(4, true), 10, 4))
        assertEquals(null, imagePart(chunk(0, true), 8, 0))
        assertEquals(null, imagePart(chunk(6, true), 8, 6))
    }

    @Test fun malformedRangeCannotConfirmASend() = runBlocking {
        val feed = feed { after, _ -> if (after == null) page(0, 10, "first") else page(10, 9) }
        val previous = feed.readAll().conversation!!
        assertTrue(runCatching { feed.verify(previous) }.exceptionOrNull() is RexError)
        assertTrue(feed.state.value.entries.isEmpty())
    }

    @Test fun oversizedControlPageResumesAfterHelperUpdate() = runBlocking {
        var version = 6
        var attempts = 0
        val feed = feed { after, before ->
            when {
                before != null -> {
                    attempts++
                    if (version < 7) throw RexError("limit", "control response exceeds 1048576 bytes", 0)
                    page(0, before, "older", version = version)
                }
                after == null -> page(10, 20, "recent", version = version)
                else -> page(after, after, version = version)
            }
        }
        assertTrue(feed.readAll().partial)
        assertEquals(TranscriptFeed.Status.Live, feed.readAll().status)
        assertEquals(1, attempts)
        version = 7
        assertEquals(listOf("older", "recent"), feed.readAll().entries.map { (it as ChatEntry.User).text })
    }

    @Test fun cancellingRunCancelsThePendingBackfill() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val feed = feed { _, before ->
            if (before == null) page(10, 20, "recent") else {
                started.complete(Unit)
                try { awaitCancellation() } finally { cancelled.complete(Unit) }
            }
        }
        val job = launch { feed.run() }
        try { withTimeout(5000) { started.await() } } finally { job.cancelAndJoin() }
        assertTrue(cancelled.isCompleted)
    }

    @Test fun staleBackfillCannotBlockVerificationOrReplaceANewConversation() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val feed = feed { after, before ->
            when {
                before != null && started.isCompleted -> page(0, 10, "earlier", session = "other")
                before != null -> {
                    started.complete(Unit)
                    release.await()
                    page(0, 10, "stale")
                }
                !started.isCompleted -> page(10, 20, "recent")
                after != null -> page(after, after, session = "other")
                else -> page(10, 20, "replacement", session = "other")
            }
        }
        val job = launch { feed.run() }
        try {
            withTimeout(5000) {
                started.await()
                val expected = feed.state.value.conversation!!
                val error = runCatching { feed.verify(expected) }.exceptionOrNull()
                assertEquals("chat_changed", (error as? RexError)?.code)
                release.complete(Unit)
                val current = feed.state.first { !it.hasOlder }
                assertEquals(listOf("earlier", "replacement"), current.entries.map { (it as ChatEntry.User).text })
            }
        } finally { job.cancelAndJoin() }
    }

    @Test
    fun aBoundedSearchCanContinuePastPagesWithNoMessages() = runBlocking {
        val feed = feed { after, before ->
            when {
                after != null -> page(after, after)
                before == null -> page(200, 300, "newest")
                before == 200L -> page(100, 200)
                before == 100L -> page(0, 100, "wanted")
                else -> error("Unexpected offset $before")
            }
        }
        val recent = feed.readAll(maxReads = 1)
        assertTrue(recent.partial)
        assertTrue(recent.hasOlder)
        assertTrue(chatMatches(recent.entries, "wanted").isEmpty())
        val all = feed.readAll(maxReads = 1)
        assertFalse(all.partial)
        assertEquals(listOf(1), chatMatches(all.entries.asReversed(), "wanted"))
    }

    @Test
    fun noProgressStopsReadingButDoesNotClaimTheSearchIsComplete() = runBlocking {
        var reads = 0
        val feed = feed { _, before ->
            reads++
            if (before == null) page(10, 20, "recent") else page(before, before)
        }
        val state = feed.readAll()
        assertEquals(2, reads)
        assertFalse(state.hasOlder)
        assertTrue(state.partial)
    }

    @Test
    fun reachingTheFeedCapMarksTheCopyPartialEvenAtOffsetZero() = runBlocking {
        val feed = feed { _, _ -> page(0, 10000, "message", count = 4001) }
        val state = feed.readAll()
        assertEquals(4000, state.entries.size)
        assertFalse(state.hasOlder)
        assertTrue(state.partial)
    }
}
