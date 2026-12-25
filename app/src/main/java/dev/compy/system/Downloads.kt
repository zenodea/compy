package dev.compy.system

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import dev.compy.rex.files.FetchFile
import dev.compy.rex.files.FetchSink
import java.io.IOException
import java.io.OutputStream

/**
 * The phone's Downloads folder as the place fetched files land. Each file is hidden from other
 * apps until it is whole, and removed if it never becomes whole. A folder from a host becomes a
 * folder of the same name here, with its own folders inside it.
 */
class DownloadsSink(private val context: Context) : FetchSink {
    private val resolver get() = context.contentResolver

    override fun folder(name: String): String {
        // Only what Compy itself saved can be seen here, which is whose files a second fetch
        // of the same folder would otherwise be mixed with.
        for (n in 1..99) {
            val candidate = if (n == 1) name else "$name ($n)"
            val taken = runCatching {
                resolver.query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    arrayOf(MediaStore.Downloads._ID),
                    "${MediaStore.Downloads.RELATIVE_PATH} LIKE ?",
                    arrayOf("${Environment.DIRECTORY_DOWNLOADS}/${candidate.replace("%", "\\%").replace("_", "\\_")}/%"),
                    null,
                )?.use { it.count > 0 }
            }.getOrNull() == true
            if (!taken) return candidate
        }
        return name
    }

    override fun create(under: List<String>, name: String): FetchFile {
        val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, type)
            if (under.isNotEmpty()) put(MediaStore.Downloads.RELATIVE_PATH, (listOf(Environment.DIRECTORY_DOWNLOADS) + under).joinToString("/"))
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("The phone has nowhere to save downloads")
        val out = try {
            resolver.openOutputStream(uri) ?: throw IOException("Couldn't write to Downloads")
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        return Saved(uri, out)
    }

    override fun room(): Long =
        runCatching { android.os.StatFs(Environment.getExternalStorageDirectory().path).availableBytes }.getOrDefault(Long.MAX_VALUE)

    private inner class Saved(private val uri: Uri, override val out: OutputStream) : FetchFile {
        override fun keep() {
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        }

        override fun discard() {
            runCatching { resolver.delete(uri, null, null) }
        }
    }
}
