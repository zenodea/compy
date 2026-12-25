package dev.compy

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.mutableStateMapOf
import dev.compy.ui.chat.quotedReply

/** In-memory only. Leaving the screen or locking Compy should not discard a half-written message. */
internal class PaneDrafts {
    private data class Key(val server: String, val block: String)

    private val fields = mutableStateMapOf<Key, TextFieldState>()
    private val pending = mutableStateMapOf<Key, TextFieldState>()
    // Selecting the same passage again while sending starts a new reply.
    private class Reply(val text: String)
    private val replies = mutableStateMapOf<Key, Reply>()

    fun reply(serverId: String, blockId: String): String? = replies[Key(serverId, blockId)]?.text

    fun setReply(serverId: String, blockId: String, text: String?) {
        val key = Key(serverId, blockId)
        if (text.isNullOrBlank()) replies.remove(key) else replies[key] = Reply(text.trim())
    }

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
        val body = draft.trim()
        if (body.isEmpty() && !attached) return false
        val reply = replies[key]
        val message = if (reply == null) body else quotedReply(reply.text) + body
        pending[key] = field
        try {
            if (!send(message)) return false
            if (field.text.toString() == draft) field.clearText()
            if (reply != null && replies[key] === reply) replies.remove(key)
            return true
        } finally {
            if (pending[key] === field) pending.remove(key)
        }
    }

    fun forgetServer(serverId: String) {
        fields.keys.removeAll { it.server == serverId }
        replies.keys.removeAll { it.server == serverId }
        pending.keys.removeAll { it.server == serverId }
    }
}
