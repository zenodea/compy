package dev.compy

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.mutableStateMapOf

/** In-memory only. Leaving the screen or locking Compy should not discard a half-written message. */
internal class PaneDrafts {
    private data class Key(val server: String, val block: String, val chat: Boolean)

    private val fields = mutableMapOf<Key, TextFieldState>()
    private val pending = mutableStateMapOf<Key, Unit>()

    fun field(serverId: String, blockId: String, chat: Boolean = false): TextFieldState =
        fields.getOrPut(Key(serverId, blockId, chat)) { TextFieldState() }

    fun get(serverId: String, blockId: String, chat: Boolean = false) =
        fields[Key(serverId, blockId, chat)]?.text?.toString().orEmpty()

    fun sending(serverId: String, blockId: String, chat: Boolean = false) = Key(serverId, blockId, chat) in pending

    fun markSending(serverId: String, blockId: String, sending: Boolean, chat: Boolean = false) {
        val key = Key(serverId, blockId, chat)
        if (sending) pending[key] = Unit else pending.remove(key)
    }

    fun forgetServer(serverId: String) {
        fields.keys.removeAll { it.server == serverId }
        pending.keys.removeAll { it.server == serverId }
    }
}
