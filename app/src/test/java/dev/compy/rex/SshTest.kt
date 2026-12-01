package dev.compy.rex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SshTest {
    /** Renux's cases for which addresses are SSH and how they read. */
    @Test
    fun readsTheFormsOfAnSshAddress() {
        assertEquals(SshAddress("user", "box"), SshAddress.parse("user@box"))
        assertEquals(SshAddress("user", "box", 2222), SshAddress.parse("ssh://user@box:2222"))
        assertEquals(SshAddress("alice", "::1", 2222, "/tmp/rex.sock"), SshAddress.parse("ssh://alice@[::1]:2222/tmp/rex.sock"))
        assertEquals(SshAddress("z", "dev.example.org", socket = "/run/user/1000/rex/server.sock"), SshAddress.parse("ssh://z@dev.example.org/run/user/1000/rex/server.sock"))
        assertEquals("ssh://user@box", SshAddress.parse("user@box")!!.url)
        assertEquals("ssh://alice@[::1]:2222/tmp/rex.sock", SshAddress.parse("ssh://alice@[::1]:2222/tmp/rex.sock")!!.url)
        assertEquals("box", SshAddress("user", "box").knownAs)
        assertEquals("[box]:2222", SshAddress("user", "box", 2222).knownAs)
    }

    @Test
    fun refusesMalformedAddressesAndAnythingThatCouldPassForAnOption() {
        listOf(
            "box", "ssh://", "ssh://@box", "ssh://u@-obox", "-oProxyCommand=x@box", "ssh://a@@box", "ssh://u@box:", "ssh://u@box:0", "ssh://u@box:65536",
            "ssh://u@box:+22", "ssh://u@box:22:23", "ssh://u@box x", "ssh://u@box\n", "ssh://u@[::1", "ssh://u@[::1]x", "ssh://u@[]", "ssh://u@box/",
            "ssh://u@box/tmp/a:b", "ssh://u@box/tmp/a\u0000b", "ssh://u@box/tmp/a\nb", "ssh://u@box/tmp/%20",
            // A phone has no SSH config to find a user in, so one is always named.
            "ssh://box", "ssh://box:2222/run/rex.sock",
        ).forEach { assertNull(it, SshAddress.parse(it)) }
    }

    @Test
    fun tellsAnSshAddressFromAnyOther() {
        assertTrue(SshAddress.looksLikeSsh("user@box"))
        assertTrue(SshAddress.looksLikeSsh("ssh://user@box"))
        assertFalse(SshAddress.looksLikeSsh("box:8765"))
        assertFalse(SshAddress.looksLikeSsh("https://box"))
        // A user in an HTTP address is not a reason to use SSH.
        assertFalse(SshAddress.looksLikeSsh("http://user@box"))
    }

    @Test
    fun showsAHostsKeyAsSshKeygenDoes() {
        // A real key and its fingerprint, from ssh-keygen -lf.
        val key = SshHostKey("ssh-ed25519", "AAAAC3NzaC1lZDI1NTE5AAAAIOMqqnkVzrm0SdG6UOoqKLsabgH5C9okWi0dh2l9GKJl")
        assertEquals("SHA256:+DiY3wvvV6TuJJhbpZisF/zLDA0zPMSvHdkr4UvCOqU", key.fingerprint)
        assertEquals(key, SshHostKey.ofSaved(key.saved))
        assertNull(SshHostKey.ofSaved("not a key line at all"))
        assertNull(SshHostKey.ofSaved(null))
        val blob = java.util.Base64.getDecoder().decode(key.key)
        assertEquals(key, SshHostKey.ofBlob(blob))
        assertNull(SshHostKey.ofBlob(byteArrayOf(0, 0, 0)))
    }

    @Test
    fun makesAKeyAHostCanBeGiven() {
        val a = SshKeyPair.generate("compy@phone")
        val b = SshKeyPair.generate("compy@phone")
        assertTrue(a.publicLine, a.publicLine.startsWith("ssh-ed25519 AAAAC3NzaC1lZDI1NTE5"))
        assertTrue(a.publicLine.endsWith(" compy@phone"))
        assertFalse('\n' in a.publicLine)
        assertTrue(String(a.privateKey).startsWith("-----BEGIN OPENSSH PRIVATE KEY-----"))
        assertNotEquals(a.publicLine, b.publicLine)
    }

    @Test
    fun readsWhereAHostsRexServerListens() {
        assertEquals("/run/user/1000/rex/server.sock", Ssh.socketOf("""{"endpoint":"unix:///run/user/1000/rex/server.sock","pid":7}"""))
        // A line before the answer, as a shell's greeting would be.
        assertEquals("/tmp/r.sock", Ssh.socketOf("Welcome!\n{\"endpoint\":\"unix:///tmp/r.sock\"}\n"))
        assertNull(Ssh.socketOf("""{"endpoint":"http://127.0.0.1:8765"}"""))
        assertNull(Ssh.socketOf("rex: command not found"))
        assertNull(Ssh.socketOf(""))
    }
}
