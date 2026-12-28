package dev.compy.rex

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import dev.compy.rex.agent.TranscriptFeed

/** Runs the script the Set up button runs in a real /bin/sh, with a home folder and a rex of its own. */
class HostInstallTest {
    private val lua = File("../rex/compy.lua").readBytes()
    private val script = hostInstallScript(lua)

    @Test fun setupRequiresTheBundledVersionOnTheRequestedPane() {
        fun reply(version: Int) = buildJsonObject { put("block_id", "here"); put("version", version) }
        val current = TranscriptFeed.COMPY_LUA_VERSION
        assertFalse(HostInstall.installed(null, "here"))
        assertFalse(HostInstall.installed(reply(current - 1), "here"))
        assertFalse(HostInstall.installed(reply(current), "other"))
        assertTrue(HostInstall.installed(reply(current), "here"))
        assertTrue(HostInstall.installed(reply(current + 1), "here"))
    }

    private class Host(rexExit: Int = 0) {
        val home: File = Files.createTempDirectory("compy-install").toFile()
        val config = File(home, ".config/rex")
        private val bin = File(home, "bin").apply { mkdirs() }
        private val calls = File(home, "rex-calls")

        init {
            File(bin, "rex").apply {
                writeText("#!/bin/sh\necho \"\$@\" >> '${calls.path}'\nexit $rexExit\n")
                setExecutable(true)
            }
        }

        /** Runs the script as the app does, and returns what its terminal would show. */
        fun run(script: String, vararg args: String, terminalHome: File = home): String {
            val process = ProcessBuilder(listOf("/bin/sh", "-c", script, "sh") + args).redirectErrorStream(true)
            process.environment().apply {
                clear()
                put("HOME", terminalHome.path)
                put("PATH", "/usr/bin:/bin")
                // Where Rex puts its own binary, which the script looks in first.
                put("REX_BIN_DIR", bin.path)
            }
            val started = process.start()
            val output = started.inputStream.bufferedReader().readText()
            assertTrue("the script didn't finish", started.waitFor(30, TimeUnit.SECONDS))
            return output
        }

        fun init(): String = File(config, "init.lua").readText()
        fun rexCalls(): List<String> = if (calls.exists()) calls.readLines() else emptyList()
        fun delete() {
            config.setWritable(true)
            home.deleteRecursively()
        }
    }

    private fun host(rexExit: Int = 0, test: Host.() -> Unit) {
        assumeTrue(File("/bin/sh").canExecute())
        val host = Host(rexExit)
        try { host.test() } finally { host.delete() }
    }

    @Test fun setsUpAHostThatHasNoConfig() = host {
        val output = run(script)
        assertEquals(output, InstallOutcome.Done, parseInstallOutput(output))
        assertArrayEquals(lua, File(config, "compy.lua").readBytes())
        assertEquals("\n$COMPY_LUA_LINE\n", init())
        assertEquals(listOf("config reload"), rexCalls())
        // Nothing of its own left behind.
        assertEquals(setOf("compy.lua", "init.lua"), config.list()!!.toSet())
    }

    @Test fun addsTheLineOnceAndReplacesAnOlderCopy() = host {
        config.mkdirs()
        File(config, "init.lua").writeText("rex.bind(\"ctrl+a>x\", \"pane.close\")")
        File(config, "compy.lua").writeText("-- an older copy")
        assertEquals(InstallOutcome.Done, parseInstallOutput(run(script)))
        assertEquals(InstallOutcome.Done, parseInstallOutput(run(script)))
        assertArrayEquals(lua, File(config, "compy.lua").readBytes())
        assertEquals("rex.bind(\"ctrl+a>x\", \"pane.close\")\n$COMPY_LUA_LINE\n", init())
    }

    @Test fun writesTheConfigTheServerNamesWhereverItIs() = host {
        val elsewhere = File(home, "dotfiles/rex/init.lua")
        assertEquals(InstallOutcome.Done, parseInstallOutput(run(script, elsewhere.path)))
        assertEquals("\n$COMPY_LUA_LINE\n", elsewhere.readText())
        assertArrayEquals(lua, File(config, "compy.lua").readBytes())
        assertFalse(File(config, "init.lua").exists())
    }

    @Test fun writesInTheServersHomeRatherThanTheTerminals() = host {
        // Rex starts a terminal with the account's home, which can differ from the server's own.
        val other = Files.createTempDirectory("compy-other-home").toFile()
        try {
            val output = run(script, "", home.path, terminalHome = other)
            assertEquals(output, InstallOutcome.Done, parseInstallOutput(output))
            assertArrayEquals(lua, File(config, "compy.lua").readBytes())
            assertEquals("\n$COMPY_LUA_LINE\n", init())
            assertEquals(emptyList<String>(), other.list()!!.toList())
        } finally {
            other.deleteRecursively()
        }
    }

    @Test fun takesTheConfigsPathAsTextNotAsCommands() = host {
        val odd = File(home, "it's \$(touch pwned) `here`/init.lua")
        assertEquals(InstallOutcome.Done, parseInstallOutput(run(script, odd.path)))
        assertEquals("\n$COMPY_LUA_LINE\n", odd.readText())
        assertFalse(File(home, "pwned").exists())
    }

    @Test fun saysWhenItCantWrite() = host {
        config.mkdirs()
        File(config, "compy.lua").writeText("-- an older copy")
        config.setWritable(false)
        val output = run(script)
        assertEquals(output, InstallOutcome.Failed(InstallStep.Write), parseInstallOutput(output))
        assertEquals("-- an older copy", File(config, "compy.lua").readText())
        assertEquals(emptyList<String>(), rexCalls())
    }

    @Test fun saysWhenTheConfigCantTakeTheLine() = host {
        config.mkdirs()
        File(config, "init.lua").apply { writeText("-- mine\n") }.setWritable(false)
        val output = run(script)
        assertEquals(output, InstallOutcome.Failed(InstallStep.Config), parseInstallOutput(output))
        File(config, "init.lua").setWritable(true)
    }

    @Test fun saysWhenRexCantReload() = host(rexExit = 1) {
        val output = run(script)
        assertEquals(InstallOutcome.Failed(InstallStep.Reload), parseInstallOutput(output))
        assertArrayEquals(lua, File(config, "compy.lua").readBytes())
    }

    @Test fun readsTheLastMarkedLine() {
        assertEquals(InstallOutcome.Done, parseInstallOutput("Reloaded.\n\ncompy-setup: ok\n"))
        assertEquals(InstallOutcome.Failed(InstallStep.Write), parseInstallOutput("gunzip: bad\n\ncompy-setup: failed write"))
        assertEquals(InstallOutcome.Failed(null), parseInstallOutput("compy-setup: failed something-new"))
        assertEquals(InstallOutcome.Unknown, parseInstallOutput("sh: /bin/sh: not found"))
        assertEquals(InstallOutcome.Unknown, parseInstallOutput(""))
        assertEquals(InstallOutcome.Done, parseInstallOutput("compy-setup: failed reload\ncompy-setup: ok"))
    }

    @Test fun explainsAFailureWithTheLastThingSaid() {
        val output = "mkdir: /home/x/.config/rex: Permission denied\n\ncompy-setup: failed folder\n"
        assertEquals("mkdir: /home/x/.config/rex: Permission denied", HostInstall.lastWords(output))
        assertEquals(
            "Couldn't make ~/.config/rex on that computer.\nmkdir: /home/x/.config/rex: Permission denied",
            HostInstall.failureMessage(InstallStep.Folder, HostInstall.lastWords(output)),
        )
        assertEquals(null, HostInstall.lastWords("\ncompy-setup: ok\n"))
    }

    @Test fun carriesOnlyTheAppsFile() {
        // The same file makes the same script, with nothing else in it that could vary.
        assertEquals(script, hostInstallScript(lua))
        assertTrue(lua.size.toString() in script)
    }

    /**
     * A host learns that its compy.lua is old from the version each answer carries. This fails
     * when compy.lua changes and its version doesn't: raise VERSION there and
     * [TranscriptFeed.COMPY_LUA_VERSION] together, then put the file's new hash here.
     */
    @Test fun compyLuaChangesWithItsVersion() {
        val version = Regex("""local VERSION = (\d+)""").find(lua.decodeToString())?.groupValues?.get(1)?.toInt()
        assertEquals(TranscriptFeed.COMPY_LUA_VERSION, version)
        val hash = MessageDigest.getInstance("SHA-256").digest(lua).joinToString("") { "%02x".format(it) }
        assertEquals("compy.lua changed: raise its VERSION", COMPY_LUA_HASHES[version], hash)
    }

    private companion object {
        /** The hash of compy.lua at each version. */
        val COMPY_LUA_HASHES = mapOf(
            3 to "5ac03a404bb91030a1299cae4c8f9f459a62a4ae271e1dbf911a51fd909670f8",
            4 to "00738ef5363ae95504769070ccf15c74bbee3eea0f5d842fd0d88214a38206bf",
            5 to "069dd417bfcb3460d4f8a81f51bbc817ae03fed4ad259f9bf108aae6c447ad0f",
            6 to "58b3d4ec5ccefe4d9bdfe749e1d53194265eb004fac973bb0d61a9d8b1a95fa5",
            7 to "d1d5c79482ba90a53d628950f70f09be82acfb60e2dabf7949f2fc0d12fb0329",
        )
    }
}
