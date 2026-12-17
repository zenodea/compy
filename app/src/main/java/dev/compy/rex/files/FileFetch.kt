package dev.compy.rex.files

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicLong
import dev.compy.rex.RexControl
import dev.compy.rex.RexError
import dev.compy.rex.arr
import dev.compy.rex.bool
import dev.compy.rex.long
import dev.compy.rex.obj
import dev.compy.rex.str

/** Where a file fetched from a host is written as it arrives. */
interface FetchFile {
    val out: OutputStream

    /** The file is whole: keep it. */
    fun keep()

    /** The file was cut short: leave nothing of it behind. */
    fun discard()
}

/** Where fetched files land: the phone's Downloads, or a folder in a test. */
interface FetchSink {
    /**
     * The name the fetched folder gets here, which differs from [name] when one of that name is
     * already there, so two fetches never pour into one folder.
     */
    fun folder(name: String): String

    /** A new file called [name], inside the folders of [under] from the outermost in. */
    fun create(under: List<String>, name: String): FetchFile

    /** How many bytes there is room for. */
    fun room(): Long = Long.MAX_VALUE
}

/**
 * How far a fetch has got. [total] is the size of the file arriving now, or -1 when the server
 * didn't say. In a folder, [current] is the name of the file arriving now.
 */
data class FetchProgress(val name: String, val folder: Boolean, val files: Int, val skipped: Int, val bytes: Long, val total: Long, val current: String = "")

/** A size in the unit that reads best: "812 B", "4.2 MB". */
fun sizeText(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    bytes < 1024L * 1024 * 1024 -> "%.1f MB".format(java.util.Locale.ROOT, bytes / (1024.0 * 1024))
    else -> "%.2f GB".format(java.util.Locale.ROOT, bytes / (1024.0 * 1024 * 1024))
}

/** What to say when a fetch is done. */
fun Fetched.summary(): String {
    val what = if (folder) "$name, " + (if (files == 1) "1 file" else "$files files") else name
    val passed = when (skipped) {
        0 -> ""
        1 -> ". 1 item couldn't be read and was left out"
        else -> ". $skipped items couldn't be read and were left out"
    }
    return "Saved to Downloads: $what$passed"
}

/** The line under a download's name while it runs: the file's progress, or a folder's count and the file arriving. */
fun FetchProgress.detail(): String = when {
    folder -> listOfNotNull(
        when (files) {
            0 -> null
            1 -> "1 file"
            else -> "$files files"
        },
        current.takeIf { it.isNotEmpty() }?.let { if (total > 1024 * 1024) "$it, ${sizeText(bytes)} of ${sizeText(total)}" else it },
    ).joinToString(" · ")
    total > 0 -> "${sizeText(bytes)} of ${sizeText(total)}"
    bytes > 0 -> sizeText(bytes)
    else -> "Starting…"
}

/** What to add when a fetch stopped early: the folder's files that were kept, if any. */
fun FetchProgress?.keptText(): String = when {
    this == null || !folder || files == 0 -> ""
    files == 1 -> ". 1 file was saved to Downloads/$name"
    else -> ". $files files were saved to Downloads/$name"
}

/** What a finished fetch brought: [name] as it was saved, how many files, and how many were passed over. */
data class Fetched(val name: String, val folder: Boolean, val files: Int, val skipped: Int)

/** A name from a host as one safe part of a path here: nothing that climbs out of or splits a folder. */
internal fun safeFetchName(name: String): String? {
    val clean = name.filter { it >= ' ' && it != '\u007f' && it != '/' && it != '\\' }.trim()
    return clean.take(200).takeIf { it.isNotEmpty() && it != "." && it != ".." }
}

/**
 * Brings a file, or a folder and everything in it, from the machine a terminal runs on, writing
 * each file to [sink] as it arrives, so its size is bounded by the phone's storage and not its
 * memory. Folders are walked one file at a time. A link to a folder is passed over, so a loop of
 * links can't be followed forever, and so is anything that can't be read; both are counted.
 * Cancelling the caller stops it and discards the file that was arriving; whole files are kept.
 * Throws [RexError] with a message meant for people.
 */
internal suspend fun fetchPath(
    http: OkHttpClient,
    baseUrl: String,
    clientVersion: String,
    sessionId: String,
    blockId: String,
    path: String,
    sink: FetchSink,
    onProgress: (FetchProgress) -> Unit = {},
): Fetched {
    if (path.isEmpty() || path.length > 4096 || '\u0000' in path) throw RexError("bad_path", "That isn't a path Compy can read", 0)
    val control = RexControl(http, baseUrl, "Compy download", clientVersion, onEvent = { _, _ -> }, onClosed = { _, _ -> }, apiRevision = FileDownload.API_REVISION)
    try {
        val welcome = control.open(null)
        if (welcome.apiRevision < FileDownload.API_REVISION) {
            throw RexError("not_supported", "This host runs a Rex too old to download files. Update Rex there and restart its server.", 0)
        }
        control.call("session.attach", buildJsonObject { put("session_id", sessionId) })
        val fetch = Fetch(http, baseUrl, control, sessionId, blockId, sink, onProgress)
        return fetch.run(path)
    } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
        // A server that stopped answering, as when the phone's network went away. Said as a
        // failure, not as the cancelling it is underneath, which would read as Stop pressed.
        throw RexError("disconnected", "Lost the connection to the server", 0)
    } finally {
        control.close()
    }
}

private class Fetch(
    private val http: OkHttpClient,
    private val baseUrl: String,
    private val control: RexControl,
    private val sessionId: String,
    private val blockId: String,
    private val sink: FetchSink,
    private val onProgress: (FetchProgress) -> Unit,
) {
    private var files = 0
    private var skipped = 0

    suspend fun run(path: String): Fetched {
        val plain = path.trimEnd('/').substringAfterLast('/')
        // A file first. What can't be opened as one may be a folder, which is found by listing it.
        val begun = try {
            begin(path)
        } catch (e: RexError) {
            if (e.code == "disconnected") throw e
            null
        }
        if (begun != null) {
            val name = safeFetchName(begun["name"].str() ?: plain) ?: "download"
            if (!file(begun, emptyList(), name, name, folder = false)) throw RexError("download_failed", "The download stopped before the file had arrived", 0)
            return Fetched(name, folder = false, files = 1, skipped = 0)
        }
        val top = list(path) ?: throw RexError("not_found", "There is no file or folder at that path that Rex can read", 0)
        val name = sink.folder(safeFetchName(top.path.trimEnd('/').substringAfterLast('/')) ?: "download")
        // Folders still to walk: where each is on the host, and where its files go here. Only
        // their paths wait, and each is listed when its turn comes, so a huge tree is never
        // held in memory all at once.
        val waiting = ArrayDeque<Pair<String, List<String>>>()
        var first: DirPage? = top
        waiting += top.path to listOf(name)
        while (waiting.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val (folderAt, under) = waiting.removeFirst()
            val page = first ?: list(folderAt)
            first = null
            if (page == null) {
                skipped++
                continue
            }
            if (page.truncated) skipped++
            for (entry in page.entries) {
                currentCoroutineContext().ensureActive()
                val safe = safeFetchName(entry.name)
                if (safe == null) {
                    skipped++
                    continue
                }
                val at = joinPath(page.path, entry.name)
                if (entry.file) {
                    val opened = try {
                        begin(at)
                    } catch (e: RexError) {
                        if (e.code == "disconnected") throw e
                        null
                    }
                    if (opened == null || !file(opened, under, safe, name, folder = true)) skipped++
                } else if (entry.symlink) {
                    skipped++
                } else {
                    waiting += at to (under + safe)
                }
            }
        }
        return Fetched(name, folder = true, files = files, skipped = skipped)
    }

    private suspend fun begin(path: String): JsonObject? = control.call(
        "com.superlogical.terminal.download_begin",
        buildJsonObject {
            put("session_id", sessionId)
            put("block_id", blockId)
            put("args", buildJsonObject {
                put("ref", "download:${java.util.UUID.randomUUID()}")
                put("path", path)
            })
        },
    ).obj()

    /** One file, from its ticket to its last byte. False when it was cut short, which leaves nothing of it. */
    private suspend fun file(begun: JsonObject, under: List<String>, name: String, shown: String, folder: Boolean): Boolean {
        val ticket = begun["ticket"].str() ?: return false
        val total = begun["size"].long() ?: -1
        // A full phone stops the whole fetch: every file after this one would fail the same way.
        val room = sink.room() - ROOM_MARGIN
        if (total > room) {
            val kept = when (files) {
                0 -> ""
                1 -> " 1 file was saved before it."
                else -> " $files files were saved before it."
            }
            throw RexError("no_room", "There isn't room on the phone for $name.$kept", 0)
        }
        // Out of room, or a name the phone won't take: this file is passed over, not the whole fetch.
        val target = try {
            sink.create(under, name)
        } catch (_: Exception) {
            return false
        }
        val arrived = AtomicLong(0)
        val report = { onProgress(FetchProgress(shown, folder, files, skipped, arrived.get(), total, if (folder) name else "")) }
        report()
        // Each file streams the way a single file from the file sheet does, so there is one way
        // of receiving a file's bytes in the app.
        var whole = false
        try {
            whole = FileDownload.receive(http, baseUrl, ticket, target.out, limit = room) {
                arrived.set(it)
                report()
            }.whole
        } catch (_: DownloadError) {
            whole = false
        } finally {
            runCatching { target.out.close() }
            if (whole) target.keep() else target.discard()
        }
        if (whole) files++
        return whole
    }

    private class DirPage(val path: String, val truncated: Boolean, val entries: List<Entry>)
    private class Entry(val name: String, val file: Boolean, val symlink: Boolean)

    /** A folder's entries, or null for a path that isn't a folder Rex may read. */
    private suspend fun list(path: String): DirPage? {
        val reply = try {
            control.call(
                "com.superlogical.terminal.list_dir",
                buildJsonObject {
                    put("session_id", sessionId)
                    put("block_id", blockId)
                    put("args", buildJsonObject {
                        put("path", path)
                        put("files", true)
                        put("limit", LIST_LIMIT)
                    })
                },
            ).obj()
        } catch (e: RexError) {
            if (e.code == "disconnected") throw e
            return null
        }
        if (reply == null || reply["status"].str() != "ok") return null
        val entries = reply["entries"].arr().orEmpty().mapNotNull { e ->
            val o = e.obj() ?: return@mapNotNull null
            Entry(o["name"].str() ?: return@mapNotNull null, o["file"].bool() == true, o["symlink"].bool() == true)
        }
        return DirPage(reply["path"].str()?.takeIf { it.isNotEmpty() } ?: path, reply["truncated"].bool() == true, entries)
    }

    private companion object {
        const val LIST_LIMIT = 100_000
        /** Left free on the phone, so a download never fills it to the brim. */
        const val ROOM_MARGIN = 256L * 1024 * 1024
    }
}
