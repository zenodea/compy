package dev.compy.live

import dev.compy.rex.ForwardTarget
import dev.compy.rex.RexControl
import dev.compy.rex.ServerConfig
import dev.compy.rex.ServerConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** Forwards real connections through a live Rex server with the code the app uses. */
class LiveForwardTest {
    /** A server on this machine, which is also the Rex server's, that sends back what it is sent once the sender is done. */
    private fun echoServer(): ServerSocket {
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (true) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    socket.use {
                        val all = it.getInputStream().readBytes()
                        it.getOutputStream().write(all)
                        it.getOutputStream().flush()
                    }
                }
            }
        }
        return server
    }

    private fun tunnels(sessionId: String): Int = runBlocking {
        val control = RexControl(LiveRex.http, LiveRex.require(), "Compy live test", "test", onEvent = { _, _ -> }, onClosed = { _, _ -> })
        try {
            control.open(null)
            control.call("session.attach", buildJsonObject { put("session_id", sessionId) })
            val blocks = (control.call("session.list_blocks", buildJsonObject { put("session_id", sessionId) }) as JsonObject)["blocks"] as JsonArray
            blocks.count { ((it as JsonObject)["creator_name"] as JsonPrimitive).content == "com.superlogical.tunnel" }
        } finally {
            control.close()
        }
    }

    /** The app's own connection to the live server, whose port forwards these tests use. */
    private fun connection(url: String, scope: CoroutineScope) =
        ServerConnection(ServerConfig("live", url), "Live", LiveRex.http, scope, "Compy live test", "test")

    /** Waits for the server to have [count] tunnels in [sessionId]: stopping a forward closes its tunnel a moment later. */
    private fun awaitTunnels(sessionId: String, count: Int) {
        val until = System.currentTimeMillis() + 10_000
        while (tunnels(sessionId) != count && System.currentTimeMillis() < until) Thread.sleep(100)
        assertEquals(count, tunnels(sessionId))
    }

    private fun roundTrip(port: Int, sent: ByteArray): ByteArray = Socket("127.0.0.1", port).use { socket ->
        socket.soTimeout = 20_000
        val writer = thread {
            socket.getOutputStream().write(sent)
            socket.getOutputStream().flush()
            // "No more from here", with the answer still to come.
            socket.shutdownOutput()
        }
        val back = socket.getInputStream().readBytes()
        writer.join()
        back
    }

    @Test
    fun carriesBytesBothWaysAndCleansUp() {
        val url = LiveRex.require()
        val pane = LiveRex.pane()
        val before = tunnels(pane.sessionId)
        val echo = echoServer()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val forwards = connection(url, scope).forwards
        try {
            runBlocking {
                val forward = forwards.open(pane.sessionId, ForwardTarget.parse("http://localhost:${echo.localPort}/page?x=1")!!)
                assertEquals("http://127.0.0.1:${forward.localPort}/page?x=1", forward.target.localLink(forward.localPort))
                // A forward to the same place is the same forward.
                assertEquals(forward.id, forwards.open(pane.sessionId, ForwardTarget.parse("127.0.0.1:${echo.localPort}")!!.copy(host = "localhost")).id)
                assertEquals(1, forwards.forwards.value.size)
                assertEquals(before + 1, tunnels(pane.sessionId))

                val small = "GET / HTTP/1.0\r\n\r\n".toByteArray()
                assertArrayEquals(small, roundTrip(forward.localPort, small))
                // Three megabytes, more than is ever queued at once, and several at the same time.
                val big = ByteArray(3 * 1024 * 1024) { (it * 7 + it / 1000).toByte() }
                val results = (1..3).map { n -> n to arrayOfNulls<ByteArray>(1) }
                results.map { (_, slot) -> thread { slot[0] = roundTrip(forward.localPort, big) } }.forEach { it.join() }
                results.forEach { (n, slot) -> assertArrayEquals("connection $n", big, slot[0]) }
                assertArrayEquals(ByteArray(0), roundTrip(forward.localPort, ByteArray(0)))

                // Closing takes the tunnel off the server too.
                forwards.stop(forward.id)
                assertEquals(0, forwards.forwards.value.size)
                awaitTunnels(pane.sessionId, before)
            }
        } finally {
            forwards.stopAll()
            echo.close()
            scope.cancel()
        }
    }

    @Test
    fun aPortNothingListensOnClosesTheConnectionAndNotTheForward() {
        val url = LiveRex.require()
        val pane = LiveRex.pane()
        val dead = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val forwards = connection(url, scope).forwards
        val before = tunnels(pane.sessionId)
        try {
            runBlocking {
                val forward = forwards.open(pane.sessionId, ForwardTarget("localhost", dead))
                assertArrayEquals(ByteArray(0), roundTrip(forward.localPort, "hello".toByteArray()))
                assertEquals(1, forwards.forwards.value.size)
                forwards.stop(forward.id)
                awaitTunnels(pane.sessionId, before)
            }
        } finally {
            forwards.stopAll()
            scope.cancel()
        }
    }
}
