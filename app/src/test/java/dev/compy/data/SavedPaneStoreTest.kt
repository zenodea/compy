package dev.compy.data

import java.io.File
import java.nio.file.Files
import kotlin.random.Random
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedPaneStoreTest {
    private val dir: File = Files.createTempDirectory("compy-saved").toFile()
    private var clock = 1000L

    private fun store(maxCount: Int = 40, maxBytes: Long = 1 shl 20, maxOne: Long = 1 shl 20) =
        SavedPaneStore(dir, maxCount, maxBytes, maxOne) { clock++ }

    /** Bytes that don't compress, so a file is about as large as what went in. */
    private fun noise(size: Int) = Random(size).nextBytes(size)

    @After
    fun tidy() {
        dir.deleteRecursively()
    }

    @Test
    fun savesAndReadsBackAfterARestart() {
        val saved = store().save("claude", "studio · api", SavedPane.CHAT, "hello".toByteArray())!!
        val again = store().also { it.load() }
        assertEquals(listOf(saved), again.list.value)
        assertArrayEquals("hello".toByteArray(), again.read(saved.id))
    }

    @Test
    fun distinguishesPartialChatsFromCompleteAndLegacyCopiesAfterRestart() {
        val s = store()
        val complete = s.save("whole", "", SavedPane.CHAT, byteArrayOf(1))!!
        // As in older versions the default is not written to the index.
        assertFalse(File(dir, "index.json").readText().contains("partialChat"))
        val partial = s.save("recent", "", SavedPane.CHAT, byteArrayOf(2), partialChat = true)!!
        val again = store().also { it.load() }.list.value.associateBy { it.id }
        assertFalse(again.getValue(complete.id).partialChat)
        assertTrue(again.getValue(partial.id).partialChat)
    }

    @Test
    fun refreshReplacesOneRevisionAndLeavesLegacySnapshotsAlone() {
        val legacy = store().save("snapshot", "", SavedPane.CHAT, byteArrayOf(1))!!
        val index = File(dir, "index.json")
        assertFalse(index.readText().contains("paneId"))
        // Saving before the startup load completes must preserve the previous index.
        val s = store()
        val first = s.save("chat", "", SavedPane.CHAT, byteArrayOf(2), source = "pane", conversation = "a")!!
        val next = s.refresh(first, "new", "here", byteArrayOf(3), "a", partialChat = true)!!
        assertEquals(first.id, next.id)
        assertNull(s.read(first.id, first.fileId))
        assertArrayEquals(byteArrayOf(3), s.read(next.id, next.fileId))
        assertTrue(next.updating)
        assertTrue(next.partialChat)
        assertNull(s.refresh(first, "late", "", byteArrayOf(4), "a"))
        assertEquals(next, s.refresh(next, "new", "here", byteArrayOf(3), "a", partialChat = true))
        val again = store().also { it.load() }
        assertEquals(listOf(next, legacy), again.list.value)
        assertArrayEquals(byteArrayOf(3), again.read(first.id))
        assertArrayEquals(byteArrayOf(1), again.read(legacy.id))
        // A downgraded app can still locate every file via the original index field.
        val names = Json.parseToJsonElement(index.readText()).jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content + ".gz" }
        assertEquals(names.sorted(), dir.listFiles()!!.filter { it.extension == "gz" }.map { it.name }.sorted())
    }

    @Test
    fun staleRefreshCannotUndoDisableReenableOrDeletion() {
        val s = SavedPaneStore(dir) { 1L }
        val first = s.save("term", "", SavedPane.TERMINAL, byteArrayOf(1), source = "pane")!!
        assertTrue(s.disable(first.id))
        val again = SavedPaneStore(dir) { 1L }.also { it.load() }
        val off = again.list.value.single()
        assertFalse(off.updating)
        assertArrayEquals(byteArrayOf(1), again.read(first.id))
        assertNull(again.refresh(first, "late", "", byteArrayOf(2), null))
        assertNull(again.refresh(off, "late", "", byteArrayOf(2), null))
        // Even with identical content and timestamp the old request is no longer current.
        val on = again.save("term", "", SavedPane.TERMINAL, byteArrayOf(1), source = "pane")!!
        assertTrue(on.updating)
        assertEquals(first.id, on.id)
        assertNull(again.refresh(first, "late", "", byteArrayOf(2), null))
        again.delete(on.id)
        assertNull(again.refresh(on, "late", "", byteArrayOf(2), null))
        assertTrue(store().also { it.load() }.list.value.isEmpty())
    }

    @Test
    fun changingChatOrKindFreezesOnlyThatSourceAndNeverMixesCopies() {
        val s = store()
        fun chat(source: String, conversation: String) =
            s.save("chat", "", SavedPane.CHAT, conversation.toByteArray(), source = source, conversation = conversation)!!
        val other = chat("other", "a")
        val a = chat("pane", "a")
        assertNull(s.refresh(a, "chat", "", byteArrayOf(2), "b"))
        assertNull(s.refresh(a, "chat", "", byteArrayOf(2), null))
        val b = chat("pane", "b")
        val term = s.save("term", "", SavedPane.TERMINAL, byteArrayOf(3), source = "pane")!!
        assertEquals(listOf(term, other), s.list.value.filter { it.updating })
        assertNull(s.refresh(b, "late", "", byteArrayOf(4), "b"))
        assertArrayEquals("a".toByteArray(), s.read(a.id))
        assertArrayEquals("b".toByteArray(), s.read(b.id))
        assertEquals(a.id, chat("pane", "a").id)
        assertEquals(4, s.list.value.size)
    }

    @Test
    fun rejectsUnverifiedOrInappropriateSourceKeys() {
        val s = store()
        fun save(kind: String, source: String?, chat: String?) =
            s.save("", "", kind, byteArrayOf(1), source = source, conversation = chat)
        assertNull(save(SavedPane.CHAT, "pane", null))
        assertNull(save(SavedPane.CHAT, null, "a"))
        assertNull(save(SavedPane.CHAT, "pane", "/path/to/chat"))
        assertNull(save(SavedPane.TERMINAL, "pane", "a"))
        assertNull(save(SavedPane.TERMINAL, "", null))
        assertTrue(s.list.value.isEmpty())
    }

    @Test
    fun failedRefreshAndFailedIndexWritesKeepLastGoodFilesAndState() {
        val s = store(maxCount = 1, maxOne = 1000)
        val first = s.save("term", "", SavedPane.TERMINAL, byteArrayOf(1), source = "pane")!!
        assertNull(s.refresh(first, "", "", noise(5000), null))
        assertNull(s.refresh(first, "", "", byteArrayOf(), null))
        assertTrue(File(dir, "index.json.new").mkdir()) // Block writing the next index.
        assertEquals(first, s.refresh(first, "term", "", byteArrayOf(1), null))
        assertNull(s.refresh(first, "", "", byteArrayOf(2), null))
        assertNull(s.save("another", "", SavedPane.TERMINAL, byteArrayOf(3)))
        assertFalse(s.disable(first.id))
        s.deleteAll()
        assertEquals(listOf(first), s.list.value)
        assertEquals(1, dir.listFiles()!!.count { it.extension == "gz" })
        val again = store().also { it.load() }
        assertEquals(listOf(first), again.list.value)
        assertArrayEquals(byteArrayOf(1), again.read(first.id))
    }

    @Test
    fun keepsOnlyTheNewestFew() {
        val s = store(maxCount = 3)
        val all = (1..5).map { s.save("pane $it", "", SavedPane.TERMINAL, "x$it".toByteArray())!! }
        assertEquals(listOf("pane 5", "pane 4", "pane 3"), s.list.value.map { it.title })
        // The ones that were dropped take their files with them.
        assertNull(s.read(all[0].id))
        assertEquals(3, dir.listFiles()!!.count { it.name.endsWith(".gz") })
    }

    @Test
    fun dropsTheOldestToStayWithinItsSize() {
        val s = store(maxBytes = 10_000)
        repeat(4) { s.save("pane $it", "", SavedPane.TERMINAL, noise(4_000 + it)) }
        assertTrue(s.totalBytes <= 10_000)
        assertEquals(listOf("pane 3", "pane 2"), s.list.value.map { it.title })
        assertEquals(s.totalBytes, dir.listFiles()!!.filter { it.name.endsWith(".gz") }.sumOf { it.length() })
    }

    @Test
    fun refusesOnePaneThatIsTooLarge() {
        val s = store(maxOne = 1_000)
        s.save("small", "", SavedPane.TERMINAL, "ok".toByteArray())
        assertNull(s.save("huge", "", SavedPane.TERMINAL, noise(5_000)))
        assertEquals(listOf("small"), s.list.value.map { it.title })
        assertEquals(1, dir.listFiles()!!.count { it.name.endsWith(".gz") })
    }

    @Test
    fun delayedDeletionCannotRemoveANewOptIn() {
        val s = store()
        val old = s.save("term", "", SavedPane.TERMINAL, byteArrayOf(1), source = "pane")!!
        s.disable(old.id)
        val enabled = s.save("term", "", SavedPane.TERMINAL, byteArrayOf(2), source = "pane")!!
        s.delete(old.id, old.fileId)
        assertEquals(enabled, s.list.value.single())
        s.delete(enabled.id, enabled.fileId)
        assertTrue(s.list.value.isEmpty())
    }

    @Test
    fun deletesOneOrAll() {
        val s = store()
        val a = s.save("a", "", SavedPane.CHAT, "a".toByteArray())!!
        s.save("b", "", SavedPane.CHAT, "b".toByteArray())
        s.delete(a.id)
        assertEquals(listOf("b"), s.list.value.map { it.title })
        assertNull(s.read(a.id))
        s.deleteAll()
        assertTrue(s.list.value.isEmpty())
        assertEquals(0, dir.listFiles()!!.count { it.name.endsWith(".gz") })
        assertTrue(store().also { it.load() }.list.value.isEmpty())
    }

    @Test
    fun tidiesFilesNothingListsAndEntriesWithNoFile() {
        val s = store()
        val kept = s.save("kept", "", SavedPane.CHAT, "k".toByteArray())!!
        val lost = s.save("lost", "", SavedPane.CHAT, "l".toByteArray())!!
        File(dir, "${lost.id}.gz").delete()
        File(dir, "stray.gz").writeText("left by a save that was cut short")
        File(dir, "index.json.new").writeText("[]")
        val again = store().also { it.load() }
        assertEquals(listOf("kept"), again.list.value.map { it.title })
        assertFalse(File(dir, "stray.gz").exists())
        assertFalse(File(dir, "index.json.new").exists())
        assertNotNull(again.read(kept.id))
    }

    @Test
    fun transientIndexReadFailureDoesNotDiscardFilesOrOverwriteTheIndex() {
        val pane = store().save("old", "", SavedPane.TERMINAL, byteArrayOf(1))!!
        val index = File(dir, "index.json")
        val bytes = index.readBytes()
        assertTrue(index.delete() && index.mkdir())
        val again = store().also { it.load() }
        assertNull(again.save("new", "", SavedPane.TERMINAL, byteArrayOf(2)))
        assertTrue(index.delete())
        index.writeBytes(bytes)
        again.load()
        assertEquals(listOf(pane), again.list.value)
        assertArrayEquals(byteArrayOf(1), again.read(pane.id))
    }

    @Test
    fun damagedOrDuplicateRecordsDoNotDiscardOtherSavedPanes() {
        val s = store()
        val a = s.save("a", "", SavedPane.CHAT, byteArrayOf(1))!!
        val b = s.save("b", "", SavedPane.TERMINAL, byteArrayOf(2))!!
        val index = File(dir, "index.json")
        val rows = Json.parseToJsonElement(index.readText()).jsonArray
        index.writeText("""[${rows[0]},null,{"id":"broken"},${rows[1]},${rows[0]}]""")
        val again = store().also { it.load() }
        assertEquals(listOf(b, a), again.list.value)
        assertArrayEquals(byteArrayOf(1), again.read(a.id))
        assertArrayEquals(byteArrayOf(2), again.read(b.id))
    }

    @Test
    fun anUnreadableIndexStartsEmptyAndClearsItsFiles() {
        store().save("a", "", SavedPane.CHAT, "a".toByteArray())
        File(dir, "index.json").writeText("not json")
        val again = store().also { it.load() }
        assertTrue(again.list.value.isEmpty())
        assertEquals(0, dir.listFiles()!!.count { it.name.endsWith(".gz") })
    }
}
