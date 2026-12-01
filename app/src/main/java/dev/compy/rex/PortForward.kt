package dev.compy.rex

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom

/**
 * Somewhere a forward leads: a port on the pane's host, or on a machine that host can reach.
 * [scheme] and [suffix] are those of the link it was read from, to open the same page through
 * the forward. These are Renux's rules, so the two apps take and refuse the same text.
 */
data class ForwardTarget(val host: String = "localhost", val port: Int, val scheme: String = "http", val suffix: String = "") {
    /** Whether this is the host's own loopback, which a link printed there means when it says localhost. */
    val loopback: Boolean get() = host.equals("localhost", ignoreCase = true) || host == "127.0.0.1" || host == "[::1]" || host == "0.0.0.0"

    /** The name the host connects to. A server listening on every address is reached through its loopback. */
    val dialHost: String
        get() = when (host) {
            "0.0.0.0" -> "localhost"
            "[::]" -> "::1"
            else -> host.removeSurrounding("[", "]")
        }

    /** The same page, through a forward listening on [localPort] of this phone. */
    fun rewrite(localPort: Int): String = "$scheme://127.0.0.1:$localPort$suffix"

    /** How the target reads in a list: `localhost:3000`. */
    val label: String get() = "$host:$port"

    companion object {
        /** Reads a port, `host:port`, `[IPv6]:port`, or an http(s) link with a port. Null for anything else. */
        fun parse(text: String): ForwardTarget? {
            if (text.isEmpty() || text.length > 8192 || text.any { it.code <= 32 || it.code == 127 || it == '\\' }) return null
            var scheme = "http"
            var suffix = ""
            var authority = text
            val schemeEnd = text.indexOf("://")
            if (schemeEnd >= 0) {
                scheme = text.substring(0, schemeEnd)
                if (!scheme.equals("http", true) && !scheme.equals("https", true)) return null
                authority = text.substring(schemeEnd + 3)
                val end = authority.indexOfFirst { it == '/' || it == '?' || it == '#' }.let { if (it < 0) authority.length else it }
                suffix = authority.substring(end)
                authority = authority.substring(0, end)
            }
            val colon = authority.lastIndexOf(':')
            if (colon < 0 && schemeEnd >= 0) return null
            val host = if (colon >= 0) authority.substring(0, colon) else "localhost"
            val digits = if (colon >= 0) authority.substring(colon + 1) else authority
            if (digits.isEmpty() || digits.length > 5 || digits.any { it !in '0'..'9' }) return null
            val port = digits.toInt()
            if (port !in 1..65535 || host.isEmpty() || host.length > 255) return null
            val ipv6 = host.first() == '[' && host.last() == ']'
            val name = if (ipv6) host.substring(1, host.length - 1) else host
            if (name.isEmpty()) return null
            if (name.any { c -> !(c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '.' || c == '-' || c == '_' || (ipv6 && c == ':')) }) return null
            return ForwardTarget(host, port, scheme, suffix)
        }

        /** A link a remote pane printed to its own machine, which only a forward can open from here. */
        fun ofRemoteLink(url: String): ForwardTarget? = if ("://" in url) parse(url)?.takeIf { it.loopback } else null
    }
}

/** A port a program in a terminal listens on. */
data class ListeningPort(val address: String, val port: Int, val program: String) {
    /** Where to forward to reach it: a server on every address is reached through loopback. */
    val target: ForwardTarget
        get() = ForwardTarget(
            when {
                address == "0.0.0.0" -> "127.0.0.1"
                address == "::" -> "[::1]"
                ':' in address -> "[$address]"
                else -> address
            },
            port,
        )
}

/** What a terminal's programs listen on, and whether the list may be missing some. */
data class ListeningPorts(val ports: List<ListeningPort>, val note: String?)

internal fun parsePorts(e: JsonElement?): ListeningPorts {
    val o = e.obj()
    val processes = o?.get("processes").arr().orEmpty().mapNotNull { it.obj() }
    val ports = o?.get("ports").arr().orEmpty().mapNotNull { item ->
        val p = item.obj() ?: return@mapNotNull null
        // The docs say to skip a protocol we don't know.
        if (p["protocol"].str() != "tcp") return@mapNotNull null
        val pid = p["pid"].long()
        val process = processes.firstOrNull { pid != null && it["pid"].long() == pid }
        val program = process?.let { it["script"].str() ?: it["argv0"].str() ?: it["name"].str() }.orEmpty()
        ListeningPort(p["address"].str() ?: return@mapNotNull null, p["port"].int() ?: return@mapNotNull null, program)
    }
    val note = when {
        o?.get("truncated").bool() == true -> "The list is cut short. Type a port that is missing."
        o?.get("status").str() == "unsupported" -> "This host can't list ports. Type one above."
        o?.get("status").str() == "partial" -> "Some programs couldn't be looked at, so a port may be missing."
        else -> null
    }
    return ListeningPorts(ports, note)
}

/**
 * One forward: a port on this phone, on its loopback only, whose connections come out at
 * [target] on the host's side. What a browser here sends to `127.0.0.1:localPort` reaches the
 * development server there.
 *
 * On the server a forward is a tunnel block (`com.superlogical.tunnel.dial`), made on a control
 * connection of its own, because the block relays only for the client that owns it and loses
 * its owner when that client's connection drops. The app's main connection is dropped whenever
 * the app is left for a while, which is exactly when a browser is in front. For each connection
 * accepted here the owner asks for a ticket with `data.connect`, naming a stream of its own
 * (`conn:` and 26 random letters), and opens a `rex.data.bytes.v1` socket with it: bytes each
 * way as binary messages, an empty one for "no more from this side".
 */
class PortForward internal constructor(
    val target: ForwardTarget,
    private val sessionId: String,
    private val http: OkHttpClient,
    private val baseUrl: String,
    private val clientVersion: String,
    private val scope: CoroutineScope,
) {
    private val listener = ServerSocket(0, 50, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))

    /** The port on this phone that leads to [target]. */
    val localPort: Int = listener.localPort

    private val lock = Mutex()
    private var control: RexControl? = null
    private var blockId: String? = null
    @Volatile private var closed = false
    private var acceptJob: Job? = null
    private val open = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<ByteRelay, Boolean>())

    /** Makes the tunnel on the server, so a target Rex refuses fails here and not at the first connection, then starts accepting. */
    internal suspend fun start() {
        lock.withLock { tunnel() }
        acceptJob = scope.launch(Dispatchers.IO) {
            while (!closed) {
                val socket = try {
                    listener.accept()
                } catch (_: Exception) {
                    break
                }
                launch { relay(socket) }
            }
        }
    }

    /** The control connection and block to relay through, made again if the connection was lost. */
    private suspend fun tunnel(): Pair<RexControl, String> {
        control?.let { c -> blockId?.let { return c to it } }
        val c = RexControl(http, baseUrl, "Compy port forward", clientVersion, onEvent = { _, _ -> }, onClosed = { _, _ -> onControlClosed() })
        try {
            c.open(null)
            c.call("session.attach", buildJsonObject { put("session_id", sessionId) })
            val made = c.call(
                "session.new_block",
                buildJsonObject {
                    put("session_id", sessionId)
                    put("flavor", "com.superlogical.tunnel.dial")
                    put("label", "Compy ${target.label}")
                    put("options", buildJsonObject {
                        put("host", target.dialHost)
                        put("port", target.port)
                        put("client_address", "127.0.0.1:$localPort")
                    })
                },
            ).obj()
            val id = made?.get("block_id").str() ?: throw RexError("internal", "The server made no tunnel", 0)
            control = c
            blockId = id
            return c to id
        } catch (e: Exception) {
            c.close()
            throw e
        }
    }

    private fun onControlClosed() {
        // The server drops a tunnel's owner with its connection, so the next connection here
        // starts over with a new one.
        control = null
        blockId = null
    }

    private suspend fun ticket(): String = lock.withLock {
        repeat(2) { attempt ->
            val (c, block) = tunnel()
            try {
                val reply = c.call(
                    "data.connect",
                    buildJsonObject {
                        put("session_id", sessionId)
                        put("block_id", block)
                        put("data_ref_id", "conn:" + randomRef())
                        put("subprotocol", UploadStream.SUBPROTOCOL)
                    },
                ).obj()
                return@withLock reply?.get("ticket").str() ?: throw RexError("internal", "The server sent no ticket", 0)
            } catch (e: RexError) {
                if (attempt == 1 || e.code != "disconnected") throw e
                onControlClosed()
            }
        }
        throw RexError("disconnected", "Not connected", 0)
    }

    private suspend fun relay(socket: Socket) {
        val relay = try {
            ByteRelay(http, baseUrl, ticket(), socket)
        } catch (e: CancellationException) {
            runCatching { socket.close() }
            throw e
        } catch (_: Exception) {
            runCatching { socket.close() }
            return
        }
        open += relay
        try {
            relay.run()
        } finally {
            open -= relay
        }
    }

    /** Stops listening, drops the connections passing through, and takes the tunnel off the server. */
    internal suspend fun close() {
        closed = true
        runCatching { listener.close() }
        acceptJob?.cancel()
        open.toList().forEach { it.cancel() }
        // Seen through even when whoever asked is being cancelled, or the tunnel would be left
        // on the server with nobody to close it.
        withContext(NonCancellable) { removeTunnel() }
    }

    private suspend fun removeTunnel() {
        lock.withLock {
            val c = control
            val block = blockId
            control = null
            blockId = null
            if (c != null) {
                if (block != null) {
                    runCatching {
                        c.call("block.close", buildJsonObject {
                            put("session_id", sessionId)
                            put("block_id", block)
                        }, timeoutMs = 5_000)
                    }
                }
                c.close()
            }
        }
    }

    private companion object {
        val random = SecureRandom()
        const val BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

        /** Sixteen random bytes as 26 letters and digits, the form the Rex CLI names its streams in. */
        fun randomRef(): String {
            val bytes = ByteArray(16).also { random.nextBytes(it) }
            val out = StringBuilder(26)
            var buffer = 0
            var bits = 0
            for (b in bytes) {
                buffer = (buffer shl 8) or (b.toInt() and 0xFF)
                bits += 8
                while (bits >= 5) {
                    out.append(BASE32[(buffer shr (bits - 5)) and 31])
                    bits -= 5
                }
            }
            if (bits > 0) out.append(BASE32[(buffer shl (5 - bits)) and 31])
            return out.toString()
        }
    }
}

/**
 * One connection through a forward: what the socket here sends goes to the server as binary
 * messages, and what comes back is written to the socket. Each side says it has no more to send
 * with an empty message, so a request can end while its answer is still on the way.
 */
internal class ByteRelay(http: OkHttpClient, baseUrl: String, ticket: String, private val socket: Socket) {
    private val done = CompletableDeferred<Unit>()
    private val welcomed = CompletableDeferred<Boolean>()
    private val web: WebSocket
    @Volatile private var hereDone = false
    @Volatile private var thereDone = false

    init {
        val request = Request.Builder()
            .url("$baseUrl/api/data")
            .header("Sec-WebSocket-Protocol", UploadStream.SUBPROTOCOL)
            .build()
        web = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val hello = dataHello(ticket)
                if (hello == null) finish() else webSocket.send(hello.toByteString())
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (!welcomed.isCompleted) {
                    if (isDataWelcome(bytes)) welcomed.complete(true) else finish()
                    return
                }
                try {
                    if (bytes.size == 0) {
                        // The far side has sent all it will. The socket here can still send.
                        thereDone = true
                        socket.shutdownOutput()
                        closeIfBothDone()
                    } else {
                        bytes.write(socket.getOutputStream())
                    }
                } catch (_: Exception) {
                    finish()
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) = finish()

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                finish()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = finish()

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = finish()
        })
    }

    private fun closeIfBothDone() {
        if (hereDone && thereDone) web.close(1000, null)
    }

    private fun finish() {
        welcomed.complete(false)
        runCatching { socket.close() }
        web.cancel()
        done.complete(Unit)
    }

    fun cancel() = finish()

    /** Carries the connection until either end closes it. */
    suspend fun run() = withContext(Dispatchers.IO) {
        try {
            if (!welcomed.await()) return@withContext
            val input = socket.getInputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val n = try {
                    input.read(buffer)
                } catch (_: Exception) {
                    -1
                }
                if (n < 0) break
                if (n == 0) continue
                // Not faster than it leaves, or an upload would pile up in memory.
                while (web.queueSize() > MAX_QUEUED) delay(5)
                if (!web.send(buffer.toByteString(0, n))) return@withContext
            }
            hereDone = true
            web.send(ByteString.EMPTY)
            closeIfBothDone()
            done.await()
        } finally {
            finish()
        }
    }

    private companion object {
        const val MAX_QUEUED = 1024 * 1024L
    }
}

/** The forwards open to one server. They last until closed, or until the app is. */
class PortForwards internal constructor(
    private val http: OkHttpClient,
    private val baseUrl: String,
    private val clientVersion: String,
    private val scope: CoroutineScope,
) {
    private val _open = MutableStateFlow<List<PortForward>>(emptyList())
    val open: StateFlow<List<PortForward>> = _open.asStateFlow()
    private val lock = Mutex()

    /**
     * A forward to [target], which is the one already open to the same host and port if there
     * is one. Throws [RexError] with a message meant for people when the server won't make it.
     */
    suspend fun open(sessionId: String, target: ForwardTarget): PortForward = lock.withLock {
        _open.value.firstOrNull { it.target.dialHost == target.dialHost && it.target.port == target.port }?.let { return@withLock it }
        val forward = withContext(Dispatchers.IO) { PortForward(target, sessionId, http, baseUrl, clientVersion, scope) }
        try {
            forward.start()
        } catch (e: CancellationException) {
            forward.close()
            throw e
        } catch (e: Exception) {
            forward.close()
            val code = (e as? RexError)?.code ?: "internal"
            throw RexError(
                code,
                when (code) {
                    "disconnected" -> "Can't reach this server"
                    // A Rex from before tunnels has no such kind of block to make.
                    "not_found", "method_not_found" -> "This host's Rex can't forward ports. Update Rex there and restart its server."
                    else -> "Couldn't forward to ${target.label}: ${e.message ?: "the server refused"}"
                },
                0,
            )
        }
        _open.update { it + forward }
        forward
    }

    /** Closes a forward. The job ends when the server has taken its tunnel away. */
    fun close(forward: PortForward): Job {
        _open.update { it - forward }
        return closer.launch { forward.close() }
    }

    fun closeAll() {
        val all = _open.value
        _open.value = emptyList()
        all.forEach { f -> closer.launch { f.close() } }
    }

    /** Cleaning up outlives [scope], which may be ending when it is asked for. */
    private val closer = CoroutineScope(SupervisorJob() + Dispatchers.IO)
}
