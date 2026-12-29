package dev.compy.ui.common

import androidx.compose.ui.graphics.Color
import dev.compy.rex.stream.TerminalColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class PaneThemeTest {
    @Test fun paneKeepsTerminalBackgroundAndTextWithoutAppShading() {
        for ((bg, fg) in listOf(0xff161616 to 0xffededed, 0xfff8f5ef to 0xff282828)) {
            val colors = TerminalColors(fg.toInt(), bg.toInt(), 0, null)
            val pane = schemeFromTerminal(colors, pane = true)
            assertEquals(Color(bg), pane.surface)
            assertEquals(Color(fg), pane.onSurface)
            assertNotEquals(schemeFromTerminal(colors, amoled = true).surface, pane.surface)
        }
    }
}
