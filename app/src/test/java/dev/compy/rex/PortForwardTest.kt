package dev.compy.rex

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** The same cases Renux checks, so the two apps forward and refuse the same links. */
class PortForwardTest {
    @Test
    fun aRemoteLocalhostLinkNeedsAnExactLoopbackHostAndAPort() {
        listOf("http://localhost:3000", "https://LOCALHOST:443/x?q=1#top", "http://127.0.0.1:8000", "http://[::1]:8000", "http://0.0.0.0:8000").forEach {
            assertNotNull(it, ForwardTarget.ofRemoteLink(it))
        }
        listOf(
            "http://localhost/", "http://1234", "http://localhost:0", "http://localhost:65536", "http://localhost:-1", "http://localhost:abc",
            "http://localhost.evil:3000", "http://localhost:3000@evil:80", "http://user@localhost:80", "http://[::1]:3000evil", "http://::1:3000",
            "file://localhost:3000/a", "localhost:3000", "http://:3000", "http://local%68ost:3000", "http://localhost:80\n",
            "https://example.com:8443/", "http://localhost:99999999999",
        ).forEach { assertNull(it, ForwardTarget.ofRemoteLink(it)) }
    }

    @Test
    fun readsATypedTarget() {
        assertEquals(ForwardTarget("localhost", 3000), ForwardTarget.parse("3000"))
        assertEquals(ForwardTarget("dev.internal", 8080), ForwardTarget.parse("dev.internal:8080"))
        val ipv6 = ForwardTarget.parse("[::1]:65535")!!
        assertEquals("[::1]", ipv6.host)
        assertEquals(65535, ipv6.port)
        assertEquals("::1", ipv6.dialHost)
        // A server on every address is reached through loopback.
        assertEquals("localhost", ForwardTarget.parse("0.0.0.0:8000")!!.dialHost)
        listOf("", "0", "65536", "-1", ":80", "[]:80", "localhost:80/extra", "user@host:80", "host:80 trailing", "host:80\u0000").forEach {
            assertNull(it, ForwardTarget.parse(it))
        }
    }

    @Test
    fun opensTheSamePageThroughTheForward() {
        mapOf(
            "http://localhost:3000" to "http://127.0.0.1:4567",
            "https://[::1]:8000/a%2Fb?q=x%26y#top" to "https://127.0.0.1:4567/a%2Fb?q=x%26y#top",
            "http://0.0.0.0:8000?x=1" to "http://127.0.0.1:4567?x=1",
            "3000" to "http://127.0.0.1:4567",
            "dev.internal:8080" to "http://127.0.0.1:4567",
        ).forEach { (from, to) -> assertEquals(to, ForwardTarget.parse(from)!!.rewrite(4567)) }
    }

    @Test
    fun listsWhatATerminalsProgramsListenOn() {
        val reply = Json.parseToJsonElement(
            """{"status":"partial","ports":[
                {"address":"0.0.0.0","port":3000,"protocol":"tcp","pid":7,"first_seen_at":"2026-12-01T00:00:00Z"},
                {"address":"::","port":5173,"protocol":"tcp","pid":8,"first_seen_at":"2026-12-01T00:00:00Z"},
                {"address":"127.0.0.1","port":9000,"protocol":"tcp","first_seen_at":"2026-12-01T00:00:00Z"},
                {"address":"127.0.0.1","port":53,"protocol":"udp","first_seen_at":"2026-12-01T00:00:00Z"}],
               "processes":[{"pid":7,"name":"python3","argv0":"python3","script":"server.py"},{"pid":8,"name":"node"}]}""",
        )
        val listening = parsePorts(reply)
        assertEquals(listOf(3000, 5173, 9000), listening.ports.map { it.port })
        assertEquals(listOf("server.py", "node", ""), listening.ports.map { it.program })
        assertEquals(listOf("127.0.0.1:3000", "[::1]:5173", "127.0.0.1:9000"), listening.ports.map { it.target.label })
        assertEquals("::1", listening.ports[1].target.dialHost)
        assertEquals("Some programs couldn't be looked at, so a port may be missing.", listening.note)
        assertNull(parsePorts(Json.parseToJsonElement("""{"status":"ok","ports":[]}""")).note)
    }
}
