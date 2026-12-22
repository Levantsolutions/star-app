package com.starucation.app

import com.starucation.app.ui.screens.LeaveModel
import com.starucation.app.ui.screens.LeaveSent
import com.starucation.app.ui.screens.LeaveTab
import com.starucation.app.ui.screens.Load
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.approvals.StepUpFlow
import com.starucation.core.data.LeaveAction
import com.starucation.core.data.LeaveCalendar
import com.starucation.core.data.LeaveData
import com.starucation.core.data.LeaveRequest
import com.starucation.core.data.LeaveStatus
import com.starucation.core.data.LeaveType
import com.starucation.core.data.NewLeave
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val TODAY = CalendarDate(2026, 12, 14)

private fun leave(id: String, status: LeaveStatus = LeaveStatus.PENDING, canDecide: Boolean = false, employee: String = "Ava Hughes") =
    LeaveRequest(
        id = id, type = LeaveType.ANNUAL, start = CalendarDate(2027, 1, 4), end = CalendarDate(2027, 1, 5), daysTenths = 20,
        reason = "A family visit.", status = status, decided = null, comment = null, created = CalendarDate(2026, 12, 1),
        canDecide = canDecide, canCancel = !canDecide, employee = employee, department = "Science", decidedBy = null,
    )

private fun calendar(year: Int, month: Int) =
    LeaveCalendar(year, month, CalendarDate(year, month, 1), CalendarDate(year, month, 28), wholeSchool = false, days = emptyList(), entries = emptyList())

/** Leave (wiring step 7b): the lists, who may ask for the team, a 403 hiding it, the step-up settle and the re-read. */
class LeaveModelTest {
    private class Fake : LeaveData {
        var mine: ApiResult<List<LeaveRequest>> = ApiResult.Ok(listOf(leave("l1")))
        var team: ApiResult<List<LeaveRequest>> = ApiResult.Ok(listOf(leave("l2", canDecide = true, employee = "Teacher One")))
        var mineReads = 0
        var teamReads = 0
        val months = mutableListOf<Pair<Int, Int>>()
        val acts = mutableListOf<Triple<String, LeaveAction, String?>>()
        val actAnswers = ArrayDeque<ApiResult<LeaveRequest>>()
        val codes = mutableListOf<String>()
        var stepUp: StepUpAnswer = StepUpAnswer.Confirmed(byRecoveryCode = false, until = "2026-12-14T10:05:00Z")
        val requests = mutableListOf<NewLeave>()
        var requestAnswer: ApiResult<LeaveRequest> = ApiResult.Ok(leave("l9"))
        var onAct: () -> Unit = {}
        var onCalendar: (Int, Int) -> Unit = { _, _ -> }

        override suspend fun leave(): ApiResult<List<LeaveRequest>> { mineReads++; return mine }
        override suspend fun teamLeave(): ApiResult<List<LeaveRequest>> { teamReads++; return team }
        override suspend fun leaveCalendar(year: Int, month: Int): ApiResult<LeaveCalendar> {
            months += year to month
            onCalendar(year, month)
            return ApiResult.Ok(calendar(year, month))
        }
        override suspend fun requestLeave(request: NewLeave): ApiResult<LeaveRequest> { requests += request; return requestAnswer }
        override suspend fun actOnLeave(id: String, action: LeaveAction, comment: String?): ApiResult<LeaveRequest> {
            acts += Triple(id, action, comment)
            onAct()
            return actAnswers.removeFirst()
        }
        override suspend fun confirmApprovalStepUp(code: String): StepUpAnswer { codes += code; return stepUp }
    }

    private fun model(source: LeaveData, errors: MutableList<ApiError> = mutableListOf()) =
        LeaveModel(source, CoroutineScope(Dispatchers.Unconfined), now = { 7L }, today = { TODAY }) { errors += it }

    @Test
    fun `a manager sees their own requests and the team's`() {
        val fake = Fake()
        val m = model(fake).also { it.enter(Role.TEACHER) }
        val s = m.state.value
        assertEquals(Load.Ready(listOf(leave("l1")), 7L), s.mine)
        assertEquals(listOf("l2"), (s.team as Load.Ready).value.map { it.id })
        assertEquals(2026 to 12, s.year to s.month)
        m.show(LeaveTab.TEAM)
        assertEquals(LeaveTab.TEAM, m.state.value.tab)
    }

    @Test
    fun `board, a guardian and an unknown role never ask for the team`() {
        listOf(Role.BOARD, Role.GUARDIAN, Role.STUDENT, null).forEach { role ->
            val fake = Fake()
            val m = model(fake).also { it.enter(role) }
            assertEquals("$role", 0, fake.teamReads)
            assertNull("$role", m.state.value.team)
            m.show(LeaveTab.TEAM)
            assertEquals("$role", LeaveTab.MINE, m.state.value.tab)
            assertEquals("$role", 1, fake.mineReads)
        }
    }

    @Test
    fun `a 403 on the team hides the tab without a word and is not asked again`() = runBlocking {
        val fake = Fake()
        val errors = mutableListOf<ApiError>()
        val m = model(fake, errors).also { it.enter(Role.PRINCIPAL) }
        m.show(LeaveTab.TEAM)
        fake.team = ApiResult.Failed(ApiError.Forbidden(null))
        m.refreshTeam()
        assertNull(m.state.value.team)
        assertEquals(LeaveTab.MINE, m.state.value.tab)
        assertTrue(errors.isEmpty())
        m.refreshTeam()
        assertEquals(2, fake.teamReads)
    }

    @Test
    fun `a 404 on the team is shown as missing, not hidden`() {
        val fake = Fake().apply { team = ApiResult.Failed(ApiError.NotFound) }
        val errors = mutableListOf<ApiError>()
        val m = model(fake, errors).also { it.enter(Role.STAFF) }
        assertEquals(Load.Failed(ApiError.NotFound), m.state.value.team)
        assertEquals(listOf<ApiError>(ApiError.NotFound), errors)
    }

    @Test
    fun `offline keeps the lists and a failure without data shows it`() = runBlocking {
        val fake = Fake()
        val errors = mutableListOf<ApiError>()
        val m = model(fake, errors).also { it.enter(Role.TEACHER) }
        fake.mine = ApiResult.Failed(ApiError.Offline)
        fake.team = ApiResult.Failed(ApiError.Server(503))
        m.refreshMine()
        m.refreshTeam()
        assertEquals(Load.Ready(listOf(leave("l1")), 7L, problem = ApiError.Offline), m.state.value.mine)
        assertEquals(ApiError.Server(503), (m.state.value.team as Load.Ready).problem)
        fake.mine = ApiResult.Failed(ApiError.SignInAgain)
        m.refreshMine()
        assertEquals(Load.Failed(ApiError.SignInAgain), m.state.value.mine)
        assertEquals(listOf(ApiError.Offline, ApiError.Server(503), ApiError.SignInAgain), errors)
    }

    @Test
    fun `a throwing client is a problem, not a crash`() {
        val fake = object : LeaveData by Fake() {
            override suspend fun leave(): ApiResult<List<LeaveRequest>> = error("boom")
        }
        val m = model(fake).also { it.enter(null) }
        assertEquals(Load.Failed(ApiError.Unexpected), m.state.value.mine)
    }

    @Test
    fun `the calendar follows the month and drops an answer for a month that was left`() {
        val fake = Fake()
        val m = model(fake).also { it.enter(Role.TEACHER) }
        m.show(LeaveTab.CALENDAR)
        assertEquals(listOf(2026 to 12), fake.months)
        m.moveMonth(1)
        m.moveMonth(-2)
        assertEquals(listOf(2026 to 12, 2027 to 1, 2026 to 11), fake.months)
        assertEquals(Load.Ready(calendar(2026, 11), 7L), m.state.value.calendar)
        // The person moves on while November is still on its way: only October lands.
        fake.onCalendar = { _, month -> if (month == 11) { fake.onCalendar = { _, _ -> }; m.moveMonth(-1) } }
        m.show(LeaveTab.CALENDAR)
        assertEquals(Load.Ready(calendar(2026, 10), 7L), m.state.value.calendar)
        assertEquals(2026 to 10, m.state.value.year to m.state.value.month)
    }

    @Test
    fun `an approval asks for a code, is sent once more and the lists are read again`() {
        val fake = Fake()
        val errors = mutableListOf<ApiError>()
        val m = model(fake, errors).also { it.enter(Role.TEACHER) }
        val approved = leave("l2", status = LeaveStatus.APPROVED, employee = "Teacher One")
        fake.actAnswers += ApiResult.Failed(ApiError.StepUpRequired)
        fake.actAnswers += ApiResult.Ok(approved)
        m.open("l2")
        assertEquals("l2", m.opened()?.id)
        m.act(LeaveAction.APPROVE, "  Enjoy the break.  ")
        assertEquals(StepUpFlow.State.StepUp(), m.state.value.act)
        assertFalse(m.state.value.sending)
        assertEquals(LeaveAction.APPROVE, m.state.value.acted)
        fake.team = ApiResult.Ok(listOf(approved))
        m.confirmStepUp(" 123456 ")
        assertEquals(listOf("123456"), fake.codes)
        assertEquals(List(2) { Triple("l2", LeaveAction.APPROVE, "Enjoy the break.") }, fake.acts)
        val s = m.state.value
        assertEquals(StepUpFlow.State.Done(approved), s.act)
        assertFalse(s.sending)
        assertEquals(LeaveStatus.APPROVED, m.opened()?.status)
        assertEquals(2 to 2, fake.mineReads to fake.teamReads)
        assertTrue(errors.isEmpty())
    }

    @Test
    fun `a wrong code keeps the prompt and cancel drops the held action`() {
        val fake = Fake().apply { stepUp = StepUpAnswer.WrongCode }
        val m = model(fake).also { it.enter(Role.TEACHER) }
        fake.actAnswers += ApiResult.Failed(ApiError.StepUpRequired)
        m.open("l2")
        m.act(LeaveAction.REJECT, "Cover is short that week.")
        m.confirmStepUp("000000")
        assertEquals(StepUpFlow.State.StepUp(problem = StepUpFlow.Problem.WrongCode), m.state.value.act)
        m.cancelStepUp()
        assertEquals(StepUpFlow.State.Idle, m.state.value.act)
        assertNull(m.state.value.acted)
        m.confirmStepUp("123456")
        assertEquals(1, fake.codes.size)
        assertEquals(1, fake.acts.size)
    }

    @Test
    fun `a conflict, a missing request or an uncertain failure reads the lists again, not yours does not`() {
        val cases = listOf(
            ApiError.Conflict(null) to StepUpFlow.Problem.Changed,
            ApiError.NotFound to StepUpFlow.Problem.Gone,
            ApiError.Offline to StepUpFlow.Problem.Error(ApiError.Offline),
        )
        cases.forEach { (error, problem) ->
            val fake = Fake()
            val m = model(fake).also { it.enter(Role.TEACHER) }
            fake.actAnswers += ApiResult.Failed(error)
            m.open("l2")
            m.act(LeaveAction.APPROVE, null)
            assertEquals("$error", StepUpFlow.State.Refused(problem), m.state.value.act)
            assertEquals("$error", 2 to 2, fake.mineReads to fake.teamReads)
        }
        val fake = Fake()
        val errors = mutableListOf<ApiError>()
        val m = model(fake, errors).also { it.enter(Role.TEACHER) }
        fake.actAnswers += ApiResult.Failed(ApiError.Forbidden(null))
        m.open("l1")
        m.act(LeaveAction.CANCEL, null)
        assertEquals(StepUpFlow.State.Refused(StepUpFlow.Problem.NotYours), m.state.value.act)
        assertEquals(1 to 1, fake.mineReads to fake.teamReads)
        assertTrue(errors.isEmpty())
    }

    @Test
    fun `an uncertain failure is passed on and nothing is sent again`() {
        val fake = Fake()
        val errors = mutableListOf<ApiError>()
        val m = model(fake, errors).also { it.enter(Role.TEACHER) }
        fake.actAnswers += ApiResult.Failed(ApiError.Server(502))
        m.open("l2")
        m.act(LeaveAction.APPROVE, null)
        assertEquals(listOf<ApiError>(ApiError.Server(502)), errors)
        assertEquals(1, fake.acts.size)
        assertFalse(m.state.value.sending)
    }

    @Test
    fun `an answer for a page that was left is dropped but the lists are still read again`() {
        val fake = Fake()
        val m = model(fake).also { it.enter(Role.TEACHER) }
        fake.actAnswers += ApiResult.Ok(leave("l2", status = LeaveStatus.APPROVED))
        fake.onAct = { m.close() }
        m.open("l2")
        m.act(LeaveAction.APPROVE, null)
        val s = m.state.value
        assertNull(s.openId)
        assertEquals(StepUpFlow.State.Idle, s.act)
        assertFalse(s.sending)
        assertEquals(2 to 2, fake.mineReads to fake.teamReads)
    }

    @Test
    fun `nothing is sent without an open page or with an overlong comment`() {
        val fake = Fake()
        val m = model(fake).also { it.enter(Role.TEACHER) }
        m.act(LeaveAction.APPROVE, null)
        m.open("l2")
        m.act(LeaveAction.REJECT, "a".repeat(LeaveAction.MAX_COMMENT + 1))
        assertTrue(fake.acts.isEmpty())
        assertFalse(m.state.value.sending)
    }

    @Test
    fun `a new request is sent once and its answer decides whether the form closes`() {
        val new = NewLeave(LeaveType.SICK, CalendarDate(2027, 1, 4), CalendarDate(2027, 1, 4), "  ")
        val cases = listOf(
            ApiResult.Ok(leave("l9")) to (LeaveSent.Sent to true),
            ApiResult.Failed(ApiError.Invalid(null)) to (LeaveSent.NoWorkingDays to false),
            ApiResult.Failed(ApiError.Conflict(null)) to (LeaveSent.Overlap to false),
            ApiResult.Failed(ApiError.Offline) to (LeaveSent.Uncertain to true),
            ApiResult.Failed(ApiError.TooManyRequests(30)) to (LeaveSent.TooMany(30) to false),
            ApiResult.Failed(ApiError.SignInAgain) to (LeaveSent.Error(ApiError.SignInAgain) to false),
        )
        cases.forEach { (answer, expected) ->
            val fake = Fake().apply { requestAnswer = answer }
            val errors = mutableListOf<ApiError>()
            val m = model(fake, errors).also { it.enter(null) }
            val closed = mutableListOf<Boolean>()
            m.request(new) { closed += it }
            assertEquals("$answer", expected.first, m.state.value.sent)
            assertEquals("$answer", listOf(expected.second), closed)
            assertEquals("$answer", listOf(new), fake.requests)
            assertEquals("$answer", 2, fake.mineReads)
            assertFalse("$answer", m.state.value.sending)
            val passedOn = (expected.first as? LeaveSent.Error)?.let { listOf(it.error) } ?: emptyList()
            assertEquals("$answer", passedOn, errors)
        }
    }

    @Test
    fun `a request with its days the wrong way round is never sent`() {
        val fake = Fake()
        val m = model(fake).also { it.enter(null) }
        var called = false
        m.request(NewLeave(LeaveType.ANNUAL, CalendarDate(2027, 1, 5), CalendarDate(2027, 1, 4))) { called = true }
        assertTrue(fake.requests.isEmpty())
        assertFalse(called)
    }

    @Test
    fun `state text holds no names or reasons`() {
        val m = model(Fake()).also { it.enter(Role.TEACHER) }
        m.open("l2")
        val text = "${m.state.value} ${m.opened()}"
        listOf("Ava Hughes", "Teacher One", "A family visit.").forEach { assertFalse(it, it in text) }
    }
}
