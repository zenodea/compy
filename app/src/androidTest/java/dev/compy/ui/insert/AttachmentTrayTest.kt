package dev.compy.ui.insert

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import dev.compy.rex.RexError
import dev.compy.system.isSharedContent
import dev.compy.rex.ServerConfig
import dev.compy.rex.ServerConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AttachmentTrayTest {
    @Test fun externalFilesNeedAContentProvider() {
        assertTrue(Uri.parse("content://picker/image/1").isSharedContent())
        assertFalse(Uri.parse("file:///tmp/example").isSharedContent())
        assertFalse(Uri.parse("content:///no-provider").isSharedContent())
        assertFalse(Uri.parse("https://example.org/photo").isSharedContent())
    }

    @Test fun aLateKeyboardCopySurvivesAFailedSend() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        // Never start a transfer: hold the first item's preparation and disable background jobs.
        val scope = CoroutineScope(Job()).apply { cancel() }
        val connection = ServerConnection(ServerConfig("test", "http://localhost"), "test", OkHttpClient(), scope, "test", "test")
        val tray = AttachmentTray(context, scope, connection, "session", "pane") { false }
        val preparing = Job()
        val first = Attachment(Uri.EMPTY, null).apply {
            job = preparing
            state = Attachment.State.Failed("unreadable")
        }
        tray.items += first
        val copy = File.createTempFile("keyboard", ".png", context.cacheDir)
        val uri = Uri.fromFile(copy)
        try {
            val send = async(start = CoroutineStart.UNDISPATCHED) {
                runCatching { tray.deliver { error("nothing should be sent") } }.exceptionOrNull()
            }
            assertTrue(tray.delivering)
            tray.add(listOf(uri), mapOf(uri to copy))
            preparing.complete()
            assertEquals("upload_failed", (send.await() as RexError).code)
            assertFalse(tray.delivering)
            assertEquals(listOf(first.uri, uri), tray.items.map { it.uri })
            assertTrue(copy.exists())
            tray.clear()
            assertFalse(copy.exists())
        } finally {
            preparing.cancel()
            copy.delete()
            connection.shutdown()
        }
    }
}
