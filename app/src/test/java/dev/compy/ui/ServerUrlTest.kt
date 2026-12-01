package dev.compy.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerUrlTest {
    @Test fun addsHttpsToABareHostName() {
        assertEquals("https://rex.tail1234.ts.net", normalizeServerUrl("rex.tail1234.ts.net/", false).getOrThrow())
    }

    @Test fun refusesPlainHttpInReleaseBuilds() {
        assertTrue(normalizeServerUrl("http://192.168.1.2:8080", false).isFailure)
    }

    @Test fun allowsPlainHttpInTestBuilds() {
        assertEquals("http://10.0.2.2:18765", normalizeServerUrl("http://10.0.2.2:18765", true).getOrThrow())
    }

    @Test fun refusesOtherSchemes() {
        assertTrue(normalizeServerUrl("unix:///tmp/rex.sock", true).isFailure)
    }

    @Test fun refusesASchemeWithNoHost() {
        assertTrue(normalizeServerUrl("https://", false).isFailure)
        assertTrue(normalizeServerUrl("  ", false).isFailure)
    }

    @Test fun lowersTheScheme() {
        assertEquals("https://Rex.ts.net", normalizeServerUrl("HTTPS://Rex.ts.net", false).getOrThrow())
    }

    @Test fun namesServersFromTheirHost() {
        assertEquals("rex", defaultLabel("https://rex.tail1234.ts.net"))
        assertEquals("10.0.2.2", defaultLabel("http://10.0.2.2:18765"))
    }

    @Test fun takesAnSshAddressWithOrWithoutItsScheme() {
        assertEquals("ssh://zeno@devbox", normalizeServerUrl(" zeno@devbox ", false).getOrThrow())
        assertEquals("ssh://zeno@devbox:2222", normalizeServerUrl("ssh://zeno@devbox:2222", false).getOrThrow())
        // What follows the host is the path of the server's socket there, kept whole.
        assertEquals("ssh://zeno@devbox/run/user/1000/rex/server.sock", normalizeServerUrl("ssh://zeno@devbox/run/user/1000/rex/server.sock", false).getOrThrow())
        assertTrue(normalizeServerUrl("ssh://devbox", false).isFailure)
        assertTrue(normalizeServerUrl("zeno@dev box", false).isFailure)
        // A user in an https address is still https.
        assertEquals("https://zeno@devbox", normalizeServerUrl("https://zeno@devbox", false).getOrThrow())
    }

    @Test fun namesAnSshServerFromItsHostAndNotItsUser() {
        assertEquals("devbox", defaultLabel("ssh://zeno@devbox.example.org:2222/run/rex.sock"))
        assertEquals("192.168.1.9", defaultLabel("ssh://zeno@192.168.1.9"))
        assertEquals("::1", defaultLabel("ssh://zeno@[::1]:2222"))
    }
}
