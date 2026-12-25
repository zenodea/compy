package dev.compy.data

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Settings and servers as Compy 0.2.22 saved them, read by this build. Every field that build
 * wrote is here with a value other than its default, so a field dropped or renamed by a later
 * build shows up as a value lost.
 */
class ReleaseSettingsTest {
    // The same as the settings store's.
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    // What 0.2.22 wrote, encodeDefaults and all: its Settings with every field set.
    private val savedSettings = """
        {"appColors":"wallpaper",
         "hostThemes":{"s1":{"foreground":-1,"background":-16777216,"cursor":-256,"ansi":[1,2,3],"scheme":"dark"}},
         "sshHostKeys":{"[box.example]:2222":"ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIBn5sZ"},
         "themeMode":"dark","dynamicColor":false,"amoled":true,"paneLayout":"tight","terminalTheme":"dracula",
         "fontSizeSp":15.5,"paneFontSizes":{"block:1":11.0},"customFontPath":"/data/font.ttf","improveContrast":false,
         "lineHeight":1.2,"letterSpacing":0.5,"cursorStyle":"bar","cursorBlink":false,"cursorWidth":3.0,"ligatures":true,
         "tapMovesCursor":false,"pasteWarning":false,"boardBySession":true,"boardGrouping":"Host",
         "chatPanes":["block:2"],"keepScreenOn":true,"composerHistory":["make test"],"snippets":["git status"],
         "recentFolders":["/home/me/src","/tmp"],"editorCommand":"hx",
         "biometricLock":false,"blockScreenshots":true,
         "keyBarPages":[[{"kind":"key","label":"esc","icon":null,"key":"escape","mods":"","text":"","thenEnter":false},
                         {"kind":"text","label":"ls","icon":null,"key":"","mods":"","text":"ls -la","thenEnter":true}]],
         "sizeModes":{"session:1":"Keep"},"collapsedSessions":["session:2"],"zoomedSessions":["session:3"],
         "activityMode":true,"composerSendsEnter":false,"backgroundAlerts":false,
         "askedNotificationPermission":true,"askedBatteryExemption":true,
         "lastServerId":"s2","lastSessionId":"session:1"}
    """.trimIndent()

    private val savedServers = """
        [{"id":"s1","label":"Laptop","url":"https://laptop.tail.ts.net","icon":"laptop"},
         {"id":"s2","label":"Box over SSH","url":"ssh://me@box.example:2222","icon":"cloud"},
         {"id":"s3","label":"Old","url":"http://10.0.2.2:7391","icon":null}]
    """.trimIndent()

    @Test
    fun readsEverySettingThatBuildSaved() {
        val s = json.decodeFromString<Settings>(savedSettings)
        assertEquals("wallpaper", s.appColors)
        assertEquals(SavedTheme(-1, -16777216, -256, listOf(1, 2, 3), "dark"), s.hostThemes["s1"])
        assertEquals(mapOf("[box.example]:2222" to "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIBn5sZ"), s.sshHostKeys)
        assertEquals("dark", s.themeMode)
        assertFalse(s.dynamicColor)
        assertTrue(s.amoled)
        assertEquals("tight", s.paneLayout)
        assertEquals("dracula", s.terminalTheme)
        assertEquals(15.5f, s.fontSizeSp)
        assertEquals(mapOf("block:1" to 11f), s.paneFontSizes)
        assertEquals("/data/font.ttf", s.customFontPath)
        assertFalse(s.improveContrast)
        assertEquals(1.2f, s.lineHeight)
        assertEquals(0.5f, s.letterSpacing)
        assertEquals("bar", s.cursorStyle)
        assertFalse(s.cursorBlink)
        assertEquals(3f, s.cursorWidth)
        assertTrue(s.ligatures)
        assertFalse(s.tapMovesCursor)
        assertFalse(s.pasteWarning)
        assertTrue(s.boardBySession)
        assertEquals(Grouping.Host, s.boardGrouping)
        assertEquals(Grouping.Host, s.boardGroup)
        assertEquals(setOf("block:2"), s.chatPanes)
        assertTrue(s.keepScreenOn)
        assertEquals(listOf("make test"), s.composerHistory)
        assertEquals(listOf("git status"), s.snippets)
        assertEquals(listOf("/home/me/src", "/tmp"), s.recentFolders)
        assertEquals("hx", s.editorCommand)
        assertFalse(s.biometricLock)
        assertTrue(s.blockScreenshots)
        assertEquals(
            listOf(listOf(KeyDef("key", "esc", key = "escape"), KeyDef("text", "ls", text = "ls -la", thenEnter = true))),
            s.keyBarPages,
        )
        assertEquals(mapOf("session:1" to SizeMode.Keep), s.sizeModes)
        assertEquals(setOf("session:2"), s.collapsedSessions)
        assertEquals(setOf("session:3"), s.zoomedSessions)
        assertTrue(s.activityMode)
        assertFalse(s.composerSendsEnter)
        assertFalse(s.backgroundAlerts)
        assertTrue(s.askedNotificationPermission)
        assertTrue(s.askedBatteryExemption)
        assertEquals("s2", s.lastServerId)
        assertEquals("session:1", s.lastSessionId)
        // What this build added starts at its default.
        assertEquals(Settings().mutedTabs, s.mutedTabs)
        assertEquals(Settings().haptics, s.haptics)
    }

    @Test
    fun keepsItAllThroughTheNextSave() {
        // The store bounds the settings and writes them back on the first change.
        val s = json.decodeFromString<Settings>(savedSettings)
        val again = json.decodeFromString<Settings>(json.encodeToString(s.bounded()))
        assertEquals(s, again)
    }

    @Test
    fun readsItsServersWithTheirIconsAndTheOneOverSsh() {
        val servers = json.decodeFromString<List<SavedServer>>(savedServers)
        assertEquals(
            listOf(
                SavedServer("s1", "Laptop", "https://laptop.tail.ts.net", "laptop"),
                SavedServer("s2", "Box over SSH", "ssh://me@box.example:2222", "cloud"),
                SavedServer("s3", "Old", "http://10.0.2.2:7391", null),
            ),
            servers,
        )
        assertEquals(HostIcon.Laptop, HostIcon.of(servers[0].icon))
        assertEquals(HostIcon.Cloud, HostIcon.of(servers[1].icon))
        assertEquals(HostIcon.Server, HostIcon.of(servers[2].icon))
        assertTrue(dev.compy.rex.SshAddress.isSsh(servers[1].url))
        assertEquals(servers, json.decodeFromString<List<SavedServer>>(json.encodeToString(servers)))
    }
}
