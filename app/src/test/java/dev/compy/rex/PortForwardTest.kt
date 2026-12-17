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
}
