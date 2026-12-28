package dev.compy.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray

/** A pane kept on the phone to read without a connection. */
@Serializable
data class SavedPane(
    /** Each revision gets a new file. Older apps still find it under the index's "id". */
    @SerialName("id") internal val fileId: String,
    val title: String,
    /** Where it was: the server, the session and the folder. */
    val where: String,
    /** [CHAT] for an agent's conversation, [TERMINAL] for a pane's screen and history. */
    val kind: String,
    val savedAt: Long,
    /** The size of its file on the phone. */
    val bytes: Long,
    /** Earlier messages didn't fit or weren't all read from the host. */
    val partialChat: Boolean = false,
    /** Stable across refreshes. Old snapshots used the file name for both. */
    @SerialName("paneId") val id: String = fileId,
    /** Opaque keys for the host/session/block and, for chats, the verified conversation. */
    val source: String? = null,
    val conversation: String? = null,
    val updating: Boolean = false,
) {
    companion object {
        const val CHAT = "chat"
        const val TERMINAL = "terminal"
    }
}

/**
 * Saved panes, each one compressed file in [dir] beside an index of them all. It never grows
 * without end: only the newest [maxCount] are kept, and only as many of those as fit in
 * [maxBytes], so saving a pane drops the oldest when there is no room. One pane larger than
 * [maxOne] isn't saved at all. Files the index doesn't name, left by a save that was cut short,
 * are removed when the list is read.
 *
 * It reads and writes files, so call it off the main thread.
 */
class SavedPaneStore(
    private val dir: File,
    private val maxCount: Int = MAX_COUNT,
    private val maxBytes: Long = MAX_BYTES,
    private val maxOne: Long = MAX_ONE,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(SavedPane.serializer())
    private val index = File(dir, "index.json")
    private val _list = MutableStateFlow<List<SavedPane>>(emptyList())
    private var loaded = false

    /** Newest first. */
    val list: StateFlow<List<SavedPane>> = _list.asStateFlow()

    /** How much the saved panes take on the phone. */
    val totalBytes: Long get() = _list.value.sumOf { it.bytes }

    private fun file(pane: SavedPane) = File(dir, "${pane.fileId}.gz")

    /** Reads the list from the phone and tidies up after anything that went wrong before. */
    @Synchronized
    fun load() {
        val listed = try {
            // One damaged record must not make every other file look orphaned.
            if (index.exists()) json.decodeFromString(JsonArray.serializer(), index.readText()).mapNotNull {
                try {
                    json.decodeFromJsonElement(SavedPane.serializer(), it)
                } catch (_: SerializationException) {
                    null
                }
            } else emptyList()
        } catch (_: IOException) {
            return // A transient read failure isn't an empty index.
        } catch (_: SerializationException) {
            emptyList()
        }
        val present = listed.filter { KEY.matches(it.fileId) && file(it).isFile }
        val panes = kept(present.sortedByDescending { it.savedAt }.distinctBy { it.id })
        _list.value = panes
        loaded = true
        if (panes != listed && !writeIndex(panes)) return
        val names = panes.map { file(it).name }.toSet() + index.name
        dir.listFiles()?.forEach { if (it.name !in names) it.delete() }
    }

    // Startup loads in the background. A save that wins that race must not replace the old list.
    private fun ready(): Boolean {
        if (!loaded) load()
        return loaded
    }

    /** A one-off snapshot, or an explicit opt-in to keep this source up to date. */
    @Synchronized
    fun save(
        title: String,
        where: String,
        kind: String,
        content: ByteArray,
        partialChat: Boolean = false,
        source: String? = null,
        conversation: String? = null,
    ): SavedPane? {
        if (content.isEmpty() || maxCount < 1 || !ready()) return null
        if (kind != SavedPane.CHAT && kind != SavedPane.TERMINAL) return null
        if (source != null && !KEY.matches(source)) return null
        if (kind == SavedPane.CHAT && source != null) {
            if (conversation == null || !KEY.matches(conversation)) return null
        } else if (conversation != null) return null
        val previous = _list.value.firstOrNull {
            source != null && it.source == source && it.kind == kind && it.conversation == conversation
        }
        val packed = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(content) } }.toByteArray()
        if (packed.size > maxOne || packed.size > maxBytes) return null
        if (previous != null && previous.updating && previous.title == title && previous.where == where &&
            previous.partialChat == partialChat && previous.bytes == packed.size.toLong() &&
            runCatching { file(previous).readBytes().contentEquals(packed) }.getOrDefault(false)
        ) return previous

        val fileId = UUID.randomUUID().toString()
        val pane = SavedPane(
            fileId, title, where, kind, now(), packed.size.toLong(), partialChat,
            id = previous?.id ?: fileId, source = source, conversation = conversation, updating = source != null,
        )
        // Switching kind or starting a new chat leaves the previous copy as a snapshot.
        val others = _list.value.filterNot { it.id == pane.id }.map {
            if (it.updating && it.source == source) it.copy(updating = false) else it
        }
        val written = try {
            dir.mkdirs()
            file(pane).writeSynced(packed)
            commit(kept(listOf(pane) + others))
        } catch (_: IOException) {
            false
        }
        if (!written) file(pane).delete()
        return if (written) pane else null
    }

    /** Only publish a background read if the exact revision it started from is still enabled. */
    @Synchronized
    fun refresh(
        expected: SavedPane,
        title: String,
        where: String,
        content: ByteArray,
        conversation: String?,
        partialChat: Boolean = false,
    ): SavedPane? {
        if (!expected.updating || expected.source == null || expected.conversation != conversation) return null
        if (!ready() || expected !in _list.value) return null
        return save(title, where, expected.kind, content, partialChat, expected.source, conversation)
    }

    /** Stop refreshing, retaining the last copy and its identity for a later opt-in. */
    @Synchronized
    fun disable(id: String, expectedFile: String? = null): Boolean {
        if (!ready()) return false
        val pane = _list.value.firstOrNull { it.id == id } ?: return false
        if (expectedFile != null && (pane.fileId != expectedFile || !pane.updating)) return false
        return !pane.updating || commit(_list.value.map { if (it == pane) it.copy(updating = false) else it })
    }

    /** What was saved, or null when it is gone or can't be read. */
    @Synchronized
    fun read(id: String, expectedFile: String? = null): ByteArray? {
        if (!ready()) return null
        val pane = _list.value.firstOrNull { it.id == id } ?: return null
        if (expectedFile != null && pane.fileId != expectedFile) return null
        return runCatching {
            file(pane).inputStream().use { input -> GZIPInputStream(input).use { it.readBytes() } }
        }.getOrNull()
    }

    @Synchronized
    fun delete(id: String, expectedFile: String? = null) {
        if (!ready()) return
        // A new opt-in during the Undo window can reuse the logical ID, not the file.
        if (expectedFile != null && _list.value.none { it.id == id && it.fileId == expectedFile }) return
        commit(_list.value.filterNot { it.id == id })
    }

    @Synchronized
    fun deleteAll() {
        if (ready()) commit(emptyList())
    }

    private fun kept(newestFirst: List<SavedPane>): List<SavedPane> {
        val keep = mutableListOf<SavedPane>()
        var total = 0L
        for (pane in newestFirst) {
            if (keep.size < maxCount && total + pane.bytes <= maxBytes) {
                keep += pane
                total += pane.bytes
            }
        }
        return keep
    }

    // The index switch commits both metadata and bytes. Only then can old files be removed.
    private fun commit(panes: List<SavedPane>): Boolean {
        if (!writeIndex(panes)) return false
        val previous = _list.value
        _list.value = panes
        val files = panes.map { it.fileId }.toSet()
        previous.filterNot { it.fileId in files }.forEach { file(it).delete() }
        return true
    }

    private fun File.writeSynced(bytes: ByteArray) = outputStream().use {
        it.write(bytes)
        it.fd.sync()
    }

    private fun writeIndex(panes: List<SavedPane>): Boolean = try {
        val draft = File(dir, "index.json.new")
        draft.writeSynced(json.encodeToString(serializer, panes).toByteArray())
        Files.move(draft.toPath(), index.toPath(), StandardCopyOption.ATOMIC_MOVE)
        true
    } catch (_: IOException) {
        false
    }

    companion object {
        const val MAX_COUNT = 40
        const val MAX_BYTES = 64_000_000L
        const val MAX_ONE = 16_000_000L
        private val KEY = Regex("[A-Za-z0-9_-]{1,128}")
    }
}
