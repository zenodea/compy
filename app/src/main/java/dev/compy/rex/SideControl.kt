package dev.compy.rex

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient

/**
 * A second control connection to a server, speaking a newer API revision than the main one.
 *
 * The main connection stays at the revision its events were written for, since a newer revision
 * sends them in another shape. Methods that later revisions added are called here instead:
 * downloads need 13, a terminal's listening ports 15, and undoing a close 20. Rex refuses them on
 * an older connection with `revision_too_low`.
 *
 * Open one with [ServerConnection.openSide]. Whoever opens it closes it. Blocks it creates, such
 * as a tunnel, are owned by it and lose their owner when it closes.
 */
class SideControl internal constructor(
    private val control: RexControl,
    /** The revision the server agreed to, which is at least the one asked for. */
    val revision: Int,
    /** For the data streams of what this connection starts, such as a download. */
    val http: OkHttpClient,
    val baseUrl: String,
) {
    private val attached = HashSet<String>()
    private val attachLock = Mutex()

    /** A session's blocks answer only to a connection attached to it. Attaching twice is harmless. */
    suspend fun attach(sessionId: String) {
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

    fun close() = control.close()
}
