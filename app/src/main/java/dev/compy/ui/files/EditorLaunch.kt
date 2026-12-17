package dev.compy.ui.files

import dev.compy.rex.RexError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import dev.compy.ui.workspace.WorkspaceController

/**
 * The program and arguments that open [path] in the editor the setting names, at [line] when
 * there is one. The setting is split into words as a shell splits plain words, quotes keeping a
 * word together, so `code --wait` or `"my editor" -n` work. Nothing is left for a shell to read:
 * the path reaches the editor as it is, whatever it holds.
 */
internal fun editorArgs(command: String, path: String, line: Int?): List<String> {
    val words = splitWords(command).ifEmpty { listOf("nvim") }
    val at = line?.takeIf { it > 0 }?.let { listOf("+$it") }.orEmpty()
    return words + at + path
}

/** Words as a shell splits them, without expanding anything: spaces part them, quotes and `\` keep them whole. */
internal fun splitWords(text: String): List<String> {
    val words = ArrayList<String>()
    val word = StringBuilder()
    var inWord = false
    var quote: Char? = null
    var i = 0
    while (i < text.length) {
        val c = text[i]
        when {
            quote != null && c == quote -> quote = null
            quote == '\'' -> word.append(c)
            c == '\\' && i + 1 < text.length && (quote == null || text[i + 1] == '"' || text[i + 1] == '\\') -> {
                word.append(text[++i])
                inWord = true
            }
            quote == '"' -> word.append(c)
            c == '\'' || c == '"' -> {
                quote = c
                inWord = true
            }
            c.isWhitespace() -> {
                if (inWord) words += word.toString()
                word.clear()
                inWord = false
            }
            else -> {
                word.append(c)
                inWord = true
            }
        }
        i++
    }
    if (inWord) words += word.toString()
    return words
}

/**
 * Opens a file in the editor in a new pane to the right of [blockId], in that pane's folder. The
 * pane is started running the editor, through the person's own shell so it finds what their
 * shell would find, rather than typed into a fresh shell, which loses the words when the shell
 * isn't ready for them yet. The pane closes when the editor does, and stays to show why when the
 * editor fails at once, such as when it isn't installed.
 */
internal fun WorkspaceController.openInEditor(blockId: String, path: String, line: Int?) {
    val command = editorArgs(app.settings.value.editorCommand, path, line)
    app.scope.launch(Dispatchers.Main) {
        try {
            // Rex can tell a pane's folder even when its shell doesn't say.
            val folder = connection.workingFolder(blockId)
                ?: runCatching { connection.listDir(sessionId, blockId, ".", withFiles = false).path }.getOrNull()?.takeIf { it.startsWith("/") }
            connection.callInSession(sessionId, "session.new_split", buildJsonObject {
                put("session_id", sessionId)
                put("anchor_id", blockId)
                put("direction", "horizontal")
                put("side", "after")
                putJsonObject("layout") {
                    putJsonObject("block") {
                        put("flavor", "com.superlogical.terminal.shell")
                        putJsonObject("options") {
                            putJsonArray("command") { command.forEach { add(it) } }
                            folder?.let { put("cwd", it) }
                        }
                    }
                }
                put("focus", true)
            })
        } catch (e: CancellationException) {
            throw e
        } catch (e: RexError) {
            showMessage(e.message?.takeIf { it.isNotBlank() } ?: "Couldn't open the editor")
        } catch (e: Exception) {
            showMessage("Couldn't open the editor")
        }
    }
}
