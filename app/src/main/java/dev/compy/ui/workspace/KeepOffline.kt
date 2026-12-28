package dev.compy.ui.workspace

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.compy.data.SavedPane
import dev.compy.rex.ConnectionState
import dev.compy.rex.agent.TranscriptFeed
import dev.compy.rex.agent.encodeChat
import dev.compy.rex.agent.newestWithin
import dev.compy.rex.stream.TerminalSession
import dev.compy.ui.BoardRules
import dev.compy.ui.chat.CHAT_AGENTS
import dev.compy.ui.common.ProgramNames
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val UPDATE_MS = 8_000L
private const val MAX_SAVED_CHAT = 12_000_000

// The host's transcript identifier can include an absolute path. Don't put it in the offline index.
internal fun offlineKey(vararg parts: String): String {
    val hash = MessageDigest.getInstance("SHA-256")
    for (part in parts) {
        hash.update(part.length.toString().toByteArray())
        hash.update(':'.code.toByte())
        hash.update(part.toByteArray())
    }
    return hash.digest().toHexString()
}

private fun TranscriptFeed.Conversation.key() = offlineKey(agent, id)

// A bounded read can leave pages at either end. Retry before replacing the last good copy.
internal fun TranscriptFeed.State.canRefreshOffline(previous: TranscriptFeed.State?) =
    this !== previous && entries.isNotEmpty() && !hasOlder && !pendingTail && !historyBlocked

/** The saved index, rather than transient button state, owns the switch across restarts. */
internal class KeepOffline(private val controller: WorkspaceController) {
    private val app = controller.app
    private val connection = controller.connection
    private val session = controller.sessionId
    private val busy = mutableStateMapOf<String, Unit>()

    private fun source(block: String) = offlineKey(connection.config.id, session, block)

    @Composable
    fun active(block: String): SavedPane? {
        val key = remember(this, block) { source(block) }
        val saved by app.saved.list.collectAsStateWithLifecycle()
        return saved.firstOrNull { it.source == key && it.updating }
    }

    fun toggle(block: String, current: SavedPane?, onChanged: () -> Unit = {}) {
        if (busy.put(block, Unit) != null) return
        app.scope.launch(Dispatchers.Main.immediate) {
            try {
                if (current != null) {
                    if (withContext(Dispatchers.IO) { app.saved.disable(current.id) }) {
                        onChanged()
                        controller.showMessage("Updates off. The last offline copy is still saved.")
                    } else controller.showMessage("Couldn’t stop offline updates")
                    return@launch
                }
                val status = connection.statuses.value[block]
                val agent = ProgramNames.candidates(status?.app, connection.programs.value[block]).any { it in CHAT_AGENTS }
                val chat = if (agent) {
                    val feed = controller.feed(block)
                    val expected = feed.state.value.conversation
                    val fresh = feed.readAll()
                    if (fresh.status != TranscriptFeed.Status.Live || fresh.conversation == null || fresh.entries.isEmpty() ||
                        (expected != null && fresh.conversation != expected)) {
                        controller.showMessage("Couldn’t verify this conversation. Open chat and try again.")
                        return@launch
                    }
                    fresh
                } else null
                val saved = store(block, chat, null)
                if (saved == null) controller.showMessage("Couldn’t save this pane. Check its size and available storage.")
                else {
                    onChanged()
                    controller.showMessage(if (saved.partialChat) "Keeping recent messages offline. Older messages didn’t fit."
                        else "Keeping this pane offline. Hold the bookmark to open saved panes.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                controller.showMessage("Couldn’t save this pane just now")
            } finally {
                busy.remove(block)
            }
        }
    }

    /** Only panes already on screen refresh. Never open a background stream for a bookmark. */
    @Composable
    fun Refresh(block: String, stream: TerminalSession, agent: Boolean, showingChat: Boolean) {
        val saved = active(block) ?: return
        // Keep observing the stop event itself so an in-flight backfill is cancelled too.
        val foreground by app.foreground.collectAsState()
        val locked by app.locked.collectAsState()
        val online by connection.state.collectAsStateWithLifecycle()
        if (!foreground || locked || online != ConnectionState.Connected) return
        val feed = if (saved.kind == SavedPane.CHAT) controller.feed(block) else null
        val conversation = feed?.state?.collectAsStateWithLifecycle()?.value?.conversation
        val differentChat = conversation != null && remember(conversation) { conversation.key() } != saved.conversation
        LaunchedEffect(saved.id, stream, agent, showingChat, differentChat) {
            if (differentChat || (feed == null && agent)) {
                withContext(Dispatchers.IO) { app.saved.disable(saved.id, saved.fileId) }
                return@LaunchedEffect
            }
            var lastRevision = -1L
            var lastChat: TranscriptFeed.State? = null
            while (true) {
                delay(UPDATE_MS)
                val expected = app.saved.list.value.firstOrNull { it.id == saved.id && it.updating } ?: break
                if (stream.state != TerminalSession.State.Live || app.locked.value || !app.foreground.value) continue
                val revision = stream.changeNumber
                if (feed == null && (stream.usedFallback || revision == lastRevision)) continue
                try {
                    val chat = if (feed == null) null else {
                        // Chat mode already polls. In terminal mode only read when the pane changes.
                        if (!showingChat && revision == lastRevision) continue
                        val state = if (showingChat) feed.state.value else feed.readAll()
                        if (state.status != TranscriptFeed.Status.Live || state.conversation == null) continue
                        if (state.conversation.key() != expected.conversation) {
                            withContext(Dispatchers.IO) { app.saved.disable(expected.id, expected.fileId) }
                            break
                        }
                        if (!state.canRefreshOffline(lastChat)) continue
                        state
                    }
                    if (store(block, chat, expected) == null) continue
                    lastRevision = revision
                    lastChat = chat
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Temporary disconnect or read failure: leave the last good copy in place.
                }
            }
        }
    }

    private suspend fun store(block: String, chat: TranscriptFeed.State?, expected: SavedPane?): SavedPane? {
        val title = BoardRules.title(connection.statuses.value[block], connection.programs.value[block], connection.titles.value[block])
        val label = connection.sessions.value.firstOrNull { it.id == session }?.label
        val where = listOfNotNull(connection.label.value.ifEmpty { null }, label?.ifEmpty { null }, connection.folderPaths.value[block]).joinToString(" · ")
        val view = controller.view(block)
        return withContext(Dispatchers.IO) {
            val conversation = chat?.conversation?.key()
            val kept = chat?.let { newestWithin(it.entries, MAX_SAVED_CHAT) }
            val partial = chat != null && (chat.partial || kept!!.size < chat.entries.size)
            val bytes = if (kept != null) encodeChat(kept) else {
                // Ghostty cannot snapshot partway through an escape sequence.
                var snapshot = view?.snapshot()
                repeat(3) { if (snapshot == null) { delay(150); snapshot = view?.snapshot() } }
                snapshot ?: return@withContext null
            }
            if (expected == null) {
                app.saved.save(title, where, if (chat == null) SavedPane.TERMINAL else SavedPane.CHAT,
                    bytes, partial, source(block), conversation)
            } else {
                ensureActive()
                if (app.locked.value || !app.foreground.value || connection.state.value != ConnectionState.Connected) return@withContext null
                val result = app.saved.refresh(expected, title, where, bytes, conversation, partial)
                if (result == null && app.saved.disable(expected.id, expected.fileId)) {
                    app.notice("Offline updates stopped. The last copy is still saved.")
                }
                result
            }
        }
    }
}
