package dev.compy.system

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Hands the camera app a file to save a photo into. A class of its own, since Android allows one entry per provider class. */
class CameraFileProvider : FileProvider()

/**
 * Files Compy makes on the way to a pane: photos taken with the camera, and copies of pictures
 * pasted or sent by the keyboard, whose apps may take back the right to read them at any moment.
 * They live in the cache and are deleted once sent.
 */
object InsertFiles {
    private const val KEEP_MS = 24 * 60 * 60 * 1000L

    private fun dir(context: Context, name: String): File {
        val dir = File(context.cacheDir, name)
        dir.mkdirs()
        // Ones left behind, such as when the app was closed before they were sent.
        val stale = System.currentTimeMillis() - KEEP_MS
        dir.listFiles()?.filter { it.lastModified() < stale }?.forEach { it.delete() }
        return dir
    }

    private fun stamp() = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())

    /** A file in [dir] called [name], or a numbered one beside it when that's taken. */
    private fun fresh(dir: File, name: String): File {
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var file = File(dir, name)
        var n = 2
        while (!file.createNewFile()) file = File(dir, "$base-${n++}$ext")
        return file
    }

    /** A new empty file for the camera to fill, named for when it was taken. */
    fun newPhoto(context: Context): File = fresh(dir(context, "camera"), "photo-${stamp()}.jpg")

    /** The address the camera app writes [file] through. */
    fun cameraUri(context: Context, file: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.camera", file)

    /**
     * Copies what [uri] holds into the cache, keeping its name when its app gives one. A pasted
     * picture often has none, so it's named for when it was pasted, with the ending its kind has.
     */
    fun copyIn(context: Context, uri: Uri, mime: String?): File {
        val resolver = context.contentResolver
        val given = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
            }
        }.getOrNull()
        val name = safeName(given) ?: run {
            val ext = (mime ?: runCatching { resolver.getType(uri) }.getOrNull())?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) } ?: "png"
            "pasted-${stamp()}.$ext"
        }
        val file = fresh(dir(context, "pasted"), name)
        try {
            resolver.openInputStream(uri)?.use { input -> file.outputStream().use { input.copyTo(it) } } ?: error("Couldn't read that picture")
        } catch (e: Exception) {
            file.delete()
            throw e
        }
        return file
    }

    /**
     * A name safe to use for a file in the cache, or null when [name] has nothing usable. A long
     * one is cut short before its ending, so it stays the same kind of file.
     */
    fun safeName(name: String?): String? {
        val last = name?.substringAfterLast('/')?.filter { it >= ' ' && it != '\u007f' }?.trim()
        if (last.isNullOrEmpty() || last == "." || last == "..") return null
        if (last.length <= MAX_NAME) return last
        val ext = last.substringAfterLast('.', "").takeIf { it.isNotEmpty() && it.length <= 10 }?.let { ".$it" }.orEmpty()
        return last.take(MAX_NAME - ext.length) + ext
    }

    private const val MAX_NAME = 120
}
