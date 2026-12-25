package dev.compy.rex

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserInputTest {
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
}
