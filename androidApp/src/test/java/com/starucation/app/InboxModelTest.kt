package com.starucation.app

import com.starucation.app.ui.screens.InboxModel
import com.starucation.app.ui.screens.Load
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.InboxData
import com.starucation.core.data.MailFolder
import com.starucation.core.data.MailItem
import com.starucation.core.data.MailPage
import com.starucation.core.data.MailPerson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun mail(id: String) = MailItem(
    id = id, mailId = "m-$id", subject = "Trip letter $id", preview = "Please read", sender = MailPerson("u1", "Teacher One", "TEACHER"),
    recipients = emptyList(), recipientCount = 1, recipientsWithheld = true, createdAt = "2026-12-10T09:00:00Z", readAt = null,
    starred = false, archived = false, replyCount = 0, isSystem = false, parentId = null,
)

/** The inbox screen's state: folders, pages, a refusal, offline and a throw. Nothing of a message reaches log text. */
class InboxModelTest {
    /** Two pages of the inbox (30 messages, 25 a page); the other folders are empty. */
    private class Fake : InboxData {
        val asked = mutableListOf<Pair<MailFolder, Int>>()
        var fail: ApiError? = null
        override suspend fun inbox(folder: MailFolder, page: Int): ApiResult<MailPage> {
            asked += folder to page
            fail?.let { return ApiResult.Failed(it) }
            if (folder != MailFolder.INBOX) return ApiResult.Ok(MailPage(emptyList(), 0, 0, page, 25))
            val ids = if (page == 1) (1..25) else (26..30)
            return ApiResult.Ok(MailPage(ids.map { mail("r$it") }, 30, 3, page, 25))
        }
    }

    private fun model(source: InboxData, errors: MutableList<ApiError>) =
        InboxModel(source, CoroutineScope(Dispatchers.Unconfined), now = { 0L }) { errors += it }

    @Test
    fun pagesJoinUntilTheEnd() = runBlocking {
        val fake = Fake()
        val m = model(fake, mutableListOf())
        m.refresh()
        assertTrue((m.state.value.list as Load.Ready).value.more)
        m.more()
        val list = (m.state.value.list as Load.Ready).value
        assertEquals(30, list.items.size)
        assertFalse(list.more)
        m.more()
        assertEquals(listOf(MailFolder.INBOX to 1, MailFolder.INBOX to 2), fake.asked)
    }

    @Test
    fun anotherFolderStartsAgainAtPageOne() = runBlocking {
        val fake = Fake()
        val m = model(fake, mutableListOf())
        m.refresh()
        m.more()
        m.open(MailFolder.SENT)
        assertEquals(MailFolder.SENT to 1, fake.asked.last())
        assertTrue((m.state.value.list as Load.Ready).value.items.isEmpty())
    }

    @Test
    fun aRefusalShowsAndGoesToTheShell() = runBlocking {
        val fake = Fake().apply { fail = ApiError.NotOpenToApp }
        val errors = mutableListOf<ApiError>()
        val m = model(fake, errors)
        m.refresh()
        assertEquals(Load.Failed(ApiError.NotOpenToApp), m.state.value.list)
        assertEquals(listOf<ApiError>(ApiError.NotOpenToApp), errors)
    }

    @Test
    fun offlineKeepsWhatIsShownAndAFailedPageKeepsTheList() = runBlocking {
        val fake = Fake()
        val m = model(fake, mutableListOf())
        m.refresh()
        fake.fail = ApiError.Offline
        m.refresh()
        assertEquals(25, (m.state.value.list as Load.Ready).value.items.size)
        m.more()
        assertEquals(ApiError.Offline, m.state.value.moreProblem)
        assertFalse(m.state.value.loadingMore)
        assertEquals(25, (m.state.value.list as Load.Ready).value.items.size)
    }

    @Test
    fun aThrowIsAProblemNotACrash() = runBlocking {
        val m = model(object : InboxData {
            override suspend fun inbox(folder: MailFolder, page: Int): ApiResult<MailPage> = error("boom")
        }, mutableListOf())
        m.refresh()
        assertEquals(Load.Failed(ApiError.Unexpected), m.state.value.list)
        assertNull(m.state.value.moreProblem)
    }

    @Test
    fun stateTextHoldsNoContent() = runBlocking {
        val m = model(Fake(), mutableListOf())
        m.refresh()
        val text = "${m.state.value} ${(m.state.value.list as Load.Ready).value}"
        listOf("Trip letter", "Please read", "Teacher One").forEach { assertFalse(it, it in text) }
    }
}
