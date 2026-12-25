package dev.compy.rex.agent

import dev.compy.rex.ServerConfig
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

    private fun page(start: Long, stop: Long, text: String = "", count: Int = 1) = buildJsonObject {
        put("available", true)
        put("agent", "pi")
        put("session", "conversation")
        put("start", start)
        put("stop", stop)
        putJsonArray("lines") {
            if (text.isNotEmpty()) repeat(count) {
                add(JsonPrimitive("""{"type":"message","message":{"role":"user","content":[{"type":"text","text":"$text"}]}}"""))
            }
        }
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
        assertFalse(state.loadingOlder)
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
