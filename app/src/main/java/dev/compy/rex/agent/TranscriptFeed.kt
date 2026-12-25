package dev.compy.rex.agent

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import dev.compy.rex.RexError
import dev.compy.rex.ServerConnection
import dev.compy.rex.arr
import dev.compy.rex.int
import dev.compy.rex.long
import dev.compy.rex.str

/**
 * Keeps one pane's agent conversation up to date by reading its transcript through the host's
 * compy_transcript action: the newest lines first, then whatever is added, and older lines on
 * request. It reads only while [run] runs, which the chat view does while it is on screen.
 */
class TranscriptFeed(
    private val connection: ServerConnection,
    private val sessionId: String,
    private val blockId: String,
    private val readPage: suspend (after: Long?, before: Long?) -> JsonObject? = { after, before ->
        connection.readTranscript(sessionId, blockId, after, before)
    },
) {
    sealed interface Status {
        data object Loading : Status
        data object Live : Status
        /** The host's Rex config doesn't load compy.lua. */
        data object NotInstalled : Status
        /** The host's compy.lua is older than this app and may not know the agent in the pane. */
        data object Outdated : Status
        /** Nothing Compy knows how to read is running in the pane. */
        data object NoAgent : Status
        data class Unsupported(val agent: String) : Status
        data class Failed(val message: String) : Status
    }

    data class State(
        val status: Status = Status.Loading,
        val agent: String? = null,
        val entries: List<ChatEntry> = emptyList(),
        val hasOlder: Boolean = false,
        val loadingOlder: Boolean = false,
        /** Older messages exist but cannot fit in the feed. */
        val trimmed: Boolean = false,
        /** The version of the host's compy.lua, from its last answer. */
        val hostVersion: Int? = null,
    ) {
        /** The host's compy.lua is older than the app's, though it reads this agent. */
        val canUpdateHost: Boolean get() = hostVersion != null && hostVersion < COMPY_LUA_VERSION
        /** A search or a saved copy can only cover part of this conversation. */
        val partial: Boolean get() = hasOlder || trimmed
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val lock = Mutex()
    private var session: String? = null
    private var parser: TranscriptParser? = null
    private var start = 0L
    private var stop = 0L
    private var raw: List<ChatEntry> = emptyList()
    /** True once the oldest entries were dropped to stay within [MAX_ENTRIES], so [start] no longer says where they begin. */
    private var trimmed = false

    private val imageBytes = object : android.util.LruCache<String, ByteArray>(IMAGE_CACHE_BYTES) {
        override fun sizeOf(key: String, value: ByteArray) = value.size
    }

    /** Names an image uniquely, even across sessions of the same pane. */
    fun imageKey(image: ChatImage): String = "$blockId:$session:${image.offset}:${image.index}"

    /**
     * An image's bytes, fetched from the host on first use, or null when the conversation no
     * longer has it. Throws when the host couldn't be asked, which is worth trying again.
     */
    suspend fun image(image: ChatImage): ByteArray? {
        val key = imageKey(image)
        imageBytes.get(key)?.let { return it }
        val bytes = connection.readTranscriptImage(sessionId, blockId, image) ?: return null
        imageBytes.put(key, bytes)
        return bytes
    }

    /** Every image in the conversation, newest first, or null when the host's compy.lua predates images. */
    suspend fun allImages(): List<ChatImage>? = connection.listTranscriptImages(sessionId, blockId)?.asReversed()

    /** Reads until cancelled: every [POLL_MS], or sooner after [nudge]. */
    suspend fun run() {
        while (true) {
            poll()
            withTimeoutOrNull(POLL_MS) { nudges.receive() }
        }
    }

    /** Holds at most one request to read early, so waiting costs nothing until one arrives. */
    private val nudges = Channel<Unit>(Channel.CONFLATED)

    /** Reads again soon, such as right after sending a message. */
    fun nudge() {
        nudges.trySend(Unit)
    }

    private suspend fun poll() = lock.withLock {
        // Twice at most: a read that finds a new session starts over from the newest lines.
        repeat(2) {
            val result = fetch(after = if (session != null) stop else null) ?: return@withLock
            val newSession = result["session"].str()
            val chunkStart = result["start"].long() ?: 0L
            // A new session (after /clear), or a transcript that shrank.
            if (session != null && (newSession != session || chunkStart != stop)) {
                reset()
                return@repeat
            }
            val fresh = session == null
            session = newSession
            if (fresh) start = chunkStart
            stop = result["stop"].long() ?: stop
            val entries = parse(result, chunkStart)
            val all = if (fresh) entries else raw + entries
            if (all.size > MAX_ENTRIES) trimmed = true
            raw = all.takeLast(MAX_ENTRIES)
            publish(Status.Live)
            return@withLock
        }
    }

    /** Reads the lines before the oldest ones loaded. */
    suspend fun loadOlder() = lock.withLock {
        // Search, scroll and save may ask at once. Check the cursor only after the previous read.
        if (start <= 0 || trimmed) return@withLock
        _state.update { it.copy(loadingOlder = true) }
        try {
            val result = fetch(before = start) ?: return@withLock
            if (result["session"].str() != session) {
                failed("The conversation changed. Refreshing…")
                nudge()
                return@withLock
            }
            val next = result["start"].long() ?: 0L
            if (next >= start) {
                // The host can return an empty page at the same offset for a very long line.
                trimmed = true
            } else {
                start = next
                // Keep within the cap here. The next read would otherwise drop these lines again
                // while start still pointed before them, leaving a hole in the conversation.
                val older = parse(result, start)
                val room = MAX_ENTRIES - raw.size
                if (older.size > room) trimmed = true
                raw = older.takeLast(room) + raw
            }
            publish(Status.Live)
        } finally {
            _state.update { it.copy(loadingOlder = false) }
        }
    }

    /**
     * Reads the newest lines and then back towards the start, for search and offline copies.
     * It stops at the start, at the most entries a feed keeps, or after [maxReads] reads.
     */
    suspend fun readAll(maxReads: Int = 60): State {
        poll()
        var reads = 0
        while (_state.value.status == Status.Live && _state.value.hasOlder && reads++ < maxReads) loadOlder()
        return _state.value
    }

    private fun reset() {
        session = null
        start = 0
        stop = 0
        raw = emptyList()
        trimmed = false
    }

    private fun parse(result: JsonObject, chunkStart: Long): List<ChatEntry> {
        val p = parser ?: return emptyList()
        return result["lines"].arr().orEmpty().flatMapIndexed { i, line ->
            line.str()?.let { p.parse(it, "$chunkStart+$i") }.orEmpty()
        }
    }

    private fun publish(status: Status) {
        if (start > 0 && raw.size == MAX_ENTRIES) trimmed = true
        _state.update { it.copy(status = status, entries = joinResults(raw), hasOlder = start > 0 && !trimmed, trimmed = trimmed) }
    }

    /** One read. Returns null, after setting the status, when there is nothing to show. */
    private suspend fun fetch(after: Long? = null, before: Long? = null): JsonObject? {
        val result = try {
            readPage(after, before)
        } catch (e: TimeoutCancellationException) {
            return failed("The host took too long to answer")
        } catch (e: RexError) {
            return if (e.code == "not_found") notInstalled() else failed(e.message ?: "Couldn't read the conversation")
        }
        if (result == null) return failed("The host sent no conversation")
        if ((result["available"] as? JsonPrimitive)?.booleanOrNull != true) {
            reset()
            // An older compy.lua knows fewer agents, so "no agent" from it may only mean "none I know".
            val old = (result["version"].int() ?: 0) < COMPY_LUA_VERSION
            _state.value = State(status = if (old) Status.Outdated else Status.NoAgent)
            return null
        }
        val agent = result["agent"].str().orEmpty()
        if (parser == null || _state.value.agent != agent) parser = transcriptParser(agent)
        if (parser == null) {
            _state.value = State(status = Status.Unsupported(agent), agent = agent)
            return null
        }
        _state.update { it.copy(agent = agent, hostVersion = result["version"].int()) }
        return result
    }

    private fun notInstalled(): JsonObject? {
        reset()
        _state.value = State(status = Status.NotInstalled)
        return null
    }

    private fun failed(message: String): JsonObject? {
        // Keep what was already read on screen; only say why it stopped updating.
        _state.update { it.copy(status = Status.Failed(message)) }
        return null
    }

    companion object {
        /** The version of compy.lua this app carries, which knows Claude Code, Codex, Pi and Rip. */
        const val COMPY_LUA_VERSION = 4
        private const val POLL_MS = 1_500L
        private const val MAX_ENTRIES = 4_000
        private const val IMAGE_CACHE_BYTES = 16 * 1024 * 1024
    }
}
