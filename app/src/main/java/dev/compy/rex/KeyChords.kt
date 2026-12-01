package dev.compy.rex

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Compy's own shortcuts, as what `client.keymap` is asked with: the layer under the person's
 * config, which can change or remove them like any other binding. It holds Renux's one, on the
 * same key.
 */
internal val COMPY_KEYS = buildJsonObject {
    put("defaults", buildJsonArray {
        add(buildJsonObject {
            put("name", "compy")
            put("bindings", buildJsonArray {
                add(buildJsonObject {
                    put("keys", buildJsonArray { add(JsonPrimitive("ctrl+shift+space")) })
                    put("action", "pane.copy_mode.enter")
                })
            })
        })
    })
}

/** A key with the modifiers held, as bindings are matched: `ctrl+a` is control and the key named `key_a`. */
data class KeyStroke(val mods: Int, val key: String) {
    companion object {
        private val SAME = mapOf("numpad_enter" to "enter")

        /** The stroke a key press makes. Null for a key with no name, and for a modifier pressed alone. */
        fun of(key: RexKey): KeyStroke? {
            if (key.key == "unidentified" || key.key in MODIFIER_KEYS) return null
            var mods = 0
            for (mod in key.mods.split('+')) {
                mods = mods or when (mod) {
                    "shift" -> RexKey.SHIFT
                    "ctrl" -> RexKey.CTRL
                    "alt" -> RexKey.ALT
                    "super" -> RexKey.SUPER
                    else -> 0
                }
            }
            return KeyStroke(mods, SAME[key.key] ?: key.key)
        }

        /** The stroke a config's spelling of a key means: `ctrl+a`, `shift+-`, `left`. */
        fun named(spelling: String): KeyStroke? = ClientActions.keyNamed(spelling)?.let { of(it) }

        private val MODIFIER_KEYS = setOf("shift_left", "shift_right", "control_left", "control_right", "alt_left", "alt_right", "meta_left", "meta_right")
    }
}

/**
 * Turns key presses into the actions a Rex config binds them to, the way Renux does, so a
 * keyboard does the same in both apps. A binding may be one key (`ctrl+alt+h`), a sequence
 * (`ctrl+a` then `c`), or belong to a mode (`resize/h`), in which only that mode's keys do
 * anything until the mode is left.
 */
class KeyChords {
    private class Bound(val strokes: List<KeyStroke>, val binding: RexBinding)

    private var plain: List<Bound> = emptyList()
    private var modal: List<Bound> = emptyList()
    private val held = ArrayList<KeyStroke>()

    /** The mode the keys are in, such as `resize`, or null in none. */
    var mode: String? = null

    /** Whether the first keys of a sequence have been pressed and the rest are awaited. */
    val pending: Boolean get() = held.isNotEmpty()

    /** Whether any key is bound at all. With none, no key needs looking at. */
    val any: Boolean get() = plain.isNotEmpty() || modal.isNotEmpty()

    /** Takes the bindings a server reports. A binding with a key this app has no name for is left out. */
    fun load(bindings: List<RexBinding>) {
        val bound = bindings.mapNotNull { b ->
            val strokes = b.keys.map { KeyStroke.named(it) ?: return@mapNotNull null }
            if (strokes.isEmpty() || strokes.size > MAX_KEYS) null else Bound(strokes, b)
        }
        plain = bound.filter { it.binding.mode == null }
        // A mode's bindings are one key each.
        modal = bound.filter { it.binding.mode != null && it.strokes.size == 1 }
        held.clear()
        if (mode != null && modal.none { it.binding.mode == mode }) mode = null
    }

    sealed interface Outcome {
        /** The key completed [binding]. [prefix] is the keys before it, as the config spells them. */
        data class Run(val binding: RexBinding, val prefix: List<String>) : Outcome

        /** The key was taken and nothing is to be done: it began a sequence, cancelled one, or meant nothing in a mode. */
        data object Taken : Outcome

        /** The key is not a binding's, and goes where it would have gone. */
        data object Pass : Outcome
    }

    fun press(stroke: KeyStroke): Outcome {
        val escape = stroke == ESCAPE
        mode?.let { name ->
            // In a mode every key is the mode's: one it binds is run, Escape leaves, and the rest do nothing.
            modal.firstOrNull { it.binding.mode == name && it.strokes[0] == stroke }?.let { return Outcome.Run(it.binding, emptyList()) }
            if (escape) mode = null
            return Outcome.Taken
        }
        if (held.isNotEmpty() && escape) {
            held.clear()
            return Outcome.Taken
        }
        val now = held + stroke
        plain.firstOrNull { it.strokes == now }?.let { exact ->
            held.clear()
            return Outcome.Run(exact.binding, exact.binding.keys.dropLast(1))
        }
        if (plain.any { it.strokes.size > now.size && it.strokes.subList(0, now.size) == now }) {
            held += stroke
            return Outcome.Taken
        }
        // A sequence that comes to nothing lets its last key through, and forgets the ones before.
        held.clear()
        return Outcome.Pass
    }

    /** What to show while keys are awaited: the mode, or the keys pressed so far and the ones that can follow. */
    fun hint(): String? {
        mode?.let { return it }
        if (held.isEmpty()) return null
        val next = plain.filter { it.strokes.size > held.size && it.strokes.subList(0, held.size) == held }
        val pressed = next.firstOrNull()?.binding?.keys?.take(held.size)?.joinToString(" ") ?: return null
        return "$pressed …"
    }

    companion object {
        const val MAX_KEYS = 4
        private val ESCAPE = KeyStroke(0, "escape")
    }
}
