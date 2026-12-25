package dev.compy.rex

import dev.compy.rex.files.UploadFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

class ServerConnectionTest {
    private val queued = mutableListOf<Runnable>()
    private val scope = CoroutineScope(Executor { queued.add(it) }.asCoroutineDispatcher())
    private val server = ServerConnection(ServerConfig("id", "http://localhost"), "test", OkHttpClient(), scope, "test", "test")

    @After fun stop() {
        server.shutdown()
        scope.cancel()
    }

    @Test fun aBackgroundPaneDoesNotStartAStreamOrThemeProbe() {
        server.pauseStreams()
        server.holdTerminal("session", "block")
        server.learnHostTheme()
        assertTrue(queued.isEmpty())
        server.resumeStreams()
        server.holdTerminal("session", "another")
        assertTrue(queued.isNotEmpty())
    }

    @Test fun competingReportsCannotReceiveAnInlineReply() {
        fun record(kind: String) = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"state":"blocked","kind":"$kind","updated_at":"2026-11-05T11:59:00Z"}"""
        )
        val question = record("question")
        assertTrue(paneStatus(listOf(question))?.replyIdentity() != null)
        val reports = listOf(question, record("permission"))
        assertEquals("question", paneStatus(reports)?.kind)
        assertEquals(null, paneStatus(reports)?.replyIdentity())
        assertEquals(null, paneStatus(reports.reversed())?.replyIdentity())
    }

    @Test fun repliesRequireTheSameTimestampedQuestionEvenAfterProcessRestart() {
        val original = ProgramStatus("blocked", "question", "agent", "Ready?", updatedAt = "2026-11-05T11:59:00Z")
        val report = requireNotNull(original.replyIdentity())
        assertEquals(report, original.copy(since = 12345L).replyIdentity())
        assertEquals(null, original.copy(updatedAt = null).replyIdentity())
        assertEquals(null, original.copy(updatedAt = "bad").replyIdentity())
        assertEquals(null, original.copy(state = "done").replyIdentity())
        assertEquals(null, original.copy(state = "error").replyIdentity())
        assertTrue(report != original.copy(app = "another").replyIdentity())
        assertTrue(report != original.copy(kind = "auth").replyIdentity())
        assertTrue(report != original.copy(message = "Delete?").replyIdentity())
        assertTrue(report != original.copy(updatedAt = "2026-11-05T12:00:00Z").replyIdentity())
    }

    @Test fun notificationWaitingForConnectionBlocksOnlyItsPaneUntilCancelled() = runBlocking {
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            server.sendNotificationReply("session", "pane", "yes", "question") { error("not connected") }
        }
        suspend fun failure(block: String) = runCatching {
            server.sendMessage("session", block, "other", enter = true)
        }.exceptionOrNull() as RexError
        try {
            assertEquals("sending", failure("pane").code)
            assertEquals("disconnected", failure("other").code)
        } finally {
            first.cancelAndJoin()
        }
        assertEquals("disconnected", failure("pane").code)
    }

    @Test fun composerDoesNotQueueInputWhileOffline() = runBlocking {
        server.pause()
        val failure = runCatching {
            server.sendMessage("session", "pane", "text", enter = true) { error("should not start attachments") }
        }.exceptionOrNull()
        assertEquals("disconnected", (failure as RexError).code)
        assertTrue(queued.isEmpty())
    }

    @Test fun removingServerBeforeUploadStillDiscardsStagedFiles() = runBlocking {
        server.shutdown()
        var discarded = 0
        val file = UploadFile("photo", 1, discard = { discarded++ }) { error("should not open") }
        val failure = runCatching { server.upload("session", "pane", listOf(file)) }.exceptionOrNull()
        assertEquals("disconnected", (failure as RexError).code)
        assertEquals(1, discarded)
    }
}
