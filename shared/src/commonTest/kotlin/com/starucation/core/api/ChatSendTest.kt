package com.starucation.core.api

import com.starucation.core.FakeTransport
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.data.ChatTarget
import com.starucation.core.data.ChatText
import com.starucation.core.data.PlatformSource
import com.starucation.core.demo.DemoChatClosed
import com.starucation.core.host.ApiHost
import com.starucation.core.model.CalendarDate
import com.starucation.core.net.HttpMethod
import com.starucation.core.net.NetworkUnavailable
import com.starucation.core.ok
import com.starucation.core.runSuspend
import com.starucation.core.status
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Wiring step 8b: guardian chat send; contacts, exact bodies, the 1 to 4000 limit, sent once, refusals and printing. */
class ChatSendTest {
    private fun api(t: FakeTransport) = MobileApi(t, ApiHost.production, "0.1.0", delay = {})
    private fun chat(t: FakeTransport) = ChatApi(api(t))
    private val base = "https://app.starucation.com/api/v1/mobile/chat"

    private val sent =
        """{"message":{"id":"m9","body":"See you then","mine":true,"createdAt":"2026-12-14T15:00:00Z","readAt":null,"flagged":false},"threadId":"t1","cursor":"cur-9"}"""

    @Test
    fun contactsParseIdNameRoleAndChildOrTheOffice() = runSuspend {
        val teacher = """{"id":"s1","name":"Teacher One","role":"Class teacher","child":{"id":"c1","name":"Child One"},"email":"x"}"""
        val office = """{"id":"s2","name":"Office","role":"School office","child":null}"""
        val t = FakeTransport(ok("""{"threads":[],"unread":0,"contacts":[$teacher,$office],"notice":"Monitored."}"""))
        val l = (chat(t).list("tok", contacts = true) as ApiResult.Ok).value
        assertEquals("$base?contacts=1", t.sent.single().url)
        assertEquals(listOf("s1", "s2"), l.contacts.map { it.id })
        assertEquals("Teacher One", l.contacts[0].name)
        assertEquals("Class teacher", l.contacts[0].role)
        assertEquals("c1", l.contacts[0].child?.id)
        assertEquals("Child One", l.contacts[0].child?.name)
        assertNull(l.contacts[1].child, "the office about no child")
    }

    @Test
    fun aReplyAndANewConversationSendExactlyTheirFields() = runSuspend {
        val t = FakeTransport(ok(sent), ok(sent), ok(sent))
        val r = (chat(t).send("tok", "  See you then \n", ChatTarget.Reply("t1")) as ApiResult.Ok).value
        chat(t).send("tok", "Hello", ChatTarget.New("s1", "c1"))
        chat(t).send("tok", "Hello", ChatTarget.New("s2", null))
        t.sent.forEach {
            assertEquals(base, it.url)
            assertEquals(HttpMethod.POST, it.method)
        }
        assertEquals("""{"body":"See you then","threadId":"t1"}""", t.sent[0].body, "trimmed, and no childId with threadId")
        assertEquals("""{"body":"Hello","withId":"s1","childId":"c1"}""", t.sent[1].body)
        assertEquals("""{"body":"Hello","withId":"s2","childId":null}""", t.sent[2].body, "an explicit null for the office")
        assertEquals("m9", r.message.id)
        assertTrue(r.message.mine)
        assertEquals("See you then", r.message.body)
        assertEquals("t1", r.threadId)
        assertEquals("cur-9", r.cursor)
    }

    @Test
    fun theBodyIsTrimmedAndOneToFourThousandCharacters() = runSuspend {
        assertNull(ChatText.prepare(""))
        assertNull(ChatText.prepare(" \n\t "))
        assertEquals("a", ChatText.prepare(" a "))
        val full = "x".repeat(ChatText.MAX)
        assertEquals(full, ChatText.prepare("  $full  "))
        assertNull(ChatText.prepare(full + "y"))
        val t = FakeTransport()
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)), chat(t).send("tok", "   ", ChatTarget.Reply("t1")))
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)), chat(t).send("tok", full + "y", ChatTarget.Reply("t1")))
        assertTrue(t.sent.isEmpty(), "refused here, never sent")
    }

    @Test
    fun aSurrogatePairCountsOnceAndIsNeverCutInHalf() {
        val smile = "😀"
        assertEquals(1, ChatText.length(smile))
        assertEquals(3, ChatText.length("a${smile}b"))
        val atLimit = "x".repeat(ChatText.MAX - 1) + smile
        assertEquals(ChatText.MAX, ChatText.length(atLimit))
        assertEquals(atLimit, ChatText.prepare(atLimit), "4000 characters though 4001 UTF-16 units")
        assertNull(ChatText.prepare(atLimit + "x"))
        val over = "x".repeat(ChatText.MAX - 1) + smile + smile
        val cut = ChatText.cut(over)
        assertEquals(atLimit, cut, "the cut keeps the whole pair at the boundary")
        assertEquals("x".repeat(ChatText.MAX - 1), ChatText.cut(over, ChatText.MAX - 1), "and drops the whole pair past it")
        assertFalse(cut.last().isHighSurrogate())
        assertEquals("ab", ChatText.cut("ab"))
    }

    @Test
    fun aMessageIsSentOnceWithNoIdempotencyKeyEvenWhenItFails() = runSuspend {
        val t = FakeTransport(ok(sent))
        assertTrue(chat(t).send("tok", "Hello", ChatTarget.Reply("t1")) is ApiResult.Ok)
        assertNull(t.sent.single().headers.entries.firstOrNull { it.key.equals("Idempotency-Key", ignoreCase = true) })
        listOf(status(503), status(500), NetworkUnavailable(), status(429)).forEach { failure ->
            val failing = FakeTransport(failure)
            assertTrue(chat(failing).send("tok", "Hello", ChatTarget.Reply("t1")) is ApiResult.Failed)
            assertEquals(1, failing.sent.size, "a message is never repeated by itself")
        }
        assertFalse(ContractV1.CHAT_SEND.method.idempotent)
    }

    @Test
    fun refusalsMapToTypedErrors() = runSuspend {
        val cases = listOf(
            status(403) to ApiError.Forbidden(null),
            status(404) to ApiError.NotFound,
            status(409) to ApiError.Conflict(null),
            status(429, headers = mapOf("Retry-After" to "3600")) to ApiError.TooManyRequests(3600),
        )
        cases.forEach { (answer, error) ->
            assertEquals(ApiResult.Failed(error), chat(FakeTransport(answer)).send("tok", "Hello", ChatTarget.Reply("t1")))
            assertEquals(ApiResult.Failed(error), chat(FakeTransport(answer)).send("tok", "Hello", ChatTarget.New("s1", null)))
        }
    }

    @Test
    fun anIdOutsideTheSafePatternIsMissingAndNeverSent() = runSuspend {
        val t = FakeTransport()
        assertEquals(ApiResult.Failed(ApiError.NotFound), chat(t).send("tok", "Hello", ChatTarget.Reply("../t1")))
        assertEquals(ApiResult.Failed(ApiError.NotFound), chat(t).send("tok", "Hello", ChatTarget.New("s 1", null)))
        assertEquals(ApiResult.Failed(ApiError.NotFound), chat(t).send("tok", "Hello", ChatTarget.New("s1", "c/1")))
        assertTrue(t.sent.isEmpty())
    }

    @Test
    fun printingShowsIdsAndCountsNeverTheBody() = runSuspend {
        val r = (chat(FakeTransport(ok(sent))).send("tok", "See you then", ChatTarget.Reply("t1")) as ApiResult.Ok).value
        listOf(r.toString(), r.message.toString(), ChatTarget.New("s1", "c1").toString()).forEach { s ->
            assertFalse("See you then" in s, s)
        }
        assertTrue("t1" in r.toString() && "m9" in r.toString())
    }

    private fun answer(features: String) = CapabilityAnswer.parse(
        """{"contract":{"version":1,"steps":["1.3"]},"minAppVersion":{"android":"0.1.0","ios":"0.1.0"},"role":"GUARDIAN",
        "features":{$features},"stepUp":{"proofs":["code"],"windowSeconds":300},"uploads":{"maxBytes":1048576,"maxFiles":3,"types":["application/pdf"]},
        "school":{"name":"S","timeZone":"America/Vancouver","locale":"en","currency":"CAD"}}""",
    )

    private fun source(t: FakeTransport, answer: CapabilityAnswer) =
        PlatformSource(api(t), { "tok" }, { CalendarDate(2026, 12, 7) }, capabilityFetcher = { ApiResult.Ok(answer) })

    @Test
    fun sendingNeedsWritingContactsNeedReadingAndTheDemoStaysClosed() = runSuspend {
        val t = FakeTransport(ok("""{"threads":[],"unread":0,"contacts":[],"notice":"Monitored."}"""))
        val reader = source(t, answer(""""chat":{"read":true,"write":false}"""))
        reader.capabilities()
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), reader.sendChat("Hello", ChatTarget.Reply("t1")))
        assertTrue(t.sent.isEmpty())
        assertTrue(reader.chatContacts() is ApiResult.Ok)
        assertEquals("$base?contacts=1", t.sent.single().url)
        val none = source(FakeTransport(), answer(""""inbox":{"read":true,"write":true}"""))
        none.capabilities()
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), none.chatContacts())
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), DemoChatClosed.chatContacts())
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), DemoChatClosed.sendChat("Hello", ChatTarget.New("s1", null)))
    }
}
