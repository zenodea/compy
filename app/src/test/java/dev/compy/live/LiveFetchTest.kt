package dev.compy.live

import dev.compy.rex.files.FetchFile
import dev.compy.rex.files.FetchProgress
import dev.compy.rex.files.FetchSink
import dev.compy.rex.RexError
import dev.compy.rex.files.fetchPath
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.OutputStream
import java.nio.file.Files

/** Fetches real files and folders from a live Rex server with the code the app uses. */
class LiveFetchTest {
    /** A folder on this machine standing in for the phone's Downloads. */
    private class FolderSink(val root: File) : FetchSink {
        override fun folder(name: String): String = generateSequence(1) { it + 1 }.map { if (it == 1) name else "$name ($it)" }.first { !File(root, it).exists() }

        override fun create(under: List<String>, name: String): FetchFile {
            val dir = under.fold(root) { at, part -> File(at, part) }.also { it.mkdirs() }
            val file = File(dir, name)
            return object : FetchFile {
                override val out: OutputStream = file.outputStream()
                override fun keep() = Unit
                override fun discard() {
                    file.delete()
                }
            }
        }
    }

    private fun fetch(path: String, sink: FolderSink, seen: MutableList<FetchProgress> = mutableListOf()) = runBlocking {
        val pane = LiveRex.pane()
        fetchPath(LiveRex.http, LiveRex.require(), "test", pane.sessionId, pane.blockId, path, sink) { synchronized(seen) { seen += it } }
    }

    @Test
    fun bringsAFileLargerThanAPreviewTakes() {
        LiveRex.require()
        val host = Files.createTempDirectory("compy-host").toFile()
        val here = Files.createTempDirectory("compy-here").toFile()
        // 20 MB, past the 16 a preview reads, and not all one byte.
        val big = ByteArray(20 * 1024 * 1024) { (it * 31 + it / 4096).toByte() }
        File(host, "big.bin").writeBytes(big)
        val seen = mutableListOf<FetchProgress>()
        val fetched = fetch(File(host, "big.bin").path, FolderSink(here), seen)
        assertEquals("big.bin", fetched.name)
        assertFalse(fetched.folder)
        assertEquals(1, fetched.files)
        assertArrayEquals(big, File(here, "big.bin").readBytes())
        assertEquals(big.size.toLong(), seen.last().bytes)
        assertEquals(big.size.toLong(), seen.last().total)
    }

    @Test
    fun bringsAFolderWithTheFoldersInsideIt() {
        LiveRex.require()
        val host = Files.createTempDirectory("compy-host").toFile()
        val here = Files.createTempDirectory("compy-here").toFile()
        val work = File(host, "work").also { File(it, "src/deep").mkdirs() }
        File(work, "notes.md").writeText("notes")
        File(work, "empty.txt").writeText("")
        File(work, "src/main.kt").writeText("fun main() {}")
        File(work, "src/deep/data.bin").writeBytes(ByteArray(70_000) { it.toByte() })
        // A link back up the tree, which would never end if it were followed.
        Files.createSymbolicLink(File(work, "src/loop").toPath(), work.toPath())
        val fetched = fetch(work.path, FolderSink(here))
        assertTrue(fetched.folder)
        assertEquals("work", fetched.name)
        assertEquals(4, fetched.files)
        assertEquals(1, fetched.skipped)
        assertEquals("notes", File(here, "work/notes.md").readText())
        assertEquals(0L, File(here, "work/empty.txt").length())
        assertEquals("fun main() {}", File(here, "work/src/main.kt").readText())
        assertArrayEquals(ByteArray(70_000) { it.toByte() }, File(here, "work/src/deep/data.bin").readBytes())
        assertFalse(File(here, "work/src/loop").exists())
        // A second fetch lands beside the first, not in it.
        assertEquals("work (2)", fetch(work.path, FolderSink(here)).name)
        assertEquals("notes", File(here, "work (2)/notes.md").readText())
    }

    @Test
    fun saysSoWhenThereIsNothingAtThePath() {
        LiveRex.require()
        val here = Files.createTempDirectory("compy-here").toFile()
        val error = assertThrows(RexError::class.java) { fetch("/no/such/place-${System.nanoTime()}", FolderSink(here)) }
        assertTrue(error.message, error.message!!.contains("no file or folder"))
        assertEquals(0, here.list()!!.size)
    }
}
