package dev.compy

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.mutableStateMapOf
import dev.compy.rex.agent.TranscriptFeed.Conversation
import dev.compy.ui.chat.quotedReply

/** Keep drafts when switching chats, but never bring a draft into a different chat in the same pane. */
internal class PaneDrafts {
    private data class Key(val server: String, val block: String, val conversation: Conversation? = null)

    private val fields = mutableStateMapOf<Key, TextFieldState>()
    private val pending = mutableStateMapOf<Key, TextFieldState>()
    // Selecting the same passage again while sending starts a new reply.
    private class Reply(val text: String)
    private val replies = mutableStateMapOf<Key, Reply>()

    fun reply(serverId: String, blockId: String, conversation: Conversation? = null): String? =
        replies[Key(serverId, blockId, conversation)]?.text

    fun setReply(serverId: String, blockId: String, text: String?, conversation: Conversation? = null) {
        val key = Key(serverId, blockId, conversation)
        if (text.isNullOrBlank()) replies.remove(key) else replies[key] = Reply(text.trim())
    }

    fun field(serverId: String, blockId: String, conversation: Conversation? = null): TextFieldState =
        fields.getOrPut(Key(serverId, blockId, conversation)) { TextFieldState() }

    fun sending(serverId: String, blockId: String) = Key(serverId, blockId) in pending

    /** Only clear the acknowledged draft, never edits made while it was in flight. */
    suspend fun sendChat(
        serverId: String, blockId: String, attached: Boolean,
        conversation: Conversation? = null, send: suspend (String) -> Boolean,
    ): Boolean {
        val pane = Key(serverId, blockId)
        if (pane in pending) return false
        val key = Key(serverId, blockId, conversation)
        val field = field(serverId, blockId, conversation)
        val draft = field.text.toString()
        val body = draft.trim()
        if (body.isEmpty() && !attached) return false
        val reply = replies[key]
        val message = if (reply == null) body else quotedReply(reply.text) + body
        pending[pane] = field
        try {
            if (!send(message)) return false
            if (field.text.toString() == draft) field.clearText()
            if (reply != null && replies[key] === reply) replies.remove(key)
            return true
        } finally {
            if (pending[pane] === field) pending.remove(pane)
        }
    }

    fun forgetServer(serverId: String) {
        fields.keys.removeAll { it.server == serverId }
        replies.keys.removeAll { it.server == serverId }
        pending.keys.removeAll { it.server == serverId }
    }
}
