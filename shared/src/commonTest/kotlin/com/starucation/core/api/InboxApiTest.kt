package com.starucation.core.api

import com.starucation.core.FakeTransport
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.data.MailFolder
import com.starucation.core.data.MailRules
import com.starucation.core.data.MailSent
import com.starucation.core.data.PlatformSource
import com.starucation.core.host.ApiHost
import com.starucation.core.model.CalendarDate
import com.starucation.core.net.HttpMethod
import com.starucation.core.ok
import com.starucation.core.runSuspend
import com.starucation.core.status
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Wiring steps 3d-4a and 3d-4b: one page of an inbox folder and a reply; their requests, parsing, errors and gating. */
class InboxApiTest {
    private fun api(t: FakeTransport) = MobileApi(t, ApiHost.production, "0.1.0", delay = {})
    private fun inbox(t: FakeTransport) = InboxApi(api(t))

    private val item = """{"id":"r1","mailId":"m1","subject":"Trip letter","preview":"Please read the letter",
        "sender":{"id":"u1","name":"Teacher One","role":"TEACHER"},"recipients":[{"id":"g1","name":"Guardian One","role":"GUARDIAN"}],
        "recipientCount":1,"recipientsWithheld":false,"createdAt":"2026-12-10T09:00:00Z","readAt":null,"starred":true,
        "archived":false,"replyCount":2,"isSystem":false,"parentId":null}"""

    private fun page(items: String = item, total: Int = 1) = """{"items":[$items],"total":$total,"unread":1,"page":1,"pageSize":25}"""

    @Test
    fun theQueryHoldsOnlyFolderPageAndSize() = runSuspend {
        val t = FakeTransport(ok(page()))
        assertTrue(inbox(t).page("tok", MailFolder.STARRED, 2) is ApiResult.Ok)
        val sent = t.sent.single()
        assertEquals(HttpMethod.GET, sent.method)
        assertEquals("https://app.starucation.com/api/v1/mobile/inbox?folder=starred&page=2&pageSize=25", sent.url)
        assertFalse("q=" in sent.url)
        assertNull(sent.body)
    }

    @Test
    fun everyFolderHasItsWireName() {
        assertEquals(listOf("inbox", "sent", "starred", "archived"), MailFolder.entries.map { it.wire })
    }

    @Test
    fun aPageBelowOneIsNeverSent() = runSuspend {
        val t = FakeTransport()
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)), inbox(t).page("tok", MailFolder.INBOX, 0))
        assertTrue(t.sent.isEmpty())
    }

    @Test
    fun aPageParses() = runSuspend {
        val p = (inbox(FakeTransport(ok(page(total = 30)))).page("tok", MailFolder.INBOX, 1) as ApiResult.Ok).value
        assertEquals(30, p.total)
        assertEquals(1, p.unread)
        assertTrue(p.more)
        val m = p.items.single()
        assertEquals("r1", m.id)
        assertEquals("m1", m.mailId)
        assertEquals("Trip letter", m.subject)
        assertEquals("Teacher One", m.sender.name)
        assertEquals("TEACHER", m.sender.role)
        assertEquals(1, m.recipients.size)
        assertTrue(m.unread)
        assertTrue(m.starred)
        assertEquals(2, m.replyCount)
        assertNull(m.parentId)
    }

    @Test
    fun aReadWithheldReplyParses() = runSuspend {
        val reply = item.replace("\"readAt\":null", "\"readAt\":\"2026-12-11T09:00:00Z\"")
            .replace("\"recipients\":[{\"id\":\"g1\",\"name\":\"Guardian One\",\"role\":\"GUARDIAN\"}]", "\"recipients\":[]")
            .replace("\"recipientsWithheld\":false", "\"recipientsWithheld\":true")
            .replace("\"parentId\":null", "\"parentId\":\"m0\"")
        val m = (inbox(FakeTransport(ok(page(reply)))).page("tok", MailFolder.INBOX, 1) as ApiResult.Ok).value.items.single()
        assertFalse(m.unread)
        assertTrue(m.recipientsWithheld)
        assertTrue(m.recipients.isEmpty())
        assertEquals("m0", m.parentId)
    }

    @Test
    fun theLastPageHasNoMore() = runSuspend {
        val p = (inbox(FakeTransport(ok(page()))).page("tok", MailFolder.INBOX, 1) as ApiResult.Ok).value
        assertFalse(p.more)
    }

    @Test
    fun aMissingFieldIsUnexpected() = runSuspend {
        val broken = item.replace("\"replyCount\":2,", "")
        assertEquals(ApiResult.Failed(ApiError.Unexpected), inbox(FakeTransport(ok(page(broken)))).page("tok", MailFolder.INBOX, 1))
        assertEquals(ApiResult.Failed(ApiError.Unexpected), inbox(FakeTransport(ok("""{"items":[]}"""))).page("tok", MailFolder.INBOX, 1))
    }

    @Test
    fun errorsMapAsTheContractSays() = runSuspend {
        assertEquals(ApiResult.Failed(ApiError.SignInAgain), inbox(FakeTransport(status(401, """{"error":"x"}"""))).page("tok", MailFolder.INBOX, 1))
        assertEquals(ApiResult.Failed(ApiError.NotFound), inbox(FakeTransport(status(404, """{"error":"x"}"""))).page("tok", MailFolder.INBOX, 1))
        val forbidden = inbox(FakeTransport(status(403, """{"error":"x","code":"forbidden"}"""))).page("tok", MailFolder.INBOX, 1)
        assertTrue(forbidden is ApiResult.Failed && forbidden.error is ApiError.Forbidden)
        val invalid = inbox(FakeTransport(status(400, """{"error":"x"}"""))).page("tok", MailFolder.INBOX, 1)
        assertTrue(invalid is ApiResult.Failed && invalid.error is ApiError.Invalid)
    }

    @Test
    fun logTextHoldsNoContent() = runSuspend {
        val m = (inbox(FakeTransport(ok(page()))).page("tok", MailFolder.INBOX, 1) as ApiResult.Ok).value.items.single()
        val text = "$m ${m.sender} ${m.recipients}"
        listOf("Trip letter", "Please read", "Teacher One", "Guardian One").forEach { assertFalse(it in text, it) }
    }

    // ---- reply (3d-4b) ------------------------------------------------------------------------

    private val sentOk = """{"id":"m9","recipients":1}"""
    private val flagged = """{"id":"m9","recipients":1,"flagged":true,"heldFromGuardian":true,
        "notice":"  Thank you. The school's safeguarding lead will read this message first.\nThey may contact you.  "}"""

    @Test
    fun aReplyPostsOnlyBodyAndParent() = runSuspend {
        val t = FakeTransport(status(201, sentOk))
        val r = inbox(t).reply("tok", "m1", "  Thank you, we will be there.  ")
        assertTrue(r is ApiResult.Ok)
        val sent = t.sent.single()
        assertEquals(HttpMethod.POST, sent.method)
        assertEquals("https://app.starucation.com/api/v1/mobile/inbox", sent.url)
        assertEquals("""{"body":"Thank you, we will be there.","parentId":"m1"}""", sent.body)
    }

    @Test
    fun anEmptyOrOverlongReplyOrNoParentIsNeverSent() = runSuspend {
        val t = FakeTransport()
        val invalid = ApiResult.Failed(ApiError.Invalid(null))
        assertEquals(invalid, inbox(t).reply("tok", "m1", "   \n "))
        assertEquals(invalid, inbox(t).reply("tok", "m1", "x".repeat(MailRules.MAX_BODY + 1)))
        assertEquals(invalid, inbox(t).reply("tok", " ", "Hello"))
        assertTrue(t.sent.isEmpty())
        assertEquals("x".repeat(MailRules.MAX_BODY), MailRules.body("x".repeat(MailRules.MAX_BODY)))
    }

    @Test
    fun anUnflaggedAnswerHasNoNotice() = runSuspend {
        val s = (inbox(FakeTransport(status(201, sentOk))).reply("tok", "m1", "Hi") as ApiResult.Ok).value
        assertEquals("m9", s.id)
        assertEquals(1, s.recipients)
        assertFalse(s.flagged)
        assertFalse(s.heldFromGuardian)
        assertNull(s.notice)
    }

    @Test
    fun aFlaggedAnswerKeepsTheNoticeExactly() = runSuspend {
        val s = (inbox(FakeTransport(status(201, flagged))).reply("tok", "m1", "Hi") as ApiResult.Ok).value
        assertTrue(s.flagged)
        assertTrue(s.heldFromGuardian)
        assertEquals("  Thank you. The school's safeguarding lead will read this message first.\nThey may contact you.  ", s.notice)
        assertFalse("safeguarding" in s.toString())
    }

    @Test
    fun aSuccessWhoseAnswerCannotBeReadIsStillSentOnce() = runSuspend {
        suspend fun reply(body: String): Pair<MailSent, Int> {
            val t = FakeTransport(status(201, body), status(201, body))
            return (inbox(t).reply("tok", "m1", "Hi") as ApiResult.Ok).value to t.sent.size
        }
        // A field missing: sent, unreadable, never sent again.
        val (missing, sentMissing) = reply("""{"id":"m9"}""")
        assertFalse(missing.readable)
        assertEquals(1, sentMissing)
        assertEquals("m9", missing.id)
        // Not JSON at all: still sent.
        val (garbled, sentGarbled) = reply("not json")
        assertFalse(garbled.readable)
        assertEquals(1, sentGarbled)
        assertNull(garbled.notice)
        // A flag of the wrong shape: the notice is kept exactly.
        val (wrongFlag, _) = reply("""{"id":"m9","recipients":1,"flagged":"true","notice":" Read first. "}""")
        assertFalse(wrongFlag.readable)
        assertEquals(" Read first. ", wrongFlag.notice)
        // A notice of the wrong shape: no notice, the rest kept.
        val (wrongNotice, _) = reply("""{"id":"m9","recipients":1,"flagged":true,"notice":7}""")
        assertFalse(wrongNotice.readable)
        assertTrue(wrongNotice.flagged)
        assertNull(wrongNotice.notice)
        // A notice that is JSON null is simply absent.
        val (nullNotice, _) = reply("""{"id":"m9","recipients":1,"notice":null}""")
        assertTrue(nullNotice.readable)
        assertNull(nullNotice.notice)
    }

    @Test
    fun replyErrorsMapAndAreNeverRetried() = runSuspend {
        suspend fun reply(code: Int, body: String = """{"error":"x"}"""): Pair<ApiResult<*>, Int> {
            val t = FakeTransport(status(code, body), status(code, body), status(code, body))
            return inbox(t).reply("tok", "m1", "Hi") to t.sent.size
        }
        assertEquals(ApiResult.Failed(ApiError.SignInAgain) to 1, reply(401))
        assertEquals(ApiResult.Failed(ApiError.NotFound) to 1, reply(404))
        assertEquals(ApiResult.Failed(ApiError.Forbidden("forbidden")) to 1, reply(403, """{"error":"x","code":"forbidden"}"""))
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)) to 1, reply(400))
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)) to 1, reply(422))
        assertEquals(ApiResult.Failed(ApiError.Conflict(null)) to 1, reply(409))
        assertEquals(ApiResult.Failed(ApiError.Unexpected) to 1, reply(413))
        assertEquals(1, reply(500).second)
        assertTrue(reply(429).first.let { it is ApiResult.Failed && it.error is ApiError.TooManyRequests })
    }

    @Test
    fun replyGoesOnlyToReceivedMessagesFromPeople() {
        val m = (InboxApi.parseItem(com.starucation.core.json.parseObject(item)))
        assertEquals("m1", m.replyParent)
        assertTrue(m.canReply(MailFolder.INBOX))
        listOf(MailFolder.SENT, MailFolder.STARRED, MailFolder.ARCHIVED).forEach { assertFalse(m.canReply(it), it.wire) }
        assertFalse(m.copy(isSystem = true).canReply(MailFolder.INBOX))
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
    fun theInboxNeedsItsFeature() = runSuspend {
        val t = FakeTransport(ok(page()))
        val without = source(t, answer(""""notices":{"read":true,"write":true}"""))
        without.capabilities()
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), without.inbox(MailFolder.INBOX, 1))
        assertTrue(t.sent.isEmpty())
        val with = source(t, answer(""""inbox":{"read":true,"write":false}"""))
        with.capabilities()
        assertTrue(with.inbox(MailFolder.INBOX, 1) is ApiResult.Ok)
        assertEquals(1, t.sent.size)
    }

    @Test
    fun aReplyNeedsTheFeatureForWriting() = runSuspend {
        val m = InboxApi.parseItem(com.starucation.core.json.parseObject(item))
        val t = FakeTransport(status(201, sentOk))
        val readOnly = source(t, answer(""""inbox":{"read":true,"write":false}"""))
        readOnly.capabilities()
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), readOnly.reply(m, "Hi"))
        assertTrue(t.sent.isEmpty())
        val writer = source(t, answer(""""inbox":{"read":true,"write":true}"""))
        writer.capabilities()
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)), writer.reply(m.copy(isSystem = true), "Hi"))
        assertTrue(t.sent.isEmpty())
        assertTrue(writer.reply(m, "Hi") is ApiResult.Ok)
        assertEquals("""{"body":"Hi","parentId":"m1"}""", t.sent.single().body)
    }
}
