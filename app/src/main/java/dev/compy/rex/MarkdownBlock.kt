package dev.compy.rex

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** dev.renux.markdown.document returns metadata only when the revision matches. */
internal data class MarkdownPage(
    val revision: String,
    val source: String,
    val path: String?,
    val heading: String?,
) {
    fun sibling(link: String): String {
        val name = link.substringBefore('#')
        require(name.isNotBlank() && !name.startsWith('/') && ':' !in name && '\u0000' !in name)
        val parent = path?.substringBeforeLast('/', "").orEmpty()
        return if (parent.isEmpty()) name else "$parent/$name"
    }
}

internal fun markdownPage(result: JsonElement?, previous: MarkdownPage?): MarkdownPage {
    val obj = result.obj() ?: error("Missing Markdown document")
    fun text(key: String) = (obj[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    val revision = text("revision")?.takeIf { it.length in 1..128 } ?: error("Missing document revision")
    if (previous?.revision == revision) return previous
    val source = text("markdown") ?: error("Missing Markdown source")
    require(source.length <= 128 * 1024 && source.toByteArray().size <= 128 * 1024) { "Markdown exceeds 128 KiB" }
    return MarkdownPage(revision, source, text("path"), text("heading"))
}

internal suspend fun ServerConnection.readMarkdown(
    sessionId: String, blockId: String, previous: MarkdownPage?, open: String? = null,
): MarkdownPage {
    suspend fun request(method: String, key: String, value: String) = callInSession(sessionId, "block.method", buildJsonObject {
        put("session_id", sessionId)
        put("block_id", blockId)
        put("method", method)
        put("args", buildJsonObject { put(key, value) })
    })
    // Only a user gesture issues open. Never replay it on a reconnect or a failed read.
    if (open != null) request("open", "path", open)
    return markdownPage(request("document", "revision", previous?.revision.orEmpty()), previous)
}
