package dev.compy.rex

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockUiTest {
    @Test fun windowCreationOnlyOffersAdvertisedInteractiveTypes() {
        val host = Json.parseToJsonElement("""{"creators":[
            {"flavors":[{"flavor":"com.superlogical.fs.fs"},{"flavor":"com.superlogical.fs.browser"}]},
            {"flavors":[{"flavor":"com.superlogical.viewer.file"}]},
            {"flavors":[{"flavor":"com.superlogical.terminal.shell"}]}
        ]}""")
        assertEquals(listOf(WindowType.Shell, WindowType.Browser, WindowType.Viewer), windowTypes(host))
        val oldHost = Json.parseToJsonElement("""{"creators":[{"flavors":[{"flavor":"com.superlogical.fs.fs"}]}]}""")
        assertEquals(emptyList<WindowType>(), windowTypes(oldHost))
    }

    @Test fun unnamedFileWindowsShowTheirTypeWithoutReplacingExplicitLabels() {
        val pane = BlockInfo("b", "", "com.superlogical.fs", WindowType.Browser.flavor, null)
        assertEquals("File browser", pane.asWindow().displayTitle(emptyMap()))
        assertEquals("File viewer", pane.copy(flavor = WindowType.Viewer.flavor).asWindow().displayTitle(emptyMap()))
        assertEquals("Project", pane.copy(label = "Project").asWindow().displayTitle(emptyMap()))
    }

    @Test fun terminalUiDoesNotImplyAShell() {
        val blocks = parseDetachedBlocks(Json.parseToJsonElement("""[
            {"block_id":"shell","creator_name":"com.superlogical.terminal"},
            {"block_id":"viewer","creator_name":"com.superlogical.viewer","ui":["other","terminal"]},
            {"block_id":"browser","creator_name":"com.superlogical.fs","ui":["terminal"]},
            {"block_id":"other","creator_name":"com.superlogical.fs"}
        ]"""))
        assertEquals(listOf("shell"), blocks.filter { it.isShell }.map { it.id })
        assertEquals(listOf("shell", "viewer", "browser"), blocks.filter { it.hasTerminalUi }.map { it.id })
    }

    @Test fun focusedViewerInASplitIsNotAnUploadTarget() {
        val view = parseView(Json.parseToJsonElement("""{"session_id":"s","windows":[{
            "window_id":"w","focused_block_id":"viewer","layers":[{"blocks":[
                {"block_id":"shell","creator_name":"com.superlogical.terminal","label":"Shell"},
                {"block_id":"viewer","creator_name":"com.superlogical.viewer","flavor":"com.superlogical.viewer.file","ui":["terminal"]}
            ]}]
        }]}"""))!!
        val window = view.windows.single()
        assertEquals("File viewer", window.displayTitle(emptyMap()))
        assertTrue(window.focusedBlock!!.hasTerminalUi)
        assertFalse(view.isShell("viewer"))
        assertTrue(view.isShell("shell"))
    }
}
