package dev.compy.rex

import dev.compy.rex.files.UploadFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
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

    @Test fun composerDoesNotQueueInputWhileOffline() = runBlocking {
        server.pause()
        val failure = runCatching { server.sendMessage("session", "pane", "text", enter = true) }.exceptionOrNull()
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
