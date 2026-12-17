package dev.compy.rex.files

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.Base64
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Runs [FileDownload.receive] against a small WebSocket server in the test, which plays the
 * server's side of a download: whole files, a dropped connection, a refusal, and files too large.
 */
class FileStreamTest {
    private val ticket = "UBECUKA5LtUmC8Eqp1iKAQ"
    private val http = OkHttpClient()
    private var server: ServerSocket? = null
    @Volatile private var hello: ByteArray? = null

    @After
    fun stop() {
        runCatching { server?.close() }
        http.dispatcher.executorService.shutdown()
    }

    /** Starts a server for one connection. [play] sends what the server sends after the hello. */
    private fun serve(play: (OutputStream, java.net.Socket) -> Unit): String {
        val socket = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        server = socket
        thread(isDaemon = true) {
            runCatching {
                socket.accept().use { s ->
                    val input = s.getInputStream()
                    val out = s.getOutputStream()
                    val key = headers(input)["sec-websocket-key"].orEmpty()
                    val accept = Base64.getEncoder().encodeToString(
                        MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()),
                    )
                    out.write(
                        ("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                            "Sec-WebSocket-Accept: $accept\r\nSec-WebSocket-Protocol: rex.data.bytes.v1\r\n\r\n").toByteArray(),
                    )
                    out.flush()
                    hello = readFrame(input)
                    play(out, s)
                    // Waits for the client to go, so a close isn't cut short.
                    runCatching { while (input.read() >= 0) Unit }
                }
            }
        }
        return "http://127.0.0.1:${socket.localPort}"
    }

    private fun headers(input: InputStream): Map<String, String> {
        val text = StringBuilder()
        while (!text.endsWith("\r\n\r\n")) {
            val b = input.read()
            if (b < 0) break
            text.append(b.toChar())
        }
        return text.split("\r\n").drop(1).mapNotNull { line ->
            val colon = line.indexOf(':').takeIf { it > 0 } ?: return@mapNotNull null
            line.substring(0, colon).trim().lowercase() to line.substring(colon + 1).trim()
        }.toMap()
    }

    /** Reads one frame from the client, which always masks what it sends. */
    private fun readFrame(input: InputStream): ByteArray {
        input.read()
        val second = input.read()
        var length = (second and 0x7f).toLong()
        if (length == 126L) length = ((input.read() shl 8) or input.read()).toLong()
        if (length == 127L) length = (0 until 8).fold(0L) { acc, _ -> (acc shl 8) or input.read().toLong() }
        val mask = ByteArray(4).also { input.readNBytes(it, 0, 4) }
        val payload = input.readNBytes(length.toInt())
        return ByteArray(payload.size) { (payload[it].toInt() xor mask[it % 4].toInt()).toByte() }
    }

    private fun frame(opcode: Int, payload: ByteArray): ByteArray {
        val head = ByteArrayOutputStream()
        head.write(0x80 or opcode)
        when {
            payload.size < 126 -> head.write(payload.size)
            payload.size < 65536 -> {
                head.write(126)
                head.write(payload.size shr 8)
                head.write(payload.size and 0xff)
            }
            else -> {
                head.write(127)
                for (i in 7 downTo 0) head.write(((payload.size.toLong() shr (8 * i)) and 0xff).toInt())
            }
        }
        head.write(payload)
        return head.toByteArray()
    }

    private fun OutputStream.binary(bytes: ByteArray) {
        write(frame(0x2, bytes))
        flush()
    }

    private fun OutputStream.close(code: Int) {
        write(frame(0x8, byteArrayOf((code shr 8).toByte(), code.toByte())))
        flush()
    }

    private val welcome = ByteArray(32).also { it[0] = 0x81.toByte() }

    private fun receive(url: String, sink: OutputStream, limit: Long = Long.MAX_VALUE, stopAtLimit: Boolean = false): Received =
        runBlocking { FileDownload.receive(http, url, ticket, sink, limit, stopAtLimit) }

    private fun expectError(reason: DownloadError.Reason, block: () -> Unit) {
        try {
            block()
            fail("expected $reason")
        } catch (e: DownloadError) {
            assertEquals(reason, e.reason)
        }
    }

    @Test
    fun `a whole file arrives as it was sent`() {
        val parts = listOf(ByteArray(100_000) { it.toByte() }, "middle".toByteArray(), ByteArray(70_000) { 7 })
        val url = serve { out, _ ->
            out.binary(welcome)
            parts.forEach { out.binary(it) }
            out.close(1000)
        }
        val sink = ByteArrayOutputStream()
        val got = receive(url, sink)
        assertTrue(got.whole)
        assertEquals(parts.sumOf { it.size }.toLong(), got.bytes)
        assertArrayEquals(parts.reduce { a, b -> a + b }, sink.toByteArray())
        // The server was greeted with 0x01 and the ticket's bytes.
        assertArrayEquals(FileDownload.hello(ticket), hello)
    }

    @Test
    fun `an empty file is whole too`() {
        val url = serve { out, _ ->
            out.binary(welcome)
            out.close(1000)
        }
        assertEquals(Received(0, whole = true), receive(url, ByteArrayOutputStream()))
    }

    @Test
    fun `a dropped connection fails the download`() {
        val url = serve { out, socket ->
            out.binary(welcome)
            out.binary(ByteArray(5000))
            socket.close()
        }
        expectError(DownloadError.Reason.Lost) { receive(url, ByteArrayOutputStream()) }
    }

    @Test
    fun `any close but a normal one fails the download`() {
        val url = serve { out, _ ->
            out.binary(welcome)
            out.binary(ByteArray(10))
            out.close(1011)
        }
        expectError(DownloadError.Reason.Lost) { receive(url, ByteArrayOutputStream()) }
    }

    @Test
    fun `a stream that doesn't start with the welcome is refused`() {
        val url = serve { out, _ ->
            out.binary(ByteArray(32))
            out.close(1000)
        }
        expectError(DownloadError.Reason.Failed) { receive(url, ByteArrayOutputStream()) }
    }

    @Test
    fun `a preview stops at its limit and keeps what came`() {
        val url = serve { out, _ ->
            out.binary(welcome)
            repeat(10) { out.binary(ByteArray(1000) { 1 }) }
            out.close(1000)
        }
        val sink = ByteArrayOutputStream()
        val got = receive(url, sink, limit = 2500, stopAtLimit = true)
        assertFalse(got.whole)
        assertEquals(2500L, got.bytes)
        assertEquals(2500, sink.size())
    }

    @Test
    fun `a file past the limit fails instead of filling the phone`() {
        val url = serve { out, _ ->
            out.binary(welcome)
            repeat(10) { out.binary(ByteArray(1000)) }
            out.close(1000)
        }
        expectError(DownloadError.Reason.TooLarge) { receive(url, ByteArrayOutputStream(), limit = 2500) }
    }

    @Test
    fun `a sink that can't be written fails the download`() {
        val url = serve { out, _ ->
            out.binary(welcome)
            out.binary(ByteArray(10))
            out.close(1000)
        }
        val full = object : OutputStream() {
            override fun write(b: Int) = throw java.io.IOException("No space left on device")
            override fun write(b: ByteArray, off: Int, len: Int) = throw java.io.IOException("No space left on device")
        }
        expectError(DownloadError.Reason.WriteFailed) { receive(url, full) }
    }
}
