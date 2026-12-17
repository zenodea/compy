package dev.compy.rex

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import android.os.Build
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * What to forward: a host and port as the pane's machine sees them. A link keeps its [scheme] and
 * the rest after the port in [suffix], so the same page opens through the forward.
 */
data class ForwardTarget(val host: String, val port: Int, val scheme: String = "http", val suffix: String = "") {
    /** True for an address that means "this machine" on the pane's machine. */
    val isLoopback: Boolean get() = host in LOOPBACK

    /**
     * The host the pane's machine connects to. A wildcard address listens on loopback too, and
     * localhost reaches a server whichever of IPv4 or IPv6 it listens on.
     */
    val dialHost: String get() = if (host in LOOPBACK || host in WILDCARD) "localhost" else host

    /** The same link, pointed at the forward listening on this phone. */
    fun localLink(localPort: Int): String = "$scheme://127.0.0.1:$localPort$suffix"

    companion object {
        // "::" is every address in IPv6, as 0.0.0.0 is in IPv4: Python's web server prints its link as http://[::]:8000/.
        private val LOOPBACK = setOf("localhost", "127.0.0.1", "::1", "0.0.0.0", "::")
        private val WILDCARD = setOf("0.0.0.0", "::")
        private val HOST_CHARS = Regex("[A-Za-z0-9._-]+")
        private val V6_CHARS = Regex("[0-9A-Fa-f:.%]+")

        /**
         * Reads what someone typed: a port, host:port, [IPv6]:port, or an http(s) link. A link
         * without a port means its scheme's usual one. Anything else is null.
         */
        fun parse(text: String): ForwardTarget? {
            val t = text.trim()
            if (t.isEmpty() || t.length > 8192 || t.any { it <= ' ' || it == '\\' || it.code == 127 }) return null
            var scheme = "http"
            var authority = t
            var suffix = ""
            val at = t.indexOf("://")
            if (at >= 0) {
                scheme = t.substring(0, at).lowercase(Locale.ROOT)
                if (scheme != "http" && scheme != "https") return null
                val rest = t.substring(at + 3)
                val end = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }.let { if (it < 0) rest.length else it }
                authority = rest.substring(0, end)
                suffix = rest.substring(end)
                // Someone's name and password before the host are not ours to pass on.
                if ('@' in authority) return null
            }
            val (host, portText) = when {
                authority.startsWith("[") -> {
                    val close = authority.indexOf(']')
                    if (close < 0) return null
                    val after = authority.substring(close + 1)
                    if (after.isNotEmpty() && !after.startsWith(":")) return null
                    authority.substring(1, close) to after.removePrefix(":").ifEmpty { null }
                }
                authority.count { it == ':' } == 1 -> authority.substringBefore(':') to authority.substringAfter(':')
                authority.contains(':') -> return null
                at < 0 && authority.all { it.isDigit() } -> "localhost" to authority
                else -> authority to null
            }
            val port = when {
                portText != null -> portText.takeIf { p -> p.isNotEmpty() && p.length <= 5 && p.all { it.isDigit() } }?.toInt() ?: return null
                at >= 0 -> if (scheme == "https") 443 else 80
                else -> return null
            }
            if (port !in 1..65535 || host.isEmpty() || host.length > 255) return null
            val ipv6 = authority.startsWith("[")
            if (ipv6 && !V6_CHARS.matches(host)) return null
            if (!ipv6 && !HOST_CHARS.matches(host)) return null
            return ForwardTarget(host.lowercase(Locale.ROOT), port, scheme, suffix)
        }

        /** A web link to the pane's own machine, which this phone can only reach through a forward. */
        fun loopbackLink(url: String): ForwardTarget? =
            url.takeIf { it.contains("://") }?.let(::parse)?.takeIf { it.isLoopback }
    }
}

/**
 * The ports to try listening on for a forward to [remote]: the same number when it's free, then
 * the next few. Below 1024 Android lets no app listen, and 0 at the end lets the phone pick.
 */
internal fun localPortCandidates(remote: Int): List<Int> =
    (remote..minOf(remote + 20, 65535)).filter { it >= 1024 } + 0

/** A port that a program in a terminal listens on. */
data class ListeningPort(val port: Int, val addresses: List<String>, val program: String?) {
    /** Where to forward it: a wildcard or loopback address is reached through localhost. */
    val target: ForwardTarget
        get() = ForwardTarget(addresses.firstOrNull { it !in setOf("0.0.0.0", "::", "127.0.0.1", "::1") } ?: "localhost", port)
}

/** What a terminal's ports call said. [complete] is false when some processes couldn't be looked at. */
data class PortsReply(val ports: List<ListeningPort>, val complete: Boolean, val supported: Boolean = true)

/**
 * Reads a `com.superlogical.terminal.ports` reply. One row per port: the same port on 127.0.0.1
 * and ::1 is one server to a person. Protocols other than TCP are skipped, as the docs ask.
 */
internal fun parsePorts(reply: JsonObject?): PortsReply {
    val processes = reply?.get("processes").arr().orEmpty().mapNotNull { it.obj() }.associateBy { it["pid"].long() }
    val rows = LinkedHashMap<Int, ListeningPort>()
    for (entry in reply?.get("ports").arr().orEmpty()) {
        val p = entry.obj() ?: continue
        if (p["protocol"].str() != "tcp") continue
        val port = p["port"].int()?.takeIf { it in 1..65535 } ?: continue
        val address = p["address"].str().orEmpty()
        val program = processes[p["pid"].long()]?.let { proc ->
            proc["name"].str()?.let { programName(it, proc["argv0"].str(), proc["invoked_path"].str(), proc["script"].str()) }
        }
        val known = rows[port]
        rows[port] = if (known == null) {
            ListeningPort(port, listOf(address), program)
        } else {
            known.copy(addresses = (known.addresses + address).distinct(), program = known.program ?: program)
        }
    }
    val status = reply?.get("status").str()
    return PortsReply(
        rows.values.sortedBy { it.port },
        complete = status == "ok" && reply?.get("truncated").bool() != true,
        supported = status != "unsupported",
    )
}

/** Several terminals' ports as one list, each port once, the first terminal's program named first. */
internal fun merge(replies: List<PortsReply>): PortsReply {
    val rows = LinkedHashMap<Int, ListeningPort>()
    for (port in replies.flatMap { it.ports }) {
        val known = rows[port.port]
        rows[port.port] = known?.copy(addresses = (known.addresses + port.addresses).distinct(), program = known.program ?: port.program) ?: port
    }
    return PortsReply(
        rows.values.sortedBy { it.port },
        complete = replies.all { it.complete },
        supported = replies.isEmpty() || replies.any { it.supported },
    )
}

/** A tunnel's label, which says whose it is and where it leads, for anyone listing blocks. */
internal fun tunnelLabel(device: String, remote: String) = "Compy on $device: $remote".take(128)

/** How a forward is doing. */
sealed interface ForwardState {
    data object Starting : ForwardState
    data object Open : ForwardState
    data class Reconnecting(val reason: String) : ForwardState
}

/** One forward as screens see it. */
data class ForwardInfo(
    val id: String,
    val sessionId: String,
    val target: ForwardTarget,
    val localPort: Int,
    val state: ForwardState,
    val connections: Int,
) {
    val localAddress: String get() = "127.0.0.1:$localPort"
    /** The remote side as a person would write it, such as localhost:3000. */
    val remoteAddress: String get() = if (':' in target.dialHost) "[${target.dialHost}]:${target.port}" else "${target.dialHost}:${target.port}"
}

/**
 * The port forwards to one server: each listens on 127.0.0.1 on this phone and carries every
 * connection made to it through a Rex tunnel to a host and port that the pane's machine reaches,
 * like `ssh -L`. They belong to the server connection, not to a screen, so they keep working while
 * the browser is in front.
 *
 * The tunnels are owned by a connection of their own, opened with [ServerConnection.openSide],
 * not by the main one. A tunnel stops carrying anything as soon as its owner's connection drops,
 * and the main connection is dropped on purpose 20 seconds after Compy leaves the screen, which
 * is exactly when someone is looking at the forwarded page in a browser. It also has to stay at
 * an older API revision, and listing a terminal's ports needs a newer one.
 */
class PortForwards internal constructor(
    private val connection: ServerConnection,
    private val scope: CoroutineScope,
) {
    private val _forwards = MutableStateFlow<List<ForwardInfo>>(emptyList())
    val forwards: StateFlow<List<ForwardInfo>> = _forwards.asStateFlow()

    private val all = LinkedHashMap<String, Forward>()
    private val lock = Mutex()

    @Volatile private var side: SideControl? = null
    private var reconnectJob: Job? = null
    private var watchJob: Job? = null
    private val wake = Channel<Unit>(Channel.CONFLATED)

    /**
     * Each carried connection blocks a thread on reading its socket, and an idle browser keeps
     * its connections for minutes, so they don't take turns with the app's other file and network work.
     */
    private val blocking = Dispatchers.IO.limitedParallelism(MAX_CONNECTIONS * 4)

    /** Data streams ride their own client: a browser opens six connections at once, more than OkHttp allows one host by default. */
    @Volatile private var dataHttp: OkHttpClient? = null

    private inner class Forward(val id: String, val sessionId: String, val target: ForwardTarget, val listener: ServerSocket) {
        @Volatile var blockId: String? = null
        @Volatile var state: ForwardState = ForwardState.Starting
        @Volatile var stopped = false
        val connections = AtomicInteger()
        val streams = ConcurrentHashMap.newKeySet<TunnelStream>()
        var acceptJob: Job? = null

        fun info() = ForwardInfo(id, sessionId, target, listener.localPort, state, connections.get())

        /** Ends every connection and stops listening. The tunnel block is closed separately. */
        fun shut() {
            stopped = true
            runCatching { listener.close() }
            acceptJob?.cancel()
            streams.forEach { it.cancel() }
        }
    }

    private fun publish() {
        _forwards.value = synchronized(all) { all.values.map { it.info() } }
    }

    private fun key(sessionId: String, target: ForwardTarget) = "$sessionId|${target.dialHost}|${target.port}"

    /** The forward already carrying [target] from [sessionId]'s machine, if there is one. */
    fun find(sessionId: String, target: ForwardTarget): ForwardInfo? =
        synchronized(all) { all[key(sessionId, target)] }?.info()

    /**
     * Starts forwarding [target] from the machine of [sessionId], or returns the forward already
     * doing it. Returns once the tunnel is ready. Throws a [RexError] meant for people.
     */
    suspend fun open(sessionId: String, target: ForwardTarget): ForwardInfo {
        val id = key(sessionId, target)
        lock.withLock {
            synchronized(all) { all[id] }?.let { return it.info() }
            val listener = withContext(blocking) { listen(target.port) }
            val forward = Forward(id, sessionId, target, listener)
            synchronized(all) { all[id] = forward }
            publish()
            try {
                establish(side(), forward)
            } catch (e: Exception) {
                synchronized(all) { all.remove(id) }
                forward.shut()
                publish()
                closeSideIfIdle()
                if (e is CancellationException) throw e
                throw RexError((e as? RexError)?.code ?: "failed", "Couldn't forward port ${target.port}: ${e.message ?: "the server didn't answer"}", 0)
            }
            forward.acceptJob = scope.launch(blocking) { accept(forward) }
            watch()
            publish()
            return forward.info()
        }
    }

    /** Stops a forward and closes its tunnel. The program it led to keeps running. */
    fun stop(id: String) {
        val forward = synchronized(all) { all.remove(id) } ?: return
        forward.shut()
        publish()
        scope.launch {
            lock.withLock {
                val s = side
                val block = forward.blockId
                if (s != null && block != null) {
                    runCatching {
                        s.call("block.close", buildJsonObject {
                            put("session_id", forward.sessionId)
                            put("block_id", block)
                        })
                    }
                }
                closeSideIfIdle()
            }
        }
    }

    /** Stops every forward, as when the server is removed. */
    fun stopAll() {
        watchJob?.cancel()
        synchronized(all) { all.keys.toList() }.forEach(::stop)
    }

    /**
     * The ports that programs in the terminals [blockIds] listen on, now and each time that
     * changes, for as long as it's collected. Fails with a [RexError] meant for people.
     */
    fun listeningPorts(sessionId: String, blockIds: List<String>): Flow<PortsReply> = channelFlow {
        val replies = ConcurrentHashMap<String, PortsReply>()
        val changed = Channel<Unit>(Channel.CONFLATED)
        val s = connection.openSide(PORTS_REVISION, onEvent = { type, payload ->
            val event = payload?.get("event").obj()
            val fields = event?.get("payload").obj()
            val block = fields?.get("block_id").str()
            if (type == "session_event" && event?.get("type").str() == "block_event" &&
                fields?.get("name").str() == "ports_changed" && block != null && block in blockIds
            ) {
                // The event carries the same reply the method gives.
                replies[block] = parsePorts(fields?.get("payload").obj())
                changed.trySend(Unit)
            }
        }, onClosed = { reason -> changed.close(RexError("disconnected", reason, 0)) })
        try {
            for (block in blockIds) {
                // A pane that isn't a terminal, or has closed, has no ports to give.
                runCatching { s.blockCall(sessionId, block, "com.superlogical.terminal.ports") }
                    .onSuccess { replies.putIfAbsent(block, parsePorts(it)) }
            }
            while (true) {
                send(merge(blockIds.mapNotNull { replies[it] }))
                changed.receive()
            }
        } finally {
            s.close()
        }
    }

    private fun listen(port: Int): ServerSocket {
        // Loopback only: anything else on the network, or on a café's Wi-Fi, must not reach the pane's machine.
        val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        for (candidate in localPortCandidates(port)) {
            val socket = ServerSocket()
            try {
                socket.reuseAddress = true
                socket.bind(InetSocketAddress(loopback, candidate), BACKLOG)
                return socket
            } catch (_: IOException) {
                runCatching { socket.close() }
            }
        }
        throw RexError("busy", "Couldn't listen for it on this phone", 0)
    }

    private suspend fun accept(forward: Forward) {
        while (scope.isActive && !forward.stopped) {
            val client = try {
                forward.listener.accept()
            } catch (_: IOException) {
                break
            }
            if (forward.connections.get() >= MAX_CONNECTIONS) {
                runCatching { client.close() }
                continue
            }
            runCatching { client.tcpNoDelay = true }
            forward.connections.incrementAndGet()
            publish()
            scope.launch(blocking) {
                try {
                    carry(forward, client)
                } finally {
                    runCatching { client.close() }
                    forward.connections.decrementAndGet()
                    publish()
                }
            }
        }
    }

    /** Carries one local connection through its own data stream, once the tunnel is there. */
    private suspend fun carry(forward: Forward, client: Socket) {
        // A connection that arrives while the tunnel is being made again waits for it, briefly.
        val ready = withTimeoutOrNull(READY_TIMEOUT_MS) {
            _forwards.first { list -> forward.stopped || list.any { it.id == forward.id && it.state == ForwardState.Open } }
            if (forward.stopped) null else side
        } ?: return
        val block = forward.blockId ?: return
        val ticket = try {
            ready.call("data.connect", buildJsonObject {
                put("session_id", forward.sessionId)
                put("block_id", block)
                // Found by trying: a dial tunnel opens a connection for any stream named conn:<id>.
                put("data_ref_id", "conn:${UUID.randomUUID()}")
                put("subprotocol", TunnelStream.SUBPROTOCOL)
            }).obj()?.get("ticket").str()
        } catch (e: RexError) {
            null
        } ?: return
        val stream = TunnelStream(dataClient(ready), ready.baseUrl, ticket, client)
        forward.streams += stream
        try {
            if (forward.stopped) stream.cancel() else stream.run()
        } finally {
            forward.streams -= stream
        }
    }

    private fun dataClient(s: SideControl): OkHttpClient = dataHttp ?: synchronized(this) {
        dataHttp ?: s.http.newBuilder()
            .dispatcher(Dispatcher().apply {
                maxRequests = MAX_CONNECTIONS * 4
                maxRequestsPerHost = MAX_CONNECTIONS * 4
            })
            // A page left loading in the background stops reading for as long as it likes, and
            // a ping unanswered meanwhile would drop the stream. The tunnel's own connection notices a dead server.
            .pingInterval(0, TimeUnit.MILLISECONDS)
            .build()
            .also { dataHttp = it }
    }

    /**
     * Makes the tunnel for [forward], or takes back the one it had. A tunnel this phone left
     * behind, when Compy was stopped before it could close it, is taken over rather than
     * joined by another. Its label names this phone and the target, and it has no owner.
     */
    private suspend fun establish(s: SideControl, forward: Forward) {
        s.attach(forward.sessionId)
        val label = tunnelLabel(Build.MODEL ?: "Android", forward.info().remoteAddress)
        val old = forward.blockId ?: runCatching {
            s.call("session.list_blocks", buildJsonObject { put("session_id", forward.sessionId) }).obj()
        }.getOrNull()?.get("blocks").arr()?.mapNotNull { it.obj() }?.firstOrNull {
            it["flavor"].str() == TUNNEL_FLAVOR && it["label"].str() == label && it["owner"].str() == null
        }?.get("block_id").str()
        if (old != null && take(s, forward.sessionId, old)) {
            forward.blockId = old
            forward.state = ForwardState.Open
            return
        }
        val created = s.call("session.new_block", buildJsonObject {
            put("session_id", forward.sessionId)
            put("flavor", TUNNEL_FLAVOR)
            put("label", label)
            put("options", buildJsonObject {
                put("host", forward.target.dialHost)
                put("port", forward.target.port)
                put("client_address", forward.info().localAddress)
            })
        }).obj()
        forward.blockId = created?.get("block_id").str() ?: throw RexError("internal", "the server made no tunnel", 0)
        forward.state = ForwardState.Open
    }

    /** Becomes the owner of a tunnel. False when it's gone, such as after the server restarted. */
    private suspend fun take(s: SideControl, sessionId: String, blockId: String): Boolean = try {
        s.call("session.own_block", buildJsonObject {
            put("session_id", sessionId)
            put("block_ids", buildJsonArray { add(JsonPrimitive(blockId)) })
            put("mode", "take")
        })
        true
    } catch (e: RexError) {
        // Anything else, such as a dropped connection, is worth another try later.
        if (e.code != "bad_request" && e.code != "not_found") throw e
        false
    }

    /** The connection that owns the tunnels, opened when the first forward needs it. */
    private suspend fun side(): SideControl {
        side?.let { return it }
        val holder = arrayOfNulls<SideControl>(1)
        val opened = connection.openSide(
            PORTS_REVISION,
            onEvent = ::onSideEvent,
            onClosed = { reason -> holder[0]?.let { onSideClosed(it, reason) } },
        )
        holder[0] = opened
        side = opened
        return opened
    }

    private fun closeSideIfIdle() {
        if (synchronized(all) { all.isEmpty() }) {
            side?.close()
            side = null
            reconnectJob?.cancel()
        }
    }

    private fun onSideEvent(type: String, payload: JsonObject?) {
        when (type) {
            "session_event" -> {
                val event = payload?.get("event").obj() ?: return
                if (event["type"].str() != "block_closed") return
                val block = event["payload"].obj()?.get("block_id").str() ?: return
                // Closed from elsewhere, such as rex forward close or another app: this forward is over.
                val gone = synchronized(all) { all.values.filter { it.blockId == block } }
                gone.forEach { forget(it) }
            }
            "session_destroyed" -> {
                val session = payload?.get("session_id").str() ?: return
                synchronized(all) { all.values.filter { it.sessionId == session } }.forEach { forget(it) }
            }
        }
    }

    /** Drops a forward whose tunnel the server already ended. */
    private fun forget(forward: Forward) {
        synchronized(all) { all.remove(forward.id) }
        forward.shut()
        publish()
        scope.launch { lock.withLock { closeSideIfIdle() } }
    }

    private fun onSideClosed(from: SideControl, reason: String) {
        if (side !== from) return
        side = null
        val live = synchronized(all) { all.values.toList() }
        live.forEach {
            it.state = ForwardState.Reconnecting(reason)
            // The server resets them anyway once their tunnel loses its owner.
            it.streams.forEach(TunnelStream::cancel)
        }
        publish()
        if (live.isNotEmpty()) reconnect()
    }

    /** Makes the tunnels again on a new connection, keeping each forward's local port as it was. */
    private fun reconnect() {
        if (reconnectJob?.isActive == true) return
        reconnectJob = scope.launch {
            var retries = 0
            while (isActive) {
                val done = lock.withLock {
                    val live = synchronized(all) { all.values.toList() }
                    if (live.isEmpty()) return@withLock true
                    try {
                        val s = side()
                        for (forward in live) {
                            try {
                                establish(s, forward)
                            } catch (e: RexError) {
                                // The session is gone, so is what the forward led to.
                                if (e.code != "not_found" && e.code != "bad_request") throw e
                                synchronized(all) { all.remove(forward.id) }
                                forward.shut()
                            }
                        }
                        publish()
                        true
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        side?.close()
                        side = null
                        live.forEach { it.state = ForwardState.Reconnecting(e.message ?: "Can't reach this server") }
                        publish()
                        false
                    }
                }
                if (done) break
                val wait = minOf(MAX_RETRY_MS, 1_000L shl minOf(retries++, 4))
                withTimeoutOrNull(wait) { wake.receive() }
            }
            closeSideIfIdle()
        }
    }

    /** Tries again at once when the main connection comes back, which is what a returning network looks like here. */
    private fun watch() {
        if (watchJob?.isActive == true) return
        watchJob = scope.launch {
            connection.state.collect { if (it == ConnectionState.Connected) wake.trySend(Unit) }
        }
    }

    companion object {
        /** Listing a terminal's ports came in revision 15. Tunnels work from 11. */
        private const val PORTS_REVISION = 15
        private const val TUNNEL_FLAVOR = "com.superlogical.tunnel.dial"
        /** Per forward. A browser opens six; a page full of parts a few more. */
        private const val MAX_CONNECTIONS = 64
        private const val BACKLOG = 32
        private const val READY_TIMEOUT_MS = 20_000L
        private const val MAX_RETRY_MS = 15_000L
    }
}

/**
 * One TCP connection carried over a `rex.data.bytes.v1` stream. After the handshake every binary
 * message is bytes of the connection, both ways, and an empty one means that side finished
 * sending, which is TCP's half-close. Each direction ends on its own; the server closes the stream
 * once both have.
 */
internal class TunnelStream(http: OkHttpClient, baseUrl: String, private val ticket: String, private val socket: Socket) {
    private val welcome = CompletableDeferred<Boolean>()
    private val done = CompletableDeferred<Unit>()
    private val request = Request.Builder().url("$baseUrl/api/data").header("Sec-WebSocket-Protocol", SUBPROTOCOL).build()
    private val ws: WebSocket = http.newWebSocket(request, Listener())

    private inner class Listener : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            val hello = runCatching { helloMessage(ticket) }.getOrNull()
            if (hello == null) {
                webSocket.cancel()
                finish()
                return
            }
            webSocket.send(hello)
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            if (!welcome.isCompleted) {
                val ok = bytes.size > 0 && bytes[0] == WELCOME
                welcome.complete(ok)
                if (!ok) webSocket.cancel()
                return
            }
            if (bytes.size == 0) {
                // The far side finished sending: pass the half-close on, and keep reading from here.
                runCatching { socket.shutdownOutput() }
                return
            }
            // Writing here, on the stream's own reader thread, is what keeps a slow reader on this
            // phone from piling data up: the stream isn't read again until the bytes are taken.
            try {
                socket.getOutputStream().write(bytes.toByteArray())
            } catch (_: IOException) {
                webSocket.cancel()
                finish()
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            finish()
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = finish()

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = finish()
    }

    private fun finish() {
        welcome.complete(false)
        done.complete(Unit)
        // Closing is what ends a read blocked on the socket, and tells the browser.
        runCatching { socket.close() }
    }

    /** Relays until both sides are done or either one breaks. Call it on a thread that may block. */
    suspend fun run() {
        val accepted = withTimeoutOrNull(HANDSHAKE_TIMEOUT_MS) { welcome.await() } == true
        if (!accepted) {
            cancel()
            return
        }
        pump()
        done.await()
    }

    /** Sends what the local side writes, a chunk at a time, never more than the send queue allows. */
    private suspend fun pump() {
        val input = socket.getInputStream()
        val buffer = ByteArray(CHUNK_BYTES)
        while (!done.isCompleted) {
            val n = try {
                input.read(buffer)
            } catch (_: IOException) {
                // Reset or closed: the stream is no use any more.
                if (!done.isCompleted) cancel()
                return
            }
            if (n < 0) {
                ws.send(ByteString.EMPTY)
                return
            }
            if (n == 0) continue
            // OkHttp drops a stream whose send queue passes 16 MiB, so wait for the far side to catch up.
            while (ws.queueSize() > QUEUE_LIMIT && !done.isCompleted) delay(10)
            if (done.isCompleted || !ws.send(buffer.toByteString(0, n))) return
        }
    }

    fun cancel() {
        ws.cancel()
        finish()
    }

    companion object {
        const val SUBPROTOCOL = "rex.data.bytes.v1"
        private const val HELLO: Byte = 0x01
        private const val WELCOME: Byte = 0x81.toByte()
        private const val CHUNK_BYTES = 64 * 1024
        private const val QUEUE_LIMIT = 1L shl 20
        private const val HANDSHAKE_TIMEOUT_MS = 15_000L

        /** The first message on a data stream: 0x01 and the 16 bytes of the ticket. */
        internal fun helloMessage(ticket: String): ByteString {
            val bytes = Base64.getUrlDecoder().decode(ticket.trimEnd('='))
            require(bytes.size == 16) { "A ticket is 16 bytes" }
            return (byteArrayOf(HELLO) + bytes).toByteString()
        }
    }
}
