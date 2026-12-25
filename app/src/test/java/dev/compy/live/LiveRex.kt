package dev.compy.live

import dev.compy.rex.RexControl
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import java.util.concurrent.TimeUnit

/**
 * A Rex server to run Compy's own protocol code against, for the tests in this folder. They are
 * skipped unless COMPY_LIVE_REX names one, such as `http://127.0.0.1:18431`: a throwaway server
 * started for the purpose, never the one you work in. The server needs one session with a shell.
 */
internal object LiveRex {
    val url: String? = System.getenv("COMPY_LIVE_REX")?.takeIf { it.isNotBlank() }

    val http: OkHttpClient by lazy { OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS).connectTimeout(5, TimeUnit.SECONDS).build() }

    /** Skips the test calling it when there is no server to use, and returns the server's address. */
    fun require(): String {
        assumeTrue("COMPY_LIVE_REX is not set", url != null)
        return url!!
    }

    class Pane(val sessionId: String, val blockId: String)

    /** The first terminal of the server's first session. */
    fun pane(): Pane = runBlocking {
        val control = RexControl(http, require(), "Compy live test", "test", onEvent = { _, _ -> }, onClosed = { _, _ -> })
        try {
            control.open(null)
            val sessions = (control.call("session.list") as JsonObject)["sessions"] as JsonArray
            val sessionId = ((sessions.first() as JsonObject)["session_id"] as JsonPrimitive).content
            control.call("session.attach", buildJsonObject { put("session_id", sessionId) })
            val blocks = (control.call("session.list_blocks", buildJsonObject { put("session_id", sessionId) }) as JsonObject)["blocks"] as JsonArray
            val terminal = blocks.map { it as JsonObject }.first { (it["creator_name"] as JsonPrimitive).content.endsWith(".terminal") }
            Pane(sessionId, (terminal["block_id"] as JsonPrimitive).content)
        } finally {
            control.close()
        }
    }
}
