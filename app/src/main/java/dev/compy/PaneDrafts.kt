package dev.compy

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.mutableStateMapOf

/** In-memory only. Leaving the screen or locking Compy should not discard a half-written message. */
internal class PaneDrafts {
    private data class Key(val server: String, val block: String, val chat: Boolean)

    private val fields = mutableStateMapOf<Key, TextFieldState>()
    private val pending = mutableStateMapOf<Key, Unit>()

    fun field(serverId: String, blockId: String, chat: Boolean = false): TextFieldState =
        fields.getOrPut(Key(serverId, blockId, chat)) { TextFieldState() }

    fun get(serverId: String, blockId: String, chat: Boolean = false) =
        fields[Key(serverId, blockId, chat)]?.text?.toString().orEmpty()

    fun sending(serverId: String, blockId: String, chat: Boolean = false) = Key(serverId, blockId, chat) in pending

    /** Only clear the acknowledged draft, never edits made while it was in flight. */
    suspend fun sendDraft(
        serverId: String, blockId: String, chat: Boolean, attached: Boolean,
        send: suspend (String) -> Boolean,
    ): Boolean {
        val key = Key(serverId, blockId, chat)
        if (key in pending) return false
        val field = field(serverId, blockId, chat)
        val draft = field.text.toString()
        val message = if (chat) draft.trim() else draft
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
