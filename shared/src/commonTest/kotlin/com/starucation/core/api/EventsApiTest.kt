package com.starucation.core.api

import com.starucation.core.FakeTransport
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.capability.Module
import com.starucation.core.data.EventCharge
import com.starucation.core.data.EventCounts
import com.starucation.core.data.EventResponse
import com.starucation.core.data.EventWindow
import com.starucation.core.data.PlatformSource
import com.starucation.core.data.ReleasedCharge
import com.starucation.core.host.ApiHost
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Money
import com.starucation.core.net.HttpMethod
import com.starucation.core.ok
import com.starucation.core.runSuspend
import com.starucation.core.status
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EventsApiTest {
    private fun api(t: FakeTransport) = MobileApi(t, ApiHost.production, "0.1.0", delay = {})
    private fun events(t: FakeTransport) = EventsApi(api(t))

    private val fair = """{"id":"e1","title":"Science fair","description":"Projects in the hall","place":"Hall",
        "startsAt":"2026-12-16T15:00:00Z","endsAt":"2026-12-16T17:00:00Z","audience":"SCHOOL","className":null,"groupName":null,
        "capacity":null,"cancelledAt":null,"counts":{"going":12,"maybe":3,"notGoing":1},"myResponse":"GOING",
        "children":[{"studentId":"s1","name":"Child One","response":"GOING","charge":null},
                    {"studentId":"s2","name":"Child Two","response":null,"charge":null}],"fee":null,"extra":1}"""
    private val trip = """{"id":"e2","title":"Museum trip","description":"","place":"City museum",
        "startsAt":"2027-01-12T08:00:00Z","endsAt":"2027-01-12T14:00:00Z","audience":"CLASS","className":"5A","groupName":"Year 5",
        "capacity":30,"cancelledAt":"2026-12-10T09:00:00Z","counts":{"going":0,"maybe":0,"notGoing":0},"myResponse":null,
        "children":[{"studentId":"s1","name":"Child One","response":"MAYBE","charge":{"invoiceNumber":"INV-9","status":"OPEN"}}],
        "fee":{"amountMinor":1500,"currency":"CAD","dueOn":"2027-01-05","awaitingApproval":false}}"""
    private val unpriced = trip.replace("\"amountMinor\":1500,\"currency\":\"CAD\"", "\"amountMinor\":null,\"currency\":null")
        .replace("\"id\":\"e2\"", "\"id\":\"e3\"").replace("\"awaitingApproval\":false", "\"awaitingApproval\":true")
    private val body = """{"events":[$fair,$trip,$unpriced],"truncated":true,"other":"x"}"""

    private val reply = """{"response":"NOT_GOING","counts":{"going":11,"maybe":3,"notGoing":2},"studentId":"s1","charge":null,
        "released":[{"invoiceNumber":"INV-9","kind":"VOIDED"}]}"""

    // ---- parsing -------------------------------------------------------------------------------

    @Test
    fun readsTheListedFields() = runSuspend {
        val t = FakeTransport(ok(body))
        val list = (events(t).events("tok", EventWindow.UPCOMING) as ApiResult.Ok).value
        assertTrue(list.truncated)
        assertEquals(listOf("e1", "e2", "e3"), list.events.map { it.id })
        val e = list.events[0]
        assertEquals("Hall", e.place)
        assertNull(e.className)
        assertNull(e.capacity)
        assertFalse(e.cancelled)
        assertEquals(EventCounts(12, 3, 1), e.counts)
        assertEquals(EventResponse.GOING, e.myResponse)
        assertEquals(listOf(EventResponse.GOING, null), e.children.map { it.response })
        assertNull(e.fee)
        val t2 = list.events[1]
        assertTrue(t2.cancelled)
        assertEquals(30, t2.capacity)
        assertEquals("Year 5", t2.groupName)
        assertEquals(EventCharge("INV-9", "OPEN"), t2.children.single().charge)
        assertEquals(Money(1500, "CAD"), t2.fee?.amount)
        assertEquals("2027-01-05", t2.fee?.dueOn)
        val t3 = list.events[2]
        assertNull(t3.fee?.amount, "no amount or currency: no price shown")
        assertTrue(t3.fee?.awaitingApproval == true)
        assertEquals("https://app.starucation.com/api/v1/mobile/events?when=upcoming", t.sent.single().url)
    }

    @Test
    fun pastAndOneEvent() = runSuspend {
        val t = FakeTransport(ok(body), ok("""{"event":$fair}"""))
        events(t).events("tok", EventWindow.PAST)
        val e = (events(t).event("tok", "e1") as ApiResult.Ok).value
        assertEquals("Science fair", e.title)
        assertEquals("https://app.starucation.com/api/v1/mobile/events?when=past", t.sent[0].url)
        assertEquals("https://app.starucation.com/api/v1/mobile/events/e1", t.sent[1].url)
    }

    @Test
    fun anIdOutsideThePatternIsNeverSent() = runSuspend {
        val t = FakeTransport()
        assertEquals(ApiResult.Failed(ApiError.NotFound), events(t).event("tok", "../fees"))
        assertEquals(ApiResult.Failed(ApiError.NotFound), events(t).reply("tok", "e/1", "s1", EventResponse.GOING))
        assertEquals(ApiResult.Failed(ApiError.NotFound), events(t).reply("tok", "e1", "", EventResponse.GOING))
        assertEquals(ApiResult.Failed(ApiError.NotFound), events(t).reply("tok", "e1", "s".repeat(41), EventResponse.GOING))
        assertTrue(t.sent.isEmpty())
    }

    @Test
    fun aReplySendsOneChildAndReadsTheAnswer() = runSuspend {
        val t = FakeTransport(ok(reply))
        val r = (events(t).reply("tok", "e2", "s1", EventResponse.NOT_GOING) as ApiResult.Ok).value
        assertEquals(EventResponse.NOT_GOING, r.response)
        assertEquals(EventCounts(11, 3, 2), r.counts)
        assertEquals("s1", r.studentId)
        assertNull(r.charge)
        assertEquals(listOf(ReleasedCharge("INV-9", "VOIDED")), r.released)
        val sent = t.sent.single()
        assertEquals(HttpMethod.POST, sent.method)
        assertEquals("https://app.starucation.com/api/v1/mobile/events/e2/reply", sent.url)
        val json = Json.parseToJsonElement(sent.body!!).jsonObject
        assertEquals(setOf("response", "studentId"), json.keys)
        assertEquals("NOT_GOING", json["response"]!!.jsonPrimitive.content)
        assertEquals("s1", json["studentId"]!!.jsonPrimitive.content)
    }

    @Test
    fun aBrokenAnswerIsUnexpectedNotACrash() = runSuspend {
        val broken = listOf(
            body.replace(",\"truncated\":true", ""),
            body.replace("\"place\":\"Hall\",", ""),
            body.replace("\"myResponse\":\"GOING\"", "\"myResponse\":\"YES\""),
            body.replace("\"response\":\"MAYBE\"", "\"response\":\"PERHAPS\""),
            body.replace("\"counts\":{\"going\":12,\"maybe\":3,\"notGoing\":1},", ""),
            body.replace("\"capacity\":30", "\"capacity\":\"30\""),
            body.replace("\"amountMinor\":1500", "\"amountMinor\":\"1500\""),
            body.replace(",\"awaitingApproval\":false", ""),
            body.replace("{\"invoiceNumber\":\"INV-9\",\"status\":\"OPEN\"}", "{\"invoiceNumber\":\"INV-9\"}"),
        )
        broken.forEach { assertEquals(ApiResult.Failed(ApiError.Unexpected), events(FakeTransport(ok(it))).events("t", EventWindow.UPCOMING), it) }
        val badReplies = listOf(
            reply.replace("\"response\":\"NOT_GOING\"", "\"response\":null"),
            reply.replace(",\n        \"released\":[{\"invoiceNumber\":\"INV-9\",\"kind\":\"VOIDED\"}]", ""),
        )
        badReplies.forEach {
            assertEquals(ApiResult.Failed(ApiError.Unexpected), events(FakeTransport(ok(it))).reply("t", "e1", "s1", EventResponse.GOING), it)
        }
    }

    // ---- errors --------------------------------------------------------------------------------

    @Test
    fun refusalsKeepTheirMeaning() = runSuspend {
        assertEquals(ApiResult.Failed(ApiError.SignInAgain), events(FakeTransport(status(401))).events("t", EventWindow.UPCOMING))
        assertEquals(
            ApiResult.Failed(ApiError.Forbidden("forbidden")),
            events(FakeTransport(status(403, """{"error":"x","code":"forbidden"}"""))).events("t", EventWindow.UPCOMING),
        )
        // An event the family does not see, or another school's, is missing.
        assertEquals(ApiResult.Failed(ApiError.NotFound), events(FakeTransport(status(404))).event("t", "e9"))
        assertEquals(
            ApiResult.Failed(ApiError.Conflict("full")),
            events(FakeTransport(status(409, """{"error":"x","code":"full"}"""))).reply("t", "e1", "s1", EventResponse.GOING),
        )
        assertEquals(ApiResult.Failed(ApiError.NotFound), events(FakeTransport(status(404))).reply("t", "e1", "s9", EventResponse.GOING))
    }

    @Test
    fun aReplyIsNotRetried() = runSuspend {
        // A reply can create or release a charge, so a failed one is never sent twice by the client.
        val t = FakeTransport(status(503), ok(reply))
        assertTrue(events(t).reply("t", "e1", "s1", EventResponse.GOING) is ApiResult.Failed)
        assertEquals(1, t.sent.size)
    }

    // ---- permission gating ---------------------------------------------------------------------

    private fun answer(write: Boolean, vararg features: String) = CapabilityAnswer.parse(
        """{"contract":{"version":1,"steps":["1.1","1.2"]},"minAppVersion":{"android":"0.1.0","ios":"0.1.0"},"role":"GUARDIAN",
            "features":{${features.joinToString(",") { "\"$it\":{\"read\":true,\"write\":$write}" }}},
            "stepUp":{"proofs":["code"],"windowSeconds":300},"uploads":{"maxBytes":1,"maxFiles":1,"types":[]},
            "school":{"name":"S","timeZone":"America/Vancouver","locale":"en"}}"""
    )

    private fun source(t: FakeTransport, answer: CapabilityAnswer) =
        PlatformSource(api(t), { "tok" }, { CalendarDate(2026, 12, 7) }, capabilityFetcher = { ApiResult.Ok(answer) })

    @Test
    fun noEventCallWithoutTheFeature() = runSuspend {
        val t = FakeTransport()
        val s = source(t, answer(true, "family", "calendar"))
        // Before the answer is read, and after it, nothing is sent while `events` is absent.
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.events(EventWindow.UPCOMING))
        s.capabilities()
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.events(EventWindow.PAST))
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.event("e1"))
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.replyEvent("e1", "s1", EventResponse.GOING))
        assertTrue(t.sent.isEmpty())
        assertFalse(Module.EVENTS in answer(true, "calendar").features)
    }

    @Test
    fun readingWithoutWriteNeverSendsAReply() = runSuspend {
        val t = FakeTransport(ok(body), ok("""{"event":$fair}"""))
        val s = source(t, answer(false, "events"))
        s.capabilities()
        assertEquals(3, (s.events(EventWindow.UPCOMING) as ApiResult.Ok).value.events.size)
        assertEquals("e1", (s.event("e1") as ApiResult.Ok).value.id)
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.replyEvent("e1", "s1", EventResponse.GOING))
        assertEquals(2, t.sent.size)
        assertTrue(Module.EVENTS in answer(false, "events").features)
    }

    @Test
    fun writeOpensTheReply() = runSuspend {
        val t = FakeTransport(ok(reply))
        val s = source(t, answer(true, "events"))
        s.capabilities()
        assertEquals(EventResponse.NOT_GOING, (s.replyEvent("e1", "s1", EventResponse.NOT_GOING) as ApiResult.Ok).value.response)
        assertEquals(HttpMethod.POST, t.sent.single().method)
        assertTrue(t.sent.single().url.endsWith("/api/v1/mobile/events/e1/reply"))
    }
}
