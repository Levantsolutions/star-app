package com.starucation.core.api

import com.starucation.core.FakeTransport
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.data.MailContact
import com.starucation.core.data.MailDirectory
import com.starucation.core.data.MailGroup
import com.starucation.core.data.MailRules
import com.starucation.core.data.NewMail
import com.starucation.core.data.PlatformSource
import com.starucation.core.expenses.ReceiptFile
import com.starucation.core.expenses.ReceiptType
import com.starucation.core.host.ApiHost
import com.starucation.core.model.CalendarDate
import com.starucation.core.net.HttpMethod
import com.starucation.core.ok
import com.starucation.core.runSuspend
import com.starucation.core.status
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D-119 (NATIVE-INBOX-RECIPIENTS-1): whom a new message may go to, the new message itself, their errors and gating. */
class InboxRecipientsTest {
    private fun api(t: FakeTransport) = MobileApi(t, ApiHost.production, "0.1.0", delay = {})
    private fun inbox(t: FakeTransport) = InboxApi(api(t))

    private val directory = """{"users":[{"id":"u1","name":"Teacher One","role":"TEACHER","roleLabel":"Teacher"},
        {"id":"u2","name":"Child One","role":"STUDENT","roleLabel":"Student"}],
        "groups":[{"id":"class-guardians:c1","label":"Guardians of Class One","count":24},{"id":"class:c1","label":"Class One","count":25}],
        "readOnly":false,"monitored":false,"staffScreened":true}"""

    private val teacher = MailContact("u1", "Teacher One", "TEACHER", "Teacher")
    private val pupil = MailContact("u2", "Child One", "STUDENT", "Student")
    private val guardians = MailGroup("class-guardians:c1", "Guardians of Class One", 24)
    private val sentOk = """{"id":"m9","recipients":25}"""

    // ---- the list ------------------------------------------------------------------------------

    @Test
    fun theListIsAPlainGetWithNoSearchText() = runSuspend {
        val t = FakeTransport(ok(directory))
        assertTrue(inbox(t).recipients("tok") is ApiResult.Ok)
        val sent = t.sent.single()
        assertEquals(HttpMethod.GET, sent.method)
        assertEquals("https://app.starucation.com/api/v1/mobile/inbox/recipients", sent.url)
        assertFalse("?" in sent.url)
        assertNull(sent.body)
    }

    @Test
    fun theListParses() = runSuspend {
        val d = (inbox(FakeTransport(ok(directory))).recipients("tok") as ApiResult.Ok).value
        assertEquals(listOf(teacher, pupil), d.users)
        assertEquals(listOf(guardians, MailGroup("class:c1", "Class One", 25)), d.groups)
        assertFalse(d.readOnly)
        assertFalse(d.monitored)
        assertTrue(d.staffScreened)
    }

    @Test
    fun anEmptyListParses() = runSuspend {
        val empty = """{"users":[],"groups":[],"readOnly":true,"monitored":true,"staffScreened":false}"""
        val d = (inbox(FakeTransport(ok(empty))).recipients("tok") as ApiResult.Ok).value
        assertEquals(MailDirectory(emptyList(), emptyList(), readOnly = true, monitored = true, staffScreened = false), d)
    }

    @Test
    fun aMissingOrWrongFieldIsUnexpected() = runSuspend {
        listOf(
            directory.replace("\"readOnly\":false,", ""),
            directory.replace("\"monitored\":false,", ""),
            directory.replace(",\"staffScreened\":true", ""),
            directory.replace(",\"roleLabel\":\"Teacher\"", ""),
            directory.replace("\"count\":24", "\"count\":\"24\""),
            """{"users":[],"readOnly":false,"monitored":false,"staffScreened":false}""",
        ).forEach { assertEquals(ApiResult.Failed(ApiError.Unexpected), inbox(FakeTransport(ok(it))).recipients("tok"), it) }
    }

    @Test
    fun listErrorsMapAsTheContractSays() = runSuspend {
        assertEquals(ApiResult.Failed(ApiError.SignInAgain), inbox(FakeTransport(status(401, """{"error":"x"}"""))).recipients("tok"))
        // A server without the route: the app then offers no new message.
        assertEquals(ApiResult.Failed(ApiError.NotFound), inbox(FakeTransport(status(404, """{"error":"x"}"""))).recipients("tok"))
        assertEquals(
            ApiResult.Failed(ApiError.Forbidden("forbidden")),
            inbox(FakeTransport(status(403, """{"error":"x","code":"forbidden"}"""))).recipients("tok"),
        )
        val invalid = inbox(FakeTransport(status(400, """{"error":"x"}"""))).recipients("tok")
        assertTrue(invalid is ApiResult.Failed && invalid.error is ApiError.Invalid)
    }

    @Test
    fun logTextHoldsNoNameOrLabel() = runSuspend {
        val d = (inbox(FakeTransport(ok(directory))).recipients("tok") as ApiResult.Ok).value
        val mail = NewMail(d.users, d.groups, "Trip letter", "Please read the letter")
        val text = "$d ${d.users} ${d.groups} $mail"
        listOf("Teacher One", "Child One", "Guardians of Class One", "Class One", "Trip letter", "Please read").forEach { assertFalse(it in text, it) }
    }

    // ---- who reaches a pupil -------------------------------------------------------------------

    @Test
    fun aPupilIsReachedAsTheSchoolsOwnRuleSays() {
        assertFalse(NewMail(listOf(teacher), listOf(guardians), "S", "B").reachesPupils)
        assertTrue(NewMail(listOf(pupil), emptyList(), "S", "B").reachesPupils)
        listOf("all", "role:STUDENT", "class:c1").forEach { assertTrue(NewMail(emptyList(), listOf(MailGroup(it, "G", 1)), "S", "B").reachesPupils, it) }
        listOf("role:TEACHER", "role:GUARDIAN", "class-guardians:c1").forEach {
            assertFalse(NewMail(emptyList(), listOf(MailGroup(it, "G", 1)), "S", "B").reachesPupils, it)
        }
    }

    // ---- a new message -------------------------------------------------------------------------

    @Test
    fun aNewMessagePostsOnlyItsFields() = runSuspend {
        val t = FakeTransport(status(201, sentOk))
        val r = inbox(t).send("tok", NewMail(listOf(teacher, teacher), listOf(guardians), "  Trip  ", " Hi "))
        assertEquals(25, (r as ApiResult.Ok).value.recipients)
        val sent = t.sent.single()
        assertEquals(HttpMethod.POST, sent.method)
        assertEquals("https://app.starucation.com/api/v1/mobile/inbox", sent.url)
        assertEquals("""{"recipientIds":["u1"],"groups":["class-guardians:c1"],"subject":"Trip","body":"Hi"}""", sent.body)
    }

    @Test
    fun anEmptyListIsLeftOut() {
        assertEquals("""{"recipientIds":["u1"],"subject":"S","body":"B"}""", InboxApi.newBody(NewMail(listOf(teacher), emptyList(), "S", "B")))
        assertEquals("""{"groups":["class-guardians:c1"],"subject":"S","body":"B"}""", InboxApi.newBody(NewMail(emptyList(), listOf(guardians), "S", "B")))
    }

    @Test
    fun aMessageOutsideTheLimitsIsNeverSent() = runSuspend {
        val t = FakeTransport()
        val ok = NewMail(listOf(teacher), emptyList(), "S", "B")
        listOf(
            ok.copy(to = emptyList()),
            ok.copy(subject = "  "),
            ok.copy(subject = "s".repeat(MailRules.MAX_SUBJECT + 1)),
            ok.copy(body = " "),
            ok.copy(body = "b".repeat(MailRules.MAX_BODY + 1)),
            ok.copy(to = List(MailRules.MAX_RECIPIENTS + 1) { MailContact("u$it", "N", "TEACHER", "") }),
            ok.copy(groups = List(MailRules.MAX_GROUPS + 1) { MailGroup("class:c$it", "G", 1) }),
            ok.copy(groups = listOf(MailGroup("class:" + "c".repeat(MailRules.MAX_GROUP_ID), "G", 1))),
            ok.copy(to = listOf(teacher.copy(id = " "))),
        ).forEach { assertEquals(ApiResult.Failed(ApiError.Invalid(null)), inbox(t).send("tok", it), it.toString()) }
        assertTrue(t.sent.isEmpty())
        assertNotNull(InboxApi.newBody(ok.copy(subject = "s".repeat(MailRules.MAX_SUBJECT))))
        assertNotNull(InboxApi.newBody(ok.copy(to = List(MailRules.MAX_RECIPIENTS) { MailContact("u$it", "N", "TEACHER", "") })))
    }

    @Test
    fun aNewMessageWithFilesGoesAsMultipart() = runSuspend {
        val t = FakeTransport(status(201, sentOk))
        val pdf = "%PDF-1.4 made up".encodeToByteArray()
        val r = inbox(t).send("tok", NewMail(listOf(teacher), emptyList(), "S", "B"), listOf(ReceiptFile(pdf, ReceiptType.PDF)))
        assertTrue(r is ApiResult.Ok)
        val text = assertNotNull(t.sent.single().bytes).decodeToString()
        assertTrue("""name="payload"""" + "\r\n\r\n" + """{"recipientIds":["u1"],"subject":"S","body":"B"}""" in text)
        assertTrue("filename=\"attachment.pdf\"" in text)
    }

    @Test
    fun sendErrorsMapAndAreNeverRetried() = runSuspend {
        suspend fun send(code: Int, body: String = """{"error":"x"}"""): Pair<ApiResult<*>, Int> {
            val t = FakeTransport(status(code, body), status(code, body), status(code, body))
            return inbox(t).send("tok", NewMail(listOf(teacher), emptyList(), "S", "B")) to t.sent.size
        }
        assertEquals(ApiResult.Failed(ApiError.SignInAgain) to 1, send(401))
        assertEquals(ApiResult.Failed(ApiError.NotFound) to 1, send(404))
        assertEquals(ApiResult.Failed(ApiError.Forbidden("forbidden")) to 1, send(403, """{"error":"x","code":"forbidden"}"""))
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)) to 1, send(400))
        assertEquals(1, send(500).second)
    }

    // ---- gating --------------------------------------------------------------------------------

    private fun answer(features: String) = CapabilityAnswer.parse(
        """{"contract":{"version":1,"steps":["1.1","1.2"]},"minAppVersion":{"android":"0.1.0","ios":"0.1.0"},"role":"GUARDIAN",
            "features":{$features},
            "stepUp":{"proofs":["code"],"windowSeconds":300},"uploads":{"maxBytes":1,"maxFiles":1,"types":[]},
            "school":{"name":"S","timeZone":"America/Vancouver","locale":"en"}}"""
    )

    private fun source(t: FakeTransport, answer: CapabilityAnswer) =
        PlatformSource(api(t), { "tok" }, { CalendarDate(2026, 12, 7) }, capabilityFetcher = { ApiResult.Ok(answer) })

    @Test
    fun theListAndANewMessageNeedTheFeatureForWriting() = runSuspend {
        val t = FakeTransport(ok(directory), status(201, sentOk))
        val mail = NewMail(listOf(teacher), emptyList(), "S", "B")
        listOf(""""notices":{"read":true,"write":true}""", """"inbox":{"read":true,"write":false}""").forEach {
            val closed = source(t, answer(it))
            closed.capabilities()
            assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), closed.recipients())
            assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), closed.send(mail))
        }
        assertTrue(t.sent.isEmpty())
        val writer = source(t, answer(""""inbox":{"read":true,"write":true}"""))
        writer.capabilities()
        assertTrue(writer.recipients() is ApiResult.Ok)
        assertTrue(writer.send(mail) is ApiResult.Ok)
        assertEquals(2, t.sent.size)
    }

    @Test
    fun filesBeyondTheSchoolsLimitsAreNeverSent() = runSuspend {
        val t = FakeTransport(status(201, sentOk))
        val writer = source(t, answer(""""inbox":{"read":true,"write":true}"""))
        writer.capabilities()
        val four = List(4) { ReceiptFile("%PDF-1.4".encodeToByteArray(), ReceiptType.PDF) }
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)), writer.send(NewMail(listOf(teacher), emptyList(), "S", "B"), four))
        assertTrue(t.sent.isEmpty())
    }
}
