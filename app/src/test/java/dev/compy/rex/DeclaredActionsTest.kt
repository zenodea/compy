package dev.compy.rex

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeclaredActionsTest {
    /** Arguments of the right types, as an action that takes them would be sent. */
    private fun sample(action: DeclaredAction): JsonObject? {
        if (action.args.isEmpty()) return null
        return buildJsonObject {
            action.args.forEach { (name, type) ->
                when {
                    name == "direction" -> put(name, "right")
                    name == "key" -> put(name, "ctrl+a")
                    name == "name" -> put(name, "resize")
                    name == "motion" -> put(name, "left")
                    name == "kind" -> put(name, "line")
                    type == "integer" -> put(name, 1)
                    type == "boolean" -> put(name, false)
                    else -> put(name, "x")
                }
            }
        }
    }

    @Test fun everyDeclaredActionIsOneCompyCarriesOut() {
        DeclaredActions.all.forEach { action ->
            assertNotNull(action.name, ClientActions.parse(action.name, sample(action)))
        }
    }

    @Test fun eachNameIsDeclaredOnce() {
        val names = DeclaredActions.all.map { it.name }
        assertEquals(names.size, names.toSet().size)
    }

    @Test fun anActionCompyDoesntHaveIsntDeclared() {
        val names = DeclaredActions.all.map { it.name }.toSet()
        listOf("client.quick_look", "pane.select_all", "client.host.remove").forEach {
            assertNull(it, ClientActions.parse(it, null))
            assertTrue(it, it !in names)
        }
    }

    @Test fun declaresThemAsRexTakesThem() {
        val json = DeclaredActions.toJson()
        assertEquals(DeclaredActions.all.size, json.size)
        val split = json.map { it.jsonObject }.first { it["name"]?.jsonPrimitive?.content == "pane.split" }
        assertEquals(JsonPrimitive("client"), split["kind"])
        assertEquals(JsonPrimitive("Pane"), split["category"])
        val schema = split["args"]!!.jsonObject
        assertEquals(JsonPrimitive("object"), schema["type"])
        assertEquals(JsonPrimitive("string"), schema["properties"]!!.jsonObject["direction"]!!.jsonObject["type"])
        // Nothing stops Rex from passing on what Compy reads past, such as an older spelling.
        assertNull(schema["required"])
        assertNull(schema["additionalProperties"])
        val close = json.map { it.jsonObject }.first { it["name"]?.jsonPrimitive?.content == "pane.close" }
        assertNull(close["args"])
        assertTrue(json.all { it.jsonObject["title"]?.jsonPrimitive?.content?.isNotBlank() == true })
    }
}
