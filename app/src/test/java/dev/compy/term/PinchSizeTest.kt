package dev.compy.term

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PinchSizeTest {
    @Test fun waitsForAWholeStep() {
        assertNull(PinchSize.next(13f, 13.2f, 6f, 32f))
        assertEquals(13.25f, PinchSize.next(13f, 13.26f, 6f, 32f))
        assertEquals(12.75f, PinchSize.next(13f, 12.74f, 6f, 32f))
    }

    @Test fun landsOnQuarters() {
        assertEquals(14f, PinchSize.next(13.37f, 13.98f, 6f, 32f))
    }

    @Test fun staysWithinTheLimits() {
        assertEquals(32f, PinchSize.next(31.5f, 40f, 6f, 32f))
        assertNull(PinchSize.next(32f, 40f, 6f, 32f))
        assertNull(PinchSize.next(6f, 3f, 6f, 32f))
    }

    @Test fun wholeSizes() {
        assertTrue(PinchSize.isWhole(14f))
        assertFalse(PinchSize.isWhole(14.25f))
    }

    @Test fun label() {
        assertEquals("14 sp · 48×20", PinchSize.label(14f, 48, 20))
        assertEquals("13.5 sp · 50×21", PinchSize.label(13.5f, 50, 21))
        assertEquals("13.25 sp", PinchSize.label(13.25f, 0, 0))
    }
}
