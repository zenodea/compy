package dev.compy.rex

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The bindings here are as a Rex server (0.1.0-snapshot.2588) reported them for a config with a prefix, single keys and a mode. */
class KeyChordsTest {
    private val keymap = parseKeymap(
        Json.parseToJsonElement(
            """{"bindings":[
            {"keys": ["enter"], "action": "client.mode.exit", "mode": "resize"},
            {"keys": ["="], "action": "pane.balance", "mode": "resize"},
            {"keys": ["shift+h"], "action": "pane.resize", "args": {"amount": 15, "direction": "left"}, "mode": "resize"},
            {"keys": ["h"], "action": "pane.resize", "args": {"direction": "left"}, "mode": "resize"},
            {"keys": ["ctrl+a", "shift+r"], "action": "client.mode.enter", "args": {"name": "resize"}},
            {"keys": ["ctrl+a", "g"], "action": "client.key.forward"},
            {"keys": ["ctrl+a", "c"], "action": "client.tab.new"},
            {"keys": ["ctrl+h"], "action": "nvim_navigate", "args": {"key": "h"}},
            {"keys": ["ctrl+alt+h"], "action": "pane.focus", "args": {"direction": "left"}},
            {"keys": ["ctrl+a", "["], "action": "client.find.open"},
            {"keys": ["ctrl+a", "tab"], "action": "pane.focus_next"},
            {"keys": ["ctrl+a", "left"], "action": "pane.focus", "args": {"direction": "left"}},
            {"keys": ["ctrl+a", "shift+-"], "action": "pane.split", "args": {"direction": "down"}},
            {"keys": ["ctrl+a", "-"], "action": "pane.split", "args": {"direction": "right"}},
            {"keys": ["ctrl+a", "ctrl+a"], "action": "pane.send_key", "args": {"key": "ctrl+a"}},
            {"keys": ["ctrl+shift+space"], "action": "pane.copy_mode.enter"},
            {"keys": ["f5"], "action": "client.config.reload"}
            ],
            "actions":[{"name":"nvim_navigate","kind":"lua","title":"Navigate"},{"name":"com.superlogical.terminal.reset","kind":"block","title":"Reset"}]}""",
        ),
    )

    private fun chords() = KeyChords().apply { load(keymap.keys) }
    private fun stroke(spelled: String) = KeyStroke.named(spelled)!!
    private fun KeyChords.run(vararg keys: String): KeyChords.Outcome = keys.map { press(stroke(it)) }.last()
    private fun KeyChords.Outcome.action() = (this as? KeyChords.Outcome.Run)?.binding?.action

    @Test
    fun readsEveryBindingAndTellsLuaActionsFromTheAppsOwn() {
        assertEquals(17, keymap.keys.size)
        // The palette lists only what applies everywhere.
        assertEquals(13, keymap.bindings.size)
        assertTrue(keymap.isLua("nvim_navigate"))
        assertFalse(keymap.isLua("pane.focus"))
        assertFalse(keymap.isLua("com.superlogical.terminal.reset"))
    }

    @Test
    fun aKeyPressedIsTheKeyAConfigSpells() {
        // A keyboard's key, as Android reports it, against the config's spelling.
        assertEquals(stroke("ctrl+a"), KeyStroke.of(RexKey("key_a", mods = "ctrl")))
        assertEquals(stroke("ctrl+alt+h"), KeyStroke.of(RexKey("key_h", mods = "ctrl+alt")))
        assertEquals(stroke("shift+r"), KeyStroke.of(RexKey("key_r", mods = "shift", text = "R")))
        assertEquals(stroke("shift+-"), KeyStroke.of(RexKey("minus", mods = "shift", text = "_")))
        assertEquals(stroke("ctrl+shift+space"), KeyStroke.of(RexKey("space", mods = "shift+ctrl")))
        assertEquals(stroke("left"), KeyStroke.of(RexKey("arrow_left")))
        assertEquals(stroke("f5"), KeyStroke.of(RexKey("f5")))
        assertEquals(stroke("page_up"), KeyStroke.of(RexKey("page_up")))
        assertEquals(stroke("enter"), KeyStroke.of(RexKey("numpad_enter")))
        // The same character typed on the phone's own keyboard.
        assertEquals(stroke("shift+-"), KeyStroke.of(RexKey.forChar('_'.code)))
        assertEquals(stroke("c"), KeyStroke.of(RexKey.forChar('c'.code)))
        assertEquals(stroke("ctrl+a"), KeyStroke.of(RexKey.forChar('a'.code, RexKey.CTRL)))
        // A modifier pressed alone is no stroke, and neither is a key with no name.
        assertNull(KeyStroke.of(RexKey("control_left", mods = "ctrl")))
        assertNull(KeyStroke.of(RexKey.forChar(0x1F600)))
        assertNull(KeyStroke.named("nosuchkey"))
        assertNull(KeyStroke.named("hyper+a"))
        // A shifted sign reads as the key that makes it, though a server only ever spells it shift+/.
        assertEquals(stroke("shift+/"), KeyStroke.named("?"))
    }

    @Test
    fun runsASingleKeyAndASequence() {
        val c = chords()
        assertEquals("pane.focus", c.run("ctrl+alt+h").action())
        assertEquals("client.config.reload", c.run("f5").action())
        assertEquals(KeyChords.Outcome.Taken, c.run("ctrl+a"))
        assertTrue(c.pending)
        assertEquals("ctrl+a …", c.hint())
        val run = c.run("c") as KeyChords.Outcome.Run
        assertEquals("client.tab.new", run.binding.action)
        assertEquals(listOf("ctrl+a"), run.prefix)
        assertFalse(c.pending)
        assertNull(c.hint())
        assertEquals("pane.split", c.run("ctrl+a", "shift+-").action())
        assertEquals("pane.send_key", c.run("ctrl+a", "ctrl+a").action())
        assertEquals("client.key.forward", c.run("ctrl+a", "g").action())
    }

    @Test
    fun aKeyThatIsNobodysGoesThrough() {
        val c = chords()
        assertEquals(KeyChords.Outcome.Pass, c.run("x"))
        assertEquals(KeyChords.Outcome.Pass, c.run("ctrl+c"))
        // A sequence that comes to nothing lets its last key through and forgets the prefix.
        assertEquals(KeyChords.Outcome.Pass, c.run("ctrl+a", "q"))
        assertFalse(c.pending)
        assertEquals(KeyChords.Outcome.Pass, c.run("c"))
        // Escape cancels a sequence and is not passed on.
        assertEquals(KeyChords.Outcome.Taken, c.run("ctrl+a", "escape"))
        assertFalse(c.pending)
        assertEquals(KeyChords.Outcome.Pass, c.run("escape"))
    }

    @Test
    fun inAModeOnlyItsKeysDoAnything() {
        val c = chords()
        assertEquals("client.mode.enter", c.run("ctrl+a", "shift+r").action())
        c.mode = "resize"
        assertEquals("resize", c.hint())
        val small = c.run("h") as KeyChords.Outcome.Run
        assertEquals("pane.resize", small.binding.action)
        assertEquals("""{"direction":"left"}""", small.binding.args.toString())
        assertEquals("""{"amount":15,"direction":"left"}""", (c.run("shift+h") as KeyChords.Outcome.Run).binding.args.toString())
        assertEquals("pane.balance", c.run("=").action())
        // Keys the mode doesn't bind do nothing, even ones bound outside it.
        assertEquals(KeyChords.Outcome.Taken, c.run("x"))
        assertEquals(KeyChords.Outcome.Taken, c.run("ctrl+alt+h"))
        assertEquals("resize", c.mode)
        assertEquals("client.mode.exit", c.run("enter").action())
        // Escape leaves a mode whether or not the mode binds it.
        assertEquals(KeyChords.Outcome.Taken, c.run("escape"))
        assertNull(c.mode)
        assertEquals("pane.focus", c.run("ctrl+alt+h").action())
    }

    @Test
    fun aNewKeymapReplacesTheOldAndLeavesAModeThatIsGone() {
        val c = chords()
        c.mode = "resize"
        c.run("ctrl+a")
        c.load(keymap.keys.filter { it.mode == null && it.keys.size == 1 })
        assertNull(c.mode)
        assertFalse(c.pending)
        assertEquals(KeyChords.Outcome.Pass, c.run("ctrl+a"))
        assertTrue(c.any)
        c.load(emptyList())
        assertFalse(c.any)
    }

    @Test
    fun readsTheActionsABindingNames() {
        assertEquals(ClientCommand.ResizePane(Side.Left, 15), ClientActions.parse("pane.resize", keymap.keys[2].args?.let { it as kotlinx.serialization.json.JsonObject }))
        assertEquals(ClientCommand.ResizePane(Side.Left, 3), ClientActions.parse("pane.resize", keymap.keys[3].args?.let { it as kotlinx.serialization.json.JsonObject }))
        assertEquals(ClientCommand.BalancePanes, ClientActions.parse("pane.balance", null))
        assertEquals(ClientCommand.EnterMode("resize"), ClientActions.parse("client.mode.enter", keymap.keys[4].args?.let { it as kotlinx.serialization.json.JsonObject }))
        assertEquals(ClientCommand.ExitMode, ClientActions.parse("client.mode.exit", null))
        assertNull(ClientActions.parse("client.mode.enter", null))
    }

    @Test
    fun compysOwnKeysAreAllKeysItCanName() {
        // The workspace builds its table of these when it opens, and a name that didn't read would stop it opening.
        listOf("ctrl+shift+c", "ctrl+shift+v", "ctrl+shift+f", "ctrl+=", "ctrl+shift+=", "ctrl+-", "ctrl+0", "ctrl+shift+space").forEach {
            assertNotNull(it, KeyStroke.named(it))
        }
        assertEquals(8, listOf("ctrl+shift+c", "ctrl+shift+v", "ctrl+shift+f", "ctrl+=", "ctrl+shift+=", "ctrl+-", "ctrl+0", "ctrl+shift+space").map { KeyStroke.named(it) }.toSet().size)
    }
}
