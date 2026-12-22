package com.starucation.app

import com.starucation.app.ui.screens.Load
import com.starucation.app.ui.screens.StaffNoticesModel
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.approvals.StaffGates
import com.starucation.core.approvals.StepUpFlow
import com.starucation.core.data.AbsenceReason
import com.starucation.core.data.NoticeKind
import com.starucation.core.data.NoticeStatus
import com.starucation.core.data.StaffNotice
import com.starucation.core.data.StaffNoticeAction
import com.starucation.core.data.StaffNotices
import com.starucation.core.data.StaffNoticesData
import com.starucation.core.model.CalendarDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val DAY = CalendarDate(2026, 12, 14)

private fun notice(id: String, kind: NoticeKind = NoticeKind.ABSENCE, grants: Boolean = true) = StaffNotice(
    id = id, kind = kind, status = NoticeStatus.OPEN, firstDay = DAY, lastDay = DAY, reason = AbsenceReason.ILLNESS,
    collectorName = null, collectorRelation = null, note = "A cold since the weekend.", acknowledged = null, cancelled = null,
    created = DAY, authorGrants = grants, studentId = "s-$id", studentName = "Ava Hughes", reportedBy = "Parent One",
    reportedByRelation = "PARENT", acknowledgedBy = null,
)

private val NOTICES = StaffNotices(DAY, DAY, CalendarDate(2026, 12, 27), listOf(notice("n1"), notice("n2", NoticeKind.PICKUP, grants = false)))

/** The office's family notices (wiring step 7b): the range asked, a 403 hiding the list, the step-up settle and the re-read. */
class StaffNoticesModelTest {
    private class Fake : StaffNoticesData {
        val answers = ArrayDeque<ApiResult<StaffNotices>>()
        val ranges = mutableListOf<Pair<CalendarDate, CalendarDate>>()
        var onRead: suspend (Int) -> Unit = {}
        val acts = mutableListOf<Triple<NoticeKind, String, StaffNoticeAction>>()
        val actAnswers = ArrayDeque<ApiResult<Unit>>()
        var onAct: () -> Unit = {}

        override suspend fun staffNotices(from: CalendarDate, to: CalendarDate): ApiResult<StaffNotices> {
            ranges += from to to
            onRead(ranges.size)
            return answers.removeFirstOrNull() ?: ApiResult.Ok(NOTICES)
        }

        override suspend fun actOnStaffNotice(kind: NoticeKind, id: String, action: StaffNoticeAction): ApiResult<Unit> {
            acts += Triple(kind, id, action)
            onAct()
            return actAnswers.removeFirst()
        }
    }

    private class Confirm {
        val codes = mutableListOf<String>()
        var answer: StepUpAnswer = StepUpAnswer.Confirmed(byRecoveryCode = false, until = "2026-12-14T10:05:00Z")
        suspend fun call(code: String): StepUpAnswer { codes += code; return answer }
    }

    private fun model(source: StaffNoticesData, errors: MutableList<ApiError> = mutableListOf(), confirm: Confirm = Confirm()) =
        StaffNoticesModel(source, { confirm.call(it) }, CoroutineScope(Dispatchers.Unconfined), now = { 7L }) { errors += it }

    private suspend fun ready(fake: Fake, id: String = "n1", errors: MutableList<ApiError> = mutableListOf(), confirm: Confirm = Confirm()) =
        model(fake, errors, confirm).also { it.refresh(DAY); it.open(id) }

    @Test
    fun `the list asks for today and the next 13 days`() = runBlocking {
        val fake = Fake()
        val m = model(fake)
        assertEquals(Load.Loading, m.state.value.list)
        m.refresh(DAY)
        assertEquals(listOf(DAY to CalendarDate(2026, 12, 27)), fake.ranges)
        assertEquals(Load.Ready(NOTICES, 7L), m.state.value.list)
        m.open("n2")
        assertEquals("n2", m.opened()?.id)
    }

    @Test
    fun `a 403 hides the section without a word and is not asked again`() = runBlocking {
        val fake = Fake()
        val errors = mutableListOf<ApiError>()
        val m = ready(fake, errors = errors)
        fake.answers += ApiResult.Failed(ApiError.Forbidden(null))
        m.refresh(DAY)
        assertTrue(m.state.value.hidden)
        assertNull(m.state.value.openId)
        assertTrue(errors.isEmpty())
        m.refresh(DAY)
        assertEquals(2, fake.ranges.size)
    }

    @Test
    fun `offline keeps the list, and a 404 or a throw with nothing shown is a problem`() = runBlocking {
        val fake = Fake()
        val errors = mutableListOf<ApiError>()
        val m = model(fake, errors).also { it.refresh(DAY) }
        fake.answers += ApiResult.Failed(ApiError.TooManyRequests(20))
        m.refresh(DAY)
        assertEquals(Load.Ready(NOTICES, 7L, problem = ApiError.TooManyRequests(20)), m.state.value.list)
        val missing = model(Fake().apply { answers += ApiResult.Failed(ApiError.NotFound) }, errors).also { it.refresh(DAY) }
        assertEquals(Load.Failed(ApiError.NotFound), missing.state.value.list)
        assertFalse(missing.state.value.hidden)
        val throwing = model(object : StaffNoticesData by Fake() {
            override suspend fun staffNotices(from: CalendarDate, to: CalendarDate): ApiResult<StaffNotices> = error("boom")
        }, errors).also { it.refresh(DAY) }
        assertEquals(Load.Failed(ApiError.Unexpected), throwing.state.value.list)
        assertEquals(listOf(ApiError.TooManyRequests(20), ApiError.NotFound, ApiError.Unexpected), errors)
    }

    @Test
    fun `only the latest of two overlapping reads is shown`() = runBlocking {
        val fake = Fake()
        val m = model(fake)
        val later = NOTICES.copy(notices = listOf(notice("n3")))
        fake.onRead = { n -> if (n == 1) { fake.answers += ApiResult.Ok(later); m.refresh(DAY) } }
        m.refresh(DAY)
        assertEquals(Load.Ready(later, 7L), m.state.value.list)
    }

    @Test
    fun `the office may only cancel a notice its author no longer holds`() = runBlocking {
        val m = ready(Fake(), id = "n2")
        val opened = m.opened()!!
        assertEquals(listOf(StaffNoticeAction.CANCEL), StaffGates.noticeActions(opened, canWrite = true))
        assertEquals(emptyList<StaffNoticeAction>(), StaffGates.noticeActions(opened, canWrite = false))
        assertEquals(listOf(StaffNoticeAction.ACKNOWLEDGE, StaffNoticeAction.CANCEL), StaffGates.noticeActions(notice("n1"), canWrite = true))
    }

    @Test
    fun `an acknowledgement asks for a code, is sent once more, and the list is read again`() = runBlocking {
        val fake = Fake()
        val confirm = Confirm()
        val errors = mutableListOf<ApiError>()
        val m = ready(fake, errors = errors, confirm = confirm)
        fake.actAnswers += ApiResult.Failed(ApiError.StepUpRequired)
        fake.actAnswers += ApiResult.Ok(Unit)
        m.act(StaffNoticeAction.ACKNOWLEDGE, DAY)
        assertEquals(StepUpFlow.State.StepUp(), m.state.value.act)
        assertEquals(StaffNoticeAction.ACKNOWLEDGE, m.state.value.acted)
        assertFalse(m.state.value.sending)
        m.confirmStepUp(" 123456 ", DAY)
        assertEquals(listOf("123456"), confirm.codes)
        assertEquals(List(2) { Triple(NoticeKind.ABSENCE, "n1", StaffNoticeAction.ACKNOWLEDGE) }, fake.acts)
        assertEquals(StepUpFlow.State.Done(Unit), m.state.value.act)
        assertFalse(m.state.value.sending)
        assertEquals(List(2) { DAY to CalendarDate(2026, 12, 27) }, fake.ranges)
        assertTrue(errors.isEmpty())
        m.act(StaffNoticeAction.CANCEL, DAY)
        assertEquals(2, fake.acts.size)
    }

    @Test
    fun `a conflict, a missing notice or an uncertain failure reads the list again, not yours does not`() = runBlocking {
        val cases = listOf(
            ApiError.Conflict(null) to (StepUpFlow.Problem.Changed to 2),
            ApiError.NotFound to (StepUpFlow.Problem.Gone to 2),
            ApiError.ServiceUnreachable to (StepUpFlow.Problem.Error(ApiError.ServiceUnreachable) to 2),
            ApiError.Forbidden(null) to (StepUpFlow.Problem.NotYours to 1),
            ApiError.TooManyRequests(9) to (StepUpFlow.Problem.TooMany(9) to 1),
        )
        cases.forEach { (error, expected) ->
            val fake = Fake()
            val errors = mutableListOf<ApiError>()
            val m = ready(fake, errors = errors)
            fake.actAnswers += ApiResult.Failed(error)
            m.act(StaffNoticeAction.CANCEL, DAY)
            assertEquals("$error", StepUpFlow.State.Refused(expected.first), m.state.value.act)
            assertEquals("$error", expected.second, fake.ranges.size)
            assertFalse("$error", m.state.value.sending)
            val passedOn = (expected.first as? StepUpFlow.Problem.Error)?.let { listOf(it.error) } ?: emptyList()
            assertEquals("$error", passedOn, errors)
        }
    }

    @Test
    fun `an answer for a page that was left is dropped but the list is still read again`() = runBlocking {
        val fake = Fake()
        val m = ready(fake)
        fake.actAnswers += ApiResult.Ok(Unit)
        fake.onAct = { m.close() }
        m.act(StaffNoticeAction.ACKNOWLEDGE, DAY)
        val s = m.state.value
        assertNull(s.openId)
        assertEquals(StepUpFlow.State.Idle, s.act)
        assertFalse(s.sending)
        assertEquals(2, fake.ranges.size)
    }

    @Test
    fun `nothing is sent for a notice that is not in the list, and cancel drops a held action`() = runBlocking {
        val fake = Fake()
        val confirm = Confirm()
        val m = ready(fake, id = "n9", confirm = confirm)
        m.act(StaffNoticeAction.ACKNOWLEDGE, DAY)
        assertTrue(fake.acts.isEmpty())
        m.open("n1")
        fake.actAnswers += ApiResult.Failed(ApiError.StepUpRequired)
        m.act(StaffNoticeAction.CANCEL, DAY)
        m.cancelStepUp()
        assertEquals(StepUpFlow.State.Idle, m.state.value.act)
        assertNull(m.state.value.acted)
        m.confirmStepUp("123456", DAY)
        assertTrue(confirm.codes.isEmpty())
        assertEquals(1, fake.acts.size)
    }

    @Test
    fun `state text holds no pupil, family or note`() = runBlocking {
        val m = ready(Fake())
        val text = "${m.state.value} ${m.opened()} ${(m.state.value.list as Load.Ready).value}"
        listOf("Ava Hughes", "Parent One", "A cold since the weekend.").forEach { assertFalse(it, it in text) }
    }
}
