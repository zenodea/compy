package dev.compy

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.mutableStateMapOf

/** In-memory only. Leaving the screen or locking Compy should not discard a half-written message. */
internal class PaneDrafts {
    private data class Key(val server: String, val block: String)

    private val fields = mutableStateMapOf<Key, TextFieldState>()
    private val pending = mutableStateMapOf<Key, Unit>()

    fun field(serverId: String, blockId: String): TextFieldState =
        fields.getOrPut(Key(serverId, blockId)) { TextFieldState() }

    fun sending(serverId: String, blockId: String) = Key(serverId, blockId) in pending

    /** Only clear the acknowledged draft, never edits made while it was in flight. */
    suspend fun sendChat(
        serverId: String, blockId: String, attached: Boolean,
        send: suspend (String) -> Boolean,
    ): Boolean {
        val key = Key(serverId, blockId)
        if (key in pending) return false
        val field = field(serverId, blockId)
        val draft = field.text.toString()
        val message = draft.trim()
        if (message.isEmpty() && !attached) return false
        pending[key] = Unit
        try {
            if (!send(message)) return false
            if (field.text.toString() == draft) field.clearText()
            return true
        } finally {
            pending.remove(key)
        }
    }

    fun forgetServer(serverId: String) {
        fields.keys.removeAll { it.server == serverId }
        pending.keys.removeAll { it.server == serverId }
    }
}
