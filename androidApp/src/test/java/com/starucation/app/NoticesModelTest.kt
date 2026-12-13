package com.starucation.app

import com.starucation.app.ui.screens.Load
import com.starucation.app.ui.screens.NoticesModel
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.AbsenceReason
import com.starucation.core.data.FamilyNotice
import com.starucation.core.data.FamilyNotices
import com.starucation.core.data.NoticeKind
import com.starucation.core.data.NoticeStatus
import com.starucation.core.data.NoticesData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    }

    private class Throwing : NoticesData {
        override suspend fun familyNotices(): ApiResult<FamilyNotices> = error("boom")
        override suspend fun cancelNotice(id: String, kind: NoticeKind): ApiResult<FamilyNotice> = error("boom")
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
}
