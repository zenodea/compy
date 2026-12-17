package dev.compy.live

import dev.compy.rex.files.FetchFile
import dev.compy.rex.files.FetchSink
import dev.compy.rex.RexControl
import dev.compy.rex.RexError
import dev.compy.rex.SshAddress
import dev.compy.rex.SshHostKey
import dev.compy.rex.SshKeyPair
import dev.compy.rex.SshTunnel
import dev.compy.rex.files.fetchPath
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.nio.file.Files

/**
 * Reaches a live Rex server through a real SSH server with the code the app uses. Skipped unless
 * these name a private rig, never a machine in use:
 * - COMPY_LIVE_SSH: the address without a socket, such as `ssh://me@127.0.0.1:18522`. The `rex`
 *   on that SSH server's PATH must print the throwaway server's socket.
 * - COMPY_LIVE_SSH_SOCKET: that socket's path, to name it outright.
 * - COMPY_LIVE_SSH_KEYS: the rig's authorized_keys file, which the test writes its own key into.
 * - COMPY_LIVE_SSH_FINGERPRINT: the rig's host key as `ssh-keygen -lf` prints it.
 */
class LiveSshTest {
    private val address = System.getenv("COMPY_LIVE_SSH")?.let { SshAddress.parse(it) }
    private val socket = System.getenv("COMPY_LIVE_SSH_SOCKET")
    private val keysFile = System.getenv("COMPY_LIVE_SSH_KEYS")?.let { File(it) }
    private val fingerprint = System.getenv("COMPY_LIVE_SSH_FINGERPRINT")

    private fun rig(): SshAddress {
        assumeTrue("COMPY_LIVE_SSH is not set", address != null && socket != null && keysFile != null && fingerprint != null)
        return address!!
    }

    private fun client(tunnel: SshTunnel): OkHttpClient = LiveRex.http.newBuilder().socketFactory(tunnel.socketFactory).build()

    private fun sessions(http: OkHttpClient): List<String> = runBlocking {
        val control = RexControl(http, SshTunnel.BASE_URL, "Compy live test", "test", onEvent = { _, _ -> }, onClosed = { _, _ -> })
        try {
            control.open(null)
            ((control.call("session.list") as JsonObject)["sessions"] as JsonArray).map { ((it as JsonObject)["session_id"] as JsonPrimitive).content }
        } finally {
            control.close()
        }
    }

    /** Learns the rig's host key the way a person does: by being shown it and accepting it. */
    private fun hostKey(key: SshKeyPair): SshHostKey {
        val tunnel = SshTunnel(rig(), { key }, { null })
        val error = assertThrows(RexError::class.java) { sessions(client(tunnel)) }
        assertEquals("This host's key isn't trusted yet", error.message)
        val shown = tunnel.untrusted.value
        assertNotNull(shown)
        assertEquals(false, shown!!.changed)
        assertEquals(fingerprint, shown.key.fingerprint)
        tunnel.close()
        return shown.key
    }

    @Test
    fun refusesAHostUntilItsKeyIsTrustedAndAKeyTheHostWasNotGiven() {
        rig()
        val key = SshKeyPair.generate("compy-test-refused")
        val trusted = hostKey(key)
        // Trusted now, but the host has never been given this key.
        keysFile!!.writeText("")
        val tunnel = SshTunnel(rig(), { key }, { trusted })
        val error = assertThrows(RexError::class.java) { sessions(client(tunnel)) }
        assertTrue(error.message, error.message!!.contains("didn't accept Compy's key"))
        assertNull(tunnel.untrusted.value)
        tunnel.close()
        // A host that shows another key than the one trusted is refused, and says the key changed.
        val other = SshHostKey("ssh-ed25519", "AAAAC3NzaC1lZDI1NTE5AAAAIOMqqnkVzrm0SdG6UOoqKLsabgH5C9okWi0dh2l9GKJl")
        val wary = SshTunnel(rig(), { key }, { other })
        val changed = assertThrows(RexError::class.java) { sessions(client(wary)) }
        assertEquals("This host's key has changed since it was trusted", changed.message)
        assertEquals(true, wary.untrusted.value?.changed)
        assertEquals(fingerprint, wary.untrusted.value?.key?.fingerprint)
        wary.close()
    }

    @Test
    fun reachesRexThroughTheTunnelFindingItsSocketOrGivenIt() {
        val found = rig()
        val key = SshKeyPair.generate("compy-test")
        val trusted = hostKey(key)
        keysFile!!.writeText(key.publicLine + "\n")
        // The same server without SSH, to compare against.
        LiveRex.require()
        val direct = runBlocking {
            val control = RexControl(LiveRex.http, LiveRex.require(), "Compy live test", "test", onEvent = { _, _ -> }, onClosed = { _, _ -> })
            try {
                control.open(null)
                ((control.call("session.list") as JsonObject)["sessions"] as JsonArray).map { ((it as JsonObject)["session_id"] as JsonPrimitive).content }
            } finally {
                control.close()
            }
        }
        for (address in listOf(found, found.copy(socket = socket))) {
            val tunnel = SshTunnel(address, { key }, { trusted })
            val http = client(tunnel)
            try {
                assertEquals(address.url, direct, sessions(http))
                // A second connection rides the same SSH connection, and so do data streams.
                assertEquals(direct, sessions(http))
                val host = Files.createTempDirectory("compy-ssh").toFile()
                val bytes = ByteArray(2 * 1024 * 1024) { (it * 13 + it / 512).toByte() }
                File(host, "through.bin").writeBytes(bytes)
                val got = ByteArrayOutputStream()
                val pane = LiveRex.pane()
                val fetched = runBlocking {
                    fetchPath(http, SshTunnel.BASE_URL, "test", pane.sessionId, pane.blockId, File(host, "through.bin").path, object : FetchSink {
                        override fun folder(name: String) = name
                        override fun create(under: List<String>, name: String) = object : FetchFile {
                            override val out: OutputStream = got
                            override fun keep() = Unit
                            override fun discard() = Unit
                        }
                    })
                }
                assertEquals("through.bin", fetched.name)
                assertArrayEquals(bytes, got.toByteArray())
                // Dropped, as when the phone changes network: the next connection makes a new one.
                tunnel.close()
                assertEquals(direct, sessions(http))
            } finally {
                tunnel.close()
            }
        }
    }

    @Test
    fun saysSoWhenNothingListensWhereItWasPointed() {
        rig()
        val key = SshKeyPair.generate("compy-test-nowhere")
        val trusted = hostKey(key)
        keysFile!!.writeText(key.publicLine + "\n")
        val tunnel = SshTunnel(rig().copy(socket = "/nonexistent/rex.sock"), { key }, { trusted })
        val error = assertThrows(RexError::class.java) { sessions(client(tunnel)) }
        assertTrue(error.message, error.message!!.contains("wouldn't connect to Rex's socket at /nonexistent/rex.sock"))
        tunnel.close()
        val gone = SshTunnel(rig().copy(port = 18599), { key }, { trusted })
        val unreachable = assertThrows(RexError::class.java) { sessions(client(gone)) }
        assertTrue(unreachable.message, unreachable.message!!.contains("Can't reach SSH on"))
        gone.close()
    }
}
