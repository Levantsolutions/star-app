package com.starucation.core.approvals

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.data.AbsenceReason
import com.starucation.core.data.LeaveRequest
import com.starucation.core.data.LeaveStatus
import com.starucation.core.data.LeaveType
import com.starucation.core.data.NoticeKind
import com.starucation.core.data.NoticeStatus
import com.starucation.core.data.StaffNotice
import com.starucation.core.data.StaffNoticeAction
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role
import com.starucation.core.runSuspend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Wiring step 7b: one resend after a confirmed code, confirm again on a second step-up, nothing on cancel; and the gates. */
class StepUpFlowTest {
    private val stepUp: ApiResult<String> = ApiResult.Failed(ApiError.StepUpRequired)

    private class Fake(vararg answers: ApiResult<String>) {
        private val queue = ArrayDeque(answers.toList())
        val calls = mutableListOf<String>()
        var code: StepUpAnswer = StepUpAnswer.Confirmed(false, "2026-12-14T10:05:00Z")
        var during: () -> Unit = {}
        val flow = StepUpFlow<String, String>(
            send = { calls += "send $it"; queue.removeFirst() },
            confirm = { calls += "stepUp $it"; during(); code },
        )
    }

    @Test
    fun aConfirmedCodeSendsTheSameRequestExactlyOnceMore() = runSuspend {
        val f = Fake(stepUp, ApiResult.Ok("done"))
        assertEquals(StepUpFlow.State.StepUp(), f.flow.start("approve l1"))
        assertTrue(f.flow.holdsRequest)
        assertEquals(StepUpFlow.State.Done("done"), f.flow.confirmStepUp(" 123456 "))
        assertEquals(listOf("send approve l1", "stepUp 123456", "send approve l1"), f.calls)
        assertFalse(f.flow.holdsRequest, "dropped once answered")
    }

    @Test
    fun aSecondStepUpAsksToConfirmAgainAndNeverLoops() = runSuspend {
        val f = Fake(stepUp, stepUp)
        f.flow.start("cancel l1")
        assertEquals(StepUpFlow.State.Refused(StepUpFlow.Problem.StepUpNotAccepted), f.flow.confirmStepUp("123456"))
        assertEquals(listOf("send cancel l1", "stepUp 123456", "send cancel l1"), f.calls)
        assertFalse(f.flow.holdsRequest)
        assertEquals(StepUpFlow.State.Idle, f.flow.confirmStepUp("123456"), "nothing held, nothing sent")
        assertEquals(3, f.calls.size)
    }

    @Test
    fun aLateAnswerFromALeftPageNeverDropsTheNewPagesHeldRequest() = runSuspend {
        lateinit var flow: StepUpFlow<String, String>
        val calls = mutableListOf<String>()
        flow = StepUpFlow(
            send = { r ->
                calls += "send $r"
                if (r == "approve a") {
                    // While A is on its way the person leaves, opens B and taps: B asks for a code.
                    flow.open()
                    assertEquals(StepUpFlow.State.StepUp(), flow.start("approve b"))
                    ApiResult.Ok("a done")
                } else {
                    ApiResult.Failed(ApiError.StepUpRequired)
                }
            },
            confirm = { StepUpAnswer.Confirmed(false, "2026-12-14T10:05:00Z") },
        )
        assertEquals(StepUpFlow.State.Done("a done"), flow.start("approve a"))
        assertTrue(flow.holdsRequest, "B's request is still held for its code")
        assertEquals(listOf("send approve a", "send approve b"), calls)
    }

    @Test
    fun aWrongCodeKeepsThePromptAndSendsNothing() = runSuspend {
        val f = Fake(stepUp)
        f.code = StepUpAnswer.WrongCode
        f.flow.start("r")
        assertEquals(StepUpFlow.State.StepUp(problem = StepUpFlow.Problem.WrongCode), f.flow.confirmStepUp("000000"))
        assertEquals(listOf("send r", "stepUp 000000"), f.calls)
        assertTrue(f.flow.holdsRequest)
        f.code = StepUpAnswer.NoAuthenticator
        assertEquals(StepUpFlow.State.Refused(StepUpFlow.Problem.NoAuthenticator), f.flow.confirmStepUp("000000"))
        assertFalse(f.flow.holdsRequest)
    }

    @Test
    fun cancelDropsTheRequestAndNothingIsSent() = runSuspend {
        val f = Fake(stepUp)
        f.flow.start("r")
        f.flow.close()
        assertFalse(f.flow.holdsRequest)
        assertEquals(StepUpFlow.State.Idle, f.flow.confirmStepUp("123456"))
        assertEquals(listOf("send r"), f.calls)
    }

    @Test
    fun aCodeAnsweredAfterTheScreenClosedSendsNothing() = runSuspend {
        val f = Fake(stepUp, ApiResult.Ok("late"))
        f.flow.start("r")
        f.during = { f.flow.close() }
        assertEquals(StepUpFlow.State.Idle, f.flow.confirmStepUp("123456"))
        assertEquals(listOf("send r", "stepUp 123456"), f.calls)
    }

    @Test
    fun refusalsMapToProblems() = runSuspend {
        val cases = listOf(
            ApiError.Forbidden("forbidden") to StepUpFlow.Problem.NotYours,
            ApiError.NotFound to StepUpFlow.Problem.Gone,
            ApiError.Conflict(null) to StepUpFlow.Problem.Changed,
            ApiError.Invalid(null) to StepUpFlow.Problem.Invalid,
            ApiError.TooManyRequests(90) to StepUpFlow.Problem.TooMany(90),
            ApiError.Offline to StepUpFlow.Problem.Error(ApiError.Offline),
        )
        cases.forEach { (error, problem) ->
            val f = Fake(ApiResult.Failed(error))
            assertEquals(StepUpFlow.State.Refused(problem), f.flow.start("r"))
            assertEquals(1, f.calls.size, "never sent again by itself")
        }
        assertTrue(StepUpFlow.uncertain(ApiError.Offline))
        assertTrue(StepUpFlow.uncertain(ApiError.Server(503)))
        assertFalse(StepUpFlow.uncertain(ApiError.Conflict(null)))
    }

    @Test
    fun aSignInAgainOnStepUpEndsThePrompt() = runSuspend {
        val f = Fake(stepUp)
        f.code = StepUpAnswer.Failed(ApiError.SignInAgain)
        f.flow.start("r")
        assertEquals(StepUpFlow.State.Refused(StepUpFlow.Problem.Error(ApiError.SignInAgain)), f.flow.confirmStepUp("1"))
        assertFalse(f.flow.holdsRequest)
        val g = Fake(stepUp)
        g.code = StepUpAnswer.Failed(ApiError.Offline)
        g.flow.start("r")
        assertEquals(StepUpFlow.State.StepUp(problem = StepUpFlow.Problem.Error(ApiError.Offline)), g.flow.confirmStepUp("1"))
        assertTrue(g.flow.holdsRequest, "offline keeps the prompt; nothing is retried by itself")
        assertEquals(2, g.calls.size)
    }

    private fun request(canDecide: Boolean, canCancel: Boolean) = LeaveRequest(
        "l1", LeaveType.ANNUAL, CalendarDate(2026, 12, 16), CalendarDate(2026, 12, 16), 10, null, LeaveStatus.PENDING,
        null, null, null, canDecide, canCancel, "Staff One", null, null,
    )

    private fun notice(status: NoticeStatus = NoticeStatus.OPEN, grants: Boolean = true) = StaffNotice(
        "n1", NoticeKind.ABSENCE, status, CalendarDate(2026, 12, 15), CalendarDate(2026, 12, 15), AbsenceReason.ILLNESS, null, null,
        null, null, null, null, grants, "s1", "Child One", "Parent One", null, null,
    )

    @Test
    fun boardNeverAsksForTheTeam() {
        assertFalse(StaffGates.mayAskTeam(Role.BOARD))
        assertFalse(StaffGates.mayAskTeam(Role.GUARDIAN))
        assertFalse(StaffGates.mayAskTeam(null))
        listOf(Role.TEACHER, Role.STAFF, Role.VICE_PRINCIPAL, Role.PRINCIPAL).forEach { assertTrue(StaffGates.mayAskTeam(it)) }
    }

    @Test
    fun decideAndCancelFollowThePlatformsWordAndWriting() {
        assertTrue(StaffGates.mayDecide(request(canDecide = true, canCancel = false), canWrite = true))
        assertFalse(StaffGates.mayDecide(request(canDecide = true, canCancel = false), canWrite = false))
        assertFalse(StaffGates.mayDecide(request(canDecide = false, canCancel = true), canWrite = true))
        assertTrue(StaffGates.mayCancel(request(canDecide = false, canCancel = true), canWrite = true))
        assertFalse(StaffGates.mayCancel(request(canDecide = false, canCancel = true), canWrite = false))
        assertFalse(StaffGates.mayCancel(request(canDecide = true, canCancel = false), canWrite = true))
    }

    @Test
    fun noticesAreForTheOfficeRolesWithApprovals() {
        listOf(Role.PRINCIPAL, Role.VICE_PRINCIPAL, Role.STAFF, Role.BOARD).forEach { assertTrue(StaffGates.mayReadNotices(it, true)) }
        assertFalse(StaffGates.mayReadNotices(Role.TEACHER, true))
        assertFalse(StaffGates.mayReadNotices(Role.GUARDIAN, true))
        assertFalse(StaffGates.mayReadNotices(Role.PRINCIPAL, false))
    }

    @Test
    fun noticeActionsNeedAnOpenNoticeAndWritingAndAuthorGrants() {
        assertEquals(listOf(StaffNoticeAction.ACKNOWLEDGE, StaffNoticeAction.CANCEL), StaffGates.noticeActions(notice(), true))
        assertEquals(listOf(StaffNoticeAction.CANCEL), StaffGates.noticeActions(notice(grants = false), true))
        assertEquals(emptyList(), StaffGates.noticeActions(notice(), false))
        assertEquals(emptyList(), StaffGates.noticeActions(notice(NoticeStatus.ACKNOWLEDGED), true))
        assertEquals(emptyList(), StaffGates.noticeActions(notice(NoticeStatus.CANCELLED), true))
    }

    @Test
    fun theOfficeRangeIsTodayAndThirteenDaysMore() {
        val (from, to) = StaffGates.noticeRange(CalendarDate(2026, 12, 25))
        assertEquals(CalendarDate(2026, 12, 25), from)
        assertEquals(CalendarDate(2027, 1, 7), to)
    }
}
