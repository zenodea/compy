package dev.compy.system

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import dev.compy.rex.files.UploadFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** External apps may share provider content, never a path to open with Compy's own permissions. */
internal fun Uri.isSharedContent(): Boolean = scheme == "content" && !authority.isNullOrBlank()

/**
 * Turns files picked or shared on the phone into uploads. A file whose size its app doesn't report
 * is copied into the cache first, because Rex needs each file's exact size before its bytes. With
 * [shrink], large photos go as smaller copies (see [PhotoShrink]).
 */
suspend fun uploadFiles(context: Context, uris: List<Uri>, shrink: Boolean = false): List<UploadFile> = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    val dir = File(context.cacheDir, "uploads")
    // Copies an upload left behind, such as when the app was closed partway through.
    val stale = System.currentTimeMillis() - 60 * 60 * 1000L
    dir.listFiles()?.filter { it.lastModified() < stale }?.forEach { it.delete() }
    uris.mapIndexed { i, uri ->
        var name: String? = null
        var size: Long? = null
        // A file of Compy's own, such as a photo just taken, is read straight from where it is.
        val local = if (uri.scheme == "file") uri.path?.let(::File) else null
        if (local != null) {
            name = local.name
            size = local.length().takeIf { local.isFile }
        } else {
            runCatching {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 && !c.isNull(it) }?.let { name = c.getString(it) }
                        c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }?.let { size = c.getLong(it) }
                    }
                }
            }
        }
        val plainName = pickerName(context, uri, name) ?: name?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "file-${i + 1}"
        // A picture copied to the clipboard often has no name of its own. Without an ending, the
        // program that is handed its path couldn't tell that it is a picture.
        val fileName = withExtension(plainName, runCatching { resolver.getType(uri) }.getOrNull())
        val known = size
        val smaller = if (shrink && PhotoShrink.shrinks(mimeOf(context, uri, fileName))) PhotoShrink.shrink(context, uri, known ?: 0, dir) else null
        when {
            smaller != null -> UploadFile(PhotoShrink.shrunkName(fileName), smaller.length(), discard = { smaller.delete() }) { smaller.inputStream() }
            local != null && known != null -> UploadFile(fileName, known) { local.inputStream() }
            known != null && known >= 0 -> UploadFile(fileName, known) { resolver.openInputStream(uri) ?: error("Couldn't open $fileName") }
            else -> {
                dir.mkdirs()
                val copy = File.createTempFile("upload", null, dir)
                try {
                    resolver.openInputStream(uri)?.use { input -> copy.outputStream().use { input.copyTo(it) } } ?: error("Couldn't open $fileName")
                } catch (e: Exception) {
                    copy.delete()
                    throw e
                }
                UploadFile(fileName, copy.length(), discard = { copy.delete() }) { copy.inputStream() }
            }
        }
    }
}

/**
 * Android's photo picker hides a photo's own name and calls it by a number, such as 20.jpg. A
 * name from when it was taken, photo-20261217-092446.jpg, says more in the terminal.
 */
private fun pickerName(context: Context, uri: Uri, given: String?): String? {
    if (uri.authority != MediaStore.AUTHORITY || "picker" !in uri.pathSegments.joinToString("/")) return null
    val taken = runCatching {
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATE_TAKEN), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }
    }.getOrNull() ?: return null
    val ext = given?.substringAfterLast('.', "")?.takeIf { it.isNotEmpty() && it.length <= 5 } ?: "jpg"
    return "photo-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(taken)) + "." + ext
}

/** What kind of file [uri] is, from its app or else from the end of its [name]. */
fun mimeOf(context: Context, uri: Uri, name: String): String? =
    runCatching { context.contentResolver.getType(uri) }.getOrNull()
        ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())

/** A file's name with the ending its kind goes by, when the name has none: `image/png` makes `clip` into `clip.png`. */
internal fun withExtension(name: String, mimeType: String?): String {
    if ('.' in name.trimStart('.')) return name
    val extension = when (mimeType) {
        null -> null
        "image/jpeg" -> "jpg"
        "text/plain" -> "txt"
        else -> mimeType.substringAfter('/', "").substringBefore('+').takeIf { it.isNotEmpty() && it.all { c -> c.isLetterOrDigit() } && it != "*" }
    }
    return if (extension == null) name else "$name.$extension"
}

/** "photo.jpg", or "3 files". */
fun uploadLabel(files: List<UploadFile>): String = if (files.size == 1) files[0].name else "${files.size} files"
