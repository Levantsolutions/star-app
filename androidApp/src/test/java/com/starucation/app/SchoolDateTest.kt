package com.starucation.app

import com.starucation.app.ui.screens.schoolDate
import com.starucation.core.model.CalendarDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Platform instants are dated in the school's zone, so a due date reads as the school means it. */
class SchoolDateTest {
    @Test
    fun anInstantIsDatedInTheSchoolsZone() {
        assertEquals(CalendarDate(2026, 11, 30), schoolDate("2026-12-01T05:00:00.000Z", "America/Vancouver"))
        assertEquals(CalendarDate(2026, 12, 1), schoolDate("2026-12-01T05:00:00.000Z", "Asia/Qatar"))
        assertEquals(CalendarDate(2026, 12, 1), schoolDate("2026-12-01T08:00:00+03:00", "Asia/Qatar"))
    }

    @Test
    fun thePhonesZoneUntilTheSchoolsIsKnown() {
        val utc = ZoneId.of("UTC")
        assertEquals(CalendarDate(2026, 12, 1), schoolDate("2026-12-01T05:00:00Z", null, utc))
        // D-371: a zone text that is not a region name is no school zone and gives no date, never the phone's.
        assertNull(schoolDate("2026-12-01T05:00:00Z", "Not/AZone", utc))
    }

    @Test
    fun textThatIsNotAnInstantHasNoDate() {
        assertNull(schoolDate("2026-12-01", "Asia/Qatar"))
        assertNull(schoolDate("", "Asia/Qatar"))
    }
}
