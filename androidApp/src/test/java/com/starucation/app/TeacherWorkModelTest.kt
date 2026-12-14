package com.starucation.app

import com.starucation.app.ui.screens.Load
import com.starucation.app.ui.screens.TeacherWorkModel
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.QueueSubmission
import com.starucation.core.data.TeacherAssignment
import com.starucation.core.data.TeacherWorkData
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A teacher's assignments and grading queue (wiring step 6b): read only, refusals shown, offline keeps the list. */
class TeacherWorkModelTest {
    private val assignment = TeacherAssignment("a1", "Fractions", "c1", "Grade 5A", null, 3, 1, 2)
    private val submission = QueueSubmission("s1", "Child One", "Fractions", "Grade 5A", "2026-12-07T09:00:00Z", late = true, groupName = null)

    private class Fake : TeacherWorkData {
        var assignmentsAnswer: () -> ApiResult<List<TeacherAssignment>> = { ApiResult.Ok(emptyList()) }
        var queueAnswer: () -> ApiResult<List<QueueSubmission>> = { ApiResult.Ok(emptyList()) }
        var assignmentCalls = 0
        var queueCalls = 0
        /** When set, a read of the assignments waits on the gate it returns, so a test can answer reads out of order. */
        var gate: ((Int) -> CompletableDeferred<Unit>?)? = null
        override suspend fun assignments(): ApiResult<List<TeacherAssignment>> {
            val call = ++assignmentCalls
            val answer = assignmentsAnswer()
            gate?.invoke(call)?.await()
            return answer
        }
        override suspend fun gradingQueue(): ApiResult<List<QueueSubmission>> {
            queueCalls++
            return queueAnswer()
        }
    }

    private val errors = mutableListOf<ApiError>()
    private fun model(fake: Fake) = TeacherWorkModel(fake, CoroutineScope(Dispatchers.Unconfined), { 1L }) { errors += it }

    @Test fun bothListsStartLoadingAndReadNothingUntilAsked() {
        val fake = Fake()
        val m = model(fake)
        assertEquals(Load.Loading, m.assignments.value)
        assertEquals(Load.Loading, m.queue.value)
        assertEquals(0, fake.assignmentCalls + fake.queueCalls)
    }

    @Test fun eachListReadsOnlyItsOwnRoute() {
        val fake = Fake().apply {
            assignmentsAnswer = { ApiResult.Ok(listOf(assignment)) }
            queueAnswer = { ApiResult.Ok(listOf(submission)) }
        }
        val m = model(fake)
        m.refreshAssignments()
        assertEquals(1, fake.assignmentCalls)
        assertEquals(0, fake.queueCalls)
        assertEquals(listOf(assignment), (m.assignments.value as Load.Ready).value)
        m.refreshQueue()
        assertEquals(1, fake.queueCalls)
        assertEquals(listOf(submission), (m.queue.value as Load.Ready).value)
        assertTrue(errors.isEmpty())
    }

    @Test fun aRefusalIsShownAndReportedOnceWithoutRetrying() {
        val fake = Fake().apply { assignmentsAnswer = { ApiResult.Failed(ApiError.NotFound) } }
        val m = model(fake)
        m.refreshAssignments()
        assertEquals(Load.Failed(ApiError.NotFound), m.assignments.value)
        assertEquals(listOf<ApiError>(ApiError.NotFound), errors)
        assertEquals(1, fake.assignmentCalls)
    }

    @Test fun aSuspendedSchoolIsForbiddenNotAnError() {
        val fake = Fake().apply { queueAnswer = { ApiResult.Failed(ApiError.Forbidden("school_suspended")) } }
        val m = model(fake)
        m.refreshQueue()
        assertEquals(Load.Failed(ApiError.Forbidden("school_suspended")), m.queue.value)
    }

    @Test fun offlineKeepsTheListOnScreen() {
        val fake = Fake().apply { assignmentsAnswer = { ApiResult.Ok(listOf(assignment)) } }
        val m = model(fake)
        m.refreshAssignments()
        fake.assignmentsAnswer = { ApiResult.Failed(ApiError.Offline) }
        m.refreshAssignments()
        assertEquals(listOf(assignment), (m.assignments.value as Load.Ready).value)
    }

    @Test fun offlineWithNothingShownIsAFailure() {
        val fake = Fake().apply { queueAnswer = { ApiResult.Failed(ApiError.Offline) } }
        val m = model(fake)
        m.refreshQueue()
        assertEquals(Load.Failed(ApiError.Offline), m.queue.value)
    }

    @Test fun aThrowingSourceBecomesUnexpectedNotACrash() {
        val fake = Fake().apply { queueAnswer = { error("boom") } }
        val m = model(fake)
        m.refreshQueue()
        assertEquals(Load.Failed(ApiError.Unexpected), m.queue.value)
    }

    @Test fun anOlderAnswerArrivingLateIsDropped() {
        val first = CompletableDeferred<Unit>()
        val newer = assignment.copy(id = "a2")
        val fake = Fake().apply {
            gate = { call -> if (call == 1) first else null }
            assignmentsAnswer = { ApiResult.Ok(listOf(assignment)) }
        }
        val m = model(fake)
        m.refreshAssignments()
        fake.assignmentsAnswer = { ApiResult.Ok(listOf(newer)) }
        m.refreshAssignments()
        assertEquals(listOf(newer), (m.assignments.value as Load.Ready).value)
        first.complete(Unit)
        assertEquals(listOf(newer), (m.assignments.value as Load.Ready).value)
    }

    @Test fun printedRowsCarryIdsAndCountsOnly() {
        val printed = "$assignment $submission"
        assertFalse(printed.contains("Child One"))
        assertFalse(printed.contains("Fractions"))
        assertFalse(printed.contains("Grade 5A"))
    }
}
