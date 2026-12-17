package dev.compy.rex.files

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
        assertEquals("Saved to Downloads: notes.md", Fetched("notes.md", false, 1, 0).summary())
        assertEquals("Saved to Downloads: work, 4 files. 1 item couldn't be read and was left out", Fetched("work", true, 4, 1).summary())
        assertEquals("Saved to Downloads: work, 1 file. 2 items couldn't be read and were left out", Fetched("work", true, 1, 2).summary())
    }

    @Test
    fun saysWhatIsArrivingUnderTheName() {
        assertEquals("4.0 MB of 20.0 MB", FetchProgress("big.bin", false, 0, 0, 4L * 1024 * 1024, 20L * 1024 * 1024).detail())
        assertEquals("Starting…", FetchProgress("big.bin", false, 0, 0, 0, -1).detail())
        assertEquals("12 KB", FetchProgress("big.bin", false, 0, 0, 12 * 1024, -1).detail())
        assertEquals("3 files · notes.md", FetchProgress("work", true, 3, 0, 10, 20, "notes.md").detail())
        // A large file in a folder says how far along it is, as it takes a while.
        assertEquals("1 file · big.bin, 4.0 MB of 20.0 MB", FetchProgress("work", true, 1, 0, 4L * 1024 * 1024, 20L * 1024 * 1024, "big.bin").detail())
        assertEquals("big.bin, 4.0 MB of 20.0 MB", FetchProgress("work", true, 0, 0, 4L * 1024 * 1024, 20L * 1024 * 1024, "big.bin").detail())
    }

    @Test
    fun saysWhatWasKeptWhenAFolderStoppedEarly() {
        assertEquals(". 12 files were saved to Downloads/work", FetchProgress("work", true, 12, 0, 0, 0).keptText())
        assertEquals(". 1 file was saved to Downloads/work", FetchProgress("work", true, 1, 0, 0, 0).keptText())
        assertEquals("", FetchProgress("work", true, 0, 0, 0, 0).keptText())
        assertEquals("", FetchProgress("big.bin", false, 0, 0, 0, 0).keptText())
        assertEquals("", (null as FetchProgress?).keptText())
    }
}
