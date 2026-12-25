package dev.compy.ui.keybar

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class KeyGestureTest {
    @Test fun swipingAcrossAnArrowDoesNotSendIt() = runBlocking {
        keyGesture(repeats = true, released = { false }) { error("A swipe sent a key") }
    }

    @Test fun aTapSendsOneKeyOnRelease() = runBlocking {
        for (repeats in listOf(false, true)) {
            val events = mutableListOf<String>()
            keyGesture(repeats, { events += "up"; true }) { events += "press" }
            assertEquals(listOf("up", "press"), events)
        }
    }

    @Test fun holdingRepeatsWithoutAnExtraKeyOnRelease() = runBlocking {
        val events = mutableListOf<Boolean>()
        val release = CompletableDeferred<Boolean>()
        withTimeout(3000) {
            keyGesture(true, { release.await() }) { first ->
                events += first
                if (events.size == 2) release.complete(true)
            }
        }
        assertEquals(listOf(true, false), events)
    }
}
