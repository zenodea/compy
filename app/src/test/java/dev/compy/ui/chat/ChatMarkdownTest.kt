package dev.compy.ui.chat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatMarkdownTest {
    @Test fun splitsBlocks() {
        val blocks = markdownBlocks(
            """
            ## Plan
            First line
            still first

            - one
              - nested
            1. numbered
            ```kotlin
            val x = 1
            ```
            > quoted
            """.trimIndent(),
        )
        assertEquals(
            listOf(
                MdBlock.Heading(2, "Plan"),
                MdBlock.Paragraph("First line\nstill first"),
                MdBlock.Item("•", 0, "one"),
                MdBlock.Item("•", 1, "nested"),
                MdBlock.Item("1.", 0, "numbered"),
                MdBlock.Code("val x = 1", "kotlin"),
                MdBlock.Quote("quoted"),
            ),
            blocks,
        )
    }

    @Test fun linesUpTables() {
        val blocks = markdownBlocks("| a | long |\n|---|---|\n| bb | c |")
        assertEquals("a   long\nbb  c", (blocks.single() as MdBlock.Table).aligned())
    }

    @Test fun stripsInlineMarks() {
        val text = inlineMarkdown("Run `ls`, **then** *look* at [docs](https://x.dev) or snake_case_name", Color.Gray, Color.Blue)
        assertEquals("Run ls, then look at docs or snake_case_name", text.text)
    }

    @Test fun leavesUnderscoresInNamesAlone() {
        val text = inlineMarkdown("_private_var and foo__bar__baz but _this_ and __that__", Color.Gray, Color.Blue)
        assertEquals("_private_var and foo__bar__baz but this and that", text.text)
    }

    @Test fun plainWebLinksAreStyledAndKeepBalancedDelimiters() {
        val raw = "See (https://x.dev/wiki/a_(b)), http://127.0.0.1:8731/?v=3#D+E and www.example.org."
        for (text in listOf(linkedText(raw, Color.Blue), inlineMarkdown(raw, Color.Gray, Color.Blue))) {
            assertEquals(raw, text.text)
            val links = text.getLinkAnnotations(0, text.length).map { it.item as LinkAnnotation.Url }
            assertEquals(listOf("https://x.dev/wiki/a_(b)", "http://127.0.0.1:8731/?v=3#D+E", "https://www.example.org"), links.map { it.url })
            assertEquals(Color.Blue, links.first().styles?.style?.color)
            assertEquals(androidx.compose.ui.text.style.TextDecoration.Underline, links.first().styles?.style?.textDecoration)
        }
    }

    @Test fun formattedDownloadsAndCodeUrlsAreTappableButNotCredentialsOrFiles() {
        val text = inlineMarkdown("[**Download APK**](https://x.dev/app.apk) `https://x.dev/a_b` file:///tmp/x https://a@b.dev", Color.Gray, Color.Blue)
        assertEquals("Download APK https://x.dev/a_b file:///tmp/x https://a@b.dev", text.text)
        assertEquals(listOf("https://x.dev/app.apk", "https://x.dev/a_b"), text.getLinkAnnotations(0, text.length).map { (it.item as LinkAnnotation.Url).url })
    }

    @Test fun onlyWebLinksOpen() {
        val text = inlineMarkdown("[docs](https://x.dev \"Docs\") and [file](file:///etc/passwd)", Color.Gray, Color.Blue)
        assertEquals("docs and file", text.text)
        val links = text.getLinkAnnotations(0, text.length).map { (it.item as LinkAnnotation.Url).url }
        assertEquals(listOf("https://x.dev"), links)
    }

    @Test fun imageTextNeverOpensANetworkLink() {
        val text = inlineMarkdown("![Diagram](https://example.org/pic.jpg) [wiki](https://example.org/a_(b))", Color.Gray, Color.Blue)
        assertEquals("Diagram wiki", text.text)
        val links = text.getLinkAnnotations(0, text.length).map { (it.item as LinkAnnotation.Url).url }
        assertEquals(listOf("https://example.org/a_(b)"), links)
    }

    @Test fun rejectsMalformedOrMisleadingWebAddresses() {
        val text = inlineMarkdown("[a](https:///empty) [b](https://example.com@other.example) [c](data:text/html,abc)", Color.Gray, Color.Blue)
        assertEquals("a b c", text.text)
        assertEquals(0, text.getLinkAnnotations(0, text.length).size)
    }

    @Test fun aLinkStartsAtItsOwnBracket() {
        val text = inlineMarkdown("- [x] see arr[0] and [docs](https://x.dev)", Color.Gray, Color.Blue)
        assertEquals("- [x] see arr[0] and docs", text.text)
    }
}
