package dev.compy.live

import dev.compy.rex.COMPY_KEYS
import dev.compy.rex.DeclaredActions
import dev.compy.rex.FileDownload
import dev.compy.rex.RexControl
import dev.compy.rex.SideControl
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * What Compy's main connection relies on at the revision it speaks, checked against a live server.
 */
class LiveRevisionTest {
    private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.content

    private fun <T> withMain(onEvent: (String, JsonObject?) -> Unit = { _, _ -> }, work: suspend (RexControl) -> T): T = runBlocking {
        val control = RexControl(LiveRex.http, LiveRex.require(), "Compy live test", "test", onEvent = onEvent, onClosed = { _, _ -> })
        try {
            val welcome = control.open(null)
            assertEquals(RexControl.API_REVISION, welcome.apiRevision)
            work(control)
        } finally {
            control.close()
        }
    }

    @Test
    fun aSessionsEventsArriveWrappedAsCompyReadsThem() {
        val pane = LiveRex.pane()
        val events = CopyOnWriteArrayList<Pair<String, JsonObject?>>()
        withMain(onEvent = { type, payload -> events += type to payload }) { main ->
            main.call("session.bootstrap", buildJsonObject {
                put("event_scope", "all")
                put("attach_session_ids", buildJsonArray { add(JsonPrimitive(pane.sessionId)) })
            })
            val label = (main.call("session.view", buildJsonObject { put("session_id", pane.sessionId) }) as JsonObject).text("label")!!
            withMain { other ->
                other.call("session.attach", buildJsonObject { put("session_id", pane.sessionId) })
                other.call("session.set_label", buildJsonObject { put("session_id", pane.sessionId); put("label", "$label live") })
                other.call("session.set_label", buildJsonObject { put("session_id", pane.sessionId); put("label", label) })
            }
            kotlinx.coroutines.delay(500)
        }
        val renamed = events.filter { it.first == "session_event" }.mapNotNull { (_, payload) ->
            val event = payload?.get("event") as? JsonObject ?: return@mapNotNull null
            if (payload.text("session_id") != pane.sessionId || event.text("type") != "session_label_changed") return@mapNotNull null
            (event["payload"] as? JsonObject)?.text("label")
        }
        assertTrue(renamed.toString(), renamed.size >= 2 && renamed.last() == renamed.first().removeSuffix(" live"))
    }

    @Test
    fun rexKeepsTheActionsCompyDeclares() = withMain { main ->
        main.call("client.keymap", JsonObject(COMPY_KEYS + ("actions" to DeclaredActions.toJson())))
        val pane = LiveRex.pane()
        val me = (main.call("session.attach", buildJsonObject { put("session_id", pane.sessionId) }) as JsonObject).text("client_id")!!
        val inspected = main.call("client.inspect", buildJsonObject { put("client_id", me) }) as JsonObject
        val names = (inspected["actions"] as JsonArray).map { (it as JsonObject).text("name") }
        assertEquals(DeclaredActions.all.map { it.name }, names)
    }

    @Test
    fun theMainConnectionLentOutDownloadsAndStaysOpen() {
        val pane = LiveRex.pane()
        withMain { main ->
            val attached = mutableListOf<String>()
            val lent = SideControl(main, RexControl.API_REVISION, LiveRex.http, LiveRex.require(), attachVia = { id ->
                main.call("session.attach", buildJsonObject { put("session_id", id) })
                attached += id
            })
            val ticket = FileDownload.begin(lent, pane.sessionId, pane.blockId, "/etc/hosts")
            assertTrue(ticket.ticket.isNotEmpty())
            assertEquals(listOf(pane.sessionId), attached)
            lent.close()
            // Still the app's connection after its loan ends.
            main.call("session.list")
        }
    }
}
