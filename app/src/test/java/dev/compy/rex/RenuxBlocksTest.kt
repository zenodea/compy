package dev.compy.rex

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RenuxBlocksTest {
    @Test fun browserIsNotTheFileBrowserAndNeitherItNorMarkdownFallsBackToShell() {
        val host = Json.parseToJsonElement("""{"creators":[{"flavors":[
            {"flavor":"com.superlogical.terminal.shell"},{"flavor":"com.superlogical.fs.browser"},
            {"flavor":"dev.renux.nvim.editor"},{"flavor":"dev.renux.yazi.browser"},
            {"flavor":"dev.renux.lazygit.repository"},{"flavor":"dev.renux.markdown.document"},
            {"flavor":"dev.renux.web.browser"},{"flavor":"dev.renux.system.monitor"}]}]}""")
        val all = blockChoices(windowTypes(host))
        assertEquals(WindowType.entries.toSet() - WindowType.Viewer, all.map { it.type }.toSet())
        assertTrue(all.none { it.viaTerminal })
        val legacy = blockChoices(listOf(WindowType.Shell))
        assertEquals(setOf(WindowType.Nvim, WindowType.Lazygit, WindowType.Yazi, WindowType.System),
            legacy.filter { it.viaTerminal }.map { it.type }.toSet())
        assertTrue(blockChoices(emptyList()).isEmpty())
    }

    @Test fun unavailableCreatorsDoNotOverrideTerminalFallbacks() {
        val reply = Json.parseToJsonElement("""{"creators":[
            {"flavors":[{"flavor":"com.superlogical.terminal.shell"}]},
            {"availability":{"state":"unavailable"},"flavors":[{"flavor":"dev.renux.nvim.editor"},
              {"flavor":"dev.renux.markdown.document"},{"flavor":"dev.renux.web.browser"}]}]}""")
        assertEquals(listOf(WindowType.Shell), windowTypes(reply))
        assertTrue(blockChoices(windowTypes(reply)).single { it.type == WindowType.Nvim }.viaTerminal)
    }

    @Test fun terminalUiDoesNotMakeReaderOrBrowserAPasteTarget() {
        for (type in listOf(WindowType.Markdown, WindowType.Web)) {
            val block = BlockInfo("b", "", type.flavor.substringBeforeLast('.'), type.flavor, null, terminalUi = true)
            assertTrue(block.hasTerminalUi)
            assertFalse(block.acceptsSharedText)
        }
    }

    @Test fun eachCreatorReceivesOnlyItsOwnOptions() {
        val folder = "/project/with spaces;echo"
        fun block(type: WindowType) = BlockLaunch(type).layout(folder)["block"]!!.jsonObject
        assertFalse(block(WindowType.Web).containsKey("options"))
        assertEquals("dev.renux.web.browser", block(WindowType.Web)["flavor"].str())
        assertEquals(buildJsonObject { put("cwd", folder) }, block(WindowType.Markdown)["options"])
        assertEquals(buildJsonObject { put("working_dir", folder) }, block(WindowType.Browser)["options"])
        assertEquals(buildJsonObject { put("path", folder) }, block(WindowType.Viewer)["options"])
        val terminal = BlockLaunch(WindowType.Nvim, true).layout(folder)["block"]!!.jsonObject
        assertEquals(WindowType.Shell.flavor, terminal["flavor"].str())
        assertEquals(Json.parseToJsonElement("""{"shell":"none","cwd":"$folder","command":["nvim"]}"""), terminal["options"])
    }

    @Test fun revisionOnlyRepliesKeepTheSameDocument() {
        val initial = markdownPage(Json.parseToJsonElement("""{"revision":"a","path":"/work/docs/a.md","markdown":"# Hi"}"""), null)
        assertSame(initial, markdownPage(Json.parseToJsonElement("""{"revision":"a"}"""), initial))
        assertEquals("/work/docs/b.md", initial.sibling("b.md#notes"))
        assertThrows(IllegalArgumentException::class.java) { initial.sibling("https://other.host/b.md") }
        assertThrows(IllegalStateException::class.java) { markdownPage(Json.parseToJsonElement("""{"revision":"b"}"""), initial) }
        val next = markdownPage(Json.parseToJsonElement("""{"revision":"b","markdown":"","heading":"Intro"}"""), initial)
        assertEquals("", next.source)
        assertEquals("Intro", next.heading)
        assertThrows(IllegalArgumentException::class.java) {
            markdownPage(buildJsonObject { put("revision", "c"); put("markdown", "é".repeat(65537)) }, initial)
        }
    }
}
