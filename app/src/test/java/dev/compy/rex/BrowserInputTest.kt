package dev.compy.rex

import dev.compy.term.GhosttyTerminal
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserInputTest {
    @Test fun onlyFullAsciiHttpAddressesFitForTheTerminalEditor() {
        assertTrue(browserAddress("https://example.org/a%20b?x=1&y=2#fragment"))
        assertTrue(browserAddress("http://localhost:8080/"))
        assertTrue(browserAddress("https://[::1]/"))
        assertTrue(browserAddress("https://example.org/".padEnd(4096, 'x')))
        for (text in listOf(
            "", "example.org", "//example.org", "file:///tmp", "javascript:alert(1)", "http:/example.org",
            "https://", "https://example.org:65536", "https://host@other.host", "https://host\\path",
            "https://host/word word", "https://host/é", "https://host/\u001b[201~", "https://host/\r\n",
            "https://host/\u000c", "https://host/\u007f", "https://host/\u009b", "https://host/".padEnd(4097, 'x'),
        )) assertFalse(text, browserAddress(text))
    }

    @Test fun aBrowserMustStillBeTheFocusedVisibleTerminalInTheActiveWindow() {
        val web = BlockInfo("b", "Browser", "dev.renux.web", "dev.renux.web.browser", null, terminalUi = true)
        fun target(window: WindowView) = SessionView(1, "s", "", "b", listOf(window)).isBrowserTarget("s", "b")
        val window = web.asWindow()
        assertTrue(target(window))
        assertFalse(target(window.copy(id = "another")))
        assertFalse(target(window.copy(focusedBlockId = "another")))
        assertFalse(target(window.copy(zoomedBlockId = "another")))
        assertFalse(target(window.copy(layers = listOf(window.layers.single().copy(minimized = true)))))
        assertFalse(target(web.copy(creator = "com.superlogical.terminal").asWindow()))
        assertFalse(target(web.copy(flavor = WindowType.Browser.flavor).asWindow()))
        assertFalse(target(web.copy(terminalUi = false).asWindow()))
        assertFalse(SessionView(1, "other", "", "b", listOf(window)).isBrowserTarget("s", "b"))
    }

    @Test fun theLastPtyRowMustShowTheExpectedEditorBeforePasteOrEnter() {
        val meta = IntArray(GhosttyTerminal.META_COUNT)
        meta[GhosttyTerminal.META_COLS] = 24
        meta[GhosttyTerminal.META_ROWS] = 3
        val cells = IntArray(24 * 3 * GhosttyTerminal.CELL_INTS)
        fun show(text: String) {
            cells.fill(0)
            text.forEachIndexed { i, c -> cells[(48 + i) * GhosttyTerminal.CELL_INTS] = c.code }
        }
        val address = "https://example.org/1234567"
        show("Ctrl+L URL")
        assertFalse(addressShown(meta, cells, ""))
        show("URL (HTTP/S) > _extra_")
        assertFalse(addressShown(meta, cells, ""))
        show("URL (HTTP/S) > _")
        assertTrue(addressShown(meta, cells, ""))
        assertFalse(addressShown(meta, cells, address))
        show("URL (HTTP/S) > 1234567_")
        assertTrue(addressShown(meta, cells, address))
        assertFalse(addressShown(meta, cells, address + "8"))
        assertFalse(addressShown(meta, cells, ""))
    }
}
