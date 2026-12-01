package dev.compy.live

import dev.compy.rex.ClientActions
import dev.compy.rex.KeyChords
import dev.compy.rex.KeyStroke
import dev.compy.rex.RexControl
import dev.compy.rex.RexKey
import dev.compy.rex.COMPY_KEYS
import dev.compy.rex.parseKeymap
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Reads a live server's key bindings the way the app does, and checks that every one of them is
 * a key Compy can match and an action it can name. The server's config needs bindings with a
 * `ctrl+a` prefix and a `resize` mode, as the test rig's has.
 */
class LiveKeymapTest {
    private val keymap by lazy {
        runBlocking {
            val control = RexControl(LiveRex.http, LiveRex.require(), "Compy live test", "test", onEvent = { _, _ -> }, onClosed = { _, _ -> })
            try {
                control.open(null)
                parseKeymap(control.call("client.keymap", COMPY_KEYS))
            } finally {
                control.close()
            }
        }
    }

    @Test
    fun theServerTakesCompysOwnShortcutsAsALayerUnderTheConfig() {
        LiveRex.require()
        val copy = keymap.keys.firstOrNull { it.action == "pane.copy_mode.enter" }
        assertNotNull("the layer's binding came back", copy)
        assertEquals(KeyStroke.named("ctrl+shift+space"), KeyStroke.named(copy!!.keys.single()))
    }

    @Test
    fun everyKeyTheServerSpellsIsOneCompyCanMatch() {
        LiveRex.require()
        assumeTrue("the server's config binds keys", keymap.keys.size > 1)
        keymap.keys.forEach { binding -> binding.keys.forEach { key -> assertNotNull("${binding.action}: $key", KeyStroke.named(key)) } }
        // And the app's own actions among them are ones Compy carries out, apart from the one the server keeps.
        keymap.keys.filter { !keymap.isLua(it.action) && it.action != "client.key.forward" }.forEach { binding ->
            assertNotNull(binding.action, ClientActions.parse(binding.action, binding.args as? JsonObject))
        }
    }

    @Test
    fun pressingTheConfigsKeysRunsItsBindings() {
        LiveRex.require()
        assumeTrue("the rig's bindings", keymap.keys.any { it.keys == listOf("ctrl+a", "c") } && keymap.keys.any { it.mode == "resize" })
        val chords = KeyChords().apply { load(keymap.keys) }
        fun press(key: RexKey) = chords.press(KeyStroke.of(key)!!)
        // ctrl+a, then c, on a keyboard.
        assertEquals(KeyChords.Outcome.Taken, press(RexKey("key_a", mods = "ctrl")))
        assertEquals("client.tab.new", (press(RexKey("key_c", text = "c")) as KeyChords.Outcome.Run).binding.action)
        // ctrl+a, then shift+r, enters the mode, and h inside it resizes.
        press(RexKey("key_a", mods = "ctrl"))
        val enter = press(RexKey("key_r", mods = "shift", text = "R")) as KeyChords.Outcome.Run
        assertEquals("client.mode.enter", enter.binding.action)
        chords.mode = "resize"
        assertEquals("pane.resize", (press(RexKey("key_h", text = "h")) as KeyChords.Outcome.Run).binding.action)
        assertEquals("client.mode.exit", (press(RexKey("enter", text = "\r")) as KeyChords.Outcome.Run).binding.action)
        // Carrying that action out is what leaves the mode.
        chords.mode = null
        // A sequence bound to a Lua function is the server's to finish, and is told the keys before it.
        press(RexKey("key_a", mods = "ctrl"))
        val forward = press(RexKey("key_g", text = "g")) as KeyChords.Outcome.Run
        assertEquals("client.key.forward", forward.binding.action)
        assertEquals(listOf("ctrl+a"), forward.prefix)
        assertTrue(keymap.isLua("nvim_navigate"))
    }
}
