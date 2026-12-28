package dev.compy.ui.chat

import dev.compy.rex.agent.ChatEntry

/** In memory only, with the pane's feed. Older pages and new replies both change row indices. */
internal class ChatReading {
    var anchor: String? = null
    var offset = 0
    var seen: String? = null
}

/** Prompt indices are in display order. An index between two prompts can jump either way. */
internal fun promptNeighbors(prompts: List<Int>, from: Int): Pair<Int?, Int?> {
    val hit = prompts.binarySearch(from)
    val next = if (hit >= 0) hit + 1 else -hit - 1
    return prompts.getOrNull(if (hit >= 0) hit - 1 else next - 1) to prompts.getOrNull(next)
}

internal fun unreadMessages(newestFirst: List<ChatEntry>, seen: String?): Int {
    if (seen == null) return 0
    var count = 0
    for (entry in newestFirst) {
        if (entry.key == seen) return count
        if (entry is ChatEntry.User || entry is ChatEntry.Assistant) count++
    }
    return 0 // The conversation was replaced or the marker fell outside the retained history.
}

internal fun quotedReply(text: String): String = text.trim().lineSequence().joinToString("\n", postfix = "\n\n") { "> $it" }

internal data class SentReply(val quote: String, val body: String)

/** Only fold a leading Markdown quote; leave inline quotes and shell prompts alone. */
internal fun sentReply(text: String): SentReply? {
    if (!text.startsWith("> ")) return null
    val split = text.indexOf("\n\n")
    if (split < 0) return null
    val lines = text.substring(0, split).lines()
    if (lines.any { !it.startsWith("> ") }) return null
    val quote = lines.joinToString("\n") { it.drop(2) }
    if (quote.isBlank()) return null
    return SentReply(quote, text.substring(split + 2))
}

private val command = Regex("/[a-zA-Z][a-zA-Z0-9_:-]*")

/** Suggest names only, never replay old arguments or assume another agent's commands exist. */
internal fun recentCommands(entries: List<ChatEntry>, prefix: String): List<String> {
    if (prefix != "/" && !command.matches(prefix)) return emptyList()
    return entries.asReversed().asSequence().filterIsInstance<ChatEntry.User>()
        .map { it.text.takeWhile { c -> !c.isWhitespace() } }
        .filter { it.startsWith(prefix, ignoreCase = true) && command.matches(it) }
        .distinct().take(4).toList()
}
