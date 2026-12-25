package dev.compy.ui.files

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import dev.compy.rex.files.DownloadError
import dev.compy.rex.files.FileDownload
import dev.compy.rex.files.FileKind
import dev.compy.rex.files.PathRef
import dev.compy.rex.files.RemoteFile
import dev.compy.rex.files.RemoteListing
import dev.compy.rex.RexError
import dev.compy.rex.RexKey
import dev.compy.rex.SideControl
import dev.compy.rex.files.kindFromName
import dev.compy.rex.files.listDir
import dev.compy.rex.files.looksLikeText
import dev.compy.rex.files.parentPath
import dev.compy.rex.files.parsePathRef
import dev.compy.rex.files.safeLocalName
import dev.compy.rex.files.shellQuote
import dev.compy.rex.files.shellStyleOf
import dev.compy.rex.files.extensionOf
import dev.compy.rex.files.utf8Boundary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicInteger
import dev.compy.ui.workspace.WorkspaceController

/** How the folder browser was opened, which decides what choosing something in it does. */
enum class BrowseMode { Open, Insert, GoTo }

/** The folder browser for a pane's machine, starting at [start]: empty means the pane's working directory. */
data class BrowseRequest(val blockId: String, val mode: BrowseMode, val start: String = "")

/** What the file sheet shows in place of the file. */
sealed interface FilePreview {
    data object Loading : FilePreview
    data class Picture(val bitmap: Bitmap) : FilePreview
    /** A PDF, open to draw its pages one at a time. */
    data class Pdf(val pages: PdfPages) : FilePreview
    data class Text(val lines: List<String>, val shownBytes: Long, val cut: Boolean, val line: Int?) : FilePreview
    data class Other(val note: String? = null) : FilePreview
}

/** One open file sheet: the file a pane named, and what is known of it so far. */
class FileSheet(val blockId: String, val ref: PathRef, val heading: String? = null) {
    var file by mutableStateOf<RemoteFile?>(null)
    var error by mutableStateOf<String?>(null)
    var preview by mutableStateOf<FilePreview>(FilePreview.Loading)
    var kind by mutableStateOf<FileKind?>(null)
    /** How much of a picture or PDF has arrived for its preview. */
    var loaded by mutableLongStateOf(0L)
    /** The PDF the preview has open, closed with the sheet. */
    @Volatile var pdf: PdfPages? = null
    /** How the last action went, shown in the sheet: messages behind it can't be seen. */
    var notice by mutableStateOf<String?>(null)
    /** A whole copy in the app's cache, once one has arrived, so later actions don't fetch it again. */
    @Volatile var copy: File? = null
    /** Another app was given the copy and may read it later, so closing the sheet keeps it. */
    @Volatile var handedOut = false
    var job: Job? = null
    val path: String get() = file?.path ?: ref.path
}

/** A file being fetched whole, for saving or for another app. Shown with its progress in the sheet. */
class FileTransfer(val sheet: FileSheet, val verb: String, val total: Long) {
    var received by mutableLongStateOf(0L)
    var job: Job? = null
}

/**
 * Looking at and fetching the files on the machine a session's panes run on: the file sheet,
 * the folder browser, and the side connection both use. Rex needs API revision 13 to send
 * files, which the session's own connection doesn't speak.
 */
class PaneFiles(internal val controller: WorkspaceController, private val context: Context) {
    private val app get() = controller.app
    private val connection get() = controller.connection
    private val sessionId get() = controller.sessionId

    var sheet by mutableStateOf<FileSheet?>(null)
        private set
    var browser by mutableStateOf<BrowseRequest?>(null)
    var transfer by mutableStateOf<FileTransfer?>(null)
        private set

    @Volatile private var side: SideControl? = null
    private val sideLock = Mutex()
    private val busy = AtomicInteger(0)
    private var idleClose: Job? = null

    private val cacheRoot get() = File(context.cacheDir, CACHE_FOLDER)

    /** Opens the file sheet for a path a pane wrote, or the folder browser if it names a folder. */
    fun open(blockId: String, raw: String, heading: String? = null) {
        val ref = parsePathRef(raw) ?: return controller.showMessage("That doesn't look like a path")
        closeSheet()
        val sheet = FileSheet(blockId, ref, heading)
        this.sheet = sheet
        sheet.job = app.scope.launch(Dispatchers.Main) {
            try {
                load(sheet)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                sheet.error = e.message ?: "Couldn't open that file"
            }
        }
    }

    fun browse(blockId: String, mode: BrowseMode, start: String = "") {
        browser = BrowseRequest(blockId, mode, start)
    }

    fun closeSheet() {
        val old = sheet ?: return
        sheet = null
        old.job?.cancel()
        old.pdf?.let { pdf -> app.scope.launch { pdf.close() } }
        // A copy fetched for sharing is no use to anyone once the sheet is closed. A save keeps going.
        transfer?.takeIf { it.sheet === old && it.verb != SAVING }?.let { cancelTransfer() }
        if (!old.handedOut) {
            old.copy?.parentFile?.let { folder -> app.scope.launch(Dispatchers.IO) { folder.deleteRecursively() } }
        }
    }

    fun cancelTransfer() {
        transfer?.job?.cancel()
        transfer = null
    }

    /** Lists a folder on the pane's machine. Throws an exception with a message meant for people. */
    suspend fun list(blockId: String, path: String, files: Boolean, prefix: String? = null): RemoteListing =
        withSide { it.listDir(sessionId, blockId, path, files, prefix) }

    /**
     * Types a path into the pane, quoted for its shell, with a space after it as a dropped file
     * has. [folder] is the folder it is or is in, which joins the recent folders.
     */
    fun insertPath(blockId: String, path: String, folder: String? = parentPath(path)) {
        controller.paste(quoted(blockId, path) + " ", blockId)
        folder?.let(::rememberFolder)
    }

    /** Types `cd` and the folder into the pane and runs it. */
    fun goTo(blockId: String, path: String) {
        controller.paste("cd " + quoted(blockId, path), blockId)
        controller.sendKey(RexKey.ENTER, blockId)
        rememberFolder(path)
    }

    /** Opens Go to directory at a recent folder, for the pane with the keyboard. */
    fun browseRecent(path: String) {
        val block = controller.focusedBlockId ?: return controller.showMessage("Open a pane first")
        browse(block, BrowseMode.GoTo, path)
    }

    /** Keeps a folder among the recent ones, which the folder browser and Go to Anything offer. */
    private fun rememberFolder(folder: String) {
        app.updateSettings { it.copy(recentFolders = withRecentFolder(it.recentFolders, folder)) }
    }

    fun copyPath(sheet: FileSheet) {
        controller.copy(sheet.path)
        tell(sheet, "Copied the path")
    }

    /** Says something in the sheet while it is open, where it can be seen, and as a message once it has closed. */
    private fun tell(sheet: FileSheet, text: String) {
        if (this.sheet === sheet) sheet.notice = text else controller.showMessage(text)
    }

    private fun quoted(blockId: String, path: String) = shellQuote(path, shellStyleOf(connection.programs.value[blockId]))

    private suspend fun load(sheet: FileSheet) {
        val begun = try {
            withSide { FileDownload.begin(it, sessionId, sheet.blockId, sheet.ref.path) }
        } catch (e: DownloadError) {
            when {
                // A name that really ends in `:12` is rare, but it is worth a second look.
                e.reason == DownloadError.Reason.NotFound && sheet.ref.asWritten != sheet.ref.path -> {
                    runCatching { withSide { FileDownload.begin(it, sessionId, sheet.blockId, sheet.ref.asWritten) } }.getOrNull()
                }
                else -> null
            } ?: run {
                if (e.reason == DownloadError.Reason.Folder) {
                    closeSheet()
                    browse(sheet.blockId, BrowseMode.Open, sheet.ref.path)
                } else {
                    sheet.error = e.message
                }
                return
            }
        }
        val file = begun.file
        sheet.file = file
        val kind = if (file.size == 0L) FileKind.Text else kindFromName(file.name)
        sheet.kind = kind
        try {
            preview(sheet, file, kind, begun.ticket)
        } catch (e: DownloadError) {
            // The file is still there to save or share, even when its preview didn't come.
            sheet.preview = FilePreview.Other(e.message)
        }
    }

    private suspend fun preview(sheet: FileSheet, file: RemoteFile, kind: FileKind?, ticket: String) {
        when (kind) {
            FileKind.Image -> {
                if (file.size > PICTURE_LIMIT) {
                    sheet.preview = FilePreview.Other("Too large to preview")
                    return
                }
                val copy = fetchCopy(sheet, ticket, PICTURE_LIMIT) { sheet.loaded = it }
                val bitmap = withContext(Dispatchers.Default) { decodePicture(copy) }
                sheet.preview = bitmap?.let { FilePreview.Picture(it) } ?: FilePreview.Other("Couldn't read this picture")
            }
            FileKind.Other -> if (extensionOf(file.name) == "pdf") pdfPreview(sheet, file, ticket) else sheet.preview = FilePreview.Other()
            else -> {
                val head = ByteArrayOutputStream()
                val received = withSide { side ->
                    FileDownload.receive(side.http, side.baseUrl, ticket, head, TEXT_PREVIEW_BYTES.toLong(), stopAtLimit = true)
                }
                val bytes = head.toByteArray()
                if (!looksLikeText(bytes)) {
                    sheet.kind = FileKind.Other
                    sheet.preview = FilePreview.Other()
                    return
                }
                sheet.kind = FileKind.Text
                if (received.whole) keepSmallCopy(sheet, bytes)
                if (bytes.isEmpty()) {
                    sheet.preview = FilePreview.Other("This file is empty")
                    return
                }
                sheet.preview = withContext(Dispatchers.Default) { textPreview(bytes, !received.whole, sheet.ref.line) }
            }
        }
    }

    /**
     * Fetches a PDF whole into the cache, where it also serves a later save or share, and opens
     * it to draw its pages. One too large to fetch for a look says so and can still be saved.
     */
    private suspend fun pdfPreview(sheet: FileSheet, file: RemoteFile, ticket: String) {
        if (file.size > PDF_LIMIT) {
            sheet.preview = FilePreview.Other("Too large to preview. PDFs of up to ${PDF_LIMIT / (1024 * 1024)} MB are shown here.")
            return
        }
        val copy = fetchCopy(sheet, ticket, PDF_LIMIT) { sheet.loaded = it }
        // Not cancelled halfway, so a PDF opened just as the sheet closed is still closed below.
        val opened = withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { PdfPages.open(copy) }
        val pages = opened.getOrElse {
            sheet.preview = FilePreview.Other(it.message)
            return
        }
        // The sheet may have closed while the file arrived, and then nothing would close the PDF.
        if (this.sheet !== sheet) {
            pages.close()
            return
        }
        sheet.pdf = pages
        sheet.preview = FilePreview.Pdf(pages)
    }

    /** A file that came whole in its preview is kept, so sharing it needs nothing more from the server. */
    private suspend fun keepSmallCopy(sheet: FileSheet, bytes: ByteArray) {
        val name = sheet.file?.name ?: return
        withContext(Dispatchers.IO) {
            runCatching {
                val folder = newCacheFolder()
                val out = File(folder, safeLocalName(name))
                out.writeBytes(bytes)
                sheet.copy = out
            }
        }
    }

    /** Saves the file to the phone's Downloads, through MediaStore, which needs no storage permission. */
    fun save(sheet: FileSheet) {
        val file = sheet.file ?: return
        start(sheet, SAVING) { t ->
            val resolver = context.contentResolver
            // Asked before anything is made in Downloads, so a refusal leaves nothing behind.
            val copy = sheet.copy?.takeIf { it.exists() }
            val room = freeSpace(Environment.getExternalStorageDirectory()) - SPACE_MARGIN
            val ticket = if (copy != null) {
                null
            } else {
                if (file.size > room) throw DownloadError(DownloadError.Reason.TooLarge, "There isn't room on the phone for this file")
                withSide { FileDownload.begin(it, sessionId, sheet.blockId, file.path) }.ticket
            }
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeLocalName(file.name))
                put(MediaStore.Downloads.MIME_TYPE, mimeType(file.name, sheet.kind))
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = withContext(Dispatchers.IO) {
                runCatching { resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) }.getOrNull()
            } ?: throw DownloadError(DownloadError.Reason.WriteFailed, "Couldn't make a file in Downloads")
            var done = false
            try {
                val out = withContext(Dispatchers.IO) { resolver.openOutputStream(uri) }
                    ?: throw DownloadError(DownloadError.Reason.WriteFailed, "Couldn't write to Downloads")
                out.use { stream ->
                    if (ticket == null) {
                        withContext(Dispatchers.IO) { copy?.inputStream()?.use { it.copyTo(stream) } }
                    } else {
                        withSide { side ->
                            FileDownload.receive(side.http, side.baseUrl, ticket, stream, room) { t.received = it }
                        }
                    }
                }
                withContext(Dispatchers.IO) {
                    resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
                }
                done = true
                val name = withContext(Dispatchers.IO) { savedName(uri) } ?: file.name
                tell(sheet, "Saved $name to Downloads")
            } finally {
                // Half a file is worse than none.
                if (!done) withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { runCatching { resolver.delete(uri, null, null) } }
            }
        }
    }

    /** Hands the file to another app through Android's share sheet. */
    fun share(sheet: FileSheet) = handOut(sheet) { uri, mime ->
        Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
    }

    /** Opens the file in another app that can show it. */
    fun openWith(sheet: FileSheet) = handOut(sheet) { uri, mime ->
        Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
    }

    private fun handOut(sheet: FileSheet, intent: (Uri, String) -> Intent) {
        val file = sheet.file ?: return
        start(sheet, PREPARING) { t ->
            val copy = sheet.copy?.takeIf { it.exists() } ?: run {
                val room = freeSpace(context.cacheDir) - SPACE_MARGIN
                if (file.size > room) throw DownloadError(DownloadError.Reason.TooLarge, "There isn't room on the phone for this file")
                if (file.size > SHARE_LIMIT) {
                    throw DownloadError(DownloadError.Reason.TooLarge, "That's too large to hand to another app. Save it to Downloads instead.")
                }
                val ticket = withSide { FileDownload.begin(it, sessionId, sheet.blockId, file.path) }.ticket
                fetchCopy(sheet, ticket, minOf(room, SHARE_LIMIT)) { t.received = it }
            }
            val uri = withContext(Dispatchers.IO) {
                FileProvider.getUriForFile(context, "${context.packageName}.files", copy)
            }
            val mime = mimeType(file.name, sheet.kind)
            sheet.handedOut = true
            val send = intent(uri, mime).apply { clipData = ClipData.newRawUri(file.name, uri) }
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            runCatching {
                context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure { tell(sheet, "No app can take that") }
        }
    }

    /** Runs one fetch of a whole file, shown in the sheet. One at a time keeps it simple to follow. */
    private fun start(sheet: FileSheet, verb: String, work: suspend (FileTransfer) -> Unit) {
        if (transfer != null) return tell(sheet, "Wait for the file that's on its way")
        val t = FileTransfer(sheet, verb, sheet.file?.size ?: 0L)
        transfer = t
        sheet.notice = null
        t.job = app.scope.launch(Dispatchers.Main) {
            try {
                work(t)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                tell(sheet, e.message ?: "The file didn't arrive")
            } finally {
                if (transfer === t) transfer = null
            }
        }
    }

    /** Fetches a whole file into a folder of its own in the app's cache. A file that didn't arrive whole is deleted. */
    private suspend fun fetchCopy(sheet: FileSheet, ticket: String, limit: Long, onProgress: (Long) -> Unit): File {
        val name = sheet.file?.name ?: "file"
        val folder = withContext(Dispatchers.IO) { newCacheFolder() }
        val out = File(folder, safeLocalName(name))
        var whole = false
        try {
            withContext(Dispatchers.IO) {
                FileOutputStream(out).use { stream ->
                    withSide { side -> FileDownload.receive(side.http, side.baseUrl, ticket, stream, limit, onProgress = onProgress) }
                }
            }
            whole = true
            sheet.copy = out
            return out
        } finally {
            if (!whole) withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { folder.deleteRecursively() }
        }
    }

    /** A new folder for one file, so files of the same name never meet. Old ones are cleared first. */
    private fun newCacheFolder(): File {
        cleanCache()
        val folder = File(cacheRoot, java.util.UUID.randomUUID().toString())
        if (!folder.mkdirs()) throw DownloadError(DownloadError.Reason.WriteFailed, "Couldn't make room for the file on the phone")
        return folder
    }

    /**
     * Clears copies left from earlier days, and the oldest ones while they add up to too much.
     * Another app may still be reading one it was handed, so new ones stay.
     */
    private fun cleanCache() {
        val folders = cacheRoot.listFiles()?.filter { it.isDirectory } ?: return
        val now = System.currentTimeMillis()
        val kept = folders.filter { folder ->
            val old = now - folder.lastModified() > CACHE_AGE_MS
            if (old) folder.deleteRecursively()
            !old
        }.sortedBy { it.lastModified() }
        var total = kept.sumOf { f -> f.listFiles()?.sumOf { it.length() } ?: 0L }
        for (folder in kept) {
            if (total <= CACHE_LIMIT) break
            total -= folder.listFiles()?.sumOf { it.length() } ?: 0L
            folder.deleteRecursively()
        }
    }

    init {
        app.scope.launch(Dispatchers.IO) { runCatching { cleanCache() } }
    }

    private fun savedName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    /**
     * Runs [work] on a connection that can send files, opening one when needed. A connection that
     * dropped is opened again once. It closes itself a while after the last use.
     */
    private suspend fun <T> withSide(work: suspend (SideControl) -> T): T {
        busy.incrementAndGet()
        idleClose?.cancel()
        try {
            repeat(2) { attempt ->
                val s = openSide()
                try {
                    return work(s)
                } catch (e: RexError) {
                    if (e.code != "disconnected" || attempt == 1) throw e.asDownloadError()
                    dropSide(s)
                } catch (e: TimeoutCancellationException) {
                    // A connection that stopped answering, as one does after the phone's network
                    // dropped, would fail every later call too: the next one opens a new one.
                    dropSide(s)
                    throw DownloadError(DownloadError.Reason.Lost, "The server took too long to answer")
                }
            }
            throw DownloadError(DownloadError.Reason.Lost, "Lost the connection to the server")
        } finally {
            if (busy.decrementAndGet() == 0) {
                idleClose = app.scope.launch {
                    delay(SIDE_IDLE_MS)
                    if (busy.get() == 0) side?.let(::dropSide)
                }
            }
        }
    }

    private fun RexError.asDownloadError() = DownloadError(
        if (code == "disconnected") DownloadError.Reason.Lost else DownloadError.Reason.Failed,
        if (code == "disconnected") "Lost the connection to the server" else message ?: "The server refused that",
    )

    private suspend fun openSide(): SideControl = sideLock.withLock {
        side?.let { return it }
        var opened: SideControl? = null
        opened = try {
            // Only this connection is forgotten when it closes, never a newer one that replaced it.
            connection.openSide(FileDownload.API_REVISION, onClosed = { _ -> if (side === opened) side = null })
        } catch (e: RexError) {
            throw DownloadError(DownloadError.Reason.Lost, e.message ?: "Couldn't reach the server")
        } catch (_: TimeoutCancellationException) {
            throw DownloadError(DownloadError.Reason.Lost, "The server took too long to answer")
        }
        side = opened
        opened
    }

    private fun dropSide(s: SideControl) {
        if (side === s) side = null
        runCatching { s.close() }
    }

    companion object {
        const val SAVING = "Saving"
        const val PREPARING = "Getting"
        const val TEXT_PREVIEW_BYTES = 64 * 1024
        private const val PICTURE_LIMIT = 40L * 1024 * 1024
        /** The largest PDF fetched for a preview. It comes whole before its first page can be drawn. */
        const val PDF_LIMIT = 40L * 1024 * 1024
        private const val SHARE_LIMIT = 2L * 1024 * 1024 * 1024
        /** Left free on the phone, so a large file never fills it to the brim. */
        private const val SPACE_MARGIN = 256L * 1024 * 1024
        private const val CACHE_FOLDER = "files"
        private const val CACHE_LIMIT = 1L * 1024 * 1024 * 1024
        private const val CACHE_AGE_MS = 24L * 60 * 60 * 1000
        private const val SIDE_IDLE_MS = 90_000L
        /** The longest side a preview is decoded at: sharp on a phone, and never a huge bitmap. */
        private const val PICTURE_SIDE = 2048
        private const val MAX_LINES = 4000
        private const val MAX_LINE_CHARS = 1000
        private val ESCAPES = Regex("""\u001b\[[0-9;?]*[ -/]*[@-~]|\u001b][^\u0007\u001b]*(?:\u0007|\u001b\\)?""")

        private fun freeSpace(folder: File): Long = runCatching { android.os.StatFs(folder.path).availableBytes }.getOrDefault(Long.MAX_VALUE)

        fun mimeType(name: String, kind: FileKind?): String =
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(extensionOf(name))
                ?: if (kind == FileKind.Text) "text/plain" else "application/octet-stream"

        /** Decodes a picture no larger than a screen needs, reading its size first. Null if it can't be. */
        fun decodePicture(file: File): Bitmap? = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                val longest = maxOf(info.size.width, info.size.height)
                var sample = 1
                while (longest / sample > PICTURE_SIDE) sample *= 2
                decoder.setTargetSampleSize(sample)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }

        /** The start of a text file as lines, cut at a whole character, without terminal colors. */
        fun textPreview(bytes: ByteArray, cut: Boolean, line: Int?): FilePreview.Text {
            val end = if (cut) utf8Boundary(bytes, bytes.size) else bytes.size
            var text = String(bytes, 0, end, Charsets.UTF_8).replace(ESCAPES, "").replace("\t", "    ")
            // A file cut short likely ends partway through a line, which is still worth showing.
            if (text.endsWith("\n")) text = text.dropLast(1)
            val lines = text.split("\r\n", "\n").let { if (it.size > MAX_LINES) it.take(MAX_LINES) else it }
                .map { if (it.length > MAX_LINE_CHARS) it.take(MAX_LINE_CHARS) + "…" else it.removeSuffix("\r") }
            return FilePreview.Text(lines, end.toLong(), cut, line)
        }
    }
}
