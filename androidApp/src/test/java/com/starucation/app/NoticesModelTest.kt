package com.starucation.app

import com.starucation.app.ui.screens.DraftProblem
import com.starucation.app.ui.screens.Load
import com.starucation.app.ui.screens.NoticesModel
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.AbsenceReason
import com.starucation.core.data.CollectorRelation
import com.starucation.core.data.FamilyNotice
import com.starucation.core.data.FamilyNotices
import com.starucation.core.data.NewNotice
import com.starucation.core.data.NoticeKind
import com.starucation.core.data.NoticeProblem
import com.starucation.core.data.NoticeStatus
import com.starucation.core.data.NoticesData
import com.starucation.core.model.CalendarDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The notices part of the shell: a cancel takes two taps and is sent once, a refusal re-reads the list, sign-in
 * refusals reach the shell, and a throw never crashes.
 */
class NoticesModelTest {
    private fun notice(id: String, cancellable: Boolean = true, status: NoticeStatus = NoticeStatus.OPEN) = FamilyNotice(
        id = id, kind = NoticeKind.ABSENCE, studentId = "s1", status = status, firstDay = "2027-01-12", lastDay = "2027-01-12",
        reason = AbsenceReason.APPOINTMENT, collectorName = null, collectorRelation = null, note = null, acknowledgedAt = null,
        createdAt = "2027-01-10T09:00:00Z", cancellable = cancellable,
    )

    private class Fake(var list: List<FamilyNotice>) : NoticesData {
        val cancels = mutableListOf<Pair<String, NoticeKind>>()
        var answer: ApiResult<FamilyNotice>? = null
        var reads = 0
        var offline = false
        override suspend fun familyNotices(): ApiResult<FamilyNotices> {
            reads++
            return if (offline) ApiResult.Failed(ApiError.Offline) else ApiResult.Ok(FamilyNotices("2027-01-10", list))
        }
        override suspend fun cancelNotice(id: String, kind: NoticeKind): ApiResult<FamilyNotice> {
            cancels += id to kind
            return answer ?: ApiResult.Ok(list.first { it.id == id }.copy(status = NoticeStatus.CANCELLED, cancellable = false))
        }
        val sends = mutableListOf<NewNotice>()
        var sendAnswer: ApiResult<FamilyNotice>? = null
        override suspend fun sendNotice(notice: NewNotice): ApiResult<FamilyNotice> {
            sends += notice
            return sendAnswer ?: ApiResult.Ok(
                FamilyNotice(
                    id = "new-${sends.size}", kind = NoticeKind.ABSENCE, studentId = notice.studentId, status = NoticeStatus.OPEN,
                    firstDay = "2027-01-11", lastDay = "2027-01-11", reason = AbsenceReason.ILLNESS, collectorName = null,
                    collectorRelation = null, note = notice.note, acknowledgedAt = null, createdAt = "2027-01-10T09:00:00Z", cancellable = true,
                ),
            )
        }
    }

    private class Throwing : NoticesData {
        override suspend fun familyNotices(): ApiResult<FamilyNotices> = error("boom")
        override suspend fun cancelNotice(id: String, kind: NoticeKind): ApiResult<FamilyNotice> = error("boom")
        override suspend fun sendNotice(notice: NewNotice): ApiResult<FamilyNotice> = error("boom")
    }

    private fun model(source: NoticesData, errors: MutableList<ApiError> = mutableListOf()) =
        NoticesModel(source, CoroutineScope(Dispatchers.Unconfined), now = { 0L }) { errors += it }

    private fun NoticesModel.notices() = (state.value.list as Load.Ready).value.notices

    @Test
    fun askThenCancelSendsOnceAndReplacesTheNotice() = runBlocking {
        val fake = Fake(listOf(notice("n1"), notice("n2")))
        val m = model(fake)
        m.refresh()
        m.ask("n1")
        assertEquals("n1", m.state.value.asking)
        assertTrue("the first tap sends nothing", fake.cancels.isEmpty())
        m.cancel("n1")
        m.cancel("n1")
        assertEquals(listOf("n1" to NoticeKind.ABSENCE), fake.cancels)
        assertEquals(NoticeStatus.CANCELLED, m.notices().first { it.id == "n1" }.status)
        assertEquals(NoticeStatus.OPEN, m.notices().first { it.id == "n2" }.status)
        assertNull(m.state.value.asking)
        assertNull(m.state.value.cancelling)
    }

    @Test
    fun nothingIsSentWithoutTheFirstTapOrAfterKeep() = runBlocking {
        val fake = Fake(listOf(notice("n1")))
        val m = model(fake)
        m.refresh()
        m.cancel("n1")
        m.ask("n1")
        m.keep()
        assertNull(m.state.value.asking)
        m.cancel("n1")
        assertTrue(fake.cancels.isEmpty())
    }

    @Test
    fun aNoticeThatCannotBeCancelledIsNeverAsked() = runBlocking {
        val fake = Fake(listOf(notice("n1", cancellable = false, status = NoticeStatus.ACKNOWLEDGED)))
        val m = model(fake)
        m.refresh()
        m.ask("n1")
        m.cancel("n1")
        assertNull(m.state.value.asking)
        assertTrue(fake.cancels.isEmpty())
    }

    @Test
    fun aConflictShowsTheProblemAndReadsTheListAgain() = runBlocking {
        val fake = Fake(listOf(notice("n1")))
        val errors = mutableListOf<ApiError>()
        val m = model(fake, errors)
        m.refresh()
        fake.answer = ApiResult.Failed(ApiError.Conflict("not_cancellable"))
        fake.list = listOf(notice("n1", cancellable = false, status = NoticeStatus.ACKNOWLEDGED))
        m.ask("n1")
        m.cancel("n1")
        assertEquals(2, fake.reads)
        assertEquals("n1" to ApiError.Conflict("not_cancellable"), m.state.value.problem)
        assertEquals(NoticeStatus.ACKNOWLEDGED, m.notices().single().status)
        assertEquals(listOf<ApiError>(ApiError.Conflict("not_cancellable")), errors)
    }

    @Test
    fun signInAgainReachesTheShellAndIsNotReadAgain() = runBlocking {
        val fake = Fake(listOf(notice("n1")))
        val errors = mutableListOf<ApiError>()
        val m = model(fake, errors)
        m.refresh()
        fake.answer = ApiResult.Failed(ApiError.SignInAgain)
        m.ask("n1")
        m.cancel("n1")
        assertEquals(listOf<ApiError>(ApiError.SignInAgain), errors)
        assertEquals(1, fake.reads)
    }

    @Test
    fun offlineKeepsTheListAlreadyShown() = runBlocking {
        val fake = Fake(listOf(notice("n1")))
        val m = model(fake)
        m.refresh()
        fake.offline = true
        m.refresh()
        assertEquals(1, m.notices().size)
        val fresh = model(fake)
        fresh.refresh()
        assertEquals(Load.Failed(ApiError.Offline), fresh.state.value.list)
    }

    @Test
    fun aThrowShowsAsAProblemNeverACrash() = runBlocking {
        val m = model(Throwing())
        m.refresh()
        assertEquals(Load.Failed(ApiError.Unexpected), m.state.value.list)
    }

    @Test
    fun theStateNeverPrintsNamesOrNotes() = runBlocking {
        val withName = notice("n1").copy(kind = NoticeKind.PICKUP, collectorName = "Child One's grandparent", note = "Gate B")
        val m = model(Fake(listOf(withName)))
        m.refresh()
        val text = m.state.value.toString() + m.notices().toString()
        assertFalse(text.contains("grandparent"))
        assertFalse(text.contains("Gate B"))
    }

    private val tomorrow = CalendarDate(2027, 1, 11)

    @Test
    fun anAbsenceIsSentOnceAndJoinsTheList() = runBlocking {
        val fake = Fake(listOf(notice("n1")))
        val m = model(fake)
        m.refresh()
        m.write("s1", NoticeKind.ABSENCE)
        m.edit { it.copy(firstDay = tomorrow, reason = AbsenceReason.ILLNESS, note = "  Fever  ") }
        m.send()
        m.send()
        assertEquals(listOf<NewNotice>(NewNotice.Absence("s1", "2027-01-11", "2027-01-11", AbsenceReason.ILLNESS, "Fever")), fake.sends)
        assertEquals(listOf("n1", "new-1"), m.notices().map { it.id })
        assertNull("the draft goes once sent", m.state.value.draft)
        assertEquals("s1", m.state.value.sentFor)
        assertFalse(m.state.value.sending)
    }

    @Test
    fun aPickupSendsTheTrimmedNameAndLeavesOutAnEmptyNote() = runBlocking {
        val fake = Fake(emptyList())
        val m = model(fake)
        m.refresh()
        m.write("s1", NoticeKind.PICKUP)
        m.edit { it.copy(firstDay = tomorrow, collectorName = "  Child One's aunt ", relation = CollectorRelation.RELATIVE, note = "   ") }
        m.send()
        assertEquals(listOf<NewNotice>(NewNotice.Pickup("s1", "2027-01-11", "Child One's aunt", CollectorRelation.RELATIVE, null)), fake.sends)
    }

    @Test
    fun aDraftThatIsMissingSomethingIsNeverSent() = runBlocking {
        val fake = Fake(emptyList())
        val m = model(fake)
        m.refresh()
        val today = CalendarDate(2027, 1, 10)
        m.write("s1", NoticeKind.ABSENCE)
        m.send()
        assertTrue(m.state.value.tried)
        assertEquals(DraftProblem.Rule(NoticeProblem.NO_DAY), m.state.value.draft!!.problem(today))
        m.edit { it.copy(firstDay = tomorrow) }
        assertEquals(DraftProblem.NoReason, m.state.value.draft!!.problem(today))
        m.edit { it.copy(reason = AbsenceReason.FAMILY, lastDay = CalendarDate(2027, 1, 30)) }
        m.send()
        assertEquals(DraftProblem.Rule(NoticeProblem.TOO_LONG), m.state.value.draft!!.problem(today))
        m.write("s1", NoticeKind.PICKUP)
        m.edit { it.copy(firstDay = CalendarDate(2027, 1, 9), collectorName = "A", relation = CollectorRelation.CARER) }
        m.send()
        assertEquals(DraftProblem.Rule(NoticeProblem.PICKUP_PAST), m.state.value.draft!!.problem(today))
        m.edit { it.copy(firstDay = tomorrow, collectorName = " ") }
        assertEquals(DraftProblem.Rule(NoticeProblem.NO_NAME), m.state.value.draft!!.problem(today))
        m.edit { it.copy(collectorName = "A", relation = null) }
        assertEquals(DraftProblem.NoRelation, m.state.value.draft!!.problem(today))
        assertTrue("nothing reached the school", fake.sends.isEmpty())
    }

    @Test
    fun nothingCanBeWrittenBeforeTheListHasCome() = runBlocking {
        val fake = Fake(emptyList())
        val m = model(fake)
        assertNull(m.today())
        m.write("s1", NoticeKind.ABSENCE)
        m.edit { it.copy(firstDay = tomorrow, reason = AbsenceReason.ILLNESS) }
        m.send()
        assertTrue(fake.sends.isEmpty())
    }

    @Test
    fun aRefusalKeepsTheDraftAndIsNotRetried() = runBlocking {
        val fake = Fake(emptyList())
        val errors = mutableListOf<ApiError>()
        val m = model(fake, errors)
        m.refresh()
        fake.sendAnswer = ApiResult.Failed(ApiError.Conflict("overlap"))
        m.write("s1", NoticeKind.ABSENCE)
        m.edit { it.copy(firstDay = tomorrow, reason = AbsenceReason.ILLNESS, note = "kept") }
        m.send()
        assertEquals(1, fake.sends.size)
        assertEquals(ApiError.Conflict("overlap"), m.state.value.sendProblem)
        assertEquals("kept", m.state.value.draft?.note)
        assertEquals(listOf<ApiError>(ApiError.Conflict("overlap")), errors)
        m.edit { it.copy(reason = AbsenceReason.OTHER) }
        assertNull("a change clears the old refusal", m.state.value.sendProblem)
        fake.sendAnswer = ApiResult.Failed(ApiError.SignInAgain)
        m.send()
        assertEquals(ApiError.SignInAgain, errors.last())
        assertNotNull(m.state.value.draft)
        m.discard()
        assertNull(m.state.value.draft)
    }

    @Test
    fun aThrowWhileSendingShowsAsAProblem() = runBlocking {
        val fake = Fake(emptyList())
        val throwing = model(object : NoticesData by fake {
            override suspend fun sendNotice(notice: NewNotice): ApiResult<FamilyNotice> = error("boom")
        })
        throwing.refresh()
        throwing.write("s1", NoticeKind.ABSENCE)
        throwing.edit { it.copy(firstDay = tomorrow, reason = AbsenceReason.ILLNESS) }
        throwing.send()
        assertEquals(ApiError.Unexpected, throwing.state.value.sendProblem)
        assertFalse(throwing.state.value.sending)
    }

    @Test
    fun theDraftNeverPrintsNamesOrNotes() = runBlocking {
        val m = model(Fake(emptyList()))
        m.refresh()
        m.write("s1", NoticeKind.PICKUP)
        m.edit { it.copy(collectorName = "Child Two's uncle", note = "Blue car") }
        val text = m.state.value.toString() + m.state.value.draft.toString() + m.state.value.draft!!.toNew().toString()
        assertFalse(text.contains("uncle"))
        assertFalse(text.contains("Blue car"))
    }
}
