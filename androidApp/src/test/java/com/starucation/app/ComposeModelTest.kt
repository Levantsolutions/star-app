package com.starucation.app

import com.starucation.app.ui.screens.ComposeGates
import com.starucation.app.ui.screens.ComposeOffer
import com.starucation.app.ui.screens.InboxModel
import com.starucation.app.ui.screens.Load
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.InboxData
import com.starucation.core.data.MailContact
import com.starucation.core.data.MailDirectory
import com.starucation.core.data.MailFolder
import com.starucation.core.data.MailGroup
import com.starucation.core.data.MailItem
import com.starucation.core.data.MailPage
import com.starucation.core.data.MailSent
import com.starucation.core.data.NewMail
import com.starucation.core.expenses.ReceiptFile
import com.starucation.core.model.Role
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A new inbox message (D-119): who may start one, the list's answers, the checks before sending, and nothing in log text. */
class ComposeModelTest {
    private val teacher = MailContact("u1", "Teacher One", "TEACHER", "Teacher")
    private val pupil = MailContact("u2", "Child One", "STUDENT", "Student")
    private val guardians = MailGroup("class-guardians:c1", "Guardians of Class One", 24)
    private val list = MailDirectory(listOf(teacher, pupil), listOf(guardians), readOnly = false, monitored = false, staffScreened = true)

    private class Fake(var directory: ApiResult<MailDirectory>) : InboxData {
        val sent = mutableListOf<NewMail>()
        var lists = 0
        var answer: ApiResult<MailSent> = ApiResult.Ok(MailSent("m9", 1, flagged = false, heldFromGuardian = false, notice = null))
        override suspend fun inbox(folder: MailFolder, page: Int): ApiResult<MailPage> = ApiResult.Ok(MailPage(emptyList(), 0, 0, page, 25))
        override suspend fun reply(item: MailItem, body: String, files: List<ReceiptFile>): ApiResult<MailSent> = answer
        override suspend fun recipients(): ApiResult<MailDirectory> {
            lists += 1
            return directory
        }

        override suspend fun send(mail: NewMail, files: List<ReceiptFile>): ApiResult<MailSent> {
            sent += mail
            return answer
        }
    }

    private fun inbox(fake: Fake, errors: MutableList<ApiError> = mutableListOf()) =
        InboxModel(fake, CoroutineScope(Dispatchers.Unconfined), now = { 0L }) { errors += it }

    @Test
    fun onlyTheInboxRolesThatMayWriteAreOffered() {
        listOf(Role.GUARDIAN, Role.TEACHER, Role.PRINCIPAL, Role.VICE_PRINCIPAL).forEach {
            assertTrue(it.name, ComposeGates.mayCompose(it, canWrite = true))
            assertFalse(it.name, ComposeGates.mayCompose(it, canWrite = false))
        }
        listOf(Role.STUDENT, Role.STAFF, Role.BOARD, null).forEach { assertFalse("$it", ComposeGates.mayCompose(it, canWrite = true)) }
    }

    @Test
    fun theListIsReadOnOpenAndDroppedOnClose() = runBlocking {
        val fake = Fake(ApiResult.Ok(list))
        val m = inbox(fake)
        m.compose.start()
        assertEquals(list, (m.compose.state.value.directory as Load.Ready).value)
        m.compose.close()
        assertFalse(m.compose.state.value.open)
        assertEquals(Load.Loading, m.compose.state.value.directory)
        // Nothing written: nothing kept.
        assertNull(m.compose.state.value.draft)
        m.compose.start()
        assertEquals(2, fake.lists)
    }

    @Test
    fun whatWasWrittenStaysWhenThePageCloses() = runBlocking {
        val m = inbox(Fake(ApiResult.Ok(list)))
        m.compose.start()
        m.compose.toggle(teacher)
        m.compose.editSubject("Trip")
        m.compose.close()
        assertEquals(listOf(teacher), m.compose.state.value.draft?.to)
        m.compose.start()
        assertEquals("Trip", m.compose.state.value.draft?.subject)
        m.compose.discard()
        assertNull(m.compose.state.value.draft)
        assertFalse(m.compose.state.value.open)
    }

    @Test
    fun aServerWithoutTheListOffersNoNewMessage() = runBlocking {
        val errors = mutableListOf<ApiError>()
        val m = inbox(Fake(ApiResult.Failed(ApiError.NotFound)), errors)
        m.compose.start()
        assertEquals(ComposeOffer.ON_WEBSITE, m.compose.state.value.offer)
        assertFalse(m.compose.state.value.open)
        m.compose.start()
        assertFalse(m.compose.state.value.open)
        assertTrue(errors.isEmpty())
    }

    @Test
    fun aReadOnlyAccountIsOfferedNoNewMessage() = runBlocking {
        val m = inbox(Fake(ApiResult.Ok(list.copy(readOnly = true))))
        m.compose.start()
        assertEquals(ComposeOffer.READ_ONLY, m.compose.state.value.offer)
        assertFalse(m.compose.state.value.open)
    }

    @Test
    fun anotherRefusalShowsOnThePageAndCanBeTriedAgain() = runBlocking {
        val errors = mutableListOf<ApiError>()
        val fake = Fake(ApiResult.Failed(ApiError.Forbidden("forbidden")))
        val m = inbox(fake, errors)
        m.compose.start()
        assertEquals(Load.Failed(ApiError.Forbidden("forbidden")), m.compose.state.value.directory)
        assertEquals(listOf<ApiError>(ApiError.Forbidden("forbidden")), errors)
        fake.directory = ApiResult.Ok(list)
        m.compose.reload()
        assertTrue(m.compose.state.value.directory is Load.Ready)
    }

    @Test
    fun nothingIsSentUntilSomeoneASubjectAndTextAreThere() = runBlocking {
        val fake = Fake(ApiResult.Ok(list))
        val m = inbox(fake)
        m.compose.start()
        m.compose.send()
        val d = m.compose.state.value.draft!!
        assertTrue(d.noOne && d.noSubject && d.empty)
        m.compose.toggle(teacher)
        m.compose.editSubject("Trip")
        m.compose.send()
        assertTrue(m.compose.state.value.draft!!.empty)
        assertTrue(fake.sent.isEmpty())
        m.compose.editText("Hello")
        m.compose.send()
        assertEquals(NewMail(listOf(teacher), emptyList(), "Trip", "Hello"), fake.sent.single())
        assertNull(m.compose.state.value.draft)
        assertTrue(m.state.value.sentNew)
        assertNotNull(m.state.value.sent)
    }

    @Test
    fun aTapTakesSomeoneOffAgain() = runBlocking {
        val m = inbox(Fake(ApiResult.Ok(list)))
        m.compose.start()
        m.compose.toggle(guardians)
        m.compose.toggle(teacher)
        m.compose.toggle(teacher)
        assertEquals(emptyList<MailContact>(), m.compose.state.value.draft?.to)
        assertEquals(listOf(guardians), m.compose.state.value.draft?.groups)
    }

    @Test
    fun aFailedSendKeepsTheDraft() = runBlocking {
        val fake = Fake(ApiResult.Ok(list)).apply { answer = ApiResult.Failed(ApiError.Offline) }
        val m = inbox(fake)
        m.compose.start()
        m.compose.toggle(teacher)
        m.compose.editSubject("Trip")
        m.compose.editText("Hello")
        m.compose.send()
        assertEquals(ApiError.Offline, m.compose.state.value.sendProblem)
        assertEquals("Hello", m.compose.state.value.draft?.text)
        assertEquals(1, fake.sent.size)
    }

    @Test
    fun aReplyAndANewMessageAreNeverWrittenAtOnce() = runBlocking {
        val m = inbox(Fake(ApiResult.Ok(list)))
        m.compose.start()
        val item = MailItem(
            id = "r1", mailId = "m1", subject = "S", preview = "", sender = com.starucation.core.data.MailPerson("u1", "Teacher One", "TEACHER"),
            recipients = emptyList(), recipientCount = 1, recipientsWithheld = true, createdAt = "2026-12-10T09:00:00Z", readAt = null,
            starred = false, archived = false, replyCount = 0, isSystem = false, parentId = null,
        )
        m.startReply(item)
        assertNull(m.state.value.reply)
        m.compose.close()
        m.startReply(item)
        assertNotNull(m.state.value.reply)
        m.compose.start()
        assertFalse(m.compose.state.value.open)
    }

    @Test
    fun theSearchStaysOnThePhoneAndMatchesNamesLabelsAndRoles() {
        assertEquals(listOf(guardians) to listOf(teacher, pupil), ComposeGates.matching(list, " "))
        assertEquals(emptyList<MailGroup>() to listOf(teacher), ComposeGates.matching(list, "teach"))
        assertEquals(emptyList<MailGroup>() to listOf(pupil), ComposeGates.matching(list, "STUDENT"))
        assertEquals(listOf(guardians) to emptyList<MailContact>(), ComposeGates.matching(list, "class one"))
    }

    @Test
    fun logTextHoldsNoNameSubjectOrText() = runBlocking {
        val m = inbox(Fake(ApiResult.Ok(list)))
        m.compose.start()
        m.compose.toggle(teacher)
        m.compose.toggle(guardians)
        m.compose.editSubject("Trip letter")
        m.compose.editText("Please read")
        val text = m.compose.state.value.toString()
        listOf("Teacher One", "Guardians of Class One", "Trip letter", "Please read").forEach { assertFalse(it, it in text) }
    }

    @Test
    fun startingANewMessageClearsTheLastSentNote() = runBlocking {
        val m = inbox(Fake(ApiResult.Ok(list)))
        m.compose.start()
        m.compose.toggle(teacher)
        m.compose.editSubject("Trip")
        m.compose.editText("Hello")
        m.compose.send()
        assertTrue(m.state.value.sentNew)
        assertNotNull(m.state.value.sent)
        m.compose.start()
        assertNull(m.state.value.sent)
        assertFalse(m.state.value.sentNew)
    }

    @Test
    fun anAddressTheContractWouldRefuseIsSaidAndNotSent() = runBlocking {
        val fake = Fake(ApiResult.Ok(list))
        val m = inbox(fake)
        m.compose.start()
        m.compose.toggle(MailGroup("x".repeat(81), "Too long", 3))
        m.compose.editSubject("Trip")
        m.compose.editText("Hello")
        m.compose.send()
        val d = m.compose.state.value.draft!!
        assertTrue(d.unusable)
        assertFalse(d.noOne)
        assertTrue(fake.sent.isEmpty())
    }
}
