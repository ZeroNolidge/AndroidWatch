package com.androidwatch.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuietHoursTest {
    private fun at(h: Int, m: Int = 0) = h * 60 + m

    @Test fun overnightWindow() {
        val start = at(22); val end = at(7)
        assertTrue(QuietHours.inWindow(at(23, 30), start, end))
        assertTrue(QuietHours.inWindow(at(0), start, end))
        assertTrue(QuietHours.inWindow(at(6, 59), start, end))
        assertFalse(QuietHours.inWindow(at(7), start, end))
        assertFalse(QuietHours.inWindow(at(12), start, end))
        assertTrue(QuietHours.inWindow(at(22), start, end))
    }

    @Test fun daytimeWindow() {
        val start = at(13); val end = at(14, 30)
        assertTrue(QuietHours.inWindow(at(13, 15), start, end))
        assertFalse(QuietHours.inWindow(at(14, 30), start, end))
        assertFalse(QuietHours.inWindow(at(9), start, end))
    }

    @Test fun sameStartAndEndMeansOff() = assertFalse(QuietHours.inWindow(at(5), at(5), at(5)))

    @Test fun labels() {
        assertEquals("10:00 PM", QuietHours.label(at(22)))
        assertEquals("12:15 AM", QuietHours.label(at(0, 15)))
        assertEquals("12:00 PM", QuietHours.label(at(12)))
    }
}
