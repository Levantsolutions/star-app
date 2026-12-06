package com.starucation.core.format

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.ConcernText
import com.starucation.core.demo.DemoConcerns
import com.starucation.core.runSuspend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConcernTest {
    @Test
    fun aConcernNeedsAFewWordsAndHasALimit() {
        assertFalse(ConcernText.fits(""))
        assertFalse(ConcernText.fits("   too short   "))
        assertTrue(ConcernText.fits("A pupil seemed frightened at pick-up."))
        assertTrue(ConcernText.fits("x".repeat(ConcernText.MAX_CHARS)))
        assertFalse(ConcernText.fits("x".repeat(ConcernText.MAX_CHARS + 1)))
    }

    @Test
    fun theDemoChecksAndDropsTheConcern() = runSuspend {
        assertTrue(DemoConcerns.raiseConcern("A pupil seemed frightened at pick-up.") is ApiResult.Ok)
        assertEquals(ApiResult.Failed(ApiError.Invalid("concern")), DemoConcerns.raiseConcern("short"))
    }
}
