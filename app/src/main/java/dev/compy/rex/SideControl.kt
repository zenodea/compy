package dev.compy.rex

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient

/**
 * A control connection for work that needs a revision of the API, or a connection, of its own.
 *
 * The main connection speaks revision 17, which already has downloads (13) and a terminal's
 * listening ports (15); [ServerConnection.onMain] lends it out as one of these for such calls.
 * [ServerConnection.openSide] opens a second connection: for undoing a close (20), which must also
 * come from the connection that closed it, and for what lives only as long as its connection, such
 * as a tunnel or an upload held for a message. Rex refuses a method newer than a connection's
 * revision with `revision_too_low`.
 *
 * Whoever opens a second connection closes it, and blocks it creates, such as a tunnel, lose their
 * owner when it does. Closing the main connection lent this way does nothing.
 */
class SideControl internal constructor(
    private val control: RexControl,
    /** The revision the server agreed to, which is at least the one asked for. */
    val revision: Int,
    /** For the data streams of what this connection starts, such as a download. */
    val http: OkHttpClient,
    val baseUrl: String,
    /** Set when this is the main connection lent out: it attaches as the main one does, and stays open. */
    private val attachVia: (suspend (String) -> Unit)? = null,
) {
    private val attached = HashSet<String>()
    private val attachLock = Mutex()

    /** A session's blocks answer only to a connection attached to it. Attaching twice is harmless. */
    suspend fun attach(sessionId: String) {
        attachVia?.let { return it(sessionId) }
        attachLock.withLock {
            if (sessionId in attached) return
            control.call("session.attach", buildJsonObject { put("session_id", sessionId) })
            attached += sessionId
        }
    }

    suspend fun call(method: String, payload: JsonObject? = null, timeoutMs: Long = 15_000): JsonElement? =
        control.call(method, payload, timeoutMs)

    /** Calls one of a block's own methods, such as `com.superlogical.terminal.download_begin`. */
    suspend fun blockCall(
        sessionId: String,
        blockId: String,
        method: String,
        args: JsonObject = JsonObject(emptyMap()),
        timeoutMs: Long = 15_000,
    ): JsonObject? {
        attach(sessionId)
        return control.call(
            method,
            buildJsonObject {
                put("session_id", sessionId)
                put("block_id", blockId)
                put("args", args)
            },
            timeoutMs,
        ).obj()
    }

    fun close() {
        if (attachVia == null) control.close()
    }
}
