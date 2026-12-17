package dev.compy.rex

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortForwardTest {
    @Test
    fun aBarePortMeansThePaneMachinesOwn() {
        assertEquals(ForwardTarget("localhost", 3000), ForwardTarget.parse("3000"))
        assertEquals(ForwardTarget("localhost", 3000), ForwardTarget.parse(" localhost:3000 "))
        assertEquals(ForwardTarget("db.internal", 5432), ForwardTarget.parse("db.internal:5432"))
        assertEquals(ForwardTarget("::1", 8080), ForwardTarget.parse("[::1]:8080"))
    }

    @Test
    fun aLinkKeepsItsSchemePathQueryAndFragment() {
        val t = ForwardTarget.parse("http://localhost:5173/app/page?x=1&y=%20#top")
        assertEquals(ForwardTarget("localhost", 5173, "http", "/app/page?x=1&y=%20#top"), t)
        assertEquals("http://127.0.0.1:5174/app/page?x=1&y=%20#top", t?.localLink(5174))
        assertEquals("https://127.0.0.1:8443", ForwardTarget.parse("HTTPS://LOCALHOST:8443")?.localLink(8443))
    }

    @Test
    fun aLinkWithoutAPortUsesItsSchemesUsualOne() {
        assertEquals(80, ForwardTarget.parse("http://localhost/")?.port)
        assertEquals(443, ForwardTarget.parse("https://localhost")?.port)
    }

    @Test
    fun nonsenseIsRefused() {
        listOf(
            "", "abc", "localhost", "0", "65536", "localhost:", ":3000", "ftp://localhost:21", "::1",
            "http://user:pw@localhost:3000/", "local host:3000", "[::1", "[::1]x", "http://localhost:99999",
        ).forEach { assertNull(it, ForwardTarget.parse(it)) }
    }

    @Test
    fun onlyLinksToThePaneMachineItselfAreForwarded() {
        listOf("http://localhost:3000", "http://127.0.0.1:8000/x", "http://0.0.0.0:4000", "http://[::1]:9000/", "http://[::]:8000/")
            .forEach { assertTrue(it, ForwardTarget.loopbackLink(it) != null) }
        listOf("https://example.com:3000", "http://192.168.1.4:3000", "localhost:3000", "3000", "mailto:x@localhost")
            .forEach { assertNull(it, ForwardTarget.loopbackLink(it)) }
    }

    @Test
    fun loopbackAndWildcardAreDialedAsLocalhost() {
        assertEquals("localhost", ForwardTarget("0.0.0.0", 1).dialHost)
        assertEquals("localhost", ForwardTarget("127.0.0.1", 1).dialHost)
        assertEquals("localhost", ForwardTarget("::1", 1).dialHost)
        assertEquals("10.0.0.5", ForwardTarget("10.0.0.5", 1).dialHost)
    }

    @Test
    fun theSamePortIsTriedFirstThenTheNextOnesThenAnyFreeOne() {
        val ports = localPortCandidates(3000)
        assertEquals(3000, ports.first())
        assertEquals(3001, ports[1])
        assertEquals(0, ports.last())
        // Android lets no app listen below 1024.
        assertEquals(listOf(0), localPortCandidates(80))
        assertEquals(listOf(65535, 0), localPortCandidates(65535))
    }

    private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject

    @Test
    fun portsAreListedOncePerPortWithTheirProgram() {
        val reply = parsePorts(
            json(
                """{"status":"ok","ports":[
                {"port":5173,"address":"127.0.0.1","protocol":"tcp","first_seen_at":"x","pid":7},
                {"port":5173,"address":"::1","protocol":"tcp","first_seen_at":"x","pid":7},
                {"port":53,"address":"0.0.0.0","protocol":"udp","first_seen_at":"x"},
                {"port":8000,"address":"0.0.0.0","protocol":"tcp","first_seen_at":"x"}],
                "processes":[{"pid":7,"user_id":1,"name":"node","argv0":"node","script":"/w/node_modules/.bin/vite"}]}""",
            ),
        )
        assertTrue(reply.complete)
        assertEquals(listOf(5173, 8000), reply.ports.map { it.port })
        assertEquals(listOf("127.0.0.1", "::1"), reply.ports[0].addresses)
        assertEquals("node/vite", reply.ports[0].program)
        assertNull(reply.ports[1].program)
        assertEquals(ForwardTarget("localhost", 8000), reply.ports[1].target)
    }

    @Test
    fun aPartialOrUnsupportedReplySaysSo() {
        assertFalse(parsePorts(json("""{"status":"partial","ports":[],"processes":[]}""")).complete)
        assertFalse(parsePorts(json("""{"status":"ok","truncated":true,"ports":[],"processes":[]}""")).complete)
        assertFalse(parsePorts(json("""{"status":"unsupported","ports":[],"processes":[]}""")).supported)
        assertTrue(parsePorts(null).ports.isEmpty())
    }

    @Test
    fun severalTerminalsMergeIntoOneList() {
        val a = PortsReply(listOf(ListeningPort(3000, listOf("127.0.0.1"), "node")), complete = true)
        val b = PortsReply(listOf(ListeningPort(3000, listOf("::1"), null), ListeningPort(22, listOf("0.0.0.0"), "sshd")), complete = false)
        val merged = merge(listOf(a, b))
        assertEquals(listOf(22, 3000), merged.ports.map { it.port })
        assertEquals(ListeningPort(3000, listOf("127.0.0.1", "::1"), "node"), merged.ports[1])
        assertFalse(merged.complete)
    }

    @Test
    fun theHelloIsOneByteThenTheTicket() {
        val hello = TunnelStream.helloMessage("AAECAwQFBgcICQoLDA0ODw")
        assertEquals(17, hello.size)
        assertEquals(0x01.toByte(), hello[0])
        assertEquals(15.toByte(), hello[16])
    }

    @Test
    fun tunnelsAreNoDetachedPanes() {
        val blocks = parseDetachedBlocks(
            Json.parseToJsonElement(
                """[{"block_id":"b1","label":"shell","creator_name":"com.superlogical.terminal","flavor":"com.superlogical.terminal.shell","placement":"detached"},
                {"block_id":"b2","label":"dial","creator_name":"com.superlogical.tunnel","flavor":"com.superlogical.tunnel.dial","placement":"detached"}]""",
            ),
        )
        assertEquals(listOf("b1"), blocks.map { it.id })
    }

    // The cases the release line took from Renux, run against this implementation. Where the two
    // differ on purpose it is said: a link with no port means its scheme's usual one here, and an
    // IPv6 host is kept without its brackets.
    @Test
    fun renuxsLinkCasesForwardAndRefuseTheSame() {
        listOf("http://localhost:3000", "https://LOCALHOST:443/x?q=1#top", "http://127.0.0.1:8000", "http://[::1]:8000", "http://0.0.0.0:8000").forEach {
            assertTrue(it, ForwardTarget.loopbackLink(it) != null)
        }
        listOf(
            "http://1234", "http://localhost:0", "http://localhost:65536", "http://localhost:-1", "http://localhost:abc",
            "http://localhost.evil:3000", "http://localhost:3000@evil:80", "http://user@localhost:80", "http://[::1]:3000evil", "http://::1:3000",
            "file://localhost:3000/a", "localhost:3000", "http://:3000", "http://local%68ost:3000",
            "https://example.com:8443/", "http://localhost:99999999999",
        ).forEach { assertNull(it, ForwardTarget.loopbackLink(it)) }
        // Renux refuses a link with a line break after it. Here what is around a link is trimmed
        // first, as the text it is found in can end a line just after it.
        assertEquals(ForwardTarget("localhost", 80), ForwardTarget.loopbackLink("http://localhost:80\n"))
    }

    @Test
    fun renuxsTypedTargetCases() {
        assertEquals(ForwardTarget("dev.internal", 8080), ForwardTarget.parse("dev.internal:8080"))
        val ipv6 = ForwardTarget.parse("[::1]:65535")!!
        assertEquals("::1", ipv6.host)
        assertEquals(65535, ipv6.port)
        assertEquals("localhost", ipv6.dialHost)
        assertEquals("localhost", ForwardTarget.parse("0.0.0.0:8000")!!.dialHost)
        listOf("", "0", "65536", "-1", ":80", "[]:80", "localhost:80/extra", "user@host:80", "host:80 trailing", "host:80\u0000").forEach {
            assertNull(it, ForwardTarget.parse(it))
        }
    }

    @Test
    fun renuxsCasesOpenTheSamePageThroughTheForward() {
        mapOf(
            "http://localhost:3000" to "http://127.0.0.1:4567",
            "https://[::1]:8000/a%2Fb?q=x%26y#top" to "https://127.0.0.1:4567/a%2Fb?q=x%26y#top",
            "http://0.0.0.0:8000?x=1" to "http://127.0.0.1:4567?x=1",
            "3000" to "http://127.0.0.1:4567",
            "dev.internal:8080" to "http://127.0.0.1:4567",
        ).forEach { (from, to) -> assertEquals(to, ForwardTarget.parse(from)!!.localLink(4567)) }
    }

    @Test
    fun theReleaseLinesPortsCase() {
        val reply = parsePorts(
            json(
                """{"status":"partial","ports":[
                {"address":"0.0.0.0","port":3000,"protocol":"tcp","pid":7,"first_seen_at":"2026-12-01T00:00:00Z"},
                {"address":"::","port":5173,"protocol":"tcp","pid":8,"first_seen_at":"2026-12-01T00:00:00Z"},
                {"address":"127.0.0.1","port":9000,"protocol":"tcp","first_seen_at":"2026-12-01T00:00:00Z"},
                {"address":"127.0.0.1","port":53,"protocol":"udp","first_seen_at":"2026-12-01T00:00:00Z"}],
               "processes":[{"pid":7,"name":"python3","argv0":"python3","script":"server.py"},{"pid":8,"name":"node"}]}""",
            ),
        )
        assertEquals(listOf(3000, 5173, 9000), reply.ports.map { it.port })
        assertEquals(listOf("python3/server.py", "node", null), reply.ports.map { it.program })
        // Every address and loopback alike are reached through the host's own localhost.
        assertEquals(listOf("localhost", "localhost", "localhost"), reply.ports.map { it.target.dialHost })
        assertFalse(reply.complete)
        assertTrue(parsePorts(json("""{"status":"ok","ports":[],"processes":[]}""")).complete)
    }
}
