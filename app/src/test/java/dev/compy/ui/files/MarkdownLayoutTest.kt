package dev.compy.ui.files

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.style.TextAlign
import dev.compy.ui.chat.MdBlock
import dev.compy.ui.chat.inlineMarkdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownLayoutTest {
    @Test fun understandsTasksRulesQuotesAndFences() {
        val page = MarkdownLayout(
            """
            Plan
            ====
            - [x] publish
              - [ ] announce
            * * *
            > first
            > second
            ~~~~sh
            ~~~
            echo done
            ~~~~
            ```
            # not a heading
            """.trimIndent(),
        )
        assertEquals(
            listOf(
                MdBlock.Heading(1, "Plan"),
                MdBlock.Item("•", 0, "publish", true),
                MdBlock.Item("•", 1, "announce", false),
                MdBlock.Rule,
                MdBlock.Quote("first\nsecond"),
                MdBlock.Code("~~~\necho done", "sh"),
                MdBlock.Code("# not a heading"),
            ),
            page.blocks,
        )
        assertNull(page.headingIndex("not a heading"))
    }

    @Test fun supportsUnframedTablesAndEscapedPipes() {
        val page = MarkdownLayout("Name | Description | Total\n:--- | :---: | ---:\nA \\| B | **Both** | 3\n\n| just text")
        val table = page.blocks.first() as MdBlock.Table
        assertEquals(listOf(TextAlign.Start, TextAlign.Center, TextAlign.End), table.alignment)
        assertEquals(listOf("A \\| B", "**Both**", "3"), table.rows[1])
        assertEquals(MdBlock.Paragraph("| just text"), page.blocks.last())
    }

    @Test fun headingsAcceptLabelsSlugsAndDuplicateAnchors() {
        val page = MarkdownLayout("# **The** big `idea`!\n\n## Café notes\n\n## Café notes")
        assertEquals(0, page.headingIndex("The big idea!"))
        assertEquals(0, page.headingIndex("#the-big-idea"))
        assertEquals(1, page.headingIndex("Café notes"))
        assertEquals(2, page.headingIndex("café-notes-1"))
        assertNull(page.headingIndex("other"))
    }

    @Test fun liveEditsKeepKeysStableAndDuplicatesDistinct() {
        val page = MarkdownLayout("hello\n\nhello")
        val changed = MarkdownLayout("# New\n\nhello\n\nhello")
        assertNotEquals(page.keys[0], page.keys[1])
        assertEquals(page.keys[1], changed.keys[2])
        assertTrue(MarkdownLayout("\n \n").blocks.isEmpty())
    }

    @Test fun wrapsProseAndLongCodeWithoutLosingCharacters() {
        val page = MarkdownLayout("soft\nwrap  \nhard\n\n- bullet\n  continued")
        assertEquals(MdBlock.Paragraph("soft wrap  \nhard"), page.blocks.first())
        assertEquals(MdBlock.Item("•", 0, "bullet continued"), page.blocks.last())
        val long = "a".repeat(4095) + "😀" + "b".repeat(5000) + "\nline".repeat(500)
        val code = MarkdownLayout("```\n$long\n```").blocks.map { (it as MdBlock.Code).text }
        assertTrue(code.size > 1)
        assertTrue(code.none { it.last().isHighSurrogate() })
        assertEquals(long, code.joinToString(""))
    }

    @Test fun resolvesOnlyRelativeMarkdownAndLocalAnchors() {
        assertEquals("../guide/My notes.MD#part-2", documentDestination("../guide/My%20notes.MD#part-2"))
        assertEquals("./C++.markdown", documentDestination("./C++.markdown"))
        assertEquals("#Café notes", documentDestination("#Caf%C3%A9%20notes"))
        for (url in listOf("", "#", "https://host/page.md", "//host/page.md", "/abs.md", "file:///page.md", "javascript:go.md",
            "~/private.md", "a.md?x=y", "foo.kt", "%2Fprivate.md", "invalid%zzz.md", "%0D%0A.md", "a%23b.md", "x%5Cy.md", "a%3Ab.md")) {
            assertNull(url, documentDestination(url))
        }
    }

    @Test fun nestedLinksAreInertUntilActivated() {
        val actions = mutableListOf<String>()
        val text = inlineMarkdown("**[Guide](guide.md)** ![hidden](https://example.org) [x](file:///bad.md)", Color.Black, Color.Blue) { url ->
            documentDestination(url)?.let { path -> { actions += path } }
        }
        assertEquals("Guide hidden x", text.text)
        val link = text.getLinkAnnotations(0, text.length).single().item as LinkAnnotation.Clickable
        assertTrue(actions.isEmpty())
        link.linkInteractionListener!!.onClick(link)
        assertEquals(listOf("guide.md"), actions)
    }
}
