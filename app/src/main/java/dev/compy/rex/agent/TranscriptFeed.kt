package dev.compy.rex.agent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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
 * compy_transcript action: the newest lines first, then live updates alongside a paced
 * backfill while the chat view is on screen.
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
        data object Unverified : Status
        data class Unsupported(val agent: String) : Status
        data class Failed(val message: String, val updateHelper: Boolean = false) : Status
    }

    data class Conversation(val agent: String, val id: String)

    data class State(
        val status: Status = Status.Loading,
        val conversation: Conversation? = null,
        val agent: String? = null,
        val entries: List<ChatEntry> = emptyList(),
        val hasOlder: Boolean = false,
        /** Bytes remain beyond the last complete record, possibly a write in progress. */
        val pendingTail: Boolean = false,
        /** A helper update can recover missing history. Don't overwrite a complete snapshot yet. */
        val historyBlocked: Boolean = false,
        /** Older messages exist but cannot fit in the feed. */
        val trimmed: Boolean = false,
        /** The version of the host's compy.lua, from its last answer. */
        val hostVersion: Int? = null,
    ) {
        /** The host's compy.lua is older than the app's, though it reads this agent. */
        val canUpdateHost: Boolean get() = hostVersion != null && hostVersion < COMPY_LUA_VERSION
        /** A search or a saved copy can only cover part of this conversation. */
        val partial: Boolean get() = hasOlder || trimmed || pendingTail
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val lock = Mutex()
    private val olderLock = Mutex()
    private var conversation: Conversation? = null
    private var parser: TranscriptParser? = null
    private var start = 0L
    private var stop = 0L
    private var raw: List<ChatEntry> = emptyList()
    /** True once the oldest entries were dropped to stay within [MAX_ENTRIES], so [start] no longer says where they begin. */
    private var trimmed = false
    private var pendingTail = false
    private var requiredHistoryVersion = 0

    private val imageBytes = object : android.util.LruCache<String, ByteArray>(IMAGE_CACHE_BYTES) {
        override fun sizeOf(key: String, value: ByteArray) = value.size
    }

    /** Names an image uniquely, even across sessions of the same pane. */
    fun imageKey(image: ChatImage, expected: Conversation): String =
        "${connection.config.id}:$sessionId:$blockId:$expected:${image.offset}:${image.index}"

    /**
     * An image's bytes, fetched from the host on first use, or null when the conversation no
     * longer has it. Throws when the host couldn't be asked, which is worth trying again.
     */
    suspend fun image(image: ChatImage, expected: Conversation): ByteArray? {
        if (state.value.conversation != expected) return null
        val key = imageKey(image, expected)
        imageBytes.get(key)?.let { return it }
        val bytes = connection.readTranscriptImage(sessionId, blockId, image, expected) ?: return null
        if (state.value.conversation != expected) return null
        imageBytes.put(key, bytes)
        return bytes
    }

    /** Every image in the conversation, newest first, or null when the host's compy.lua predates images. */
    suspend fun allImages(expected: Conversation): List<ChatImage>? {
        if (state.value.conversation != expected) return emptyList()
        val images = connection.listTranscriptImages(sessionId, blockId, expected)
        return if (state.value.conversation == expected) images?.asReversed() else emptyList()
    }

    /** Reads until cancelled: every [POLL_MS], or sooner after [nudge]. */
    suspend fun run(onChecked: () -> Unit = {}): Unit = coroutineScope {
        poll(reopening = true)
        onChecked()
        launch(Dispatchers.Default) {
            // Page until the start or the entry cap. A page can contain only tool results
            // or metadata, so the number of visible messages need not grow on every read.
            while (true) {
                val live = state.first { it.status == Status.Live && it.hasOlder }
                delay(BACKFILL_MS)
                loadOlder(live.conversation)
            }
        }
        while (true) {
            withTimeoutOrNull(POLL_MS) { nudges.receive() }
            poll()
        }
    }

    /** Check the pane again after attaching, before delivering a chat draft or its files. */
    internal suspend fun verify(expected: Conversation) {
        poll()
        val current = state.value
        if (current.status != Status.Live || current.conversation != expected) {
            throw RexError("chat_changed", "Couldn't verify the same conversation. Check the pane before sending again.", 0)
        }
    }

    /** Holds at most one request to read early, so waiting costs nothing until one arrives. */
    private val nudges = Channel<Unit>(Channel.CONFLATED)

    /** Reads again soon, such as right after sending a message. */
    fun nudge() {
        nudges.trySend(Unit)
    }

    private suspend fun poll(reopening: Boolean = false, expected: Conversation? = null) = lock.withLock {
        if (expected != null && conversation !== expected) return@withLock
        // Preserve pagination privately, but never show cached messages on a failed reopen.
        if (reopening) _state.value = State()
        // Twice at most: a read that finds a new session starts over from the newest lines.
        repeat(2) {
            val result = validate(fetch(after = if (conversation != null) stop else null)) ?: return@withLock
            val next = result.conversationFor(blockId) ?: return@withLock unverified()
            val chunkStart = result["start"].long()
            val chunkStop = result["stop"].long()
            val size = result["size"].long()
            if (chunkStart == null || chunkStop == null || chunkStart < 0 || chunkStop < chunkStart ||
                (size != null && chunkStop > size)) return@withLock unverified()
            // A new session (after /clear), or a transcript that shrank.
            if (conversation != null && (next != conversation || chunkStart != stop)) {
                reset()
                return@repeat
            }
            val fresh = conversation == null
            if (fresh) {
                parser = transcriptParser(next.agent)
                if (parser == null) {
                    _state.value = State(status = Status.Unsupported(next.agent), agent = next.agent)
                    return@withLock
                }
                conversation = next
                start = chunkStart
            }
            stop = chunkStop
            pendingTail = size != null && stop < size
            // Catch up promptly after a burst, but don't spin on an unfinished last line.
            if (!fresh && pendingTail && stop > chunkStart) nudge()
            val entries = parse(result, chunkStart)
            val versionChanged = state.value.hostVersion != result["version"].int()
            if (!fresh && entries.isEmpty() && state.value.status == Status.Live && !versionChanged &&
                state.value.pendingTail == pendingTail) return@withLock
            val all = if (fresh) entries else raw + entries
            if (all.size > MAX_ENTRIES) trimmed = true
            raw = all.takeLast(MAX_ENTRIES)
            publish(result)
            return@withLock
        }
    }

    /** Serialize with saves, but don't hold up live reads or send verification on the network. */
    private suspend fun loadOlder(expected: Conversation?): Boolean = olderLock.withLock {
        val before = lock.withLock {
            if (conversation !== expected || state.value.status != Status.Live || !state.value.hasOlder) return false
            start
        }
        val response = fetch(before = before)
        lock.withLock {
            // A reset creates a new conversation instance even if the host reused its ID.
            if (conversation !== expected || trimmed || state.value.status != Status.Live) return false
            // Don't retry a page the current helper can't return on every live poll.
            val required = requiredVersion(response.exceptionOrNull())
            if (required > (state.value.hostVersion ?: 0)) {
                requiredHistoryVersion = required
                _state.update { it.copy(hasOlder = false, trimmed = true, historyBlocked = true) }
                return false
            }
            val result = validate(response) ?: return false
            if (result.conversationFor(blockId) != conversation) {
                unverified()
                nudge()
                return false
            }
            val next = result["start"].long()
            if (next == null || next < 0 || next >= before || result["stop"].long() != before) {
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
            publish(result)
            true
        }
    }

    /**
     * Reads the newest lines and then back towards the start for an explicit offline copy.
     * It stops at the start, at the most entries a feed keeps, or after [maxReads] reads.
     */
    suspend fun readAll(maxReads: Int = MAX_READS): State {
        poll()
        val expected = state.value.conversation
        repeat(maxReads) {
            val current = state.value
            if (current.status != Status.Live || current.conversation !== expected) return current
            if (current.pendingTail) {
                val before = lock.withLock { stop }
                poll(expected = expected)
                if (lock.withLock { stop == before }) return state.value
            } else if (!current.hasOlder || !loadOlder(expected)) return state.value
        }
        return _state.value
    }

    private fun reset() {
        conversation = null
        parser = null
        _state.value = State()
        start = 0
        stop = 0
        raw = emptyList()
        trimmed = false
        pendingTail = false
        requiredHistoryVersion = 0
    }

    private fun parse(result: JsonObject, chunkStart: Long): List<ChatEntry> {
        val p = parser ?: return emptyList()
        return result["lines"].arr().orEmpty().flatMapIndexed { i, line ->
            line.str()?.let { p.parse(it, "$chunkStart+$i") }.orEmpty()
        }
    }

    private fun publish(result: JsonObject) {
        if (start > 0 && raw.size == MAX_ENTRIES) trimmed = true
        val version = result["version"].int()
        if (version != null && version >= requiredHistoryVersion) requiredHistoryVersion = 0
        val partial = trimmed || requiredHistoryVersion > 0
        _state.value = State(status = Status.Live, conversation = conversation, agent = conversation?.agent,
            hostVersion = version, entries = joinResults(raw), hasOlder = start > 0 && !partial, trimmed = partial,
            pendingTail = pendingTail, historyBlocked = requiredHistoryVersion > 0)
    }

    private fun unverified() {
        reset()
        _state.value = State(status = Status.Unverified)
    }

    private suspend fun fetch(after: Long? = null, before: Long? = null) =
        runCatching { readPage(after, before) }.onFailure {
            if (it !is TimeoutCancellationException && it !is RexError) throw it
        }

    /** Apply errors only after confirming this response still belongs to the current feed. */
    private fun validate(response: Result<JsonObject?>): JsonObject? {
        val result = response.getOrElse { e ->
            if (e is RexError && e.code == "not_found") return notInstalled()
            if (e is TimeoutCancellationException) return failed("The host took too long to answer")
            if (requiredVersion(e) > (state.value.hostVersion ?: 0)) {
                return failed("Update the Rex helper to load large chat messages and images.", updateHelper = true)
            }
            return failed(e.message ?: "Couldn't read the conversation")
        }
        if (result == null) return failed("The host sent no conversation")
        val version = result["version"].int() ?: 0
        // Older helpers returned a bare path plus '#' for an unreadable header.
        // An update can recover the ID; never treat that path as proof of identity.
        if (version < VERIFIED_VERSION || (version < 7 && result["session"].str()?.endsWith('#') == true)) {
            reset()
            _state.value = State(status = Status.Outdated)
            return null
        }
        if ((result["available"] as? JsonPrimitive)?.booleanOrNull != true) {
            reset()
            _state.value = State(status = if (result["reason"].str() == "no_session") Status.Unverified else Status.NoAgent)
            return null
        }
        return result
    }

    private fun notInstalled(): JsonObject? {
        reset()
        _state.value = State(status = Status.NotInstalled)
        return null
    }

    private fun failed(message: String, updateHelper: Boolean = false): JsonObject? {
        // Keep what was already read on screen; only say why it stopped updating.
        _state.update { it.copy(status = Status.Failed(message, updateHelper)) }
        return null
    }

    companion object {
        /** The version of compy.lua this app carries, which knows Claude Code, Codex, Pi and Rip. */
        const val COMPY_LUA_VERSION = 7
        internal const val VERIFIED_VERSION = 5
        private const val POLL_MS = 1_500L
        private fun requiredVersion(error: Throwable?): Int = when {
            error?.message?.contains("control response exceeds") == true -> 7
            error?.message?.contains("pattern/input too complex") == true -> 6
            else -> 0
        }
        private const val BACKFILL_MS = 200L
        private const val MAX_READS = 60
        private const val MAX_ENTRIES = 4_000
        private const val IMAGE_CACHE_BYTES = 16 * 1024 * 1024
    }
}

internal fun JsonObject.conversationFor(blockId: String): TranscriptFeed.Conversation? {
    if ((this["version"].int() ?: 0) < TranscriptFeed.VERIFIED_VERSION || this["block_id"].str() != blockId) return null
    val agent = this["agent"].str()?.takeIf { it.isNotBlank() } ?: return null
    val id = this["session"].str()?.takeIf { it.substringAfterLast('#').isNotBlank() } ?: return null
    return TranscriptFeed.Conversation(agent, id)
}
