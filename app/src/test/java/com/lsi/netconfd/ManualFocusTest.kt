package com.lsi.netconfd

import org.junit.Assert.*
import org.junit.Test

class ManualFocusTest {
    @Test fun physicalDistances() {
        assertEquals(100, minimumFocusMm(10f))
        assertEquals(200, minimumFocusMm(5f))
        assertEquals(334, minimumFocusMm(3f))
        assertEquals(0, minimumFocusMm(0f))
        assertEquals(0f, focusDiopters(0), 0f)
        assertEquals(2f, focusDiopters(500), 0f)
        assertEquals(0, observedFocusMm(0f))
        assertEquals(333, observedFocusMm(3f))
        assertEquals(-1, observedFocusMm(null))
        assertEquals(30000, observedFocusMm(focusDiopters(30000)))
    }

    @Test fun waitForTargetAfterStaleAndMovingFrames() {
        val focus = ManualFocus(800)
        assertFalse(focus.ready(0, false, 0))
        assertFalse(focus.ready(40, false, 0))
        assertFalse(focus.ready(400, true, 800))
        assertFalse(focus.ready(440, false, 800))
        assertTrue(focus.ready(480, false, 800))
    }

    @Test fun allowQuantizedAndMissingMeasurementsAfterSettling() {
        for (position in listOf(412, null)) {
            val focus = ManualFocus(410)
            assertFalse(focus.ready(0, false, position))
            assertFalse(focus.ready(100, false, position))
            assertTrue(focus.ready(300, false, position))
        }
    }

    @Test fun normalizeWithEachCamerasOwnRange() {
        assertEquals(500, focusPosition(5f, 10f))
        assertEquals(250, focusPosition(5f, 20f))
        assertEquals(0, focusPosition(0f, 10f))
        assertEquals(1000, focusPosition(10f, 10f))
        assertNull(focusPosition(0f, 0f))
        assertNull(focusPosition(null, 10f))
    }
}
