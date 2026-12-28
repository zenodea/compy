package dev.compy.rex

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.OkHttpClient
import okio.ByteString.Companion.encodeUtf8
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import dev.compy.rex.agent.ChatImage
import dev.compy.rex.agent.TranscriptFeed
import dev.compy.rex.agent.conversationFor
import dev.compy.rex.files.FetchProgress
import dev.compy.rex.files.FetchSink
import dev.compy.rex.files.Fetched
import dev.compy.rex.files.UploadFile
import dev.compy.rex.files.UploadStream
import dev.compy.rex.files.fetchPath
import dev.compy.rex.files.listDir
import dev.compy.rex.stream.TerminalColors
import dev.compy.rex.stream.TerminalSession

/** Retain the most urgent status for display, but don't type into a pane with competing reports. */
internal fun paneStatus(records: List<JsonElement>): ProgramStatus? =
    mostUrgent(records.mapNotNull(::parseStatusRecord))?.copy(ambiguousReply = records.size != 1)

/** Only a timestamped question can be answered inline. Never persist the question text itself. */
internal fun ProgramStatus.replyIdentity(): String? {
    if (!isBlocked || ambiguousReply || updatedAt == null || runCatching { Instant.parse(updatedAt) }.isFailure) return null
    // since is a phone-local clock and changes when Android restarts the process.
    val fields = listOf(state, updatedAt, app, kind, message, task, progress?.toString())
    return JsonArray(fields.map { JsonPrimitive(it) }).toString().encodeUtf8().sha256().hex()
}

sealed interface ConnectionState {
    data object Connecting : ConnectionState
    data object Connected : ConnectionState
    data class Offline(val reason: String) : ConnectionState
}

/**
 * Something a program wants the person to know, with where to find it. [always] is for a failure
 * to report, which is shown even to someone already looking at the pane it came from.
 */
data class Alert(val serverId: String, val sessionId: String, val blockId: String, val text: String, val always: Boolean = false)

/**
 * A saved server's address. Its name is [ServerConnection.label], which can change. [base] is
 * where its HTTP requests go, which for a server behind an SSH tunnel is a stand-in address
 * whose connections the tunnel carries.
 */
data class ServerConfig(val id: String, val url: String, val base: String = url)

/**
 * Everything Compy knows about one Rex server, kept current from its event stream, plus the calls
 * that act on it.
 */
class ServerConnection(
    val config: ServerConfig,
    label: String,
    private val http: OkHttpClient,
    private val scope: CoroutineScope,
    private val clientLabel: String,
    private val clientVersion: String,
    icon: String? = null,
) {
    private val _label = MutableStateFlow(label)
    /** The name the person gave this server. */
    val label: StateFlow<String> = _label.asStateFlow()

    private val _icon = MutableStateFlow(icon)
    /** The name of the picture the person gave this server, or null when they chose none. */
    val icon: StateFlow<String?> = _icon.asStateFlow()

    /** Takes a new name and icon without reconnecting, which would drop every terminal and its scrollback. */
    fun rename(label: String, icon: String? = _icon.value) {
        _label.value = label
        _icon.value = icon
    }

    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Connecting)
    val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _sessions = MutableStateFlow<List<SessionSummary>>(emptyList())
    val sessions: StateFlow<List<SessionSummary>> = _sessions.asStateFlow()

    private val _views = MutableStateFlow<Map<String, SessionView>>(emptyMap())
    val views: StateFlow<Map<String, SessionView>> = _views.asStateFlow()

    private val _statuses = MutableStateFlow<Map<String, ProgramStatus>>(emptyMap())
    val statuses: StateFlow<Map<String, ProgramStatus>> = _statuses.asStateFlow()

    /** Blocks that rang a bell, sent a notification or finished since they were last looked at. */
    private val _attention = MutableStateFlow<Set<String>>(emptySet())
    val attention: StateFlow<Set<String>> = _attention.asStateFlow()

    private val _titles = MutableStateFlow<Map<String, String>>(emptyMap())
    val titles: StateFlow<Map<String, String>> = _titles.asStateFlow()

    /** Set when the server's API revision isn't the one Compy was written against. */
    private val _versionWarning = MutableStateFlow<String?>(null)
    val versionWarning: StateFlow<String?> = _versionWarning.asStateFlow()

    private val _clientId = MutableStateFlow<String?>(null)
    val clientId: StateFlow<String?> = _clientId.asStateFlow()

    private val _serverVersion = MutableStateFlow<String?>(null)
    val serverVersion: StateFlow<String?> = _serverVersion.asStateFlow()

    /** Things worth telling someone about while the app is open. */
    private val _alerts = MutableSharedFlow<Alert>(extraBufferCapacity = 16)
    val alerts: SharedFlow<Alert> = _alerts.asSharedFlow()

    /** Text a program copied with OSC 52. */
    private val _clipboard = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val clipboard: SharedFlow<String> = _clipboard.asSharedFlow()

    /** Set by the app, so large copies aren't downloaded when they couldn't be used. */
    var acceptsClipboard: () -> Boolean = { true }

    /** Whether a pane's tab is muted here, so it raises no attention mark or alert. */
    var isMuted: (blockId: String) -> Boolean = { false }

    /** Closes a person makes, which can be taken back for about a minute. */
    val undo = UndoClose(this, scope)
    /** Panes asked to close or minimize from here, which leave the screen before Rex answers. */
    val closing = ClosingPanes(scope)

    /** Blocks that keep running outside every window, by session. */
    private val _detached = MutableStateFlow<Map<String, List<BlockInfo>>>(emptyMap())
    val detached: StateFlow<Map<String, List<BlockInfo>>> = _detached.asStateFlow()

    /** The colors this host's terminals use, as last reported by any of them. */
    private val _hostTheme = MutableStateFlow<TerminalColors?>(null)
    val hostTheme: StateFlow<TerminalColors?> = _hostTheme.asStateFlow()

    /** What each block is running: the program's own name or its foreground process. */
    private val _programs = MutableStateFlow<Map<String, String>>(emptyMap())
    val programs: StateFlow<Map<String, String>> = _programs.asStateFlow()

    /** Each block's current folder name. */
    private val _folders = MutableStateFlow<Map<String, String>>(emptyMap())
    val folders: StateFlow<Map<String, String>> = _folders.asStateFlow()
    /** Each block's current folder as a whole path, which a new pane beside it starts in. */
    private val workingFolders = ConcurrentHashMap<String, String>()

    /** The folder a block is in, as a path on its host, or null when its shell hasn't said. */
    fun workingFolder(blockId: String): String? = workingFolders[blockId]

    private val _folderPaths = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Where each block is, as a path shortened under a home folder: `~/compy`. */
    val folderPaths: StateFlow<Map<String, String>> = _folderPaths.asStateFlow()

    /** Progress programs report separately from their status, in percent, or -1 when unknown. */
    private val _progress = MutableStateFlow<Map<String, Int>>(emptyMap())
    val progress: StateFlow<Map<String, Int>> = _progress.asStateFlow()

    /** Sessions a Rex action asked this client to show. */
    private val _selections = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val selections: SharedFlow<String> = _selections.asSharedFlow()

    /**
     * Carries out what a Rex action asks of this app, for the session it names, and says whether
     * it could. Set by the screen showing one of this server's sessions, and null with none shown.
     */
    @Volatile var performer: ((sessionId: String?, command: ClientCommand) -> Boolean)? = null

    /**
     * The question a Rex action is waiting on an answer to, or null. One at a time, as an action
     * asks one at a time; a second that arrives while one is open is told Compy can't show it.
     */
    private val _prompt = MutableStateFlow<ClientPrompt?>(null)
    val prompt: StateFlow<ClientPrompt?> = _prompt.asStateFlow()

    /** Blocks that just rang the terminal bell. */
    private val _bells = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val bells: SharedFlow<String> = _bells.asSharedFlow()

    @Volatile private var control: RexControl? = null
    @Volatile private var reconnectToken: String? = null
    private var connectJob: Job? = null
    /** The control connection being opened or in use. Closes reported by any other are stale. */
    @Volatile private var attempt: RexControl? = null
    private val connectLock = Any()
    @Volatile private var retries = 0
    private var wanted = false
    private var activeTransfers = 0
    private var stopped = false
    @Volatile private var streamsPaused = false

    private val sending = ConcurrentHashMap.newKeySet<String>()
    private val attached = ConcurrentHashMap.newKeySet<String>()
    /** The control API revision the server agreed to on this connection. */
    @Volatile private var apiRevision = 0
    private val attachLock = Mutex()
    private val terminals = ConcurrentHashMap<String, TerminalSession>()
    private val holdLock = Any()
    /** How many panes on screen show each block. */
    private val holds = HashMap<String, Int>()
    /** Blocks no pane shows any more, oldest first, kept warm for a while. */
    private val idle = LinkedHashSet<String>()
    private val idleJobs = HashMap<String, Job>()
    private val viewFetches = ConcurrentHashMap<String, Job>()
    private val owned = ConcurrentHashMap<String, String>()

    fun connect(): Unit = synchronized(connectLock) {
        if (stopped) return
        wanted = true
        if (connectJob?.isActive == true || control != null) return
        startConnecting()
    }

    /** A socket can look connected for minutes after a network change. Check it before trusting it. */
    fun retryNow(): Unit = synchronized(connectLock) {
        if (stopped) return
        wanted = true
        retries = 0
        val c = control
        if (c == null) {
            if (attempt == null) startConnecting()
            return
        }
        scope.launch { probe(c) }
    }

    private suspend fun probe(c: RexControl) {
        try {
            c.call("session.list", timeoutMs = PROBE_TIMEOUT_MS)
            return
        } catch (_: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
        } catch (e: RexError) {
            // A refusal still proves the socket works.
            if (e.code != "disconnected") return
        }
        synchronized(connectLock) {
            if (control !== c) return
            control = null
            _prompt.value = null
            c.abandon()
            startConnecting()
        }
    }

    /**
     * Leaves the server without ending the client, so a return within a minute resumes it and
     * everything it was attached to.
     */
    fun pause(): Unit = synchronized(connectLock) {
        wanted = false
        pauseStreams()
        disconnectIfIdle()
    }

    private fun disconnectIfIdle() {
        if (wanted || activeTransfers > 0 || stopped) return
        connectJob?.cancel()
        control = null
        attempt?.abandon()
        attempt = null
        _prompt.value = null
        _state.value = ConnectionState.Offline("Paused")
    }

    /** Keep control alive through the entire transfer, even if the app locks during an upload. */
    private suspend fun withControl(checkSocket: Boolean = false, requireConnected: Boolean = false, action: suspend () -> Unit) {
        val existing = synchronized(connectLock) {
            if (stopped) throw RexError("disconnected", "Server removed", 0)
            if (requireConnected && (control == null || state.value != ConnectionState.Connected)) {
                throw RexError("disconnected", "Not connected to ${_label.value}", 0)
            }
            activeTransfers++
            if (attempt == null) startConnecting()
            control
        }
        try {
            if (checkSocket && existing != null) probe(existing)
            if (!requireConnected) {
                withTimeoutOrNull(15_000) { state.first { it == ConnectionState.Connected } }
                    ?: throw RexError("timeout", SLOW_ANSWER, 0)
            }
            action()
        } finally {
            synchronized(connectLock) {
                activeTransfers--
                disconnectIfIdle()
            }
        }
    }

    /**
     * Stops streaming terminal output but stays connected for events, which is all alerts need.
     * Terminals resume from where they were when [resumeStreams] is called.
     */
    fun pauseStreams(): Unit = synchronized(holdLock) {
        streamsPaused = true
        releaseIdleTerminals()
        terminals.values.forEach { it.pause() }
    }

    fun resumeStreams(): Unit = synchronized(holdLock) {
        streamsPaused = false
        if (state.value == ConnectionState.Connected) terminals.values.forEach { it.reconnect() }
        if (views.value.isNotEmpty()) learnHostTheme()
    }

    suspend fun sendNotificationReply(sessionId: String, blockId: String, text: String, report: String, beforePaste: () -> Unit) =
        whileSending(blockId) {
            withControl(checkSocket = true) {
                deliverMessage(sessionId, blockId, text, enter = true, report, beforePaste)
            }
        }

    suspend fun sendReply(sessionId: String, blockId: String, text: String) =
        sendMessage(sessionId, blockId, text, enter = true)

    /** Wait for the paste acknowledgement before sending Enter. Never replay either operation. */
    suspend fun sendMessage(sessionId: String, blockId: String, text: String, enter: Boolean,
                            beforeEnter: suspend () -> Unit = {}, beforeSend: suspend () -> Unit = {}) =
        whileSending(blockId) {
            withControl(requireConnected = true) {
                deliverMessage(sessionId, blockId, text, enter, beforeSend = beforeSend, beforeEnter = beforeEnter)
            }
        }

    /** Never interleave two paste/Enter pairs or queue a reply behind a different question. */
    private suspend fun whileSending(blockId: String, send: suspend () -> Unit) {
        if (!sending.add(blockId)) throw RexError("sending", "Already sending a message to this pane", 0)
        try {
            send()
        } finally {
            sending.remove(blockId)
        }
    }

    private suspend fun deliverMessage(
        sessionId: String, blockId: String, text: String, enter: Boolean,
        report: String? = null, beforePaste: () -> Unit = {}, beforeSend: suspend () -> Unit = {},
        beforeEnter: suspend () -> Unit = {},
    ) {
        val c = control?.takeIf { state.value == ConnectionState.Connected }
            ?: throw RexError("disconnected", "Not connected to ${_label.value}", 0)
        ensureAttached(sessionId)
        beforeSend()
        // A notification can outlive its program. Check the live pane on the socket that will type,
        // never the cached status (which can still be from before the phone went offline).
        if (report != null && c.programStatus(sessionId, blockId)?.replyIdentity() != report) {
            throw RexError("stale_reply", "This program is no longer asking the same question", 0)
        }
        currentCoroutineContext().ensureActive()
        if (control !== c) throw RexError("disconnected", "Connection changed before sending", 0)
        if (text.isNotEmpty()) {
            beforePaste()
            try {
                c.call("block.event", pasteEvent(sessionId, blockId, text))
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                if (e is RexError && e.code != "disconnected") throw e
                throw RexError("unconfirmed", "Paste may have arrived. Check the pane before trying again.", 0)
            }
        }
        if (!enter) return
        try {
            beforeEnter()
            if (control !== c) throw RexError("disconnected", "Connection changed before Enter", 0)
            c.call("client.key", ids(sessionId, blockId) { put("key", RexKey.ENTER.toJson()) })
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            val prefix = if (text.isEmpty()) "" else "Text pasted, but "
            throw RexError("unconfirmed", "${prefix}Enter wasn't confirmed. Check the pane before trying again.", 0)
        }
    }

    /** Ends the client on the server and forgets all local state. */
    fun shutdown(): Unit = synchronized(connectLock) {
        stopped = true
        wanted = false
        connectJob?.cancel()
        learnJob?.cancel()
        viewFetches.values.forEach { it.cancel() }
        viewFetches.clear()
        synchronized(holdLock) {
            idleJobs.values.forEach { it.cancel() }
            idleJobs.clear()
            idle.clear()
            holds.clear()
        }
        terminals.values.forEach { it.stop() }
        terminals.clear()
        forwards.stopAll()
        attempt?.close()
        attempt = null
        control = null
        undo.shutdown()
        _state.value = ConnectionState.Offline("Server removed")
    }

    private fun startConnecting(): Unit = synchronized(connectLock) {
        connectJob?.cancel()
        // The close callback needs the connection it belongs to, which doesn't exist yet.
        val self = arrayOfNulls<RexControl>(1)
        val c = RexControl(
            http, config.base, clientLabel, clientVersion,
            onEvent = ::handleEvent,
            onClosed = { reason, code -> self[0]?.let { handleClosed(it, reason, code) } },
        )
        self[0] = c
        attempt = c
        _state.value = ConnectionState.Connecting
        connectJob = scope.launch {
            try {
                val welcome = c.open(reconnectToken)
                synchronized(connectLock) {
                    // A newer attempt took over while this one waited.
                    if (attempt !== c) throw CancellationException("Replaced by a newer connection")
                    control = c
                }
                reconnectToken = welcome.reconnectToken
                _clientId.value = welcome.clientId
                apiRevision = welcome.apiRevision
                // Revision 10 lacks only uploads, which explain themselves when tried.
                _versionWarning.value = if (welcome.apiRevision < RexControl.MIN_API_REVISION || welcome.apiRevision > RexControl.API_REVISION) {
                    "This server uses Rex API revision ${welcome.apiRevision}. Compy was written for ${RexControl.API_REVISION}, so some things may not work."
                } else {
                    null
                }
                if (!welcome.resumed) attached.clear()
                bootstrap(c)
                synchronized(connectLock) {
                    if (attempt !== c) return@launch
                    retries = 0
                    _state.value = ConnectionState.Connected
                }
                val live = _sessions.value.map { it.id }.toSet()
                terminals.entries.toList().forEach { (block, terminal) ->
                    if (terminal.sessionId !in live) {
                        // The session ended while we were away, such as after a server restart.
                        terminals.remove(block)
                        terminal.stop()
                    } else if (!streamsPaused) {
                        // A pause can arrive while the attachment request is in flight.
                        runCatching { ensureAttached(terminal.sessionId) }
                        synchronized(holdLock) {
                            if (!streamsPaused && control === c) terminal.reconnect()
                        }
                    }
                }
            } catch (e: Exception) {
                c.abandon()
                if (e is CancellationException && e !is TimeoutCancellationException) {
                    // Replaced or stopped on purpose; whoever did that already decided what's next.
                    synchronized(connectLock) { if (control === c) control = null }
                    throw e
                }
                handleClosed(c, if (e is TimeoutCancellationException) SLOW_ANSWER else e.message ?: "Connection failed", 0)
            }
        }
    }

    /**
     * Schedules one reconnect after [from] closes. A failed attempt reports its close both from
     * the socket and from the attempt itself, and connections that were already replaced can close
     * later, so only the first report from the current connection counts. Before this check every
     * failure started two retry loops, and a few minutes offline left dozens of clients connected.
     */
    private fun handleClosed(from: RexControl, reason: String, code: Int): Unit = synchronized(connectLock) {
        if (from !== attempt) return
        attempt = null
        control = null
        // A question belongs to the connection it came over, and its answer could go nowhere now.
        _prompt.value = null
        if (!wanted && activeTransfers == 0) return
        _state.value = ConnectionState.Offline(reason)
        val wait = minOf(30_000L, 1_000L shl minOf(retries, 5))
        retries++
        connectJob?.cancel()
        connectJob = scope.launch {
            delay(wait)
            synchronized(connectLock) {
                if ((wanted || activeTransfers > 0) && attempt == null) startConnecting()
            }
        }
    }

    private suspend fun bootstrap(c: RexControl) {
        val result = c.call(
            "session.bootstrap",
            buildJsonObject {
                put("event_scope", "all")
                put("attach_session_ids", buildJsonArray { attached.forEach { add(JsonPrimitive(it)) } })
            },
            timeoutMs = 30_000,
        ).obj()
        _serverVersion.value = result?.get("server_status").obj()?.get("rex_version").str()
        val sessions = parseSessions(result?.get("attach_all").obj()?.get("sessions"))
        _sessions.value = sessions
        // Events are lost while disconnected, so read every block's status again.
        statusRead.clear()
        val keep = sessions.map { it.id }.toSet()
        _views.update { it.filterKeys(keep::contains) }
        _detached.update { it.filterKeys(keep::contains) }
        for (session in sessions) refreshView(session.id)
        // For a keyboard, which acts on the bindings without waiting for a palette to ask.
        scope.launch { runCatching { keymap() } }
    }

    private var learnJob: Job? = null

    /**
     * Theme colors only arrive on a terminal stream, and not every terminal reports them, so look
     * through a few until one does. Streams opened just for this are closed afterwards.
     */
    fun learnHostTheme() {
        if (streamsPaused || _hostTheme.value != null || learnJob?.isActive == true) return
        learnJob = scope.launch {
            val blocks = _views.value.values.flatMap { view ->
                view.windows.flatMap { window ->
                    window.blocks.filter { it.isShell }.map { view.sessionId to it.id }
                }
            }
            for ((sessionId, blockId) in blocks.take(MAX_THEME_PROBES)) {
                if (streamsPaused || _hostTheme.value != null) return@launch
                val temporary = !terminals.containsKey(blockId)
                terminal(sessionId, blockId)
                var waited = 0L
                while (_hostTheme.value == null && waited < THEME_PROBE_WAIT_MS) {
                    delay(100)
                    waited += 100
                }
                if (temporary) releaseTerminal(blockId)
            }
        }
    }

    /** Sets the colors remembered from last time, until the host reports its current ones. */
    fun seedHostTheme(colors: TerminalColors) {
        if (_hostTheme.value == null) _hostTheme.value = colors
    }

    private fun refreshView(sessionId: String, ifNewerThan: Long = -1) {
        val known = _views.value[sessionId]
        if (known != null && ifNewerThan in 0..known.revision) return
        val running = viewFetches[sessionId]
        if (running?.isActive == true) {
            // A fetch is in flight, but it may predate this change, so fetch again afterwards.
            viewFetches[sessionId] = scope.launch {
                running.join()
                fetchView(sessionId)
            }
            return
        }
        viewFetches[sessionId] = scope.launch { fetchView(sessionId) }
    }

    private suspend fun fetchView(sessionId: String) {
        val view = try {
            parseView(control?.call("session.view", buildJsonObject { put("session_id", sessionId) })) ?: return
        } catch (_: Exception) {
            return
        }
        _views.update { current ->
            val old = current[sessionId]
            if (old != null && old.revision > view.revision) current else current + (sessionId to view)
        }
        for (window in view.windows) for (block in window.blocks) readDetails(sessionId, block)
        readDetached(sessionId)
        // The server's list only names sessions, so keep labels current from the view too.
        _sessions.update { list ->
            list.map { if (it.id == sessionId && view.label.isNotEmpty()) it.copy(label = view.label) else it }
        }
    }

    private fun readDetails(sessionId: String, block: BlockInfo) {
        if (!block.isShell || block.id in statusRead) return
        statusRead += block.id
        scope.launch {
            readStatus(sessionId, block.id)
            readTitle(sessionId, block.id)
            readProcess(sessionId, block.id)
            readFolder(sessionId, block.id)
        }
    }

    private suspend fun readDetached(sessionId: String) {
        val result = runCatching {
            control?.call("session.list_blocks", buildJsonObject { put("session_id", sessionId) })
        }.getOrNull().obj() ?: return
        val blocks = parseDetachedBlocks(result["blocks"])
        _detached.update { if (blocks.isEmpty()) it - sessionId else it + (sessionId to blocks) }
        blocks.forEach { readDetails(sessionId, it) }
    }

    /** Reads the detached list again, since making a detached block doesn't change the layout. */
    fun refreshDetached(sessionId: String) {
        scope.launch { readDetached(sessionId) }
    }

    private val statusRead = ConcurrentHashMap.newKeySet<String>()

    /** Counts the status reads asked of each block, so an answer that arrives late is dropped. */
    private val statusAsks = ConcurrentHashMap<String, Int>()

    private suspend fun RexControl.programStatus(sessionId: String, blockId: String): ProgramStatus? {
        val result = call("com.superlogical.terminal.program_status", ids(sessionId, blockId)).obj()
        return paneStatus(result?.get("records").arr().orEmpty())
    }

    /**
     * Reads every status record a pane holds and takes the most urgent as its status, or none
     * when it has no record left. With [announce], a status that is news marks the pane and
     * raises an alert, which is what a change that arrived as an event does.
     */
    private suspend fun readStatus(sessionId: String, blockId: String, announce: Boolean = false) {
        val ask = statusAsks.merge(blockId, 1, Int::plus)
        try {
            val status = control?.programStatus(sessionId, blockId)
            if (statusAsks[blockId] != ask) return
            val previous = _statuses.value[blockId]
            setStatus(blockId, status)
            if (!announce || status == null || previous?.state == status.state) return
            if (status.isDone || status.isBlocked || status.isError) markAttention(blockId)
            if (status.isBlocked && !isMuted(blockId)) {
                _alerts.tryEmit(Alert(config.id, sessionId, blockId, "${status.app ?: "A program"} ${status.blockedReason}"))
            }
        } catch (_: Exception) {
            statusRead -= blockId
        }
    }

    private suspend fun readFolder(sessionId: String, blockId: String) {
        val result = runCatching {
            control?.call("com.superlogical.terminal.pwd", ids(sessionId, blockId)).obj()
        }.getOrNull()
        setFolder(blockId, result?.get("pwd").str())
    }

    private fun setFolder(blockId: String, pwd: String?) {
        val name = folderName(pwd) ?: return
        folderPath(pwd)?.let { workingFolders[blockId] = it }
        _folders.update { it + (blockId to name) }
        shortFolder(pwd)?.let { path -> _folderPaths.update { it + (blockId to path) } }
    }

    private suspend fun readProcess(sessionId: String, blockId: String) {
        val result = runCatching {
            control?.call("com.superlogical.terminal.process", ids(sessionId, blockId)).obj()
        }.getOrNull()
        setProgram(blockId, result?.get("foreground").obj())
    }

    /** An interpreter's script says more than its name, so node running claude counts as claude. */
    private fun setProgram(blockId: String, foreground: JsonObject?) {
        val process = foreground?.get("name").str() ?: return
        val program = programName(process, foreground?.get("argv0").str(), foreground?.get("invoked_path").str(), foreground?.get("script").str())
        _programs.update { it + (blockId to program) }
    }

    private suspend fun readTitle(sessionId: String, blockId: String) {
        val result = runCatching {
            control?.call("com.superlogical.terminal.title", ids(sessionId, blockId)).obj()
        }.getOrNull()
        val title = result?.get("title").str()?.takeIf { it.isNotBlank() } ?: return
        _titles.update { it + (blockId to title) }
    }

    private fun setStatus(blockId: String, status: ProgramStatus?) {
        _statuses.update { all ->
            if (status == null) return@update all - blockId
            // "Blocked for 4 min" counts from when the state changed, not from each new message.
            val old = all[blockId]
            val since = if (old != null && old.state == status.state && old.since != 0L) old.since else android.os.SystemClock.elapsedRealtime()
            all + (blockId to status.copy(since = since))
        }
    }

    private fun handleEvent(type: String, payload: JsonObject?) {
        when (type) {
            "session_created" -> {
                val session = payload?.get("session").obj() ?: return
                val id = session["session_id"].str() ?: return
                _sessions.update { list ->
                    if (list.any { it.id == id }) list else list + SessionSummary(id, session["label"].str().orEmpty())
                }
                refreshView(id)
            }
            "session_destroyed" -> {
                val id = payload?.get("session_id").str() ?: return
                _sessions.update { list -> list.filterNot { it.id == id } }
                _views.update { it - id }
                _detached.update { it - id }
                attached -= id
                viewFetches.remove(id)?.cancel()
            }
            "session_moved" -> scope.launch {
                val result = runCatching { control?.call("session.list") }.getOrNull().obj()
                val sessions = parseSessions(result?.get("sessions"))
                if (sessions.isNotEmpty()) _sessions.value = sessions
            }
            // The config was read again, or another client's bindings changed what a key does.
            "keymap_changed" -> scope.launch { runCatching { keymap() } }
            "client_perform_requested" -> handlePerform(payload ?: return)
            // Compy never lists other servers with an action, so this shouldn't arrive, but the
            // action would wait for an answer if it did.
            "client_call_requested" -> reply(payload?.get("call_id").str() ?: return, "not_supported", "Compy can't call other servers")
            "client_prompt_requested" -> {
                val callId = payload?.get("call_id").str() ?: return
                val asked = payload?.get("prompt").obj()?.let { ClientPrompts.parse(callId, it) }
                // Held until someone answers here or on another device, so a phone in a pocket
                // shows the question when it is next looked at.
                if (asked == null || !_prompt.compareAndSet(null, asked)) reply(callId, "not_supported", "Compy can't show this prompt")
            }
            // Answered on another device, cancelled or timed out: whichever, it is over.
            "client_prompt_ended" -> {
                val callId = payload?.get("call_id").str() ?: return
                _prompt.update { if (it?.callId == callId) null else it }
            }
            "session_event" -> {
                val sessionId = payload?.get("session_id").str() ?: return
                val event = payload?.get("event").obj() ?: return
                handleSessionEvent(sessionId, event["type"].str().orEmpty(), event["payload"].obj())
            }
        }
    }

    /**
     * Rex actions can ask the client that started them to do something, and then wait for the
     * answer, so every request gets one, even if it's only that Compy can't do it.
     */
    private fun handlePerform(payload: JsonObject) {
        val callId = payload["call_id"].str() ?: return
        val args = payload["args"].obj()
        when (payload["action"].str()) {
            "session.select" -> {
                val sessionId = args?.get("session_id").str() ?: payload["session_id"].str()
                val windowId = args?.get("window_id").str()
                if (sessionId != null) {
                    _selections.tryEmit(sessionId)
                    if (windowId != null) focusWindow(sessionId, windowId)
                }
                reply(callId, null, null)
            }
            else -> {
                val command = ClientActions.parse(payload["action"].str().orEmpty(), args)
                    ?: return reply(callId, "not_supported", "Compy can't do that yet")
                val sessionId = args?.get("session_id").str() ?: payload["session_id"].str()
                // On the main thread, where the screen's own state is changed.
                scope.launch(Dispatchers.Main) {
                    val done = runCatching { performer?.invoke(sessionId, command) == true }.getOrDefault(false)
                    if (done) reply(callId, null, null) else reply(callId, "not_supported", "Compy can't do that just now")
                }
            }
        }
    }

    /** Sends what the person did with a question back to the action that asked it, and closes it here. */
    fun answerPrompt(asked: ClientPrompt, answer: PromptAnswer) {
        // Only while it is still the open one. A question that already ended has nothing waiting
        // for an answer, and its id may since have been given to another.
        if (!_prompt.compareAndSet(asked, null)) return
        control?.fire(
            "client.reply",
            buildJsonObject {
                put("call_id", asked.callId)
                put("result", answer.toJson())
            },
        )
    }

    private fun reply(callId: String, code: String?, message: String?) {
        control?.fire(
            "client.reply",
            buildJsonObject {
                put("call_id", callId)
                if (code == null) {
                    put("result", JsonNull)
                } else {
                    put("error", buildJsonObject {
                        put("code", code)
                        put("message", message.orEmpty())
                    })
                }
            },
        )
    }

    private fun handleSessionEvent(sessionId: String, type: String, payload: JsonObject?) {
        when (type) {
            "session_view_changed" -> refreshView(sessionId, payload?.get("revision").long() ?: -1)
            "session_label_changed" -> {
                val label = payload?.get("label").str() ?: return
                _sessions.update { list -> list.map { if (it.id == sessionId) it.copy(label = label) else it } }
            }
            "block_closed" -> {
                val id = payload?.get("block_id").str() ?: return
                _statuses.update { it - id }
                _attention.update { it - id }
                _titles.update { it - id }
                _programs.update { it - id }
                _folders.update { it - id }
                _folderPaths.update { it - id }
                workingFolders -= id
                _progress.update { it - id }
                statusRead -= id
                owned.remove(id)
                _detached.update { map ->
                    val left = map[sessionId]?.filterNot { it.id == id } ?: return@update map
                    if (left.isEmpty()) map - sessionId else map + (sessionId to left)
                }
                terminals.remove(id)?.stop()
            }
            "block_created" -> refreshDetached(sessionId)
            "block_event" -> handleBlockEvent(sessionId, payload ?: return)
        }
    }

    private fun handleBlockEvent(sessionId: String, payload: JsonObject) {
        val block = payload["block_id"].str() ?: return
        val fields = payload["payload"].obj()
        when (payload["name"].str()) {
            // A pane holds several records, an agent's and its helpers', and an event tells of
            // one. Which counts now is the server's to say, so the whole list is read again.
            // Going by the event alone showed a working agent as finished when a helper
            // finished, and as idle when one of its records was cleared.
            "program_status_changed", "program_status_removed" -> scope.launch { readStatus(sessionId, block, announce = true) }
            "process_changed" -> setProgram(block, fields?.get("foreground").obj())
            "bell" -> {
                markAttention(block)
                if (!isMuted(block)) _bells.tryEmit(block)
            }
            "pwd_changed" -> setFolder(block, fields?.get("pwd").str())
            "progress_report" -> {
                val percent = fields?.get("progress").int()
                when (fields?.get("state").str()) {
                    "set" -> if (percent != null) _progress.update { it + (block to percent) }
                    "indeterminate" -> _progress.update { it + (block to -1) }
                    // Paused or failed work still has a position worth showing.
                    "pause", "error" -> if (percent != null) _progress.update { it + (block to percent) }
                    else -> _progress.update { it - block }
                }
            }
            "desktop_notification" -> {
                markAttention(block)
                val text = fields?.get("body").str() ?: fields?.get("title").str()
                if (!text.isNullOrBlank() && !isMuted(block)) _alerts.tryEmit(Alert(config.id, sessionId, block, text))
            }
            "clipboard_written" -> {
                val text = fields?.get("text").str()
                if (text != null) {
                    _clipboard.tryEmit(text)
                } else if ((fields?.get("bytes").long() ?: 0L) > 0L && acceptsClipboard()) {
                    // Too large for the event, so the server keeps it briefly to be read in parts.
                    scope.launch { readLargeCopy(sessionId, block, fields?.get("id").long(), fields?.get("bytes").long() ?: 0L) }
                }
            }
            "title_changed" -> {
                val title = fields?.get("title").str() ?: return
                _titles.update { it + (block to title) }
            }
        }
    }

    private suspend fun readLargeCopy(sessionId: String, blockId: String, id: Long?, bytes: Long) {
        if (bytes > MAX_CLIPBOARD_BYTES) {
            _alerts.tryEmit(Alert(config.id, sessionId, blockId, "That copy is too large for Android's clipboard (${bytes / 1024} KB)", always = true))
            return
        }
        val text = runCatching { readCopy(sessionId, blockId, id) }.getOrNull()
        if (text != null) {
            _clipboard.tryEmit(text)
        } else {
            _alerts.tryEmit(Alert(config.id, sessionId, blockId, "Couldn't copy that text from the server", always = true))
        }
    }

    private suspend fun readCopy(sessionId: String, blockId: String, id: Long?): String? {
        val text = StringBuilder()
        var copy = id
        var offset = 0L
        while (true) {
            val c = control ?: return null
            val part = c.callBlock(sessionId, blockId, "clipboard_read") {
                if (copy != null) put("id", copy)
                put("offset", offset)
                put("max_bytes", CLIPBOARD_PART_BYTES)
            }.obj() ?: return null
            val data = part["data"].str().orEmpty()
            text.append(data)
            copy = part["id"].long() ?: copy
            if (part["eof"].bool() == true) return text.toString()
            // A part with nothing in it would repeat forever.
            val size = data.toByteArray(Charsets.UTF_8).size
            if (size == 0) return null
            offset += size
        }
    }

    private fun markAttention(block: String) {
        if (isMuted(block)) return
        _attention.update { it + block }
    }

    fun clearAttention(block: String) {
        if (block in _attention.value) _attention.update { it - block }
    }

    /**
     * Opens a second connection that speaks at least [revision] of the API, for a method newer
     * than this one's revision or work that needs a connection of its own. Throws a [RexError]
     * meant for people when the server is older than that or can't be reached. The caller closes it.
     */
    suspend fun openSide(
        revision: Int,
        onEvent: (type: String, payload: JsonObject?) -> Unit = { _, _ -> },
        onClosed: (reason: String) -> Unit = {},
    ): SideControl {
        val side = RexControl(
            http, config.base, clientLabel, clientVersion,
            onEvent = onEvent,
            onClosed = { reason, _ -> onClosed(reason) },
            apiRevision = maxOf(revision, SIDE_API_REVISION),
        )
        val welcome = try {
            side.open(null)
        } catch (e: RexError) {
            throw e
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            side.close()
            throw RexError("timeout", "${_label.value} took too long to answer", 0)
        }
        if (welcome.apiRevision < revision) {
            side.close()
            throw RexError("not_supported", "${_label.value} runs a Rex too old for this. Update Rex there and restart its server.", 0)
        }
        return SideControl(side, welcome.apiRevision, http, config.base)
    }

    /** Ports on this server's machines forwarded to this phone. They outlive any screen. */
    val forwards: PortForwards by lazy { PortForwards(this, scope) }

    private suspend fun ensureAttached(sessionId: String) {
        attachLock.withLock {
            if (sessionId in attached) return
            val c = control ?: throw RexError("disconnected", "Not connected", 0)
            val result = c.call("session.attach", buildJsonObject { put("session_id", sessionId) }).obj()
            attached += sessionId
            parseView(result?.get("view"))?.let { view ->
                _views.update { current ->
                    val old = current[sessionId]
                    if (old != null && old.revision > view.revision) current else current + (sessionId to view)
                }
            }
        }
    }

    /** The live terminal for a block, connecting its stream on first use. */
    fun terminal(sessionId: String, blockId: String): TerminalSession = synchronized(holdLock) {
        terminals.computeIfAbsent(blockId) {
            TerminalSession(
                sessionId, blockId, http, config.base, scope,
                requestTicket = {
                    ensureAttached(sessionId)
                    val result = control?.call(
                        "data.connect",
                        buildJsonObject {
                            put("session_id", sessionId)
                            put("block_id", blockId)
                            put("data_ref_id", "terminal")
                            put("subprotocol", TerminalSession.SUBPROTOCOL)
                        },
                    ).obj()
                    result?.get("ticket").str() ?: throw RexError("disconnected", "No ticket", 0)
                },
                readScreen = {
                    runCatching {
                        control?.callBlock(sessionId, blockId, "format") {
                            put("format", "vt")
                        }.obj()?.get("content").str()
                    }.getOrNull()
                },
                onHostTheme = { colors ->
                    _hostTheme.value = colors
                    terminals.values.forEach { it.hostColorsChanged() }
                },
                hostFallback = { _hostTheme.value },
            ).also { if (!streamsPaused) it.start() }
        }
    }

    /**
     * Takes a terminal for a pane on screen. While any pane holds it, it keeps streaming. Once the
     * last one lets go, it stays warm for a while so switching back is instant, then stops, because
     * each terminal keeps its screen and scrollback in memory.
     */
    fun holdTerminal(sessionId: String, blockId: String): TerminalSession {
        synchronized(holdLock) {
            holds[blockId] = (holds[blockId] ?: 0) + 1
            idle.remove(blockId)
            idleJobs.remove(blockId)?.cancel()
        }
        return terminal(sessionId, blockId)
    }

    fun dropTerminal(blockId: String) {
        synchronized(holdLock) {
            val left = (holds[blockId] ?: return) - 1
            if (left > 0) {
                holds[blockId] = left
                return
            }
            holds.remove(blockId)
            idle += blockId
            // Only the most recently left panes stay warm.
            while (idle.size > MAX_IDLE_TERMINALS) stopIdle(idle.first())
            idleJobs[blockId] = scope.launch {
                delay(IDLE_TERMINAL_MS)
                synchronized(holdLock) { if (blockId in idle) stopIdle(blockId) }
            }
        }
    }

    /** Stops every terminal no pane is showing, such as when the app goes to the background. */
    fun releaseIdleTerminals() {
        synchronized(holdLock) { idle.toList().forEach(::stopIdle) }
    }

    /** Ends blocks' terminals now, so they open a new stream if the blocks come back. */
    internal fun forgetTerminals(blockIds: Collection<String>) {
        synchronized(holdLock) { blockIds.forEach(::stopIdle) }
    }

    private fun stopIdle(blockId: String) {
        idle.remove(blockId)
        idleJobs.remove(blockId)?.cancel()
        terminals.remove(blockId)?.stop()
    }

    /** Stops streaming a block that's no longer on screen, unless a pane shows it. */
    fun releaseTerminal(blockId: String) {
        synchronized(holdLock) {
            if (holds.containsKey(blockId) || blockId in idle) return
            terminals.remove(blockId)?.stop()
        }
    }

    /** Pastes into a block that may not be on screen, attaching to its session first. */
    fun pasteInto(sessionId: String, blockId: String, text: String, onError: (String) -> Unit = {}) = act(onError) { c ->
        ensureAttached(sessionId)
        val block = _views.value[sessionId]?.windowOf(blockId)?.blocks?.firstOrNull { it.id == blockId }
        if (block?.acceptsSharedText != true) throw RexError("unsupported", "This pane can’t receive shared text", 0)
        c.call("block.event", pasteEvent(sessionId, blockId, text))
    }

    private fun pasteEvent(sessionId: String, blockId: String, text: String) = blockEvent(sessionId, blockId, "paste") { put("text", text) }

    private fun blockEvent(sessionId: String, blockId: String, type: String, payload: JsonObject) =
        ids(sessionId, blockId) {
            put("event", buildJsonObject {
                put("type", type)
                put("payload", payload)
            })
        }

    private fun blockEvent(sessionId: String, blockId: String, type: String, payload: JsonObjectBuilder.() -> Unit) =
        blockEvent(sessionId, blockId, type, buildJsonObject(payload))

    private fun ids(sessionId: String, blockId: String, extra: JsonObjectBuilder.() -> Unit = {}) =
        buildJsonObject {
            put("session_id", sessionId)
            put("block_id", blockId)
            extra()
        }

    // Viewers and file browsers speak the terminal protocol but have their own creators.
    private suspend fun RexControl.callBlock(
        sessionId: String, blockId: String, method: String, args: JsonObjectBuilder.() -> Unit,
    ) = call("block.method", ids(sessionId, blockId) {
        put("method", method)
        put("args", buildJsonObject(args))
    })

    private fun fire(method: String, payload: JsonObject) {
        control?.fire(method, payload)
    }

    /** Runs a call that changes something, reporting failure through [onError]. */
    fun act(onError: (String) -> Unit = {}, block: suspend (RexControl) -> Unit) {
        scope.launch {
            val c = control
            if (c == null) {
                onError("Not connected to ${_label.value}")
                return@launch
            }
            try {
                block(c)
            } catch (e: TimeoutCancellationException) {
                onError(SLOW_ANSWER)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(e.message ?: "That didn't work")
            }
        }
    }

    // Input. These go out in order without waiting, so typing stays in order.

    /**
     * Sends a key to a block. [prefix] is the keys pressed before it in a sequence the config
     * binds to a Lua function, as the config spells them, which is how the server knows which
     * function the key completes.
     */
    fun sendKey(sessionId: String, blockId: String, key: RexKey, prefix: List<String> = emptyList()) {
        fire("client.key", ids(sessionId, blockId) {
            put("key", key.toJson())
            if (prefix.isNotEmpty()) put("prefix", buildJsonArray { prefix.forEach { add(JsonPrimitive(it)) } })
        })
    }

    fun paste(sessionId: String, blockId: String, text: String) {
        fire("block.event", pasteEvent(sessionId, blockId, text))
    }

    fun sendFocus(sessionId: String, blockId: String, focused: Boolean) {
        fire("block.event", blockEvent(sessionId, blockId, "focus") { put("action", if (focused) "in" else "out") })
    }

    fun sendMouse(sessionId: String, blockId: String, payload: JsonObject) {
        fire("block.event", blockEvent(sessionId, blockId, "mouse", payload))
    }

    fun sendWheel(sessionId: String, blockId: String, payload: JsonObject) {
        fire("block.event", blockEvent(sessionId, blockId, "wheel", payload))
    }

    // Size and ownership.

    private suspend fun resize(c: RexControl, sessionId: String, blockId: String, cols: Int, rows: Int, cellW: Int, cellH: Int) {
        ensureAttached(sessionId)
        c.callBlock(sessionId, blockId, "resize") {
            put("columns", cols)
            put("rows", rows)
            put("cell_width_px", cellW.coerceIn(1, 65535))
            put("cell_height_px", cellH.coerceIn(1, 65535))
        }
    }

    fun requestSize(sessionId: String, blockId: String, cols: Int, rows: Int, cellW: Int, cellH: Int) {
        act { c -> resize(c, sessionId, blockId, cols, rows, cellW, cellH) }
    }

    /** Fits a block to this screen: asks for the size, then takes ownership so it applies now. */
    fun fitBlock(sessionId: String, blockId: String, cols: Int, rows: Int, cellW: Int, cellH: Int) {
        owned[blockId] = sessionId
        act { c ->
            resize(c, sessionId, blockId, cols, rows, cellW, cellH)
            c.call("session.own_block", blockIdList(sessionId, listOf(blockId)) { put("mode", "take") })
        }
    }

    fun takeOwnership(sessionId: String, blockIds: List<String>) {
        if (blockIds.isEmpty()) return
        blockIds.forEach { owned[it] = sessionId }
        act { c ->
            ensureAttached(sessionId)
            c.call("session.own_block", blockIdList(sessionId, blockIds) { put("mode", "take") })
        }
    }

    fun releaseOwnership(sessionId: String, blockIds: List<String>) {
        if (blockIds.isEmpty()) return
        blockIds.forEach { owned.remove(it) }
        act { c -> c.call("session.disown_block", blockIdList(sessionId, blockIds)) }
    }

    /** Gives back every block this client claimed, used when the app leaves the foreground. */
    suspend fun releaseAllOwnership() {
        val c = control ?: return
        owned.entries.groupBy({ it.value }, { it.key }).forEach { (sessionId, blocks) ->
            runCatching { c.call("session.disown_block", blockIdList(sessionId, blocks)) }
        }
        owned.clear()
    }

    private fun blockIdList(sessionId: String, blockIds: List<String>, extra: JsonObjectBuilder.() -> Unit = {}) =
        buildJsonObject {
            put("session_id", sessionId)
            putJsonArray("block_ids") { blockIds.forEach { add(JsonPrimitive(it)) } }
            extra()
        }

    // Sessions, windows and layout.

    private val shellLayout = BlockLaunch().layout()

    internal suspend fun availableBlocks() = blockChoices(windowTypes(control?.call("block_creator.list")))

    /** Launch beside the source pane, using only a directory reported by this host. */
    private suspend fun layoutIn(sessionId: String, near: String?, launch: BlockLaunch = BlockLaunch()): JsonObject {
        val block = near ?: return launch.layout()
        if (launch.type == WindowType.Web) return launch.layout()
        val source = _views.value[sessionId]?.windowOf(block)?.blocks?.find { it.id == block }
        if (source == null && launch.type != WindowType.Shell) throw RexError("no_pane", "Source pane closed", 0)
        if (source?.isShell != true) {
            val cwd = when (source?.windowType) {
                WindowType.Markdown, WindowType.Yazi, WindowType.Nvim, WindowType.System, WindowType.Lazygit ->
                    runCatching { control?.callBlock(sessionId, block, "state") {}.obj()?.get("cwd").str() }.getOrNull()
                else -> null
            }
            return launch.layout(cwd)
        }
        // A shell without Rex's integration doesn't say where it is, but the server can still
        // tell, by listing the folder the pane is in.
        val folder = workingFolders[block]
            ?: runCatching { listDir(sessionId, block, ".", withFiles = false).path }.getOrNull()?.takeIf { it.startsWith("/") }
        return launch.layout(folder)
    }

    /** The pane with the keyboard in a window of a session, or in the session's shown window. */
    private fun focusedIn(sessionId: String, windowId: String? = null): String? {
        val view = _views.value[sessionId] ?: return null
        val window = view.windows.firstOrNull { it.id == windowId } ?: view.activeWindow
        return window?.focusedBlockId ?: window?.blocks?.firstOrNull()?.id
    }

    suspend fun createSession(label: String?): String? {
        val c = control ?: throw RexError("disconnected", "Not connected to ${_label.value}", 0)
        val result = c.call(
            "session.create",
            buildJsonObject {
                if (!label.isNullOrBlank()) put("label", label.trim())
                put("initial_windows", JsonArray(listOf(buildJsonObject { put("layout", shellLayout) })))
            },
        ).obj()
        return result?.get("session_id").str()
    }

    fun destroySession(sessionId: String, onError: (String) -> Unit = {}) = act(onError) { c ->
        if (undo.destroySession(sessionId)) return@act
        c.call("session.destroy", buildJsonObject { put("session_id", sessionId) })
    }

    fun renameSession(sessionId: String, label: String, onError: (String) -> Unit = {}) = act(onError) { c ->
        c.call("session.set_label", buildJsonObject {
            put("session_id", sessionId)
            put("label", label)
        })
    }

    /** Moves a session to just before [beforeId] in the server's list, or to its end. The order is the same for every device. */
    fun moveSession(sessionId: String, beforeId: String?, onError: (String) -> Unit = {}) = act(onError) { c ->
        c.call("session.move", buildJsonObject {
            put("session_id", sessionId)
            if (beforeId != null) put("before_session_id", beforeId)
        })
    }

    fun renameWindow(sessionId: String, windowId: String, label: String, onError: (String) -> Unit = {}) = act(onError) { c ->
        c.call("session.set_window_label", buildJsonObject {
            put("session_id", sessionId)
            put("window_id", windowId)
            put("label", label)
        })
    }

    internal fun newWindow(
        sessionId: String, onError: (String) -> Unit = {}, launch: BlockLaunch = BlockLaunch(),
        near: String? = focusedIn(sessionId),
    ) = act(onError) { c ->
        ensureAttached(sessionId)
        c.call("session.new_window", buildJsonObject {
            put("session_id", sessionId)
            put("layout", layoutIn(sessionId, near, launch))
        })
    }

    /** Moves a window just before another in the session's order, or to the end. */
    fun moveWindow(sessionId: String, windowId: String, beforeWindowId: String?, onError: (String) -> Unit = {}) = act(onError) { c ->
        c.call("session.move_window", buildJsonObject {
            put("session_id", sessionId)
            put("window_id", windowId)
            if (beforeWindowId != null) put("before_window_id", beforeWindowId)
        })
    }

    fun renameBlock(sessionId: String, blockId: String, label: String, onError: (String) -> Unit = {}) = act(onError) { c ->
        c.call("session.set_block_label", ids(sessionId, blockId) { put("label", label) })
    }

    /** Has the server read its config file again. */
    fun reloadConfig(onError: (String) -> Unit = {}) = act(onError) { c -> c.call("server.config_reload") }

    /** Types text into a terminal as if from the keyboard. */
    fun writeText(sessionId: String, blockId: String, text: String, onError: (String) -> Unit = {}) = act(onError) { c ->
        ensureAttached(sessionId)
        c.call("com.superlogical.terminal.write", ids(sessionId, blockId) { put("args", buildJsonObject { put("data", text) }) })
    }

    /** A folder on a terminal's machine, as its shell sees it: the whole path and what is in it. */
    suspend fun listDir(sessionId: String, blockId: String, path: String, withFiles: Boolean): DirListing {
        val c = control ?: throw RexError("disconnected", "Not connected to ${_label.value}", 0)
        ensureAttached(sessionId)
        val result = c.call(
            "com.superlogical.terminal.list_dir",
            ids(sessionId, blockId) {
                put("args", buildJsonObject {
                    put("path", path)
                    put("files", withFiles)
                    put("limit", 400)
                })
            },
        ).obj()
        return parseDirListing(result) ?: throw RexError("bad_reply", "The server didn't list that folder", 0)
    }

    fun closeWindow(sessionId: String, windowId: String, onError: (String) -> Unit = {}) = act(onError) { c ->
        if (undo.closeWindow(sessionId, windowId)) return@act
        c.call("session.close_window", buildJsonObject {
            put("session_id", sessionId)
            put("window_id", windowId)
        })
    }

    /** Unlike a single close, a selection must never fall back to permanent removal. */
    internal fun closeWindows(sessionId: String, windowIds: List<String>, onError: (String) -> Unit) {
        if (windowIds.size !in 1..UndoClose.MAX_BATCH) {
            onError("Select 1 to ${UndoClose.MAX_BATCH} windows")
            return
        }
        val selected = windowIds.distinct()
        act(onError) { undo.closeWindows(sessionId, selected) }
    }

    fun focusWindow(sessionId: String, windowId: String, onError: (String) -> Unit = {}, onDone: () -> Unit = {}) = act(onError) { c ->
        ensureAttached(sessionId)
        c.call("session.focus_window", buildJsonObject {
            put("session_id", sessionId)
            put("window_id", windowId)
        })
        onDone()
    }

    fun focusBlock(sessionId: String, blockId: String, onError: (String) -> Unit = {}, onDone: () -> Unit = {}) = act(onError) { c ->
        ensureAttached(sessionId)
        c.call("session.focus_block", ids(sessionId, blockId))
        onDone()
    }

    /**
     * Shows a block wherever it is, restoring its floating layer if that's minimized. Returns false
     * if it isn't in any window, which only the list of detached panes can show.
     */
    suspend fun revealBlock(sessionId: String, blockId: String): Boolean {
        val c = control ?: throw RexError("disconnected", "Not connected to ${_label.value}", 0)
        ensureAttached(sessionId)
        val view = parseView(c.call("session.view", buildJsonObject { put("session_id", sessionId) }))
        val window = view?.windowOf(blockId) ?: return false
        val layer = window.layerOf(blockId)
        if (layer?.floating == true) {
            c.call("session.set_layer_state", layerIds(sessionId, layer.id) {
                put("state", "normal")
                put("focus", true)
            })
        }
        c.call("session.focus_block", ids(sessionId, blockId))
        return true
    }

    private fun layerIds(sessionId: String, layerId: String, extra: JsonObjectBuilder.() -> Unit = {}) =
        buildJsonObject {
            put("session_id", sessionId)
            put("layer_id", layerId)
            extra()
        }

    private fun boundsArray(r: FractionRect) = buildJsonArray { layerBounds(r).forEach { add(JsonPrimitive(it)) } }

    fun newFloatingPane(sessionId: String, windowId: String, bounds: FractionRect, onError: (String) -> Unit = {}) = act(onError) { c ->
        ensureAttached(sessionId)
        c.call("session.new_layer", buildJsonObject {
            put("session_id", sessionId)
            put("window_id", windowId)
            put("bounds", boundsArray(bounds))
            put("layout", layoutIn(sessionId, focusedIn(sessionId, windowId)))
            put("focus", true)
        })
    }

    fun floatBlock(sessionId: String, blockId: String, bounds: FractionRect, onError: (String) -> Unit = {}) = act(onError) { c ->
        c.call("session.float_block", ids(sessionId, blockId) { put("bounds", boundsArray(bounds)) })
    }

    fun setLayerMinimized(sessionId: String, layerId: String, minimized: Boolean, onError: (String) -> Unit = {}, onDone: () -> Unit = {}) = act({
        closing.end(layerId)
        onError(it)
    }) { c ->
        if (minimized) closing.start(layerId) else closing.end(layerId)
        c.call("session.set_layer_state", layerIds(sessionId, layerId) {
            put("state", if (minimized) "minimized" else "normal")
            if (!minimized) put("focus", true)
        })
        onDone()
    }

    /** Brings a floating layer to the front and gives it focus. */
    fun focusLayer(sessionId: String, layerId: String, onError: (String) -> Unit = {}) = setLayerMinimized(sessionId, layerId, false, onError)

    fun raiseLayer(sessionId: String, layerId: String) = act { c ->
        c.call("session.raise_layer", layerIds(sessionId, layerId))
    }

    fun resizeLayer(sessionId: String, layerId: String, bounds: FractionRect, onError: (String) -> Unit = {}) = act(onError) { c ->
        c.call("session.resize_layer", layerIds(sessionId, layerId) { put("bounds", boundsArray(bounds)) })
    }

    fun closeLayer(sessionId: String, layerId: String, onError: (String) -> Unit = {}) = act({
        closing.end(layerId)
        onError(it)
    }) { c ->
        closing.start(layerId)
        c.call("session.close_layer", layerIds(sessionId, layerId))
    }

    fun detachBlock(sessionId: String, blockId: String, onError: (String) -> Unit = {}) = act(onError) { c ->
        c.call("session.detach_block", ids(sessionId, blockId))
    }

    /** Places a detached block in a window of its own. A window can't be made empty, so it starts with a shell. */
    fun placeInNewWindow(sessionId: String, blockId: String, onError: (String) -> Unit = {}) = act(onError) { c ->
        ensureAttached(sessionId)
        val created = c.call("session.new_window", buildJsonObject {
            put("session_id", sessionId)
            put("layout", shellLayout)
        }).obj()
        val shell = created?.get("block_ids").arr()?.firstOrNull().str() ?: throw RexError("bad_reply", "The server didn't make the window", 0)
        try {
            c.call("session.move_block", ids(sessionId, blockId) { put("anchor_block_id", shell) })
        } finally {
            c.call("block.close", ids(sessionId, shell))
        }
        c.call("session.focus_block", ids(sessionId, blockId))
    }

    internal fun newSplit(
        sessionId: String, anchorBlockId: String, horizontal: Boolean, before: Boolean = false,
        launch: BlockLaunch = BlockLaunch(), onError: (String) -> Unit = {},
    ) = act(onError) { c ->
        ensureAttached(sessionId)
        c.call("session.new_split", buildJsonObject {
            put("session_id", sessionId)
            put("anchor_id", anchorBlockId)
            put("direction", if (horizontal) "horizontal" else "vertical")
            put("side", if (before) "before" else "after")
            put("layout", layoutIn(sessionId, anchorBlockId, launch))
            put("focus", true)
        })
    }

    fun closeBlock(sessionId: String, blockId: String, onError: (String) -> Unit = {}) = act({
        closing.end(blockId)
        onError(it)
    }) { c ->
        closing.start(blockId)
        if (undo.closeBlock(sessionId, blockId)) return@act
        c.call("block.close", ids(sessionId, blockId))
    }

    fun zoomBlock(sessionId: String, blockId: String, zoom: Boolean, onError: (String) -> Unit = {}, onDone: () -> Unit = {}) = act(onError) { c ->
        c.call("session.zoom_block", ids(sessionId, blockId) { put("zoom", zoom) })
        onDone()
    }

    fun resizePane(sessionId: String, horizontal: Boolean, beforeId: String, afterId: String, ratio: Float) = act { c ->
        c.call("session.resize_pane", buildJsonObject {
            put("session_id", sessionId)
            put("direction", if (horizontal) "horizontal" else "vertical")
            put("before_block_id", beforeId)
            put("after_block_id", afterId)
            put("ratio", ratio.coerceIn(0.05f, 0.95f).toDouble())
        })
    }

    fun moveBlock(sessionId: String, blockId: String, anchorId: String, horizontal: Boolean, before: Boolean, onError: (String) -> Unit = {}) = act(onError) { c ->
        c.call("session.move_block", ids(sessionId, blockId) {
            put("anchor_block_id", anchorId)
            put("direction", if (horizontal) "horizontal" else "vertical")
            put("side", if (before) "before" else "after")
        })
    }

    fun swapBlocks(sessionId: String, a: String, b: String, onError: (String) -> Unit = {}) = act(onError) { c ->
        c.call("session.swap_blocks", buildJsonObject {
            put("session_id", sessionId)
            put("block_id", a)
            put("other_block_id", b)
        })
    }

    private val _keys = MutableStateFlow<RexKeymap?>(null)

    /** What this server's keys do, as last read: its config's bindings over Compy's own. Null until read. */
    val keys: StateFlow<RexKeymap?> = _keys.asStateFlow()

    /**
     * Reads what each key does. Compy's own shortcuts go along as the lowest layer, so the
     * person's config can change or remove them like any other binding. The actions Compy
     * carries out go along too, which Rex keeps to show and to ask for. A server too old to
     * take a layer is asked again without one.
     */
    suspend fun keymap(): RexKeymap {
        val c = control
        val reply = try {
            c?.call("client.keymap", JsonObject(COMPY_KEYS + ("actions" to DeclaredActions.toJson())))
        } catch (e: RexError) {
            if (e.code == "disconnected") throw e
            c?.call("client.keymap")
        }
        return parseKeymap(reply).also { _keys.value = it }
    }

    fun runAction(
        sessionId: String,
        blockId: String?,
        action: String,
        args: JsonElement?,
        onError: (String) -> Unit = {},
    ) = act(onError) { c ->
        ensureAttached(sessionId)
        c.call(
            "client.action",
            buildJsonObject {
                put("action", action)
                put("session_id", sessionId)
                if (blockId != null) put("block_id", blockId)
                if (args != null) put("args", args)
                put("origin", "palette")
            },
            timeoutMs = 30_000,
        )
    }

    /**
     * Part of the transcript of the agent running in a pane, from the compy_transcript action that
     * rex/compy.lua adds to the host's Rex config. [after] reads on from a byte offset, [before]
     * reads back from one, and neither reads the newest lines. Throws [RexError] with code
     * not_found when the host doesn't have the action.
     */
    suspend fun readTranscript(sessionId: String, blockId: String, after: Long? = null, before: Long? = null): JsonObject? =
        transcriptAction(sessionId, blockId, TRANSCRIPT_ACTION, buildJsonObject {
            if (after != null) put("after", after)
            if (before != null) put("before", before)
        })

    /**
     * An image from a pane's agent transcript, read in parts, or null when the transcript no
     * longer has it. Throws [RexError] with code `not_found` when the host's compy.lua predates images.
     */
    suspend fun readTranscriptImage(sessionId: String, blockId: String, image: ChatImage, expected: TranscriptFeed.Conversation): ByteArray? {
        if (image.bytes !in 1..MAX_IMAGE_BASE64 || image.index < 1 || image.offset < 0) return null
        val base64 = StringBuilder()
        while (true) {
            val part = transcriptAction(sessionId, blockId, IMAGE_ACTION, buildJsonObject {
                put("offset", image.offset)
                put("index", image.index)
                put("from", base64.length)
            }, timeoutMs = 30_000) ?: return null
            if (part["available"].bool() != true || part.conversationFor(blockId) != expected) return null
            val data = imagePart(part, image.bytes, base64.length) ?: return null
            base64.append(data)
            if (base64.length == image.bytes) break
        }
        return runCatching { android.util.Base64.decode(base64.toString(), android.util.Base64.DEFAULT) }.getOrNull()
    }

    /** Every image in a pane's agent transcript, oldest first, or null when compy.lua predates images. */
    suspend fun listTranscriptImages(sessionId: String, blockId: String, expected: TranscriptFeed.Conversation): List<ChatImage>? {
        val result = try {
            transcriptAction(sessionId, blockId, IMAGES_ACTION, buildJsonObject { }, timeoutMs = 30_000)
        } catch (e: RexError) {
            if (e.code == "not_found") return null
            throw e
        } ?: return emptyList()
        if (result.conversationFor(blockId) != expected) return emptyList()
        return result["images"].arr().orEmpty().mapNotNull { item ->
            val o = item.obj() ?: return@mapNotNull null
            ChatImage(o["offset"].long() ?: return@mapNotNull null, o["index"].int() ?: return@mapNotNull null, o["bytes"].int() ?: 0)
        }
    }

    /**
     * One call on this connection, attached to [sessionId] first so its blocks answer, for work
     * kept in files of its own such as [HostInstall]. Throws [RexError].
     */
    suspend fun callInSession(sessionId: String, method: String, payload: JsonObject, timeoutMs: Long = 15_000): JsonElement? {
        val c = control ?: throw RexError("disconnected", "Not connected to ${_label.value}", 0)
        ensureAttached(sessionId)
        return c.call(method, payload, timeoutMs)
    }

    private suspend fun transcriptAction(
        sessionId: String,
        blockId: String,
        action: String,
        args: JsonObject,
        timeoutMs: Long = 15_000,
    ): JsonObject? {
        val c = control ?: throw RexError("disconnected", "Not connected to ${_label.value}", 0)
        ensureAttached(sessionId)
        val result = c.call(
            "client.action",
            ids(sessionId, blockId) {
                put("action", action)
                put("args", args)
            },
            timeoutMs = timeoutMs,
        )
        return result.obj()?.get("result").obj()
    }

    /**
     * Sends files to the machine a terminal runs on. Once they've all arrived, Rex types their
     * paths into the terminal, as a drop of local files would. [onProgress] gets bytes sent and
     * the total. Throws [RexError] with a message meant for people.
     */
    suspend fun upload(sessionId: String, blockId: String, files: List<UploadFile>,
                       beforeFinish: suspend () -> Unit = {}, onProgress: (Long, Long) -> Unit = { _, _ -> }) {
        if (files.isEmpty()) return
        try {
            withControl { uploadFiles(sessionId, blockId, files, beforeFinish, onProgress) }
        } finally {
            files.forEach { runCatching { it.discard() } }
        }
    }

    private suspend fun uploadFiles(sessionId: String, blockId: String, files: List<UploadFile>,
                                    beforeFinish: suspend () -> Unit, onProgress: (Long, Long) -> Unit) {
        val c = control ?: throw RexError("disconnected", "Not connected to ${_label.value}", 0)
        if (apiRevision < UPLOAD_API_REVISION) throw RexError("not_supported", uploadRefusal(RexError("method_not_found", "", 0)), 0)
        ensureAttached(sessionId)
        val total = files.sumOf { it.size }
        var sent = 0L
        val batch = if (files.size > 1) java.util.UUID.randomUUID().toString() else null
        val streams = mutableListOf<UploadStream>()
        try {
            files.forEachIndexed { index, file ->
                val ticket = try {
                    c.call(
                        "com.superlogical.terminal.upload_begin",
                        ids(sessionId, blockId) {
                            put("args", buildJsonObject {
                                put("ref", "upload:${java.util.UUID.randomUUID()}")
                                put("name", file.name)
                                put("size", file.size)
                                if (batch != null) {
                                    put("batch", batch)
                                    put("index", index)
                                    put("count", files.size)
                                }
                            })
                        },
                    ).obj()?.get("ticket").str() ?: throw RexError("internal", "The server sent no upload ticket", 0)
                } catch (e: RexError) {
                    throw RexError(e.code, uploadRefusal(e), e.status)
                }
                val stream = UploadStream(http, config.base, ticket)
                streams += stream
                stream.send(file, end = false) { n ->
                    sent += n
                    onProgress(sent, total)
                }
                // Ending the upload types its path into the live pane.
                beforeFinish()
                if (control !== c || !stream.end()) throw RexError("closed", "Upload stopped before completion", 0)
            }
            for (stream in streams) {
                val (code, reason) = withTimeoutOrNull(UPLOAD_FINISH_MS) { stream.result() }
                    ?: throw RexError("timeout", "The server didn't confirm the upload in time", 0)
                if (code != 1000) throw RexError("upload_failed", "The upload didn't finish: ${reason.ifEmpty { "code $code" }}", 0)
            }
        } finally {
            streams.forEach { it.cancel() }
        }
    }

    /**
     * Brings a file or a whole folder from the machine a terminal runs on and writes it to [sink]
     * as it arrives, whatever its size. Throws [RexError] with a message meant for people.
     */
    suspend fun fetch(sessionId: String, blockId: String, path: String, sink: FetchSink, onProgress: (FetchProgress) -> Unit): Fetched {
        if (control == null) throw RexError("disconnected", "Not connected to ${_label.value}", 0)
        return fetchPath(http, config.base, clientVersion, sessionId, blockId, path, sink, onProgress)
    }

    private fun uploadRefusal(e: RexError): String = when (e.code) {
        "method_not_found", "not_found" -> "${_label.value} runs a Rex too old for uploads. Update Rex there and restart its server."
        "too_large" -> "That's more than ${_label.value} accepts in one upload"
        "conflict" -> "${_label.value} is busy with other uploads. Try again in a moment."
        else -> e.message ?: "The server refused the upload"
    }

    suspend fun listHosts(): List<HostEntry> {
        val result = control?.call("hosts.list").obj()
        return result?.get("hosts").arr().orEmpty().mapNotNull { h ->
            val o = h.obj() ?: return@mapNotNull null
            val endpoint = o["endpoints"].arr().orEmpty().mapNotNull { it.str() }
                .firstOrNull { !it.startsWith("unix:") && !it.startsWith("pipe:") } ?: return@mapNotNull null
            HostEntry(o["id"].str().orEmpty(), o["label"].str().orEmpty(), endpoint)
        }
    }

    private companion object {
        const val SLOW_ANSWER = "The server took too long to answer"
        private const val PROBE_TIMEOUT_MS = 3_000L
        const val MAX_THEME_PROBES = 6
        /** Panes left recently whose terminals stay warm. */
        private const val MAX_IDLE_TERMINALS = 4
        private const val IDLE_TERMINAL_MS = 60_000L
        const val THEME_PROBE_WAIT_MS = 1_500L
        const val CLIPBOARD_PART_BYTES = 262_144

        // Android sends clipboard text in one Binder call, which is limited to about 1 MB and
        // holds each character in two bytes.
        const val MAX_CLIPBOARD_BYTES = 400_000L

        const val TRANSCRIPT_ACTION = "compy_transcript"
        private const val IMAGE_ACTION = "compy_image"
        private const val IMAGES_ACTION = "compy_images"
        /** About 24 MB of image, far more than an agent can read. */
        private const val MAX_IMAGE_BASE64 = 32 * 1024 * 1024
        private const val UPLOAD_FINISH_MS = 60_000L
        private const val UPLOAD_API_REVISION = 11
        /** What a side connection asks for at least: the newest revision Compy has used methods of. */
        private const val SIDE_API_REVISION = 20
    }
}

/** Reject stale, repeated or truncated chunks before decoding a partial image. */
internal fun imagePart(part: JsonObject, bytes: Int, from: Int): String? {
    if (part["from"].int() != from || part["bytes"].int() != bytes) return null
    val data = part["data"].str() ?: return null
    if (data.isEmpty() || data.length > bytes - from) return null
    return data.takeIf { part["done"].bool() == (from + data.length == bytes) }
}
