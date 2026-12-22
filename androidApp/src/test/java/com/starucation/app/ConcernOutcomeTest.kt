package com.starucation.app

import com.starucation.app.ui.screens.ConcernOutcome
import com.starucation.app.ui.screens.concernOutcome
import com.starucation.core.api.ApiError
import org.junit.Assert.assertEquals
import org.junit.Test

/** STATE-8 (D-121, D-126): what a failed concern send means, so a 401 never loops and an unclear failure never invites a plain resend. */
class ConcernOutcomeTest {
    @Test
    fun theSessionEndingRefusalsGoToTheShell() {
        for (e in listOf(ApiError.SignInAgain, ApiError.UpdateRequired, ApiError.Forbidden("student_web_only"))) {
            assertEquals(e.toString(), ConcernOutcome.SESSION, concernOutcome(e))
        }
    }

    @Test
    fun anUnclearFailureMayHaveReachedTheSchool() {
        for (e in listOf(ApiError.Offline, ApiError.ServiceUnreachable, ApiError.Unexpected, ApiError.Server(500), ApiError.Server(503), ApiError.Conflict(null), ApiError.Conflict("duplicate"))) {
            assertEquals(e.toString(), ConcernOutcome.UNSURE, concernOutcome(e))
        }
    }

    @Test
    fun aClearRefusalWasNotSent() {
        for (e in listOf(ApiError.NotOpenToApp, ApiError.NotFound, ApiError.Forbidden("forbidden"), ApiError.Forbidden(null), ApiError.Invalid(null), ApiError.StepUpRequired)) {
            assertEquals(e.toString(), ConcernOutcome.NOT_SENT, concernOutcome(e))
        }
    }

    @Test
    fun tooManyRequestsAsksForAWaitNotAnImmediateRetry() {
        assertEquals(ConcernOutcome.BUSY, concernOutcome(ApiError.TooManyRequests(30)))
    }
}
