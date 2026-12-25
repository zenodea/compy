package dev.compy.rex

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Only these tools have a standalone equivalent. Browser and Markdown require a creator. */
private val terminalCommands = mapOf(
    WindowType.Nvim to listOf("nvim"),
    WindowType.Yazi to listOf("yazi"),
    WindowType.Lazygit to listOf("lazygit"),
    WindowType.System to listOf("sh", "-c", """for tool in overtop "${'$'}HOME/.cargo/bin/overtop" btop top; do command -v "${'$'}tool" >/dev/null && exec "${'$'}tool"; done; exit 127"""),
)

internal fun blockChoices(available: List<WindowType>): List<BlockLaunch> = WindowType.entries.mapNotNull { type ->
    when {
        type in available -> BlockLaunch(type)
        WindowType.Shell in available && type in terminalCommands -> BlockLaunch(type, viaTerminal = true)
        else -> null
    }
}

internal data class BlockLaunch(val type: WindowType = WindowType.Shell, val viaTerminal: Boolean = false) {
    fun layout(directory: String? = null) = buildJsonObject {
        val options = buildJsonObject {
            if (type != WindowType.Web && directory != null && directory.startsWith('/')) {
                val key = when (type) {
                    WindowType.Browser -> "working_dir"
                    WindowType.Viewer -> "path"
                    else -> "cwd"
                }
                put(key, directory)
            }
            if (viaTerminal) {
                put("shell", "none")
                put("command", JsonArray(terminalCommands.getValue(type).map(::JsonPrimitive)))
            }
        }
        put("block", buildJsonObject {
            put("flavor", if (viaTerminal) WindowType.Shell.flavor else type.flavor)
            if (type != WindowType.Shell) put("label", type.title)
            if (options.isNotEmpty()) put("options", options)
        })
    }
}
