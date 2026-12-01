package dev.compy.data

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HostsTest {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    @Test
    fun readsAHostsIconByTheNameRenuxSavesItUnder() {
        assertEquals(HostIcon.Laptop, HostIcon.of("laptop"))
        assertEquals(HostIcon.Board, HostIcon.of("board"))
        assertEquals(HostIcon.Game, HostIcon.of("game"))
        // No icon chosen, or one a later build added, is the usual one.
        assertEquals(HostIcon.Server, HostIcon.of(null))
        assertEquals(HostIcon.Server, HostIcon.of("spaceship"))
        HostIcon.entries.forEach { assertEquals(it, HostIcon.of(it.saved)) }
    }

    @Test
    fun readsAServerSavedBeforeHostsHadIcons() {
        val old = json.decodeFromString<List<SavedServer>>("""[{"id":"a","label":"box","url":"https://box"}]""")
        assertEquals(listOf(SavedServer("a", "box", "https://box")), old)
        assertNull(old.single().icon)
        val saved = json.encodeToString(listOf(SavedServer("a", "box", "https://box", HostIcon.Cloud.saved)))
        assertEquals(HostIcon.Cloud, HostIcon.of(json.decodeFromString<List<SavedServer>>(saved).single().icon))
    }

    @Test
    fun movesAServerOnePlaceAndNoFurtherThanTheEnds() {
        val list = listOf("a", "b", "c")
        assertEquals(listOf("b", "a", "c"), list.moved(0, forward = true))
        assertEquals(listOf("a", "c", "b"), list.moved(2, forward = false))
        assertEquals(list, list.moved(0, forward = false))
        assertEquals(list, list.moved(2, forward = true))
        // A server that is no longer in the list.
        assertEquals(list, list.moved(-1, forward = true))
    }

    @Test
    fun groupsTheBoardAsAnEarlierBuildLeftIt() {
        assertEquals(Grouping.None, Settings().boardGroup)
        assertEquals(Grouping.Session, json.decodeFromString<Settings>("""{"boardBySession":true}""").boardGroup)
        assertEquals(Grouping.Host, json.decodeFromString<Settings>("""{"boardBySession":true,"boardGrouping":"Host"}""").boardGroup)
        // A grouping a later build added reads as not chosen, and the old setting decides.
        assertEquals(Grouping.Session, json.decodeFromString<Settings>("""{"boardBySession":true,"boardGrouping":"Folder"}""").boardGroup)
    }
}
