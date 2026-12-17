package dev.compy.term

import dev.compy.term.TerminalLinks.Segment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalPathsTest {
    private fun paths(vararg rows: String, wraps: List<Boolean> = emptyList()) =
        TerminalPaths.find(rows.toList(), wraps).map { it.path }

    @Test fun plainPathsAreCandidates() {
        for (s in listOf("./out.png", "~/a.txt", "/tmp/file", "/tmp/a.txt", "src/main.zig", "../up", ".config/x/.gitignore", "/usr/bin/env")) {
            assertTrue(s, TerminalPaths.candidate(s))
        }
    }

    @Test fun wordsNumbersAndAddressesAreNot() {
        for (s in listOf(
            "hello", "README.md", "3.14", "1/2.5", "and/or", "TCP/IP", "km/h", "/help", "/", "~", "./", "..",
            "https://example.com/a.png", "www.example.com/a.png", "a\nb.txt", "--out=/tmp/x.txt", "\$HOME/x.txt",
            "github.com/user/repo", "a//b.txt", "*.txt", "/tmp/*.log",
        )) {
            assertFalse(s, TerminalPaths.candidate(s))
        }
    }

    @Test fun findsPathsInText() {
        assertEquals(listOf("/tmp/result.png"), paths("created /tmp/result.png, done"))
        assertEquals(listOf("./output.png"), paths("**./output.png**"))
        assertEquals(listOf("src/main.zig"), paths("(src/main.zig:42:7)"))
        assertEquals(listOf("./my file.png"), paths("see './my file.png' now"))
        assertEquals(listOf("~/notes/todo.md", "../lib/x.kt"), paths("~/notes/todo.md and ../lib/x.kt"))
        assertEquals(emptyList<String>(), paths("it's 10 MB/s and/or 1/2 of /help, don't"))
    }

    @Test fun keepsTheLineApart() {
        val found = TerminalPaths.find(listOf("edit src/rex/server.zig:417-430 now"), emptyList()).single()
        assertEquals("src/rex/server.zig", found.path)
        assertEquals(417, found.line)
        assertNull(found.column)
        val withColumn = TerminalPaths.find(listOf("at ./a/b.kt:12:5: error"), emptyList()).single()
        assertEquals("./a/b.kt", withColumn.path)
        assertEquals(12, withColumn.line)
        assertEquals(5, withColumn.column)
        // The whole of what was written takes taps, line number included.
        assertEquals(listOf(Segment(0, 3, 15)), withColumn.segments)
    }

    @Test fun webAddressesAreNotPaths() {
        assertEquals(emptyList<String>(), paths("open https://example.com/a/b.png now"))
    }

    @Test fun joinsAPathWrappedOntoTheNextRow() {
        val found = TerminalPaths.find(listOf("see src/lo", "ng.png  "), listOf(true, false)).single()
        assertEquals("src/long.png", found.path)
        assertEquals(listOf(Segment(0, 4, 9), Segment(1, 0, 5)), found.segments)
        // Without the wrap they are two separate words, and neither is a path.
        assertEquals(emptyList<String>(), paths("see src/lo", "ng.png  "))
    }

    @Test fun readsProgramLinksToFiles() {
        fun file(href: String) = TerminalPaths.fromHref(href)
        assertEquals(TerminalPaths.FileLink("src/main.zig", null), file("src/main.zig"))
        assertEquals(TerminalPaths.FileLink("src/main.zig", 42), file("src/main.zig:42"))
        assertEquals(TerminalPaths.FileLink("main.zig", 42), file("main.zig:42-50"))
        assertEquals(TerminalPaths.FileLink("src/main.zig", 42), file("src/main.zig#L42-L50"))
        assertEquals(TerminalPaths.FileLink("./my notes/a.md", null), file("./my%20notes/a.md"))
        assertEquals(TerminalPaths.FileLink("/home/me/a b.png", null), file("file:///home/me/a%20b.png"))
        assertEquals(TerminalPaths.FileLink("/tmp/x.txt", 3), file("file://host/tmp/x.txt#L3"))
        assertNull(file("https://example.com/a.png"))
        assertNull(file("mailto:me@example.com"))
        assertNull(file("vscode://file/tmp/x"))
        assertNull(file("#section"))
    }

    // Forms the hold-to-preview path finder of 0.2.22 read, which a tap still finds. Its bare
    // names, such as README.md, are left out on purpose: a tap would open words by mistake.
    @Test fun readsWhatTheOlderPathFinderRead() {
        assertEquals(listOf("docs/guide.md"), paths("see (docs/guide.md), then go"))
        assertEquals(listOf("my notes/to do.txt"), paths("open 'my notes/to do.txt' now"))
        val found = TerminalPaths.find(listOf("error in src/main.kt:42: unexpected token"), emptyList()).single()
        assertEquals("src/main.kt", found.path)
        assertEquals(42, found.line)
        val wrapped = TerminalPaths.find(listOf("at app/src/main/java/de", "v/compy/Main.kt:7 here "), listOf(true, false)).single()
        assertEquals("app/src/main/java/dev/compy/Main.kt", wrapped.path)
        assertEquals(7, wrapped.line)
        assertEquals(TerminalPaths.FileLink("/home/me/my work/a.kt", null), TerminalPaths.fromHref("file:///home/me/my%20work/a.kt"))
        assertEquals(TerminalPaths.FileLink("/home/me/a.kt", 42), TerminalPaths.fromHref("file://laptop/home/me/a.kt#L42-L50"))
    }
}
