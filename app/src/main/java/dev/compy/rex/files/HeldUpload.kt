package dev.compy.rex.files

import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import dev.compy.rex.RexError
import dev.compy.rex.SideControl
import dev.compy.rex.str

/**
 * One file sent to a pane's machine whose path isn't typed yet. Rex types a file's path when its
 * stream ends, so this sends every byte but the end, and [finish] sends that when the message the
 * file goes with is sent. Until then the file can still be taken back with [cancel], and nothing
 * reaches the pane.
 *
 * The stream lives as long as the connection that asked for it, so that connection must stay
 * open until the file is finished or cancelled.
 */
class HeldUpload private constructor(private val stream: UploadStream, private val file: UploadFile) {
    /** False once the stream has dropped, after which the file has to be sent again. */
    val isAlive: Boolean get() = !stream.isEnded

    /** Ends the file, waits for Rex to type its path, and throws a [RexError] when it didn't. */
    suspend fun finish() {
        try {
            if (!stream.end()) throw RexError("closed", "The upload stopped before it was sent", 0)
            val (code, reason) = withTimeoutOrNull(FINISH_TIMEOUT_MS) { stream.result() }
                ?: throw RexError("timeout", "The server didn't confirm the upload in time", 0)
            if (code != 1000) throw RexError("upload_failed", "The upload didn't finish: ${reason.ifEmpty { "code $code" }}", 0)
        } finally {
            release()
        }
    }

    /** Drops the file. The server throws away what it had and types nothing. */
    fun cancel() {
        stream.cancel()
        release()
    }

    private var released = false

    private fun release() {
        if (released) return
        released = true
        runCatching { file.discard() }
    }

    companion object {
        private const val FINISH_TIMEOUT_MS = 60_000L

        /** Sends [file] to the pane [blockId] through [side], all but its end. */
        suspend fun begin(side: SideControl, sessionId: String, blockId: String, file: UploadFile, onSent: (Long) -> Unit): HeldUpload {
            val ticket = side.blockCall(
                sessionId, blockId, "com.superlogical.terminal.upload_begin",
                buildJsonObject {
                    put("ref", "upload:${java.util.UUID.randomUUID()}")
                    put("name", file.name)
                    put("size", file.size)
                },
            )?.get("ticket").str() ?: throw RexError("internal", "The server sent no upload ticket", 0)
            val stream = UploadStream(side.http, side.baseUrl, ticket)
            try {
                stream.send(file, end = false, onSent = onSent)
            } catch (e: Throwable) {
                stream.cancel()
                runCatching { file.discard() }
                throw e
            }
            return HeldUpload(stream, file)
        }
    }
}
