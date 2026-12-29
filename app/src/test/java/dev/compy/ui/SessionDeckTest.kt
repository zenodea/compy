package dev.compy.ui

import dev.compy.Selection
import dev.compy.data.Settings
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class SessionDeckTest {
    private val first = Selection("studio", "work")
    private val other = Selection("laptop", "work")

    @Test fun browsingKeepsHostAndSessionTogether() {
        val available = listOf(first, other)
        assertEquals(other, chooseFolder(available, null, other))
        assertEquals(first, chooseFolder(available, first, other))
        assertEquals(other, chooseFolder(available.reversed(), other, first))
    }

    @Test fun missingFolderFallsBackToActiveThenFirstWithoutOpeningEither() {
        val missing = Selection("offline", "work")
        assertEquals(other, chooseFolder(listOf(first, other), missing, other))
        assertEquals(first, chooseFolder(listOf(first), missing, null))
        assertNull(chooseFolder(emptyList(), missing, other))
    }

    @Test fun oldSettingsOpenAllSessionsAndFolderPreferenceRoundTrips() {
        val old = Json.decodeFromString(Settings.serializer(), """{"pinnedWindows":["a"]}""")
        assertFalse(old.folderMode)
        val saved = Json.encodeToString(Settings.serializer(), old.copy(folderMode = true))
        val restored = Json.decodeFromString(Settings.serializer(), saved)
        assertTrue(restored.folderMode)
        assertEquals(old.pinnedWindows, restored.pinnedWindows)
    }
}
