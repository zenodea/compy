package dev.compy.rex

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import dev.compy.rex.files.detail

/** The prompts here are the ones a Rex server (0.1.0-snapshot.2588) sent for `rex.ui.pick` and `rex.ui.input`. */
class ClientPromptTest {
    private fun parse(json: String) = ClientPrompts.parse("1", Json.parseToJsonElement(json) as JsonObject)

    @Test
    fun readsAPickOfOne() {
        val prompt = parse(
            """{"items": [{"id": "a", "title": "a"}, {"detail": "more", "icon": "folder", "id": "b", "subtitle": "sub", "title": "Bee"}],
                "kind": "pick", "placeholder": "Filter", "title": "Pick one"}""",
        )!!
        assertEquals(PromptMode.Single, prompt.mode)
        assertEquals("Pick one", prompt.title)
        assertEquals("Filter", prompt.placeholder)
        assertEquals(listOf(PromptItem("a", "a"), PromptItem("b", "Bee", "sub", "more", "folder")), prompt.items)
        assertEquals("1", prompt.callId)
    }

    @Test
    fun readsAPickOfSeveralWithSomeAlreadyTicked() {
        val prompt = parse(
            """{"confirm": "Use these", "items": [{"id": "x", "selected": true, "title": "Ex"}, {"id": "y", "title": "Why"}],
                "kind": "pick", "multiple": true, "title": "Pick some"}""",
        )!!
        assertEquals(PromptMode.Multiple, prompt.mode)
        assertEquals("Use these", prompt.confirm)
        assertEquals(listOf(true, false), prompt.items.map { it.selected })
    }

    @Test
    fun readsAPickThatTakesSomethingElse() {
        val prompt = parse("""{"allow_other": true, "items": [{"id": "one", "title": "one"}, {"id": "two", "title": "two"}], "kind": "pick", "title": "Pick or type"}""")!!
        assertEquals(PromptMode.Other, prompt.mode)
        assertNull(prompt.confirm)
    }

    @Test
    fun readsAQuestionToTypeAnAnswerTo() {
        val prompt = parse("""{"confirm": "Save", "kind": "input", "placeholder": "Name", "title": "Your name", "value": "zed"}""")!!
        assertEquals(PromptMode.Input, prompt.mode)
        assertEquals("zed", prompt.value)
        assertEquals(emptyList<PromptItem>(), prompt.items)
    }

    @Test
    fun takesAnItemGivenAsItsIdAlone() {
        val prompt = parse("""{"kind": "pick", "title": "t", "items": ["a", {"id": "b"}]}""")!!
        assertEquals(listOf(PromptItem("a", "a"), PromptItem("b", "b")), prompt.items)
    }

    @Test
    fun refusesWhatItCannotShow() {
        assertNull(parse("""{"kind": "pick", "items": ["a"]}"""))
        assertNull(parse("""{"kind": "form", "title": "t"}"""))
        assertNull(parse("""{"kind": "pick", "title": "t", "multiple": true, "allow_other": true, "items": ["a"]}"""))
        assertNull(parse("""{"kind": "pick", "title": "t", "items": [{"title": "no id"}]}"""))
        val many = (0..ClientPrompts.MAX_ITEMS).joinToString(",") { "\"$it\"" }
        assertNull(parse("""{"kind": "pick", "title": "t", "items": [$many]}"""))
    }

    @Test
    fun narrowsTheListToWhatHoldsEveryWordTyped() {
        val prompt = ClientPrompt(
            "1", PromptMode.Single, "t",
            listOf(PromptItem("1", "Compy main"), PromptItem("2", "Renux", "main branch"), PromptItem("3", "Notes", detail = "COMPY")),
        )
        assertEquals(listOf("1", "2", "3"), prompt.matching("  ").map { it.id })
        assertEquals(listOf("1", "2"), prompt.matching("main").map { it.id })
        assertEquals(listOf("1", "3"), prompt.matching("compy").map { it.id })
        assertEquals(listOf("1"), prompt.matching("main compy").map { it.id })
        assertEquals(emptyList<String>(), prompt.matching("zig").map { it.id })
    }

    @Test
    fun answersInTheFormTheServerTakes() {
        assertEquals("""{"text":"zeno"}""", PromptAnswer.Text("zeno").toJson().toString())
        assertEquals("""{"ids":["x","y"]}""", PromptAnswer.Ids(listOf("x", "y")).toJson().toString())
        assertEquals("""{"cancelled":true}""", PromptAnswer.Cancelled.toJson().toString())
    }
}
