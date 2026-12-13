package com.starucation.app

import com.starucation.app.ui.schoolInstant
import com.starucation.core.model.CalendarDate
import org.junit.Assert.assertEquals
import org.junit.Test

/** A wall-clock time on a school day becomes the platform instant in the school's zone. */
class SchoolInstantTest {
    @Test
    fun wallClockInTheSchoolsZone() {
        assertEquals("2026-12-08T12:00:00Z", schoolInstant("Asia/Qatar", CalendarDate(2026, 12, 8), "15:00"))
        assertEquals("2026-12-08T15:00:00Z", schoolInstant("Europe/London", CalendarDate(2026, 12, 8), "15:00"))
        assertEquals("summer time", "2026-07-08T14:00:00Z", schoolInstant("Europe/London", CalendarDate(2026, 7, 8), "15:00"))
    }
}
