package dev.compy.rex.files

import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import dev.compy.rex.long

class RemoteFilesTest {
    @Test
    fun `a path keeps the line written after it apart`() {
        assertEquals(PathRef("src/main.kt", null, "src/main.kt"), parsePathRef("src/main.kt"))
        assertEquals(PathRef("src/main.kt", 42, "src/main.kt:42"), parsePathRef("src/main.kt:42"))
        assertEquals(42, parsePathRef("src/main.kt:42:7")?.line)
        assertEquals("src/main.kt", parsePathRef("src/main.kt:42:7")?.path)
        assertEquals(417, parsePathRef("src/main.kt:417-430")?.line)
        assertEquals(PathRef("src/main.zig", 42, "src/main.zig#L42"), parsePathRef("src/main.zig#L42"))
        assertEquals(10, parsePathRef("src/main.zig#L10-L20")?.line)
        // Not a line: letters after the colon.
        assertEquals(PathRef("notes:draft.md", null, "notes:draft.md"), parsePathRef("notes:draft.md"))
    }

    @Test
    fun `quotes around a path and file links are taken off`() {
        assertEquals("/tmp/a b.txt", parsePathRef("'/tmp/a b.txt'")?.path)
        assertEquals("/tmp/a b.txt", parsePathRef("\"/tmp/a b.txt\"")?.path)
        assertEquals("/Users/me/My Notes/a+b.md", parsePathRef("file://mac.local/Users/me/My%20Notes/a+b.md")?.path)
        val anchored = parsePathRef("file:///srv/app/main.go#L12")
        assertEquals("/srv/app/main.go", anchored?.path)
        assertEquals(12, anchored?.line)
        assertNull(parsePathRef("file://host-only"))
    }

    @Test
    fun `what can't be a path is refused`() {
        assertNull(parsePathRef(""))
        assertNull(parsePathRef("   "))
        assertNull(parsePathRef("a\nb"))
        assertNull(parsePathRef("a\u0000b"))
        assertNull(parsePathRef("x".repeat(5000)))
    }

    @Test
    fun `folders above and below`() {
        assertEquals("/a", parentPath("/a/b"))
        assertEquals("/a", parentPath("/a/b/"))
        assertEquals("/", parentPath("/a"))
        assertNull(parentPath("/"))
        assertNull(parentPath("relative"))
        assertEquals("/etc", joinPath("/", "etc"))
        assertEquals("/a/b/c", joinPath("/a/b", "c"))
        assertEquals("loop", baseName("/Users/me/loop/"))
        assertEquals("x.md", baseName("x.md"))
        assertEquals("~/code", homeShort("/Users/me/code", "/Users/me"))
        assertEquals("~", homeShort("/Users/me", "/Users/me/"))
        assertEquals("/Users/mean", homeShort("/Users/mean", "/Users/me"))
        assertEquals("/tmp", homeShort("/tmp", null))
    }

    @Test
    fun `plain paths stay as they are`() {
        assertEquals("/usr/local/bin", shellQuote("/usr/local/bin"))
        assertEquals("src/main.kt", shellQuote("src/main.kt", ShellStyle.Nu))
        assertEquals("'-rf'", shellQuote("-rf"))
    }

    @Test
    fun `each shell gets quotes it reads back`() {
        assertEquals("'/tmp/a b'", shellQuote("/tmp/a b"))
        assertEquals("'it'\\''s'", shellQuote("it's"))
        assertEquals("'it\\'s'", shellQuote("it's", ShellStyle.Fish))
        assertEquals("'a\\\\b'", shellQuote("a\\b", ShellStyle.Fish))
        assertEquals("'a \"b\"'", shellQuote("a \"b\"", ShellStyle.Nu))
        assertEquals("\"it's \\\"q\\\"\"", shellQuote("it's \"q\"", ShellStyle.Nu))
        assertEquals(ShellStyle.Nu, shellStyleOf("nu"))
        assertEquals(ShellStyle.Fish, shellStyleOf("/opt/homebrew/bin/fish"))
        assertEquals(ShellStyle.Posix, shellStyleOf("zsh"))
        assertEquals(ShellStyle.Posix, shellStyleOf(null))
    }

    private val awkward = listOf(
        "/tmp/plain.txt",
        "/tmp/it's a \"weird\" name \$HOME.txt",
        "/tmp/back\\slash `tick` \$(echo no) ; & | > < * ? [x] {a,b} ~ #",
        "/tmp/ünïcødé 名前.md",
        "/tmp/'leading quote",
        "/tmp/trailing quote'",
    )

    /** What a shell makes of a quoted word, printed back. Null when that shell isn't installed. */
    private fun echo(shell: String, args: List<String>, word: String): String? {
        val exe = listOf("/bin/$shell", "/usr/bin/$shell", "/opt/homebrew/bin/$shell", "/usr/local/bin/$shell").firstOrNull { File(it).canExecute() } ?: return null
        val process = ProcessBuilder(listOf(exe) + args + word).redirectErrorStream(true).start()
        process.waitFor(20, TimeUnit.SECONDS)
        return process.inputStream.readBytes().toString(Charsets.UTF_8)
    }

    @Test
    fun `quoted paths survive a real posix shell`() {
        for (path in awkward) {
            val got = echo("sh", listOf("-c"), "printf %s ${shellQuote(path)}")
            assumeTrue(got != null)
            assertEquals(path, got)
        }
    }

    @Test
    fun `quoted paths survive fish and nushell when they are installed`() {
        for (path in awkward) {
            echo("fish", listOf("-c"), "printf %s ${shellQuote(path, ShellStyle.Fish)}")?.let { assertEquals(path, it) }
            echo("nu", listOf("--no-config-file", "-c"), "print -n ${shellQuote(path, ShellStyle.Nu)}")?.let { assertEquals(path, it) }
        }
    }

    @Test
    fun `a listing puts folders first and drops names that would lead elsewhere`() {
        val json = Json.parseToJsonElement(
            """{"path":"/w","home":"/Users/me","status":"ok","truncated":true,"entries":[
              {"name":"b.txt","file":true},{"name":"src"},{"name":".git"},{"name":"A.md","file":true},
              {"name":".env","file":true},{"name":"link","symlink":true},{"name":".."},{"name":"a/b","file":true},{"name":""}]}""",
        ) as JsonObject
        val listing = parseListing(json, "")
        assertEquals(listOf("link", "src", ".git", "A.md", "b.txt", ".env"), listing.entries.map { it.name })
        assertTrue(listing.entries.first().isLink)
        assertTrue(listing.truncated)
        assertEquals("/w", listing.path)
        assertEquals("/Users/me", listing.home)
        val empty = parseListing(null, "x")
        assertEquals("x", empty.path)
        assertEquals("missing", empty.status)
    }

    @Test
    fun `text and binary are told apart from the first bytes`() {
        assertTrue(looksLikeText("hello\n\tworld\r\n\u001b[31mred".toByteArray()))
        assertTrue(looksLikeText(ByteArray(0)))
        assertTrue(looksLikeText("ünïcødé".toByteArray()))
        assertFalse(looksLikeText(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 0, 0)))
        assertFalse(looksLikeText(ByteArray(100) { 1 }))
    }

    @Test
    fun `a cut never splits a character`() {
        val bytes = "aé€😀".toByteArray()
        assertEquals(bytes.size, utf8Boundary(bytes, bytes.size))
        // Cutting partway into the 4-byte emoji keeps everything before it.
        assertEquals(6, utf8Boundary(bytes, 8))
        assertEquals(3, utf8Boundary(bytes, 5))
        assertEquals(1, utf8Boundary(bytes, 2))
        assertEquals(0, utf8Boundary(bytes, 0))
    }

    @Test
    fun `names from the other machine can't leave the cache folder`() {
        assertEquals("notes.md", safeLocalName("notes.md"))
        assertEquals("_etc_passwd", safeLocalName("/etc/passwd"))
        assertEquals(".._x", safeLocalName("../x"))
        assertEquals("file", safeLocalName(".."))
        assertEquals("file", safeLocalName(""))
        assertEquals("a_b", safeLocalName("a\u0000b"))
        val long = safeLocalName("x".repeat(300) + ".png")
        assertEquals(120, long.length)
        assertTrue(long.endsWith(".png"))
    }

    @Test
    fun `a file's kind from its name`() {
        assertEquals(FileKind.Image, kindFromName("Photo.JPG"))
        assertEquals(FileKind.Other, kindFromName("a.tar.gz"))
        assertNull(kindFromName("main.kt"))
        assertNull(kindFromName("Makefile"))
        assertEquals("", extensionOf("Makefile"))
        assertEquals("gz", extensionOf("a.tar.gz"))
    }
}
