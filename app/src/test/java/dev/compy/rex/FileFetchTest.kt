package dev.compy.rex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FileFetchTest {
    @Test
    fun keepsANameFromAHostToOnePartOfAPath() {
        assertEquals("notes.md", safeFetchName("notes.md"))
        assertEquals(".env", safeFetchName(".env"))
        assertEquals("a b.txt", safeFetchName(" a b.txt "))
        // Nothing that climbs out of the folder it is saved in, or splits into two.
        assertNull(safeFetchName(".."))
        assertNull(safeFetchName("."))
        assertEquals("..etcpasswd", safeFetchName("../etc/passwd"))
        assertEquals("ab", safeFetchName("a\\b"))
        assertEquals("tab.txt", safeFetchName("ta\tb.txt"))
        assertNull(safeFetchName(""))
        assertNull(safeFetchName("\n"))
    }

    @Test
    fun joinsAFolderAndAName() {
        assertEquals("/home/z/notes.md", joinPath("/home/z", "notes.md"))
        assertEquals("/notes.md", joinPath("/", "notes.md"))
    }

    @Test
    fun saysASizeInTheUnitThatReadsBest() {
        assertEquals("812 B", sizeText(812))
        assertEquals("4 KB", sizeText(4 * 1024 + 100))
        assertEquals("4.2 MB", sizeText((4.2 * 1024 * 1024).toLong()))
        assertEquals("1.50 GB", sizeText(3L * 1024 * 1024 * 1024 / 2))
    }

    @Test
    fun saysHowADownloadIsGoingAndHowItEnded() {
        assertEquals("big.bin · 4.0 MB of 20.0 MB", FetchProgress("big.bin", false, 0, 0, 4L * 1024 * 1024, 20L * 1024 * 1024).summary())
        assertEquals("big.bin · 12 KB", FetchProgress("big.bin", false, 0, 0, 12 * 1024, -1).summary())
        assertEquals("work · 3 files so far", FetchProgress("work", true, 3, 0, 10, 20).summary())
        assertEquals("Saved to Downloads: notes.md", Fetched("notes.md", false, 1, 0).summary())
        assertEquals("Saved to Downloads: work, 4 files. 1 item couldn't be read and was left out", Fetched("work", true, 4, 1).summary())
        assertEquals("Saved to Downloads: work, 1 file. 2 items couldn't be read and were left out", Fetched("work", true, 1, 2).summary())
    }

    @Test
    fun opensADataStreamWithItsTicket() {
        val hello = dataHello("AAECAwQFBgcICQoLDA0ODw")!!
        assertEquals(17, hello.size)
        assertEquals(1, hello[0].toInt())
        assertEquals((0..15).toList(), hello.drop(1).map { it.toInt() })
        assertNull(dataHello("too-short"))
        assertNull(dataHello("not base64 !!"))
    }
}
