package dev.compy.system

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Finds a screenshot taken in the last few minutes, to offer it where photos are attached. It
 * needs to read the phone's photos, which Compy asks for only when the person turns this on.
 */
object RecentScreenshots {
    /** How old a screenshot may be and still be offered. */
    const val WINDOW_MS = 5 * 60 * 1000L

    /** The permissions to ask for. Android 14 lets the person share only some photos instead. */
    val permissions = arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)

    enum class Access { All, Chosen, None }

    /**
     * How much of the phone's photos Compy can see. With [Access.Chosen] it sees only the photos
     * the person picked, which a screenshot taken later isn't among.
     */
    fun access(context: Context): Access = when {
        granted(context, Manifest.permission.READ_MEDIA_IMAGES) -> Access.All
        granted(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> Access.Chosen
        else -> Access.None
    }

    private fun granted(context: Context, permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    data class Shot(val uri: Uri, val name: String, val takenAt: Long)

    /** Whether a picture saved in [folder] as [name] is a screenshot. Phone makers name both differently. */
    fun isScreenshot(folder: String?, name: String?): Boolean {
        val f = folder.orEmpty().lowercase()
        val n = name.orEmpty().lowercase()
        return "screenshot" in f || n.startsWith("screenshot")
    }

    /** Whether a screenshot taken at [takenAt] is recent enough to offer at [now]. */
    fun isRecent(takenAt: Long, now: Long): Boolean = takenAt <= now + 60_000 && now - takenAt <= WINDOW_MS

    /** The newest screenshot taken in the last few minutes, or null, also when Compy can't look. */
    suspend fun latest(context: Context, now: Long = System.currentTimeMillis()): Shot? = withContext(Dispatchers.IO) {
        if (access(context) == Access.None) return@withContext null
        runCatching {
            val columns = arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.RELATIVE_PATH,
                MediaStore.Images.Media.DATE_ADDED,
            )
            val since = (now - WINDOW_MS) / 1000
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                columns,
                "${MediaStore.Images.Media.DATE_ADDED} >= ?",
                arrayOf(since.toString()),
                "${MediaStore.Images.Media.DATE_ADDED} DESC",
            )?.use { c ->
                var checked = 0
                while (c.moveToNext() && checked++ < 20) {
                    val name = c.getString(1)
                    val takenAt = c.getLong(3) * 1000
                    if (isScreenshot(c.getString(2), name) && isRecent(takenAt, now)) {
                        val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0))
                        return@runCatching Shot(uri, name ?: "screenshot.png", takenAt)
                    }
                }
                null
            }
        }.getOrNull()
    }

    /**
     * The newest recent screenshot, again whenever the phone's pictures change and every half
     * minute, so one just taken shows up and an old one goes.
     */
    fun updates(context: Context): Flow<Shot?> = callbackFlow {
        val observer = object : ContentObserver(null) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }
        val resolver = context.contentResolver
        val watching = runCatching { resolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, observer) }.isSuccess
        val ticker = launch {
            while (true) {
                send(Unit)
                delay(30_000)
            }
        }
        awaitClose {
            ticker.cancel()
            if (watching) runCatching { resolver.unregisterContentObserver(observer) }
        }
    }.conflate().map { latest(context) }.distinctUntilChanged()

    /** "just now", or "3 min ago". */
    fun age(takenAt: Long, now: Long = System.currentTimeMillis()): String {
        val minutes = ((now - takenAt) / 60_000).coerceAtLeast(0)
        return if (minutes < 1) "just now" else "$minutes min ago"
    }
}
