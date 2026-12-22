package com.starucation.app

import com.starucation.app.ui.screens.InboxModel
import com.starucation.app.ui.screens.Load
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.InboxData
import com.starucation.core.data.MailDirectory
import com.starucation.core.data.MailFolder
import com.starucation.core.data.MailItem
import com.starucation.core.data.MailPage
import com.starucation.core.data.MailPerson
import com.starucation.core.data.MailRules
import com.starucation.core.data.MailSent
import com.starucation.core.data.NewMail
import com.starucation.core.expenses.ReceiptFile
import com.starucation.core.expenses.ReceiptLimits
import com.starucation.core.expenses.ReceiptType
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

/** The inbox screen's state: folders, pages, replies, a refusal, offline and a throw. Nothing of a message reaches log text. */
class InboxModelTest {
    /** Two pages of the inbox (30 messages, 25 a page); the other folders are empty. */
    private class Fake : InboxData {
        val asked = mutableListOf<Pair<MailFolder, Int>>()
        var fail: ApiError? = null
        val replies = mutableListOf<Pair<String, String>>()
        val files = mutableListOf<List<ReceiptFile>>()
        var replyAnswer: ApiResult<MailSent> = ApiResult.Ok(MailSent("m9", 1, flagged = false, heldFromGuardian = false, notice = null))
        override suspend fun reply(item: MailItem, body: String, files: List<ReceiptFile>): ApiResult<MailSent> {
            replies += item.id to body
            this.files += files
            return replyAnswer
        }

        override suspend fun inbox(folder: MailFolder, page: Int): ApiResult<MailPage> {
            asked += folder to page
            fail?.let { return ApiResult.Failed(it) }
            if (folder != MailFolder.INBOX) return ApiResult.Ok(MailPage(emptyList(), 0, 0, page, 25))
            val ids = if (page == 1) (1..25) else (26..30)
            return ApiResult.Ok(MailPage(ids.map { mail("r$it") }, 30, 3, page, 25))
        }

        override suspend fun recipients(): ApiResult<MailDirectory> = ApiResult.Failed(ApiError.NotFound)

        override suspend fun send(mail: NewMail, files: List<ReceiptFile>): ApiResult<MailSent> = ApiResult.Failed(ApiError.NotFound)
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
            override suspend fun reply(item: MailItem, body: String, files: List<ReceiptFile>): ApiResult<MailSent> = error("boom")
            override suspend fun recipients(): ApiResult<MailDirectory> = error("boom")
            override suspend fun send(mail: NewMail, files: List<ReceiptFile>): ApiResult<MailSent> = error("boom")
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

    // ---- reply (3d-4b) ------------------------------------------------------------------------

    private suspend fun ready(fake: Fake = Fake(), errors: MutableList<ApiError> = mutableListOf()) =
        model(fake, errors).also { it.refresh() }

    private fun first(m: InboxModel) = (m.state.value.list as Load.Ready).value.items.first()

    @Test
    fun aReplyIsSentOnceAndTheListIsReadAgain() = runBlocking {
        val fake = Fake()
        val m = ready(fake)
        m.startReply(first(m))
        m.editReply("  We will be there.  ")
        m.sendReply()
        assertEquals(listOf("r1" to "  We will be there.  "), fake.replies)
        val s = m.state.value
        assertNull(s.reply)
        assertFalse(s.sending)
        assertEquals("m9", s.sent?.id)
        assertEquals(MailFolder.INBOX to 1, fake.asked.last())
        m.sendReply()
        assertEquals(1, fake.replies.size)
    }

    @Test
    fun anEmptyReplyIsNotSent() = runBlocking {
        val fake = Fake()
        val m = ready(fake)
        m.startReply(first(m))
        m.editReply("   ")
        m.sendReply()
        assertTrue(fake.replies.isEmpty())
        assertTrue(m.state.value.reply!!.empty)
    }

    @Test
    fun aFlaggedAnswerKeepsTheSchoolsNotice() = runBlocking {
        val notice = "The school's safeguarding lead will read this first.\n"
        val fake = Fake().apply { replyAnswer = ApiResult.Ok(MailSent("m9", 1, flagged = true, heldFromGuardian = true, notice = notice)) }
        val m = ready(fake)
        m.startReply(first(m))
        m.editReply("Hello")
        m.sendReply()
        assertEquals(notice, m.state.value.sent?.notice)
        assertTrue(m.state.value.sent!!.flagged)
    }

    @Test
    fun aRefusedReplyKeepsTheTextAndGoesToTheShell() = runBlocking {
        val errors = mutableListOf<ApiError>()
        val fake = Fake().apply { replyAnswer = ApiResult.Failed(ApiError.Invalid(null)) }
        val m = ready(fake, errors)
        m.startReply(first(m))
        m.editReply("Hello")
        m.sendReply()
        val s = m.state.value
        assertEquals("Hello", s.reply?.text)
        assertEquals(ApiError.Invalid(null), s.sendProblem)
        assertNull(s.sent)
        assertEquals(listOf<ApiError>(ApiError.Invalid(null)), errors)
        m.discardReply()
        assertNull(m.state.value.reply)
    }

    @Test
    fun replyIsOfferedOnlyInTheInboxOnlyOnceAndSurvivesAFolderVisit() = runBlocking {
        val fake = Fake()
        val m = ready(fake)
        val a = first(m)
        m.startReply(a.copy(isSystem = true))
        assertNull(m.state.value.reply)
        m.startReply(a)
        m.startReply(a.copy(id = "other"))
        assertEquals("r1", m.state.value.reply?.to?.id)
        m.editReply("Draft")
        m.open(MailFolder.SENT)
        m.open(MailFolder.INBOX)
        assertEquals("Draft", m.state.value.reply?.text)
        m.discardReply()
        m.open(MailFolder.SENT)
        m.startReply(a)
        assertNull(m.state.value.reply)
    }

    @Test
    fun aThrowingReplyIsAProblemNotACrash() = runBlocking {
        val fake = object : InboxData by Fake() {
            override suspend fun reply(item: MailItem, body: String, files: List<ReceiptFile>): ApiResult<MailSent> = error("boom")
        }
        val m = model(fake, mutableListOf()).also { it.refresh() }
        m.startReply(first(m))
        m.editReply("Hello")
        m.sendReply()
        assertEquals(ApiError.Unexpected, m.state.value.sendProblem)
        assertFalse(m.state.value.sending)
    }

    @Test
    fun aSuccessWhoseAnswerCannotBeReadEndsTheDraft() = runBlocking {
        val fake = Fake().apply { replyAnswer = ApiResult.Ok(MailSent.UNREADABLE) }
        val m = ready(fake)
        m.startReply(first(m))
        m.editReply("Hello")
        m.sendReply()
        assertNull(m.state.value.reply)
        assertFalse(m.state.value.sent!!.readable)
        m.sendReply()
        assertEquals(1, fake.replies.size)
    }

    @Test
    fun anOfflineSendKeepsTheDraftAndSaysItMayHaveGone() = runBlocking {
        val fake = Fake().apply { replyAnswer = ApiResult.Failed(ApiError.Offline) }
        val m = ready(fake)
        m.startReply(first(m))
        m.editReply("Hello")
        m.sendReply()
        assertEquals(1, fake.replies.size)
        assertEquals("Hello", m.state.value.reply?.text)
        assertEquals(ApiError.Offline, m.state.value.sendProblem)
        assertNull(m.state.value.sent)
    }

    @Test
    fun anOverlongReplyIsKeptWholeAndNotSent() = runBlocking {
        val fake = Fake()
        val m = ready(fake)
        m.startReply(first(m))
        val long = "a".repeat(MailRules.MAX_BODY + 1)
        m.editReply(long)
        assertEquals(long, m.state.value.reply?.text)
        assertTrue(m.state.value.reply!!.tooLong)
        assertFalse(m.state.value.reply!!.empty)
        m.sendReply()
        assertTrue(fake.replies.isEmpty())
        m.editReply("a".repeat(MailRules.MAX_BODY))
        assertFalse(m.state.value.reply!!.tooLong)
    }

    @Test
    fun theSchoolsNoticeOutlivesAFailedReadAndAFolderVisit() = runBlocking {
        val notice = "Read first."
        val fake = Fake().apply { replyAnswer = ApiResult.Ok(MailSent("m9", 1, flagged = true, heldFromGuardian = true, notice = notice)) }
        val m = ready(fake)
        m.startReply(first(m))
        m.editReply("Hello")
        fake.fail = ApiError.Server(503)
        m.sendReply()
        // A 503 is a passing failure: the list stays, marked (STATE-7).
        assertEquals(ApiError.Server(503), (m.state.value.list as Load.Ready).problem)
        assertEquals(notice, m.state.value.sent?.notice)
        m.open(MailFolder.SENT)
        assertEquals(notice, m.state.value.sent?.notice)
    }

    @Test
    fun aDraftWhoseMessageLeftTheFirstPageCanStillBeSentOrDiscarded() = runBlocking {
        val fake = Fake()
        val m = ready(fake)
        m.more()
        val late = (m.state.value.list as Load.Ready).value.items.last()
        m.startReply(late)
        m.editReply("Draft")
        m.open(MailFolder.SENT)
        m.open(MailFolder.INBOX)
        assertFalse((m.state.value.list as Load.Ready).value.items.any { it.id == late.id })
        assertEquals(late.id, m.state.value.reply?.to?.id)
        m.sendReply()
        assertEquals(listOf(late.id to "Draft"), fake.replies)
        assertNull(m.state.value.reply)
        m.startReply(first(m))
        m.discardReply()
        assertNull(m.state.value.reply)
        m.startReply(first(m))
        assertEquals("r1", m.state.value.reply?.to?.id)
    }

    @Test
    fun replyStateTextHoldsNoContent() = runBlocking {
        val fake = Fake().apply {
            replyAnswer = ApiResult.Ok(MailSent("m9", 1, flagged = true, heldFromGuardian = false, notice = "Safeguarding notice text"))
        }
        val m = ready(fake)
        m.startReply(first(m))
        m.editReply("Private reply words")
        val drafting = m.state.value.toString()
        m.sendReply()
        val text = drafting + m.state.value.toString()
        listOf("Private reply words", "Safeguarding notice text", "Trip letter", "Teacher One").forEach { assertFalse(it, it in text) }
    }

    private val pdf = ReceiptFile("%PDF-1.4 made up".encodeToByteArray(), ReceiptType.PDF)

    @Test
    fun attachmentsGoWithTheReplyAndEndWithIt() = runBlocking {
        val fake = Fake()
        val m = ready(fake)
        m.attach(listOf(pdf))
        assertNull("no draft, nothing held", m.state.value.reply)
        m.startReply(first(m))
        m.editReply("Here is the form.")
        m.attach(listOf(pdf, pdf))
        assertEquals(2, m.state.value.reply?.files?.size)
        assertTrue("the count only", m.state.value.reply.toString().contains("files=2"))
        m.sendReply()
        assertEquals(listOf(listOf(pdf, pdf)), fake.files)
        assertNull(m.state.value.reply)
        assertEquals(ReceiptLimits.INBOX, m.attachmentLimits)
    }

    @Test
    fun aRefusedReplyKeepsItsAttachmentsAndDiscardDropsThem() = runBlocking {
        val fake = Fake()
        fake.replyAnswer = ApiResult.Failed(ApiError.Invalid(null))
        val m = ready(fake)
        m.startReply(first(m))
        m.editReply("Here is the form.")
        m.attach(listOf(pdf))
        m.sendReply()
        assertEquals(1, m.state.value.reply?.files?.size)
        assertEquals(ApiError.Invalid(null), m.state.value.sendProblem)
        m.attach(emptyList())
        assertNull("a change clears the refusal", m.state.value.sendProblem)
        m.discardReply()
        assertNull(m.state.value.reply)
    }

    @Test
    fun sendWaitsWhileAFileIsBeingRead() = runBlocking {
        val fake = Fake()
        val m = ready(fake)
        m.startReply(first(m))
        m.editReply("Here is the form.")
        m.readingFile(true)
        m.sendReply()
        assertTrue("nothing sent while the file is read", fake.replies.isEmpty())
        m.attach(listOf(pdf))
        m.readingFile(false)
        m.sendReply()
        assertEquals(listOf(listOf(pdf)), fake.files)
    }
}
