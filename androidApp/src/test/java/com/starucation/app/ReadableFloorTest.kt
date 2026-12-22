package com.starucation.app

import com.starucation.app.ui.components.readableFloor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The smallest a label may be drawn (D-160): never below the size it has at the phone's standard text size. */
class ReadableFloorTest {
    private val eps = 1e-4f

    @Test fun atStandardTextOrSmallerTheCallersMinimumHolds() {
        assertEquals(0.6f, readableFloor(0.6f, 1f), eps)
        assertEquals(0.6f, readableFloor(0.6f, 0.85f), eps)
    }

    @Test fun largerTextNeverDrawsBelowStandardSize() {
        // The bottom bar follows the phone's text to 130%: a label stays at least as large as at 100%.
        val floor = readableFloor(0.6f, 1.3f)
        assertEquals(1f / 1.3f, floor, eps)
        assertTrue(floor * 1.3f >= 1f - eps)
        for (scale in listOf(1.1f, 1.15f, 1.3f, 1.5f, 2f)) assertTrue("$scale", readableFloor(0.6f, scale) * scale >= 1f - eps)
    }

    @Test fun at200PercentSixtyPercentIsAlreadyAboveStandard() = assertEquals(0.6f, readableFloor(0.6f, 2f), eps)

    @Test fun aCallerThatNeverShrinksStillNeverShrinks() = assertEquals(1f, readableFloor(1f, 1.3f), eps)
}
