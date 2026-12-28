package dev.compy.ui.insert

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import dev.compy.AppState
import dev.compy.system.InsertFiles
import dev.compy.system.isSharedContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * The photo picker, file picker and camera, registered with the activity rather than a screen.
 * Android may end Compy while one is open, a camera app especially, and starts it again to hand
 * over the answer. What the picker was opened for is kept in the activity's saved state, and the
 * answer is matched to it by name, so it still reaches the right pane then.
 */
object InsertPickers {
    enum class Pick { Photos, Files, Camera }

    /** Where an open picker's answer goes: a pane of a session on a server. */
    internal data class Pending(val serverId: String, val sessionId: String, val target: InsertTarget) {
        fun encode() = listOf(serverId, sessionId, target.encode()).joinToString("\n")

        companion object {
            fun decode(text: String?): Pending? {
                val parts = text?.split('\n') ?: return null
                if (parts.size != 3 || parts.any { it.isBlank() }) return null
                return Pending(parts[0], parts[1], InsertTarget.decode(parts[2]) ?: return null)
            }
        }
    }

    private var photos: ActivityResultLauncher<PickVisualMediaRequest>? = null
    private var files: ActivityResultLauncher<Array<String>>? = null
    private var camera: ActivityResultLauncher<Uri>? = null
    private var cameraPermission: ActivityResultLauncher<String>? = null
    private var pending: Pending? = null
    private var photoPath: String? = null

    /** Called from the activity's onCreate, after its saved state is back. */
    fun register(activity: ComponentActivity, app: AppState) {
        val context = activity.applicationContext
        val saved = activity.savedStateRegistry.consumeRestoredStateForKey(STATE_KEY)
        pending = Pending.decode(saved?.getString("pending"))
        photoPath = saved?.getString("photo")
        // Each activity has its own registry, so this is the first time for this one.
        runCatching {
            activity.savedStateRegistry.registerSavedStateProvider(STATE_KEY) {
                Bundle().apply {
                    putString("pending", pending?.encode())
                    putString("photo", photoPath)
                }
            }
        }
        photos = activity.registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PICKED)) { deliver(context, app, it, emptyMap()) }
        files = activity.registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { deliver(context, app, it, emptyMap()) }
        camera = activity.registerForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
            val file = photoPath?.let(::File)
            photoPath = null
            if (file == null) return@registerForActivityResult
            if (!taken || file.length() <= 0L) {
                file.delete()
                pending = null
                return@registerForActivityResult
            }
            val uri = Uri.fromFile(file)
            deliver(context, app, listOf(uri), mapOf(uri to file))
        }
        cameraPermission = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                openCamera(activity)?.let { Toast.makeText(activity, it, Toast.LENGTH_LONG).show() }
            } else {
                pending = null
                Toast.makeText(activity, "Compy needs the camera to take a photo", Toast.LENGTH_LONG).show()
            }
        }
    }


    private fun deliver(context: Context, app: AppState, uris: List<Uri>, temps: Map<Uri, File>) {
        val to = pending ?: return temps.values.forEach { it.delete() }
        pending = null
        if (uris.isEmpty()) return
        if (uris.any { it !in temps && !it.isSharedContent() }) {
            Toast.makeText(context, "Couldn't read that attachment", Toast.LENGTH_SHORT).show()
            return
        }
        app.scope.launch(Dispatchers.Main) {
            // After Android ended the app, the server's connection is made again as it starts.
            val connection = withTimeoutOrNull(CONNECT_WAIT_MS) { app.connections.first { to.serverId in it }[to.serverId] }
            if (connection == null) {
                temps.values.forEach { it.delete() }
                return@launch
            }
            insertInto(context, app.scope, { app.settings.value.shrinkPhotos }, connection, to.sessionId, to.target, uris, temps)
        }
    }

    /**
     * Opens [pick] for [target] in the session [sessionId] on [serverId]. Returns a message for
     * the person when it couldn't be opened.
     */
    fun launch(activity: ComponentActivity?, pick: Pick, serverId: String, sessionId: String, target: InsertTarget): String? {
        // Activity results have no destination of their own. Never redirect an earlier result.
        if (pending != null) return "Finish choosing the previous attachment first"
        pending = Pending(serverId, sessionId, target)
        val opened = runCatching {
            when (pick) {
                Pick.Photos -> photos?.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                Pick.Files -> files?.launch(arrayOf("*/*"))
                Pick.Camera -> {
                    val context = activity ?: return@runCatching null
                    // Compy holds the camera permission for scanning codes, and while it does,
                    // Android lets the camera app be opened only once it's granted.
                    if (context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                        return openCamera(context)
                    }
                    cameraPermission?.launch(Manifest.permission.CAMERA)
                }
            }
        }.getOrNull()
        if (opened == null) {
            pending = null
            return "This phone has no app to pick that with"
        }
        return null
    }

    private fun openCamera(activity: ComponentActivity): String? {
        val file = runCatching { InsertFiles.newPhoto(activity) }.getOrNull()
        val uri = file?.let { runCatching { InsertFiles.cameraUri(activity, it) }.getOrNull() }
        if (file == null || uri == null) {
            file?.delete()
            pending = null
            return "Couldn't make room for a photo"
        }
        photoPath = file.path
        return runCatching { checkNotNull(camera).launch(uri) }.fold(
            onSuccess = { null },
            onFailure = {
                file.delete()
                photoPath = null
                pending = null
                "This phone has no camera app to use"
            },
        )
    }

    private const val STATE_KEY = "dev.compy.insert"
    private const val CONNECT_WAIT_MS = 30_000L

    /** The most photos picked at once. Rex types all their paths on one line. */
    private const val MAX_PICKED = 20
}
