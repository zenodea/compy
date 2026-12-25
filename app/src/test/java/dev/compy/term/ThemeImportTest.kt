package dev.compy.term

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeImportTest {
    private fun ok(text: String, name: String = "Test"): ImportedTheme {
        val result = ThemeImport.parse(text, name, "imported:1")
        assertTrue("expected a theme, got $result", result is ThemeImport.Result.Ok)
        return (result as ThemeImport.Result.Ok).theme
    }

    private fun failed(text: String): String {
        val result = ThemeImport.parse(text, "Test", "imported:1")
        assertTrue("expected a refusal, got $result", result is ThemeImport.Result.Failed)
        return (result as ThemeImport.Result.Failed).message
    }

    private val ghostty = """
        # Dracula, as Ghostty ships it
        palette = 0=#21222c
        palette = 1=#ff5555
        palette = 15=#ffffff
        background = #282a36
        foreground = f8f8f2
        cursor-color = #f8f8f2
        cursor-text = #282a36
        selection-background = #44475a
        selection-foreground = #ffffff
        font-family = JetBrains Mono
    """.trimIndent()

    @Test
    fun appColorsOnlyFollowTheTerminalWhenRequested() {
        val imported = ok(ghostty)
        val settings = dev.compy.data.Settings(importedThemes = listOf(imported))
        val terminal = Themes.ENGINE_DEFAULT
        assertEquals(terminal, settings.appPalette(terminal))
        for (id in listOf("compy", "wallpaper")) {
            assertEquals(null, settings.copy(appColors = id).appPalette(terminal))
        }
        for (id in listOf("nord", "dracula", imported.id)) {
            val fixed = settings.copy(appColors = id)
            val expected = Themes.find(id, settings.importedThemes)!!.colors.background
            assertEquals(expected, fixed.appPalette(terminal)?.background)
            assertEquals(expected, fixed.appPalette(null)?.background)
        }
        assertEquals(null, settings.copy(appColors = imported.id, importedThemes = emptyList()).appPalette(terminal))
    }

    @Test
    fun readsGhosttyThemes() {
        val t = ok(ghostty, "Dracula")
        assertEquals("Dracula", t.name)
        assertEquals(0xFF282A36.toInt(), t.background)
        assertEquals(0xFFF8F8F2.toInt(), t.foreground)
        assertEquals(0xFFF8F8F2.toInt(), t.cursor)
        assertEquals(0xFF282A36.toInt(), t.cursorText)
        assertEquals(0xFF44475A.toInt(), t.selectionBackground)
        assertEquals(0xFFFFFFFF.toInt(), t.selectionForeground)
        assertEquals(mapOf(0 to 0xFF21222C.toInt(), 1 to 0xFFFF5555.toInt(), 15 to 0xFFFFFFFF.toInt()), t.palette)
    }

    @Test
    fun readsShortColorsWindowsLineEndsAndAByteOrderMark() {
        val t = ok("﻿background = #000\r\nforeground = #fff\r\npalette = 255=#abc\r\n")
        assertEquals(0xFF000000.toInt(), t.background)
        assertEquals(0xFFFFFFFF.toInt(), t.foreground)
        assertEquals(0xFFAABBCC.toInt(), t.palette[255])
    }

    @Test
    fun refusesGhosttyFilesThatArentThemes() {
        assertEquals("That doesn't look like a Ghostty or iTerm theme", failed("font-size = 14\nwindow-padding-x = 4"))
        assertEquals("Line 2 isn't a Ghostty theme setting", failed("background = #000000\nhello world"))
        assertEquals("Line 1: \"blue\" isn't a color", failed("background = blue"))
        assertEquals("Line 1 has a palette entry Compy can't read", failed("palette = 300=#ffffff"))
        assertEquals("Line 1 has a palette entry Compy can't read", failed("palette = #ffffff"))
        assertEquals("That theme has no foreground color", failed("background = #000000"))
        assertEquals("That theme has no background color", failed("foreground = #000000"))
        assertEquals("That's empty", failed("   \n "))
        assertTrue(failed("\u0000\u0001binary").isNotEmpty())
    }

    private fun color(name: String, r: String, g: String, b: String) = """
        <key>$name</key>
        <dict>
            <key>Alpha Component</key>
            <real>1</real>
            <key>Blue Component</key>
            <real>$b</real>
            <key>Color Space</key>
            <string>sRGB</string>
            <key>Green Component</key>
            <real>$g</real>
            <key>Red Component</key>
            <real>$r</real>
        </dict>
    """

    private fun plist(body: String) = """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
$body
</dict>
</plist>
"""

    @Test
    fun readsItermColors() {
        val text = plist(
            color("Ansi 0 Color", "0", "0", "0") +
                color("Ansi 1 Color", "1", "0", "0") +
                color("Background Color", "0.15686274509803921", "0.16470588235294117", "0.21176470588235294") +
                color("Foreground Color", "0.97254901960784312", "0.97254901960784312", "0.94901960784313721") +
                color("Cursor Color", "1", "1", "1") +
                color("Selection Color", "0.26666666666666666", "0.27843137254901962", "0.35294117647058826") +
                "<!-- a comment --><key>Other</key><array><integer>1</integer><true/></array>",
        )
        val t = ok(text, "Dracula.itermcolors")
        assertEquals("Dracula", t.name)
        assertEquals(0xFF282A36.toInt(), t.background)
        assertEquals(0xFFF8F8F2.toInt(), t.foreground)
        assertEquals(0xFFFFFFFF.toInt(), t.cursor)
        assertEquals(0xFF44475A.toInt(), t.selectionBackground)
        assertEquals(0, t.selectionForeground)
        assertEquals(0xFF000000.toInt(), t.palette[0])
        assertEquals(0xFFFF0000.toInt(), t.palette[1])
    }

    @Test
    fun takesTheDarkCopyWhenThereIsNoPlainOne() {
        val text = plist(color("Background Color (Dark)", "0", "0", "0") + color("Background Color (Light)", "1", "1", "1") + color("Foreground Color", "1", "1", "1"))
        assertEquals(0xFF000000.toInt(), ok(text).background)
    }

    @Test
    fun clampsOutOfRangeParts() {
        val text = plist(color("Background Color", "-3", "2", "0.5") + color("Foreground Color", "1", "1", "1"))
        assertEquals(0xFF00FF80.toInt(), ok(text).background)
    }

    @Test
    fun neverExpandsEntities() {
        val bomb = """<?xml version="1.0"?>
<!DOCTYPE plist [
  <!ENTITY a "aaaaaaaaaa">
  <!ENTITY b "&a;&a;&a;&a;&a;&a;&a;&a;&a;&a;">
]>
<plist><dict><key>&b;</key><string>x</string></dict></plist>"""
        assertEquals("That file declares entities, which Compy won't read", failed(bomb))
        val external = """<?xml version="1.0"?>
<!DOCTYPE plist SYSTEM "file:///etc/passwd">
<plist><dict><key>&xxe;</key><string>x</string></dict></plist>"""
        assertEquals("That file uses an entity Compy won't expand", failed(external))
    }

    @Test
    fun refusesBrokenPlistsWithoutThrowing() {
        val cases = listOf(
            "<plist>",
            "<plist><dict>",
            "<plist><dict><key>Background Color</key>",
            "<plist><dict><key>a</key><dict></plist>",
            "<plist><dict><string>x</string></dict></plist>",
            "<plist></dict></plist>",
            "<html><body>hi</body></html>",
            "<plist><dict><key>a</key><real>1</real></dict></plist>",
            "<",
            "<plist><dict><key>a&#xFFFFFFF;</key><real>1</real></dict></plist>",
            "<plist>" + "<array>".repeat(100) + "</array>".repeat(100) + "</plist>",
            "bplist00\u0000\u0001",
        )
        for (text in cases) failed(text)
    }

    @Test
    fun refusesFilesTooLargeToBeThemes() {
        assertEquals("That file is too large to be a theme", failed("#".repeat(ThemeImport.MAX_BYTES + 1)))
    }

    @Test
    fun cleansNames() {
        assertEquals("Nord", ThemeImport.cleanName("Nord.itermcolors"))
        assertEquals("Imported theme", ThemeImport.cleanName("  \u0007 "))
        assertEquals(ThemeImport.MAX_NAME, ThemeImport.cleanName("x".repeat(500)).length)
    }

    @Test
    fun everyBuiltInThemeIsReadableAndUnique() {
        val ids = Themes.builtIn.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        // Ids older builds saved must still find their themes.
        for (old in listOf("amoled", "paper", "nord", "gruvbox", "dracula", "solarized-dark", "solarized-light")) {
            assertTrue(old, Themes.find(old, emptyList()) != null)
        }
        for (t in Themes.builtIn) {
            val c = t.colors
            val ratio = Contrast.ratio(Contrast.luminance(c.foreground), Contrast.luminance(c.background))
            // Solarized light, at about 4.1, is the lowest of the well-known ones.
            assertTrue("${t.name} text is hard to read: $ratio", ratio >= 4.0)
            assertEquals("${t.name} is filed as dark or light wrongly", t.dark, Contrast.luminance(c.background) < 0.4)
            assertEquals(256, c.palette?.size ?: 256)
        }
    }

    @Test
    fun followingLightAndDarkStartsWithTheLightSibling() {
        val s = dev.compy.data.Settings(terminalTheme = "catppuccin-dark").followingSystem(true)
        assertEquals("catppuccin-light", s.terminalThemeLight)
        assertEquals("catppuccin-light", s.terminalThemeId(systemDark = false))
        assertEquals("catppuccin-dark", s.terminalThemeId(systemDark = true))
        // A light choice already made is kept.
        val kept = s.followingSystem(false).copy(terminalThemeLight = "github-light").followingSystem(true)
        assertEquals("github-light", kept.terminalThemeLight)
        // A theme with no light one is used in both.
        assertEquals("dracula", dev.compy.data.Settings(terminalTheme = "dracula").followingSystem(true).terminalThemeLight)
        assertEquals("dracula", dev.compy.data.Settings(terminalTheme = "dracula").terminalThemeId(systemDark = false))
    }

    @Test
    fun importedThemesBecomeTerminalColors() {
        val imported = ok(ghostty).copy(id = Themes.IMPORTED_PREFIX + "x")
        val found = Themes.find(imported.id, listOf(imported))
        assertTrue(found != null)
        val colors = found!!.colors
        assertEquals(0xFFFF5555.toInt(), colors.palette!![1])
        assertEquals(dev.compy.rex.stream.TerminalColors.BUILTIN_PALETTE[2], colors.palette!![2])
        assertEquals("dark", colors.scheme)
        assertEquals(0xFF44475A.toInt(), colors.selectionBackground)
    }
}
