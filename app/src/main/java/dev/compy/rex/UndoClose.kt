package dev.compy.rex

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Closing a pane, a window or a session in a way that can be taken back.
 *
 * Rex keeps what a person closed running, out of sight, for about a minute, and brings it back
 * with `client.undo_close`. Only the client that closed it can, and only while that client stays
 * connected. Asking takes revision 20, newer than the 17 Compy's main connection speaks, so a
 * person's closes go through a second, newer connection instead, which stays open until nothing
 * is left to undo.
 * Against an older Rex, closes go the old way and can't be undone.
 */
class UndoClose internal constructor(
    private val connection: ServerConnection,
    private val scope: CoroutineScope,
) {
    /** Something that was closed and can be brought back for a while. [text] says what, for a snackbar. */
    data class Closed(val serverId: String, val sessionId: String, val text: String)

    /** What came back: the server focuses it, and says where it is. */
    data class Reopened(val sessionId: String, val windowId: String?, val blockId: String?)

    private val _closed = MutableSharedFlow<Closed>(extraBufferCapacity = 4)
    val closed: SharedFlow<Closed> = _closed.asSharedFlow()

    private val _available = MutableStateFlow(false)
    /** Whether something closed lately can still be brought back. */
    val available: StateFlow<Boolean> = _available.asStateFlow()

    private val lock = Mutex()
    @Volatile private var side: SideControl? = null
    @Volatile private var unsupported = false
    private var idleJob: Job? = null
    /** When each close that can still be undone was made, newest last. */
    private val held = ArrayDeque<Long>()

    /** Closes a pane, or returns false when that can't be undone here and the caller should close it. */
    internal suspend fun closeBlock(sessionId: String, blockId: String): Boolean {
        // Rex frees a detached pane at once all the same, so there would be nothing to undo.
        if (connection.views.value[sessionId]?.windowOf(blockId) == null) return false
        return close(sessionId, "block.close", ids(sessionId) { put("block_id", blockId) }, listOf(blockId), "Pane closed")
    }

    internal suspend fun closeWindow(sessionId: String, windowId: String): Boolean {
        val blocks = connection.views.value[sessionId]?.windows?.firstOrNull { it.id == windowId }?.blocks.orEmpty().map { it.id }
        return close(sessionId, "session.close_window", ids(sessionId) { put("window_id", windowId) }, blocks, "Window closed")
    }

    internal suspend fun destroySession(sessionId: String): Boolean {
        // A session with no window is gone for good however it's ended.
        val windows = connection.views.value[sessionId]?.windows
        if (windows.isNullOrEmpty()) return false
        return close(sessionId, "session.destroy", ids(sessionId), windows.flatMap { w -> w.blocks.map { it.id } }, "Session ended")
    }

    private suspend fun close(sessionId: String, method: String, payload: JsonObject, blocks: List<String>, text: String): Boolean {
        val control = open() ?: return false
        try {
            control.attach(sessionId)
            control.call(method, JsonObject(payload + ("undoable" to JsonPrimitive(true))))
        } catch (e: RexError) {
            // The second connection dropped: close it the old way rather than not at all.
            if (e.code == "disconnected") {
                forget(control)
                return false
            }
            throw e
        }
        // Rex ends a closed pane's stream at once, though it keeps the pane. If it comes back, it
        // needs a new stream, not the ended one.
        connection.forgetTerminals(blocks)
        lock.withLock {
            held.addLast(now())
            while (held.size > MAX_HELD) held.removeFirst()
            refresh()
            keepOpen(control)
        }
        _closed.tryEmit(Closed(connection.config.id, sessionId, text))
        return true
    }

    /**
     * Brings back the latest close that can still be undone. [onReopened] runs once the main
     * connection knows the session again, so showing it doesn't find it missing.
     */
    fun undo(onError: (String) -> Unit, onReopened: (Reopened) -> Unit = {}) {
        scope.launch {
            val control = side
            if (control == null) {
                onError(NOTHING)
                return@launch
            }
            val reopened = try {
                val result = control.call("client.undo_close").obj()
                Reopened(
                    sessionId = result?.get("session_id").str() ?: throw RexError("bad_reply", "Rex didn't say what came back", 0),
                    windowId = result?.get("window_id").str(),
                    blockId = result?.get("block_id").str(),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lock.withLock {
                    // Rex has nothing left: whatever was held has been freed.
                    if ((e as? RexError)?.code == "not_found") held.clear() else held.removeLastOrNull()
                    refresh()
                }
                onError(if ((e as? RexError)?.code == "not_found") NOTHING else e.message ?: "Couldn't reopen it")
                return@launch
            }
            lock.withLock {
                held.removeLastOrNull()
                refresh()
            }
            giveBack(control, reopened)
            withTimeoutOrNull(WAIT_FOR_SESSION_MS) { connection.sessions.first { list -> list.any { it.id == reopened.sessionId } } }
            onReopened(reopened)
        }
    }

    /**
     * What comes back is owned by the connection that undid the close, which would hold its size
     * until that closes. Giving it up lets the main connection size it as it does every pane.
     */
    private suspend fun giveBack(control: SideControl, reopened: Reopened) {
        runCatching {
            control.attach(reopened.sessionId)
            val view = parseView(control.call("session.view", ids(reopened.sessionId)))
            val window = view?.windows?.firstOrNull { it.id == reopened.windowId }
            val blocks = window?.blocks?.map { it.id } ?: listOfNotNull(reopened.blockId)
            if (blocks.isEmpty()) return
            control.call("session.disown_block", ids(reopened.sessionId) {
                putJsonArray("block_ids") { blocks.forEach { add(JsonPrimitive(it)) } }
            })
        }
    }

    private suspend fun open(): SideControl? = lock.withLock {
        side?.let { return it }
        if (unsupported) return null
        // The close callback needs the connection it belongs to, which doesn't exist yet.
        val self = arrayOfNulls<SideControl>(1)
        val opened = try {
            connection.openSide(UNDO_REVISION, onClosed = { _ -> scope.launch { lock.withLock { if (side === self[0]) dropped() } } })
        } catch (e: CancellationException) {
            throw e
        } catch (e: RexError) {
            if (e.code == "not_supported") unsupported = true
            return null
        } catch (e: Exception) {
            return null
        }
        self[0] = opened
        side = opened
        opened
    }

    /** Keeps the second connection until Rex has let go of everything closed through it. */
    private fun keepOpen(control: SideControl) {
        idleJob?.cancel()
        idleJob = scope.launch {
            delay(HOLD_MS + MARGIN_MS)
            lock.withLock {
                if (side === control) {
                    side = null
                    control.close()
                }
                held.clear()
                refresh()
            }
        }
    }

    private suspend fun forget(control: SideControl) = lock.withLock {
        if (side === control) {
            side = null
            control.close()
        }
        held.clear()
        refresh()
    }

    /** The second connection closed by itself, and Rex freed what it held when it did. */
    private fun dropped() {
        side = null
        held.clear()
        refresh()
    }

    private fun refresh() {
        val cutoff = now() - HOLD_MS
        while (held.isNotEmpty() && held.first() < cutoff) held.removeFirst()
        _available.value = held.isNotEmpty() && side != null
    }

    /** Closes the second connection, when the server is removed or Compy stops. */
    fun shutdown() {
        idleJob?.cancel()
        side?.close()
        side = null
        held.clear()
        _available.value = false
    }

    private fun now() = android.os.SystemClock.elapsedRealtime()

    private fun ids(sessionId: String, extra: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {}) =
        buildJsonObject {
            put("session_id", sessionId)
            extra()
        }

    private companion object {
        const val UNDO_REVISION = 20
        /** How long Rex holds what was closed. It says "about a minute". */
        const val HOLD_MS = 60_000L
        const val MARGIN_MS = 15_000L
        const val MAX_HELD = 20
        const val WAIT_FOR_SESSION_MS = 3_000L
        const val NOTHING = "There's nothing to reopen"
    }
}
