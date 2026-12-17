package dev.compy.rex

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import dev.compy.rex.files.detail

/** How a question from a Rex action is answered. */
enum class PromptMode {
    /** Text is typed. */
    Input,

    /** One of the items is picked. */
    Single,

    /** Any number of the items are ticked, then confirmed. */
    Multiple,

    /** One of the items is picked, or something else is typed. */
    Other,
}

/** One thing to pick. [icon] is a name from Rex's short list, such as `folder`, or null for none. */
data class PromptItem(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val detail: String = "",
    val icon: String? = null,
    val selected: Boolean = false,
)

/**
 * A question a Rex action puts to the person with `rex.ui.input` or `rex.ui.pick`. The server
 * sends it to every app that can show it, and the first answer from any of them ends it on all.
 */
data class ClientPrompt(
    /** Names the question on the connection it came over, which is where its answer goes. */
    val callId: String,
    val mode: PromptMode,
    val title: String,
    val items: List<PromptItem> = emptyList(),
    val placeholder: String = "",
    /** Text already in the field when the question opens. */
    val value: String = "",
    /** What the action calls the button that confirms, or null for the usual word. */
    val confirm: String? = null,
) {
    /** The items whose title, subtitle or detail holds every word of [query], in their own order. */
    fun matching(query: String): List<PromptItem> {
        val words = query.trim().split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return items
        return items.filter { item -> words.all { item.title.contains(it, true) || item.subtitle.contains(it, true) || item.detail.contains(it, true) } }
    }
}

/** What the person did with a question, in the form `client.reply` takes as its result. */
sealed interface PromptAnswer {
    data class Text(val text: String) : PromptAnswer
    data class Ids(val ids: List<String>) : PromptAnswer
    data object Cancelled : PromptAnswer

    fun toJson(): JsonObject = buildJsonObject {
        when (this@PromptAnswer) {
            is Text -> put("text", text)
            is Ids -> put("ids", JsonArray(ids.map { JsonPrimitive(it) }))
            Cancelled -> put("cancelled", true)
        }
    }
}

object ClientPrompts {
    /** More items than anyone would scroll through on a phone, and than Renux takes. */
    const val MAX_ITEMS = 2000

    /**
     * Reads the `prompt` of a `client_prompt_requested` event, or returns null for one Compy can't
     * show: a kind it doesn't know, no title, too many items, or a pick that is both several and
     * free text, which has no answer that says both.
     */
    fun parse(callId: String, prompt: JsonObject): ClientPrompt? {
        val title = prompt["title"].str() ?: return null
        val multiple = prompt["multiple"].bool() == true
        val other = prompt["allow_other"].bool() == true
        val mode = when (prompt["kind"].str()) {
            "input" -> PromptMode.Input
            "pick" -> when {
                multiple && other -> return null
                multiple -> PromptMode.Multiple
                other -> PromptMode.Other
                else -> PromptMode.Single
            }
            else -> return null
        }
        val items = if (mode == PromptMode.Input) {
            emptyList()
        } else {
            val list = prompt["items"].arr().orEmpty()
            if (list.size > MAX_ITEMS) return null
            list.map { item(it) ?: return null }
        }
        return ClientPrompt(
            callId = callId,
            mode = mode,
            title = title,
            items = items,
            placeholder = prompt["placeholder"].str().orEmpty(),
            value = prompt["value"].str().orEmpty(),
            confirm = prompt["confirm"].str()?.takeIf { it.isNotBlank() },
        )
    }

    /** An item is its id alone, or an object that says more about it. */
    private fun item(element: JsonElement): PromptItem? {
        if (element is JsonPrimitive) return element.str()?.let { PromptItem(it, it) }
        val obj = element.obj() ?: return null
        val id = obj["id"].str() ?: return null
        return PromptItem(
            id = id,
            title = obj["title"].str() ?: id,
            subtitle = obj["subtitle"].str().orEmpty(),
            detail = obj["detail"].str().orEmpty(),
            icon = obj["icon"].str(),
            selected = obj["selected"].bool() == true,
        )
    }
}
