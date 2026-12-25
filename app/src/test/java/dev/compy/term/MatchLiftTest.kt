package dev.compy.term

import org.junit.Assert.assertEquals
import org.junit.Test

class MatchLiftTest {
    @Test fun aWrappedMatchStaysCenteredAsTheKeyboardOpens() {
        // A 30-row grid. The selected rows span pixels 120..160.
        assertEquals(40f, matchLift(12, 15, 10f, room = 200f, overflow = 100f))
        assertEquals(90f, matchLift(12, 15, 10f, room = 100f, overflow = 200f))
    }

    @Test fun theFirstAndLastRowsStayInsideTheGrid() {
        assertEquals(0f, matchLift(0, 0, 10f, room = 100f, overflow = 200f))
        assertEquals(200f, matchLift(29, 29, 10f, room = 100f, overflow = 200f))
    }

    @Test fun aMatchTallerThanThePaneShowsItsStart() {
        assertEquals(60f, matchLift(4, 15, 15f, room = 90f, overflow = 360f))
    }
}
