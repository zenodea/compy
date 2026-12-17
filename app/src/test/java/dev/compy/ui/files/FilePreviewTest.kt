package dev.compy.ui.files

import dev.compy.data.MAX_RECENT_FOLDERS
import dev.compy.rex.files.FetchProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import dev.compy.ui.common.TransferBar
import dev.compy.ui.common.downloadBar

class FilePreviewTest {
    @Test fun readsTextAsLinesWithoutAnEmptyLastOne() {
        assertEquals(listOf("one", "two"), PaneFiles.textPreview("one\r\ntwo\n".toByteArray(), cut = false, line = null).lines)
        assertEquals(listOf(""), PaneFiles.textPreview(ByteArray(0), cut = false, line = null).lines)
        assertEquals(listOf("red"), PaneFiles.textPreview("\u001b[31mred\u001b[0m".toByteArray(), cut = false, line = null).lines)
    }

    @Test fun drawsAPageAtTheSheetsWidth() {
        // A US Letter page, 612 by 792 points, on a phone 1080 pixels wide with room for 1200 down.
        assertEquals(1080 to 1397, pdfPageSize(612, 792, 1080, 1500))
        // Too tall for the room: narrower, so all of it shows.
        assertEquals(927 to 1200, pdfPageSize(612, 792, 1080, 1200))
        // A slide is wider than tall.
        assertEquals(1080 to 607, pdfPageSize(960, 540, 1080, 1200))
    }

    @Test fun neverDrawsAHugePage() {
        val (w, h) = pdfPageSize(612, 792, 10_000, 10_000)!!
        assertEquals(1582 to 2048, w to h)
    }

    @Test fun refusesPagesNoScreenCanShow() {
        assertNull(pdfPageSize(0, 792, 1080, 1200))
        assertNull(pdfPageSize(612, -1, 1080, 1200))
        assertNull(pdfPageSize(10, 100_000, 1080, 1200))
        assertNull(pdfPageSize(100_000, 10, 1080, 1200))
        assertNull(pdfPageSize(612, 792, 0, 1200))
    }

    @Test fun saysWhichPage() {
        assertEquals("Page 2 of 14", pageText(1, 14))
    }

    @Test fun keepsRecentFoldersNewestFirstOnceEach() {
        val list = withRecentFolder(listOf("/a", "/b"), "/b/")
        assertEquals(listOf("/b", "/a"), list)
        assertEquals(listOf("/"), withRecentFolder(emptyList(), "/"))
        // A relative path means nothing once the pane has moved on.
        assertEquals(listOf("/a"), withRecentFolder(listOf("/a"), "src"))
        val many = (1..30).fold(emptyList<String>()) { acc, n -> withRecentFolder(acc, "/f$n") }
        assertEquals(MAX_RECENT_FOLDERS, many.size)
        assertEquals("/f30", many.first())
    }

    @Test fun namesARecentFolderShortly() {
        val recent = listOf("/home/z/app/src", "/home/z/web/src", "/home/z/notes", "/home/z", "/")
        assertEquals("app/src", recentLabel("/home/z/app/src", recent, "/home/z"))
        assertEquals("notes", recentLabel("/home/z/notes", recent, "/home/z"))
        assertEquals("~", recentLabel("/home/z", recent, "/home/z"))
        assertEquals("/", recentLabel("/", recent, "/home/z"))
        assertEquals("etc", recentLabel("/etc", recent, null))
    }

    @Test fun splitsTheEditorCommandIntoWords() {
        assertEquals(listOf("nvim", "+12", "/a/my file.kt"), editorArgs("nvim", "/a/my file.kt", 12))
        assertEquals(listOf("nvim", "/a/b.kt"), editorArgs("  ", "/a/b.kt", null))
        assertEquals(listOf("code", "--wait", "/a/b.kt"), editorArgs("code --wait", "/a/b.kt", 0))
        assertEquals(listOf("my editor", "-n", "it's"), splitWords("\"my editor\" -n it\\'s"))
        assertEquals(listOf("a b", "c\"d", ""), splitWords("'a b' \"c\\\"d\" ''"))
        // The path is one argument whatever it holds, and is never read by a shell.
        assertEquals("/x/\$HOME `rm` 'q'.txt", editorArgs("vim", "/x/\$HOME `rm` 'q'.txt", null).last())
    }

    @Test fun aFilesBarFillsAndAFoldersOnlyMoves() {
        assertEquals(TransferBar.Part(0.25f), downloadBar(FetchProgress("big.bin", false, 0, 0, 25, 100)))
        assertEquals(TransferBar.Unknown, downloadBar(FetchProgress("big.bin", false, 0, 0, 25, -1)))
        assertEquals(TransferBar.Unknown, downloadBar(FetchProgress("work", true, 3, 0, 25, 100, "a.txt")))
    }
}
