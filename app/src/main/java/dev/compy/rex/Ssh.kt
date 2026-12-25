package dev.compy.rex

import com.jcraft.jsch.ChannelDirectStreamLocal
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.Session
import com.jcraft.jsch.UserInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import org.bouncycastle.crypto.generators.Ed25519KeyPairGenerator
import org.bouncycastle.crypto.params.Ed25519KeyGenerationParameters
import org.bouncycastle.crypto.util.OpenSSHPrivateKeyUtil
import org.bouncycastle.crypto.util.OpenSSHPublicKeyUtil
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.net.SocketFactory

/**
 * A Rex server reached over SSH: `user@box`, `ssh://user@box:2222`, or with the server's socket
 * named, `ssh://user@box/run/user/1000/rex/server.sock`. These are Renux's forms, except that a
 * phone has no SSH config to find a user name in, so here the name is always given.
 */
data class SshAddress(val user: String, val host: String, val port: Int = 22, val socket: String? = null) {
    /** The address as it is saved and shown. */
    val url: String
        get() = buildString {
            append("ssh://").append(user).append('@')
            append(if (':' in host) "[$host]" else host)
            if (port != 22) append(':').append(port)
            socket?.let { append(it) }
        }

    /** What a host's key is remembered under: the name alone on the usual port, as OpenSSH writes it. */
    val knownAs: String get() = if (port == 22) host else "[$host]:$port"

    companion object {
        fun isSsh(url: String): Boolean = url.startsWith("ssh://")

        /** Whether text typed as a server's address means SSH: it says so, or names a user with no scheme. */
        fun looksLikeSsh(typed: String): Boolean = isSsh(typed) || ("://" !in typed && '@' in typed)

        fun parse(text: String): SshAddress? {
            val raw = when {
                isSsh(text) -> text.substring(6)
                '@' in text -> text
                else -> return null
            }
            val end = raw.indexOf('/').let { if (it < 0) raw.length else it }
            val destination = raw.substring(0, end)
            val at = destination.indexOf('@')
            if (at <= 0) return null
            val user = destination.substring(0, at)
            if (user.any { !(it.isAsciiLetterOrDigit() || it == '_' || it == '-' || it == '.') }) return null
            val hostPort = destination.substring(at + 1)
            if (hostPort.isEmpty() || hostPort[0] == '-') return null
            val host: String
            val portText: String
            if (hostPort[0] == '[') {
                val close = hostPort.indexOf(']')
                if (close < 0) return null
                host = hostPort.substring(1, close)
                if (host.isEmpty() || ':' !in host || host.any { !(it.isHex() || it == ':' || it == '.') }) return null
                val rest = hostPort.substring(close + 1)
                if (rest.isNotEmpty() && rest[0] != ':') return null
                portText = rest
            } else {
                val colon = hostPort.indexOf(':').let { if (it < 0) hostPort.length else it }
                host = hostPort.substring(0, colon)
                portText = hostPort.substring(colon)
                if (host.isEmpty() || host.any { !(it.isAsciiLetterOrDigit() || it == '-' || it == '_' || it == '.') }) return null
            }
            var port = 22
            if (portText.isNotEmpty()) {
                val digits = portText.substring(1)
                if (digits.isEmpty() || digits.length > 5 || digits.any { it !in '0'..'9' }) return null
                port = digits.toInt()
                if (port !in 1..65535) return null
            }
            val socket = if (end < raw.length) raw.substring(end) else null
            if (socket != null && !validSocket(socket)) return null
            return SshAddress(user, host, port, socket)
        }

        private fun validSocket(path: String): Boolean =
            path.length >= 2 && path[0] == '/' && path.none { it.code < 32 || it.code == 127 || it == ':' || it == '%' || it == '?' || it == '#' }

        private fun Char.isAsciiLetterOrDigit() = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'
        private fun Char.isHex() = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'
    }
}

/** The key a host proves itself with: its kind, such as `ssh-ed25519`, and the key in base64. */
data class SshHostKey(val type: String, val key: String) {
    /** What people compare to be sure of a host: `SHA256:` and the key's hash, as `ssh-keygen -lf` prints it. */
    val fingerprint: String
        get() = "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(Base64.getDecoder().decode(key)))

    /** The key as one saved line. */
    val saved: String get() = "$type $key"

    companion object {
        fun ofSaved(line: String?): SshHostKey? = line?.split(' ')?.takeIf { it.size == 2 }?.let { SshHostKey(it[0], it[1]) }

        internal fun ofBlob(blob: ByteArray): SshHostKey? {
            // The blob begins with its own kind: a length, then that many letters.
            if (blob.size < 4) return null
            val n = ((blob[0].toInt() and 255) shl 24) or ((blob[1].toInt() and 255) shl 16) or ((blob[2].toInt() and 255) shl 8) or (blob[3].toInt() and 255)
            if (n <= 0 || n > 64 || blob.size < 4 + n) return null
            return SshHostKey(String(blob, 4, n, Charsets.US_ASCII), Base64.getEncoder().encodeToString(blob))
        }
    }
}

/** Compy's own key: the private half, kept on the phone, and the line that goes into `authorized_keys` on a host. */
class SshKeyPair(val privateKey: ByteArray, val publicLine: String) {
    companion object {
        /** Makes a new Ed25519 key. [comment] ends its public line, to tell it from other keys on the host. */
        fun generate(comment: String): SshKeyPair {
            // The SSH library reads an Ed25519 key but can't write one, so the key is made and
            // written in OpenSSH's own format here, which is the form the library then reads.
            val pair = Ed25519KeyPairGenerator().apply { init(Ed25519KeyGenerationParameters(SecureRandom())) }.generateKeyPair()
            val encoder = Base64.getEncoder()
            val body = encoder.encodeToString(OpenSSHPrivateKeyUtil.encodePrivateKey(pair.private)).chunked(70).joinToString("\n")
            val private = "-----BEGIN OPENSSH PRIVATE KEY-----\n$body\n-----END OPENSSH PRIVATE KEY-----\n"
            val public = "ssh-ed25519 " + encoder.encodeToString(OpenSSHPublicKeyUtil.encodePublicKey(pair.public)) + " " + comment
            return SshKeyPair(private.toByteArray(Charsets.US_ASCII), public)
        }
    }
}

/** Why an SSH host can't be reached, in words for the person. The message is shown as it is. */
open class SshProblem(message: String, cause: Throwable? = null) : IOException(message, cause)

/** The host showed a key Compy has not been told to trust, or a different one from last time. */
class SshUntrusted(val key: SshHostKey, val changed: Boolean) : SshProblem(
    if (changed) "This host's key has changed since it was trusted" else "This host's key isn't trusted yet",
)

internal object Ssh {
    @Volatile private var prepared = false

    /**
     * Has the library use its bundled Ed25519 and X25519 everywhere. Left alone it picks the
     * platform's on a new enough Java and the bundled ones otherwise, and Android reports itself
     * as old. Choosing here means a test on a computer runs the code a phone runs.
     */
    fun prepare() {
        if (prepared) return
        synchronized(this) {
            if (prepared) return
            JSch.setConfig("xdh", "com.jcraft.jsch.bc.XDH")
            JSch.setConfig("keypairgen.eddsa", "com.jcraft.jsch.bc.KeyPairGenEdDSA")
            JSch.setConfig("keypairgen_fromprivate.eddsa", "com.jcraft.jsch.bc.KeyPairGenEdDSA")
            JSch.setConfig("ssh-ed25519", "com.jcraft.jsch.bc.SignatureEd25519")
            JSch.setConfig("ssh-ed448", "com.jcraft.jsch.bc.SignatureEd448")
            prepared = true
        }
    }

    /** The command that finds a host's Rex server, starting it if it isn't running: the one Renux and Rex's own CLI run. */
    const val FIND_SERVER = "sh -c 'if command -v rex >/dev/null 2>&1; then r=rex; else r=\"\$HOME/.local/bin/rex\"; fi; " +
        "case \"\${REX_AUTOSTART-}\" in \"\"|1|t|T|true|TRUE|True) exec \"\$r\" server start --json;; " +
        "*) exec \"\$r\" server status --json;; esac'"

    /** The socket's path from what `rex server start --json` printed. Null when it names none over a Unix socket. */
    fun socketOf(output: String): String? {
        val start = output.indexOf('{')
        if (start < 0) return null
        val endpoint = runCatching { Json.parseToJsonElement(output.substring(start)).obj()?.get("endpoint").str() }.getOrNull() ?: return null
        return endpoint.takeIf { it.startsWith("unix://") }?.removePrefix("unix://")?.takeIf { it.startsWith("/") }
    }
}

/**
 * One SSH connection to a host, carrying every connection Compy makes to the Rex server there.
 * Rex listens on a Unix socket in the account's own folder, with no password of its own, and SSH
 * is what lets only that account's key holder reach it. Each connection to the server is its own
 * channel inside the one SSH connection (`direct-streamlocal@openssh.com`, as `ssh -L` uses).
 *
 * Nothing listens on the phone: [socketFactory] hands the HTTP client sockets that are those
 * channels. A port on the phone's loopback would be simpler, and any other app could connect to
 * it and have a shell on the host.
 *
 * [identity] gives the key to sign in with, and [trusted] the key last accepted for this host.
 * A host showing a key that isn't the trusted one is not connected to; the key it showed is left
 * in [untrusted] for the person to compare and accept.
 */
class SshTunnel(
    val address: SshAddress,
    private val identity: () -> SshKeyPair,
    private val trusted: () -> SshHostKey?,
) {
    private var session: Session? = null
    private var socketPath: String? = address.socket
    private val lock = Any()

    private val _untrusted = MutableStateFlow<SshUntrusted?>(null)

    /** The key the host showed when it was refused, until it is trusted or the host shows the trusted one. */
    val untrusted: StateFlow<SshUntrusted?> = _untrusted.asStateFlow()

    val socketFactory: SocketFactory = object : SocketFactory() {
        override fun createSocket(): Socket = ChannelSocket()
        override fun createSocket(host: String?, port: Int): Socket = ChannelSocket().apply { connect(null, 0) }
        override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket = createSocket(host, port)
        override fun createSocket(host: InetAddress?, port: Int): Socket = ChannelSocket().apply { connect(null, 0) }
        override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket = createSocket(address, port)
    }

    /** The SSH connection, made if there is none, and the path of the Rex server's socket on the host. */
    private fun connected(): Pair<Session, String> = synchronized(lock) {
        val live = session?.takeIf { it.isConnected }
        val path = socketPath
        if (live != null && path != null) return live to path
        session?.let { runCatching { it.disconnect() } }
        session = null
        val made = open()
        try {
            val found = path ?: findSocket(made)
            session = made
            socketPath = found
            return made to found
        } catch (e: Exception) {
            runCatching { made.disconnect() }
            throw e
        }
    }

    private fun open(): Session {
        Ssh.prepare()
        var shown: SshHostKey? = null
        val known = trusted()
        val jsch = JSch()
        val key = try {
            identity()
        } catch (e: Exception) {
            throw SshProblem("Compy's SSH key couldn't be read", e)
        }
        try {
            jsch.addIdentity("compy", key.privateKey, null, null)
        } catch (e: JSchException) {
            throw SshProblem("Compy's SSH key couldn't be used", e)
        }
        jsch.hostKeyRepository = object : HostKeyRepository {
            override fun check(host: String?, blob: ByteArray): Int {
                val offered = SshHostKey.ofBlob(blob) ?: return HostKeyRepository.NOT_INCLUDED
                shown = offered
                return when {
                    known == null -> HostKeyRepository.NOT_INCLUDED
                    known == offered -> HostKeyRepository.OK
                    else -> HostKeyRepository.CHANGED
                }
            }

            // The key trusted for this host, so the host is asked for that kind first.
            override fun getHostKey(host: String?, type: String?): Array<HostKey> =
                known?.takeIf { type == null || type == it.type }?.let { arrayOf(HostKey(address.knownAs, Base64.getDecoder().decode(it.key))) } ?: emptyArray()

            override fun getHostKey(): Array<HostKey> = getHostKey(null, null)
            override fun add(hostkey: HostKey?, ui: UserInfo?) = Unit
            override fun remove(host: String?, type: String?) = Unit
            override fun remove(host: String?, type: String?, key: ByteArray?) = Unit
            override fun getKnownHostsRepositoryID(): String = "compy"
        }
        val s = jsch.getSession(address.user, address.host, address.port)
        // Never a question on the phone's behalf: an unknown key is refused, and only this key signs in.
        s.setConfig("StrictHostKeyChecking", "yes")
        s.setConfig("PreferredAuthentications", "publickey")
        s.setServerAliveInterval(ALIVE_MS)
        s.setServerAliveCountMax(3)
        try {
            s.connect(CONNECT_MS)
        } catch (e: JSchException) {
            runCatching { s.disconnect() }
            val offered = shown
            val text = e.message.orEmpty()
            throw when {
                offered != null && known != offered -> SshUntrusted(offered, changed = known != null).also { _untrusted.value = it }
                "Auth fail" in text || "Auth cancel" in text || "USERAUTH" in text ->
                    SshProblem("${address.host} didn't accept Compy's key for ${address.user}. Add the key to ~/.ssh/authorized_keys there.", e)
                e.cause is java.net.UnknownHostException -> SshProblem("There is no host called ${address.host}", e)
                e.cause is java.net.ConnectException || "timeout" in text.lowercase() || e.cause is java.net.SocketTimeoutException ->
                    SshProblem("Can't reach SSH on ${address.host}, port ${address.port}", e)
                else -> SshProblem("SSH to ${address.host} failed: ${text.ifEmpty { "no reason given" }}", e)
            }
        }
        _untrusted.value = null
        return s
    }

    /** Asks the host where its Rex server listens, which starts the server if it wasn't running. */
    private fun findSocket(s: Session): String {
        val channel = s.openChannel("exec") as ChannelExec
        try {
            channel.setCommand(Ssh.FIND_SERVER)
            channel.setInputStream(null)
            val errors = ByteArrayOutputStream()
            channel.setErrStream(errors)
            val out = channel.inputStream
            channel.connect(CONNECT_MS)
            val text = out.readBytes().toString(Charsets.UTF_8)
            Ssh.socketOf(text)?.let { return it }
            val why = errors.toString(Charsets.UTF_8).trim().lines().lastOrNull { it.isNotBlank() }
            throw SshProblem(
                when {
                    why != null && ("not found" in why || "No such file" in why) -> "Rex isn't installed on ${address.host}, or isn't on the PATH there"
                    why != null -> "Rex on ${address.host} said: ${why.take(200)}"
                    text.contains("endpoint") -> "Rex on ${address.host} isn't listening on a Unix socket, which is the only kind reached over SSH"
                    else -> "Rex on ${address.host} didn't say where its server is"
                },
            )
        } catch (e: JSchException) {
            throw SshProblem("Couldn't run Rex on ${address.host}: ${e.message}", e)
        } finally {
            runCatching { channel.disconnect() }
        }
    }

    /** Drops the SSH connection. The next connection to the server makes a new one. */
    fun close() = synchronized(lock) {
        session?.let { runCatching { it.disconnect() } }
        session = null
        // Found again next time: a server that was restarted may listen somewhere else.
        socketPath = address.socket
    }

    /**
     * A socket that is a channel to the Rex server's Unix socket on the host. Where it is told
     * to connect is ignored, as there is only the one place it can lead.
     */
    private inner class ChannelSocket : Socket() {
        private var channel: ChannelDirectStreamLocal? = null
        private var input: InputStream? = null
        private var output: OutputStream? = null
        @Volatile private var shut = false
        private var timeout = 0

        override fun connect(endpoint: SocketAddress?) = connect(endpoint, 0)

        override fun connect(endpoint: SocketAddress?, timeout: Int) {
            if (shut) throw IOException("Socket is closed")
            val (session, path) = try {
                connected()
            } catch (e: SshProblem) {
                throw e
            } catch (e: Exception) {
                throw SshProblem("SSH to ${address.host} failed: ${e.message}", e)
            }
            try {
                val made = session.openChannel("direct-streamlocal@openssh.com") as ChannelDirectStreamLocal
                made.socketPath = path
                input = made.inputStream
                output = made.outputStream
                made.connect(if (timeout > 0) timeout else CONNECT_MS)
                channel = made
            } catch (e: JSchException) {
                // A dead connection is found out here. The next try starts a new one.
                if (!session.isConnected) this@SshTunnel.close()
                // The host answered, and said no to this one channel: nothing at the path, or forwarding is off.
                val refused = session.isConnected && listOf("not opened", "administratively prohibited", "open failed").any { it in e.message.orEmpty() }
                throw SshProblem(
                    if (refused) "${address.host} wouldn't connect to Rex's socket at $path. Check that Rex is running there and that its SSH server allows forwarding to Unix sockets." else "SSH to ${address.host} failed: ${e.message}",
                    e,
                )
            }
        }

        override fun getInputStream(): InputStream = input ?: throw IOException("Socket is not connected")
        override fun getOutputStream(): OutputStream = output ?: throw IOException("Socket is not connected")

        override fun close() {
            shut = true
            channel?.let { runCatching { it.disconnect() } }
        }

        override fun isConnected(): Boolean = channel != null
        override fun isClosed(): Boolean = shut
        override fun isBound(): Boolean = channel != null
        override fun isInputShutdown(): Boolean = shut || channel?.isClosed == true
        override fun isOutputShutdown(): Boolean = shut || channel?.isClosed == true
        override fun shutdownInput() = Unit
        override fun shutdownOutput() = Unit
        override fun setSoTimeout(timeout: Int) {
            this.timeout = timeout
        }

        override fun getSoTimeout(): Int = timeout
        override fun setTcpNoDelay(on: Boolean) = Unit
        override fun getTcpNoDelay(): Boolean = true
        override fun setKeepAlive(on: Boolean) = Unit
        override fun getKeepAlive(): Boolean = true
        override fun getInetAddress(): InetAddress = InetAddress.getLoopbackAddress()
        override fun getLocalAddress(): InetAddress = InetAddress.getLoopbackAddress()
        override fun getPort(): Int = address.port
        override fun getLocalPort(): Int = 0
        override fun getRemoteSocketAddress(): SocketAddress = InetSocketAddress(InetAddress.getLoopbackAddress(), address.port)
        override fun getLocalSocketAddress(): SocketAddress = InetSocketAddress(InetAddress.getLoopbackAddress(), 0)
        override fun toString(): String = "SSH channel to ${address.host}"
    }

    companion object {
        private const val CONNECT_MS = 10_000
        private const val ALIVE_MS = 30_000

        /** The address the HTTP client is given for a server behind a tunnel. Only its sockets decide where it leads. */
        const val BASE_URL = "http://127.0.0.1"
    }
}
