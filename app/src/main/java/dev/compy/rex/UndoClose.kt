package dev.compy.rex

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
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
 * Rex keeps what a person closed running, out of sight, for about a minute. Only the client
 * that closed it can undo it, and only while connected. This needs API revision 20, newer than
 * the main connection speaks. Single closes share a second connection and can fall back to
 * ordinary closes on older Rex. Each batch needs its own undo stack, and never falls back.
 */
class UndoClose internal constructor(
    private val connection: ServerConnection,
    private val scope: CoroutineScope,
) {
    /** The snackbar returns this same instance, not just the name of what was closed. */
    data class Closed(val serverId: String, val sessionId: String, val text: String)

    /** What came back: the server focuses it, and says where it is. */
    data class Reopened(val sessionId: String, val windowId: String?, val blockId: String?)

    private val _closed = MutableSharedFlow<Closed>(extraBufferCapacity = 4)
    val closed: SharedFlow<Closed> = _closed.asSharedFlow()

    private val _available = MutableStateFlow(false)
    /** Whether something closed lately can still be brought back. */
    val available: StateFlow<Boolean> = _available.asStateFlow()

    private class Held(val event: Closed, val control: SideControl, val count: Int, val since: Long)

    // Keep Rex's stack and ours in the same order, including concurrent closes and Undo taps.
    private val lock = Mutex()
    private val held = mutableListOf<Held>()
    private val timers = mutableMapOf<SideControl, Job>()
    private var side: SideControl? = null
    private var unsupported = false
    @Volatile private var latest: Closed? = null
    @Volatile private var stopped = false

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

    private suspend fun close(sessionId: String, method: String, payload: JsonObject, blocks: List<String>, text: String): Boolean = lock.withLock {
        check(!stopped) { "Server removed" }
        val control = side ?: openSingle() ?: return false
        var closing = false
        try {
            control.attach(sessionId)
            check(!stopped) { "Server removed" }
            closing = true
            control.call(method, JsonObject(payload + ("undoable" to JsonPrimitive(true))))
        } catch (e: Exception) {
            // The second connection dropped: close it the old way rather than not at all.
            if (e is RexError && e.code == "disconnected") {
                forget(control)
                return false
            }
            if (control !in timers || (closing && e.ambiguous())) forget(control)
            throw e
        }
        // A closed pane's stream ends at once. If it comes back it needs a new stream.
        connection.forgetTerminals(blocks)
        if (held.count { it.control === control } >= MAX_BATCH) {
            held.removeAt(held.indexOfFirst { it.control === control })
        }
        remember(sessionId, text, control, 1, now())
        true
    }

    /**
     * Rex can only pop, not name, a close. A private connection prevents an expired or
     * missing window from letting Undo spill over into another action.
     */
    internal suspend fun closeWindows(sessionId: String, selected: List<String>) = lock.withLock {
        check(!stopped) { "Server removed" }
        require(sessionId.isNotBlank() && selected.size in 1..MAX_BATCH && selected.none { it.isBlank() }) {
            "Select windows in one session"
        }
        check(held.count { it.control !== side } < MAX_BATCH) { "Wait for earlier Undo actions to expire" }
        // Include setup in the budget: an Undo on another stack may be waiting for this lock.
        val deadline = now() + HOLD_MS / 3
        val control = open()
        try {
            control.attach(sessionId)
            check(now() < deadline) { "The server took too long to answer" }
            val view = parseView(control.call("session.view", ids(sessionId)))
            val windows = view?.windows.orEmpty().associateBy { it.id }
            check(view?.sessionId == sessionId && selected.all { it in windows }) { "The selected windows have changed" }

            val start = now()
            var confirmed = 0
            var uncertain = false
            for (id in selected) {
                if (now() >= deadline) {
                    check(confirmed > 0) { "The server took too long to answer" }
                    break
                }
                check(!stopped) { "Server removed" }
                try {
                    control.call("session.close_window", ids(sessionId) {
                        put("window_id", id)
                        put("undoable", true)
                    })
                    confirmed++
                } catch (e: TimeoutCancellationException) {
                    // The close may have arrived. Never send it twice; include it in Undo.
                    uncertain = true
                } catch (e: RexError) {
                    if (e.code == "disconnected") {
                        throw RexError(e.code, "Connection lost. Check which windows closed", 0)
                    }
                    if (confirmed == 0) throw e
                    break
                }
                connection.forgetTerminals(windows.getValue(id).blocks.map { it.id })
                if (uncertain) break
            }
            val text = when {
                uncertain -> "Close not confirmed. Check the windows"
                confirmed < selected.size -> "Closed $confirmed of ${selected.size} windows"
                confirmed == 1 -> "Window closed"
                else -> "$confirmed windows closed"
            }
            remember(sessionId, text, control, if (uncertain) confirmed + 1 else confirmed, start)
        } finally {
            if (control !in timers) control.close()
        }
    }

    /** [closed] pins a snackbar to its own action. The palette takes the latest at tap time. */
    fun undo(onError: (String) -> Unit, closed: Closed? = null, onReopened: (Reopened) -> Unit = {}) {
        val target = closed ?: latest
        scope.launch {
            val reopened = try {
                lock.withLock {
                    val action = held.lastOrNull { it.event === target }
                    if (stopped || action == null || now() - action.since >= HOLD_MS ||
                        held.last { it.control === action.control } !== action
                    ) throw RexError("not_found", NOTHING, 0)
                    try {
                        restore(action)
                    } finally {
                        refresh()
                    }
                }
            } catch (e: TimeoutCancellationException) {
                onError("Reopening wasn't confirmed. Check the windows")
                return@launch
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(if ((e as? RexError)?.code == "not_found") NOTHING else e.message ?: "Couldn't reopen it")
                return@launch
            }
            withTimeoutOrNull(WAIT_FOR_SESSION_MS) { connection.sessions.first { list -> list.any { it.id == reopened.sessionId } } }
            onReopened(reopened)
        }
    }

    // Without a definite answer we can't know what's on top of a shared stack anymore.
    private fun Exception.ambiguous() = this !is RexError || code == "timeout" || code == "bad_reply"

    private suspend fun restore(action: Held): Reopened {
        val control = action.control
        val batch = control !== side
        var reopened: Reopened? = null
        var remaining = action.count
        try {
            repeat(action.count) {
                check(!stopped) { "Server removed" }
                val result = control.call("client.undo_close").obj()
                remaining--
                reopened = Reopened(
                    sessionId = result?.get("session_id").str() ?: throw RexError("bad_reply", "Rex didn't say what came back", 0),
                    windowId = result?.get("window_id").str(),
                    blockId = result?.get("block_id").str(),
                )
            }
        } catch (e: Exception) {
            val code = (e as? RexError)?.code
            if (code == "not_found" || code == "disconnected" || remaining == 0 || (!batch && e.ambiguous())) {
                forget(control)
            } else if (batch && !stopped) {
                // Never retry automatically. Keep the remaining windows available in the palette.
                held[held.indexOf(action)] = Held(action.event.copy(), control, remaining, action.since)
            }
            if (code == "not_found" && reopened != null) {
                throw RexError("expired", "Some windows could no longer be reopened", 0)
            }
            throw e
        }
        // Closing the batch client also gives back ownership of every restored pane.
        val result = checkNotNull(reopened)
        if (batch) forget(control) else {
            // A refusal didn't pop the shared stack; only a confirmed Undo may advance it.
            held.remove(action)
            giveBack(control, result)
        }
        return result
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

    private suspend fun openSingle(): SideControl? {
        if (unsupported) return null
        return try {
            open().also { side = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RexError) {
            if (e.code == "not_supported") unsupported = true
            null
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun open(): SideControl {
        // The callback waits for the lock, so the side is assigned before it runs on success.
        var opened: SideControl? = null
        return connection.openSide(UNDO_REVISION, onClosed = {
            scope.launch { lock.withLock { opened?.let(::forget) } }
        }).also { opened = it }
    }

    private fun remember(sessionId: String, text: String, control: SideControl, count: Int, since: Long) {
        val event = Closed(connection.config.id, sessionId, text)
        held.add(Held(event, control, count, since))
        timers[control]?.cancel()
        timers[control] = scope.launch {
            delay(HOLD_MS + MARGIN_MS)
            lock.withLock { forget(control) }
        }
        refresh()
        _closed.tryEmit(event)
    }

    private fun forget(control: SideControl) {
        timers.remove(control)?.cancel()
        if (side === control) side = null
        control.close()
        held.removeAll { it.control === control }
        refresh()
    }

    private fun refresh() {
        latest = held.lastOrNull { now() - it.since < HOLD_MS }?.event
        _available.value = !stopped && latest != null
    }

    /** Closes all Undo connections when the server is removed or Compy stops. */
    fun shutdown() {
        stopped = true
        _available.value = false
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            lock.withLock {
                timers.keys.toList().forEach(::forget)
                side?.let(::forget)
            }
        }
    }

    private fun now() = android.os.SystemClock.elapsedRealtime()

    private fun ids(sessionId: String, extra: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {}) =
        buildJsonObject {
            put("session_id", sessionId)
            extra()
        }

    companion object {
        /** Rex holds at most this many closes on one client. */
        internal const val MAX_BATCH = 20
        private const val UNDO_REVISION = 20
        private const val HOLD_MS = 60_000L
        private const val MARGIN_MS = 15_000L
        private const val WAIT_FOR_SESSION_MS = 3_000L
        private const val NOTHING = "There's nothing to reopen"
    }
}
