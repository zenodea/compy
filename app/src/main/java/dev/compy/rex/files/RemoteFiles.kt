package dev.compy.rex.files

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import dev.compy.rex.SideControl
import dev.compy.rex.arr
import dev.compy.rex.bool
import dev.compy.rex.obj
import dev.compy.rex.str

/** A path as a pane wrote it, and the line it pointed at, such as `src/main.kt:42`. */
data class PathRef(
    val path: String,
    val line: Int?,
    /** The whole of what was written, in case the file's own name ends in what looked like a line. */
    val asWritten: String,
)

private val LINE_SUFFIX = Regex("""^(.+?):(\d{1,9})(?::\d{1,9}|-\d{1,9})?$""")
private val ANCHOR_SUFFIX = Regex("""^(.+?)#L(\d{1,9})(?:-L?\d{1,9})?$""")

/**
 * Reads a path that a terminal showed. It may be in quotes, a `file://` link, or end in the line
 * it means: `path:42`, `path:42:7`, `path:42-50` or `path#L42`. Null for what can't be a path.
 */
fun parsePathRef(raw: String): PathRef? {
    var text = raw.trim()
    if (text.length >= 2 && text.first() in "'\"`" && text.last() == text.first()) text = text.substring(1, text.length - 1)
    if (text.startsWith("file://")) {
        // The host part says which machine, and a pane's links are always its own machine's.
        val rest = text.removePrefix("file://")
        val slash = rest.indexOf('/')
        if (slash < 0) return null
        text = rest.substring(slash)
        // Only the path is escaped. A line anchor after it is kept as it is.
        val anchor = text.indexOf('#').takeIf { it >= 0 }
        val path = if (anchor != null) text.substring(0, anchor) else text
        val decoded = runCatching { java.net.URLDecoder.decode(path.replace("+", "%2B"), "UTF-8") }.getOrDefault(path)
        text = decoded + (if (anchor != null) text.substring(anchor) else "")
    }
    if (text.isEmpty() || text.length > MAX_PATH_CHARS || text.any { it == '\u0000' || it == '\n' || it == '\r' }) return null
    val match = ANCHOR_SUFFIX.matchEntire(text) ?: LINE_SUFFIX.matchEntire(text)
    if (match != null) {
        val line = match.groupValues[2].toIntOrNull()?.takeIf { it > 0 }
        return PathRef(match.groupValues[1], line, text)
    }
    return PathRef(text, null, text)
}

/** The folder a path is in: `/a/b` gives `/a`, `/a` gives `/`, and `/` has none. */
fun parentPath(path: String): String? {
    val trimmed = path.trimEnd('/')
    if (trimmed.isEmpty()) return null
    val slash = trimmed.lastIndexOf('/')
    return when {
        slash < 0 -> null
        slash == 0 -> "/"
        else -> trimmed.substring(0, slash)
    }
}

fun joinPath(folder: String, name: String): String = if (folder.endsWith("/")) folder + name else "$folder/$name"

/** The last part of a path. */
fun baseName(path: String): String = path.trimEnd('/').substringAfterLast('/').ifEmpty { path }

/** A path shortened under the home folder, as `~/notes`, when the home folder is known. */
fun homeShort(path: String, home: String?): String {
    if (home.isNullOrEmpty() || home == "/") return path
    val h = home.trimEnd('/')
    return when {
        path == h -> "~"
        path.startsWith("$h/") -> "~" + path.substring(h.length)
        else -> path
    }
}

/** How a shell wants a path quoted. Most take POSIX quotes; fish and nushell read them differently. */
enum class ShellStyle { Posix, Fish, Nu }

fun shellStyleOf(program: String?): ShellStyle = when (program?.substringAfterLast('/')?.lowercase()) {
    "fish" -> ShellStyle.Fish
    "nu", "nushell" -> ShellStyle.Nu
    else -> ShellStyle.Posix
}

private fun plainWord(c: Char) = c.isLetterOrDigit() || c in "._/+-@%,=:"

/**
 * A path as one word a shell reads back exactly, quoted only when it has to be. File names can
 * hold anything, so nothing typed into a terminal is ever built from one without this.
 */
fun shellQuote(path: String, style: ShellStyle = ShellStyle.Posix): String {
    // A leading dash would read as an option, and ~ or = at the start as an expansion.
    if (path.isNotEmpty() && path.all(::plainWord) && path[0] != '-' && path[0] != '=') return path
    return when (style) {
        // Inside single quotes nothing is special, so a quote ends them, is escaped, and they resume.
        ShellStyle.Posix -> "'" + path.replace("'", "'\\''") + "'"
        // Fish reads \' and \\ inside single quotes.
        ShellStyle.Fish -> "'" + path.replace("\\", "\\\\").replace("'", "\\'") + "'"
        // Nushell's single quotes are raw with no escape at all, and its double quotes take
        // backslash escapes and don't expand variables.
        ShellStyle.Nu -> if ('\'' !in path) "'$path'" else "\"" + path.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    }
}

/** One entry of a folder on a pane's machine. */
data class RemoteEntry(val name: String, val isFile: Boolean, val isLink: Boolean)

/** A folder's listing. [status] is `ok`, `missing`, `not_dir` or `denied`. */
data class RemoteListing(
    val path: String,
    val home: String?,
    val status: String,
    val entries: List<RemoteEntry>,
    val truncated: Boolean,
)

/**
 * Reads a `list_dir` result. Folders come first, then files, each in name order with hidden ones
 * after the rest, since a home folder has dozens of them.
 */
fun parseListing(result: JsonObject?, asked: String): RemoteListing {
    val entries = result?.get("entries").arr().orEmpty().mapNotNull { e ->
        val o = e.obj() ?: return@mapNotNull null
        val name = o["name"].str()?.takeIf { it.isNotEmpty() && it != "." && it != ".." && '/' !in it } ?: return@mapNotNull null
        RemoteEntry(name, o["file"].bool() == true, o["symlink"].bool() == true)
    }.sortedWith(
        compareBy<RemoteEntry> { it.isFile }.thenBy { it.name.startsWith('.') }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name },
    )
    return RemoteListing(
        path = result?.get("path").str()?.ifEmpty { null } ?: asked,
        home = result?.get("home").str()?.ifEmpty { null },
        status = result?.get("status").str() ?: "missing",
        entries = entries,
        truncated = result?.get("truncated").bool() == true,
    )
}

/** Lists a folder on the machine of a pane. A relative path or an empty one starts at its working directory. */
suspend fun SideControl.listDir(sessionId: String, blockId: String, path: String, files: Boolean, prefix: String? = null): RemoteListing {
    val result = blockCall(
        sessionId, blockId, "com.superlogical.terminal.list_dir",
        buildJsonObject {
            put("path", path)
            put("files", files)
            put("limit", MAX_LISTING)
            if (!prefix.isNullOrEmpty()) put("prefix", prefix)
        },
    )
    return parseListing(result, path)
}

/** What a file looks like it holds, for choosing how to preview it. */
enum class FileKind { Image, Text, Other }

private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "heic", "heif", "avif", "ico")
private val BINARY_EXTENSIONS = setOf(
    "pdf", "zip", "gz", "tgz", "bz2", "xz", "zst", "7z", "rar", "tar", "jar", "apk", "aab", "dmg", "iso", "img",
    "mp3", "mp4", "m4a", "m4v", "mov", "mkv", "avi", "webm", "wav", "flac", "ogg", "opus", "aac",
    "so", "dylib", "dll", "exe", "o", "a", "class", "dex", "wasm", "bin", "dat", "db", "sqlite", "sqlite3",
    "ttf", "otf", "woff", "woff2", "psd", "sketch", "key", "pages", "numbers", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
    "tiff", "tif", "raw", "dng", "cr2", "nef",
)

fun extensionOf(name: String): String = name.substringAfterLast('.', "").lowercase().takeIf { '.' in name && it.length in 1..12 } ?: ""

/** A first guess from the name alone. Null when the file's first bytes have to tell. */
fun kindFromName(name: String): FileKind? = when (extensionOf(name)) {
    in IMAGE_EXTENSIONS -> FileKind.Image
    in BINARY_EXTENSIONS -> FileKind.Other
    else -> null
}

/** Whether the start of a file reads as text: no NUL bytes and hardly any other control characters. */
fun looksLikeText(head: ByteArray, length: Int = head.size): Boolean {
    val n = minOf(length, head.size, SNIFF_BYTES)
    if (n == 0) return true
    var odd = 0
    for (i in 0 until n) {
        val b = head[i].toInt() and 0xff
        if (b == 0) return false
        // Tab, newlines, form feed and escape (for colored logs) are at home in text.
        if (b < 0x20 && b != 9 && b != 10 && b != 13 && b != 12 && b != 27) odd++
    }
    return odd * 50 < n
}

/** The longest start of [bytes] that ends between UTF-8 characters, so a cut never leaves half of one. */
fun utf8Boundary(bytes: ByteArray, length: Int): Int {
    var end = minOf(length, bytes.size)
    if (end == 0) return 0
    // Step back over continuation bytes to the start of the last character.
    var start = end - 1
    while (start > 0 && end - start < 4 && (bytes[start].toInt() and 0xc0) == 0x80) start--
    val lead = bytes[start].toInt() and 0xff
    val needed = when {
        lead < 0x80 -> 1
        lead shr 5 == 0x6 -> 2
        lead shr 4 == 0xe -> 3
        lead shr 3 == 0x1e -> 4
        else -> 1
    }
    if (end - start < needed) end = start
    return end
}

/**
 * A name for a file in a folder of the app's own, made from a name another machine gave. It can
 * never lead out of that folder, and it keeps its ending so other apps know what it is.
 */
fun safeLocalName(name: String): String {
    var clean = name.map { c -> if (c == '/' || c == '\\' || c.code < 0x20 || c.code == 0x7f) '_' else c }.joinToString("")
    if (clean.isBlank() || clean.all { it == '.' }) clean = "file"
    if (clean.length > MAX_LOCAL_NAME) {
        val ext = extensionOf(clean).let { if (it.isEmpty()) "" else ".$it" }
        clean = clean.take(MAX_LOCAL_NAME - ext.length) + ext
    }
    return clean
}

private const val MAX_PATH_CHARS = 4096
private const val MAX_LISTING = 2000
private const val SNIFF_BYTES = 8192
private const val MAX_LOCAL_NAME = 120
