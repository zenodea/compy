package dev.compy.rex

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** A stack per control socket, like Rex. No host, clock or Android UI is needed. */
class UndoCloseTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val sockets = mutableListOf<Socket>()
    private var revision = 20
    private var refuse: String? = null
    private var disconnect: String? = null
    private var undoFailure = false
    private var timeoutAfter: String? = null
    private val errors = mutableListOf<String>()
    private val events = mutableListOf<UndoClose.Closed>()
    private val restored = mutableListOf<String>()
    private val http = object : OkHttpClient() {
        override fun newWebSocket(request: Request, listener: WebSocketListener): WebSocket {
            val socket = Socket(request, listener)
            sockets += socket
            listener.onMessage(socket, """{"type":"welcome","protocol":"rex.control.v1","api_revision":$revision}""")
            return socket
        }
    }
    private val server = ServerConnection(ServerConfig("host", "http://localhost"), "test", http, scope, "test", "test")

    private inner class Socket(private val request: Request, private val listener: WebSocketListener) : WebSocket {
        val closes = mutableListOf<JsonObject>()
        val stack = mutableListOf<String>()
        var closed = false
        var undos = 0
        override fun request() = request
        override fun queueSize() = 0L
        override fun send(bytes: ByteString) = error("Unexpected binary message")
        override fun close(code: Int, reason: String?): Boolean { closed = true; return true }
        override fun cancel() { closed = true }
        override fun send(text: String): Boolean {
            check(!closed)
            val message = Json.parseToJsonElement(text).obj()!!
            val payload = message["payload"].obj()
            val result = when (message["method"].str()) {
                "session.bootstrap" -> """{"attach_all":{"sessions":[{"session_id":"s"}]}}"""
                "session.view" -> """{"session_id":"s","windows":[{"window_id":"a"},{"window_id":"b"},{"window_id":"c"}]}"""
                "session.destroy" -> error("Never destroy a session")
                "session.close_window" -> {
                    closes += payload!!
                    val id = payload["window_id"].str()!!
                    if (id == disconnect) {
                        listener.onFailure(this, java.io.IOException(), null)
                        return true
                    }
                    if (id == refuse) null else { stack += id; "{}" }
                }
                "client.undo_close" -> {
                    undos++
                    if (undoFailure) null else stack.removeLastOrNull()?.let {
                        restored += it
                        """{"session_id":"s","window_id":"$it"}"""
                    }
                }
                else -> "{}"
            }
            // Simulate Rex applying a request whose response never reaches Compy.
            if (message["method"].str() == timeoutAfter) runBlocking { withTimeout(0L) { error("Expected timeout") } }
            val code = if (undoFailure) "busy" else "not_found"
            val reply = result?.let { """"payload":$it""" } ?: """"error":{"code":"$code"}"""
            listener.onMessage(this, """{"type":"response","id":${message["id"]},$reply}""")
            return true
        }
    }

    @Before fun start() {
        scope.launch { server.undo.closed.collect { events += it } }
        server.connect()
    }

    @After fun stop() {
        server.shutdown()
        scope.cancel()
    }

    @Test fun aSelectionClosesOnlySpecifiedWindowsAndReopensAsOneAction() {
        server.closeWindow("s", "c", errors::add)
        server.closeWindows("s", listOf("b", "a", "b"), errors::add)
        assertEquals(listOf("Window closed", "2 windows closed"), events.map { it.text })
        val batch = sockets.last()
        assertEquals(listOf("b", "a"), batch.stack)
        assertTrue(batch.closes.all { it["session_id"].str() == "s" && it["undoable"].bool() == true })
        server.undo.undo(errors::add)
        assertEquals(listOf("a", "b"), restored)
        assertTrue(batch.closed)
        assertTrue(server.undo.available.value)
        server.undo.undo(errors::add)
        assertEquals(listOf("a", "b", "c"), restored)
        assertFalse(server.undo.available.value)
        assertTrue(errors.isEmpty())
    }

    @Test fun aStaleSnackbarCannotUndoAnotherActionEvenWithIdenticalText() {
        server.closeWindows("s", listOf("a"), errors::add)
        val first = events.single()
        server.closeWindow("s", "c", errors::add)
        server.undo.undo(errors::add, first)
        server.undo.undo(errors::add, first)
        assertEquals(listOf("a"), restored)
        assertEquals(1, errors.size)
        assertEquals(0, sockets.last().undos)
    }

    @Test fun aMissingHeldWindowCannotPopAnEarlierClose() {
        server.closeWindow("s", "c", errors::add)
        server.closeWindows("s", listOf("a", "b"), errors::add)
        sockets.last().stack.remove("a")
        server.undo.undo(errors::add)
        assertEquals(listOf("b"), restored)
        assertEquals(listOf("c"), sockets[1].stack)
        assertEquals(1, errors.size)
    }

    @Test fun losingTheBatchConnectionNeverRetriesOrFallsBack() {
        disconnect = "b"
        server.closeWindows("s", listOf("a", "b", "c"), errors::add)
        assertEquals(listOf("a", "b"), sockets.flatMap { it.closes }.map { it["window_id"].str() })
        assertEquals(1, errors.size)
        assertTrue(events.isEmpty())
        assertTrue(sockets.last().closed)
    }

    @Test fun aFailedUndoDoesNotRetryOrDiscardTheRemainingBatch() {
        server.closeWindows("s", listOf("a", "b"), errors::add)
        undoFailure = true
        server.undo.undo(errors::add, events.single())
        assertEquals(1, errors.size)
        assertEquals(1, sockets.last().undos)
        assertTrue(server.undo.available.value)
        undoFailure = false
        server.undo.undo(errors::add)
        assertEquals(listOf("b", "a"), restored)
    }

    @Test fun aRefusedSingleUndoCannotExposeTheWrongStackEntry() {
        server.closeWindow("s", "a", errors::add)
        server.closeWindow("s", "b", errors::add)
        undoFailure = true
        server.undo.undo(errors::add, events.last())
        undoFailure = false
        server.undo.undo(errors::add, events.first())
        assertEquals(2, errors.size)
        assertEquals(1, sockets.last().undos)
        assertTrue(restored.isEmpty())
        server.undo.undo(errors::add)
        assertEquals(listOf("b"), restored)
        assertTrue(server.undo.available.value)
        server.undo.undo(errors::add)
        assertEquals(listOf("b", "a"), restored)
    }

    @Test fun refusingAnOlderBatchDoesNotMakeItTheLatestClose() {
        server.closeWindows("s", listOf("a", "b"), errors::add)
        server.closeWindow("s", "c", errors::add)
        undoFailure = true
        server.undo.undo(errors::add, events.first())
        undoFailure = false
        server.undo.undo(errors::add)
        assertEquals(listOf("c"), restored)
        server.undo.undo(errors::add)
        assertEquals(listOf("c", "b", "a"), restored)
    }

    @Test fun aBatchSetupTimeoutDoesNotCostAnotherActionItsUndo() {
        server.closeWindow("s", "a", errors::add)
        timeoutAfter = "session.view"
        server.closeWindows("s", listOf("b", "c"), errors::add)
        assertEquals(1, errors.size)
        assertTrue(sockets.last().closed)
        assertTrue(sockets.last().closes.isEmpty())
        timeoutAfter = null
        server.undo.undo(errors::add)
        assertEquals(listOf("a"), restored)
    }

    @Test fun anUnconfirmedSingleCloseRetiresOnlyItsOwnStack() {
        server.closeWindows("s", listOf("c"), errors::add)
        server.closeWindow("s", "a", errors::add)
        timeoutAfter = "session.close_window"
        server.closeWindow("s", "b", errors::add)
        assertEquals(1, errors.size)
        assertTrue(sockets.last().closed)
        assertEquals(listOf("a", "b"), sockets.last().stack)
        server.undo.undo(errors::add, events.last())
        assertTrue(restored.isEmpty())
        server.undo.undo(errors::add)
        assertEquals(listOf("c"), restored)
    }

    @Test fun anUnconfirmedSingleUndoCannotPopAnotherClose() {
        server.closeWindow("s", "a", errors::add)
        server.closeWindow("s", "b", errors::add)
        timeoutAfter = "client.undo_close"
        server.undo.undo(errors::add)
        assertEquals(1, errors.size)
        assertTrue(sockets.last().closed)
        assertFalse(server.undo.available.value)
        timeoutAfter = null
        server.undo.undo(errors::add, events.last())
        assertEquals(listOf("b"), restored)
        server.closeWindow("s", "c", errors::add)
        server.undo.undo(errors::add)
        assertEquals(listOf("b", "c"), restored)
    }

    @Test fun removingTheHostReleasesBothKindsOfConnection() {
        server.closeWindow("s", "c", errors::add)
        server.closeWindows("s", listOf("a", "b"), errors::add)
        server.shutdown()
        assertTrue(sockets.all { it.closed })
        assertFalse(server.undo.available.value)
    }

    @Test fun partialFailureStopsImmediatelyAndKeepsOneUndoForConfirmedCloses() {
        refuse = "b"
        server.closeWindows("s", listOf("a", "b", "c"), errors::add)
        assertEquals("Closed 1 of 3 windows", events.single().text)
        assertEquals(listOf("a", "b"), sockets.last().closes.map { it["window_id"].str() })
        server.undo.undo(errors::add)
        assertEquals(listOf("a"), restored)
        assertEquals(1, sockets.last().undos)
    }

    @Test fun invalidSelectionsNeverCloseAnything() {
        server.closeWindows("s", emptyList(), errors::add)
        server.closeWindows("s", List(UndoClose.MAX_BATCH + 1) { "$it" }, errors::add)
        server.closeWindows("s", listOf("a", "stale"), errors::add)
        server.closeWindows("other", listOf("a"), errors::add)
        assertEquals(4, errors.size)
        assertTrue(events.isEmpty())
        assertTrue(sockets.all { it.closes.isEmpty() })
        assertTrue(sockets.drop(1).all { it.closed })
    }

    @Test fun anOldHostAllowsSingleCloseButNoIrreversibleBatchFallback() {
        revision = 19
        server.closeWindows("s", listOf("a", "b"), errors::add)
        assertEquals(1, errors.size)
        assertTrue(sockets.all { it.closes.isEmpty() })
        server.closeWindow("s", "c", errors::add)
        assertEquals("c", sockets.first().closes.single()["window_id"].str())
        assertTrue(events.isEmpty())
    }
}
