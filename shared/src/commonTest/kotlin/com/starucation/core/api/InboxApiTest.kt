package com.starucation.core.api

import com.starucation.core.FakeTransport
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.data.MailFolder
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

/** Wiring step 3d-4a: one page of an inbox folder, its query, its parsing, its errors and its gating. */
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
}
