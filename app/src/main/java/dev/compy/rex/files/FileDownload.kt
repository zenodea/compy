package dev.compy.rex.files

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.IOException
import java.io.OutputStream
import kotlin.coroutines.coroutineContext
import dev.compy.rex.RexError
import dev.compy.rex.SideControl
import dev.compy.rex.long
import dev.compy.rex.str

/** A file on a pane's machine, as Rex described it when its download began. */
data class RemoteFile(
    /** Its absolute path, with links left as they are. */
    val path: String,
    val name: String,
    /** Its size when it was opened. The stream may carry more or less if it is changing. */
    val size: Long,
    val modifiedAt: String?,
)

/** Why a download didn't happen, with a message meant for people. */
class DownloadError(val reason: Reason, message: String) : Exception(message) {
    enum class Reason { NotFound, Folder, Denied, TooLarge, Lost, WriteFailed, Failed }
}

/** A download Rex has agreed to: the file, and the single-use ticket that carries its bytes. */
class DownloadTicket(val file: RemoteFile, val ticket: String)

/** How a download ended: the bytes that arrived, and whether that is the whole file. */
data class Received(val bytes: Long, val whole: Boolean)

/**
 * Downloads files from the machine a pane runs on. Rex gives a ticket for one file at API
 * revision 13, and the file's bytes then arrive on a `rex.data.bytes.v1` stream of their own,
 * which [receive] writes straight to where they go, so no file is ever held in memory whole.
 */
object FileDownload {
    const val API_REVISION = 13
    const val SUBPROTOCOL = "rex.data.bytes.v1"
    private const val HELLO: Byte = 0x01
    private const val WELCOME: Byte = 0x81.toByte()
    private const val HANDSHAKE_TIMEOUT_MS = 15_000L
    /** With nothing heard from the server for this long, the download gives up. */
    private const val QUIET_TIMEOUT_MS = 60_000L
    private const val PROGRESS_EVERY_MS = 100L

    /** A new data reference for a download: `download:` and a lower-case UUID, as Rex asks. */
    fun newRef(): String = "download:" + java.util.UUID.randomUUID().toString().lowercase()

    /** The message that opens the data stream: 0x01 and the ticket's 16 bytes. Null for a ticket that isn't one. */
    fun hello(ticket: String): ByteArray? {
        val raw = runCatching { java.util.Base64.getUrlDecoder().decode(ticket.trimEnd('=')) }.getOrNull() ?: return null
        if (raw.size != 16) return null
        return byteArrayOf(HELLO) + raw
    }

    /** Whether the server's first message accepts the stream. */
    fun isWelcome(message: ByteArray): Boolean = message.isNotEmpty() && message[0] == WELCOME

    /**
     * Asks for one file. A relative path is found from the pane's working directory, and `~` is
     * the home folder. Throws [DownloadError].
     */
    suspend fun begin(side: SideControl, sessionId: String, blockId: String, path: String): DownloadTicket {
        val result = try {
            side.blockCall(
                sessionId, blockId, "com.superlogical.terminal.download_begin",
                buildJsonObject {
                    put("ref", newRef())
                    put("path", path)
                },
            )
        } catch (e: RexError) {
            throw refusal(e, path)
        } catch (_: TimeoutCancellationException) {
            throw DownloadError(DownloadError.Reason.Lost, "The server took too long to answer")
        }
        val ticket = result?.get("ticket").str()
            ?: throw DownloadError(DownloadError.Reason.Failed, "The server didn't send the file")
        val file = RemoteFile(
            path = result?.get("path").str()?.ifEmpty { null } ?: path,
            name = result?.get("name").str()?.ifEmpty { null } ?: baseName(path),
            size = result?.get("size").long()?.coerceAtLeast(0) ?: 0,
            modifiedAt = result?.get("modified_at").str(),
        )
        return DownloadTicket(file, ticket)
    }

    /** Turns Rex's refusal into one of the reasons a person can act on. */
    internal fun refusal(e: RexError, path: String): DownloadError {
        val message = e.message.orEmpty()
        return when {
            e.code == "not_found" -> DownloadError(DownloadError.Reason.NotFound, "There's no file at $path")
            e.code == "disconnected" -> DownloadError(DownloadError.Reason.Lost, "Lost the connection to the server")
            message.contains("is a directory") -> DownloadError(DownloadError.Reason.Folder, "That's a folder")
            message.contains("permission denied", ignoreCase = true) || e.code == "forbidden" ->
                DownloadError(DownloadError.Reason.Denied, "Rex isn't allowed to read that file")
            message.contains("not a regular file") -> DownloadError(DownloadError.Reason.Failed, "That isn't a file that can be downloaded")
            e.code == "revision_too_low" || e.code == "method_not_found" ->
                DownloadError(DownloadError.Reason.Failed, "This server's Rex is too old to send files. Update Rex there.")
            else -> DownloadError(DownloadError.Reason.Failed, message.ifEmpty { "The server refused the download" })
        }
    }

    /**
     * Receives a file's bytes into [sink], which the caller opens and closes. Past [limit] bytes
     * it stops: with [stopAtLimit] that is the end, as for a preview of a file's start, and
     * otherwise the download fails as too large. [onProgress] gets the bytes so far, now and then,
     * on another thread. Cancelling the coroutine stops it at once. Throws [DownloadError].
     */
    suspend fun receive(
        http: OkHttpClient,
        baseUrl: String,
        ticket: String,
        sink: OutputStream,
        limit: Long,
        stopAtLimit: Boolean = false,
        onProgress: (Long) -> Unit = {},
    ): Received {
        val hello = hello(ticket) ?: throw DownloadError(DownloadError.Reason.Failed, "The server sent a ticket that can't be used")
        val stream = Stream(sink, limit, stopAtLimit, onProgress)
        val request = Request.Builder()
            .url("$baseUrl/api/data")
            .header("Sec-WebSocket-Protocol", SUBPROTOCOL)
            .build()
        val socket = http.newWebSocket(request, stream.listener(hello))
        try {
            withTimeoutOrNull(HANDSHAKE_TIMEOUT_MS) { stream.welcomed.await() }
                ?: throw DownloadError(DownloadError.Reason.Lost, "The server didn't start sending the file")
            while (coroutineContext.isActive) {
                val done = withTimeoutOrNull(1_000) { stream.result.await() }
                if (done != null) return done
                if (System.currentTimeMillis() - stream.heardAt > QUIET_TIMEOUT_MS) {
                    throw DownloadError(DownloadError.Reason.Lost, "The server stopped sending the file")
                }
            }
            throw kotlinx.coroutines.CancellationException()
        } finally {
            // Nothing is written to the sink after this, so the caller may close or delete it.
            stream.stop()
            socket.cancel()
        }
    }

    private class Stream(
        private val sink: OutputStream,
        private val limit: Long,
        private val stopAtLimit: Boolean,
        private val onProgress: (Long) -> Unit,
    ) {
        val welcomed = CompletableDeferred<Unit>()
        val result = CompletableDeferred<Received>()
        @Volatile var heardAt = System.currentTimeMillis()
        private var received = 0L
        private var toldAt = 0L
        private var stopped = false
        @Volatile private var gotWelcome = false
        private val lock = Any()

        fun stop() = synchronized(lock) { stopped = true }

        private fun fail(error: DownloadError) {
            welcomed.completeExceptionally(error)
            result.completeExceptionally(error)
        }

        fun listener(hello: ByteArray) = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(hello.toByteString())
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                heardAt = System.currentTimeMillis()
                if (!welcomed.isCompleted) {
                    if (isWelcome(bytes.toByteArray())) {
                        gotWelcome = true
                        welcomed.complete(Unit)
                    } else {
                        fail(DownloadError(DownloadError.Reason.Failed, "The server refused the download"))
                        webSocket.cancel()
                    }
                    return
                }
                // Written here, on the socket's own thread: while the disk is busy the socket
                // reads nothing more, so the server waits instead of the phone filling memory.
                synchronized(lock) {
                    if (stopped || result.isCompleted) return
                    val room = limit - received
                    val n = minOf(bytes.size.toLong(), room).toInt()
                    try {
                        if (n > 0) bytes.substring(0, n).write(sink)
                    } catch (_: IOException) {
                        fail(DownloadError(DownloadError.Reason.WriteFailed, "Couldn't write the file on the phone. It may be full."))
                        webSocket.cancel()
                        return
                    }
                    received += n
                    if (bytes.size > room) {
                        if (stopAtLimit) {
                            result.complete(Received(received, whole = false))
                        } else {
                            fail(DownloadError(DownloadError.Reason.TooLarge, "The file is too large for this"))
                        }
                        webSocket.cancel()
                        return
                    }
                    val now = System.currentTimeMillis()
                    if (now - toldAt >= PROGRESS_EVERY_MS) {
                        toldAt = now
                        onProgress(received)
                    }
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                fail(DownloadError(DownloadError.Reason.Failed, "The server sent something that isn't the file"))
                webSocket.cancel()
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                ended(code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = ended(code, reason)

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                fail(DownloadError(DownloadError.Reason.Lost, "The connection dropped before the file was whole"))
            }

            private fun ended(code: Int, reason: String) {
                synchronized(lock) {
                    // Only a normal close after the welcome means the whole file arrived.
                    if (code == 1000 && gotWelcome) {
                        onProgress(received)
                        result.complete(Received(received, whole = true))
                    } else {
                        fail(DownloadError(DownloadError.Reason.Lost, "The download stopped: ${reason.ifEmpty { "code $code" }}"))
                    }
                }
            }
        }
    }
}
