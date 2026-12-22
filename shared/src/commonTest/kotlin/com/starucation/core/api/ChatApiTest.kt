package com.starucation.core.api

import com.starucation.core.FakeTransport
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.capability.CapabilityEngine
import com.starucation.core.capability.Module
import com.starucation.core.capability.PlatformFeatures
import com.starucation.core.data.BlockResult
import com.starucation.core.data.ChatGates
import com.starucation.core.data.ChatPolling
import com.starucation.core.data.ChatState
import com.starucation.core.data.PlatformSource
import com.starucation.core.demo.DemoSource
import com.starucation.core.host.ApiHost
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role
import com.starucation.core.net.HttpMethod
import com.starucation.core.ok
import com.starucation.core.runSuspend
import com.starucation.core.status
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Wiring step 8a: guardian chat read and block; listed fields only, exact bodies, refusals, polling rules and gating. */
class ChatApiTest {
    private fun api(t: FakeTransport) = MobileApi(t, ApiHost.production, "0.1.0", delay = {})
    private fun chat(t: FakeTransport) = ChatApi(api(t))
    private val base = "https://app.starucation.com/api/v1/mobile/chat"

    private val person = """{"id":"s1","name":"Teacher One","role":"Teacher","email":"x"}"""
    private val child = """{"id":"c1","name":"Child One","grade":"5"}"""

    private fun row(id: String = "t1", child: String = this.child, last: String = """{"body":"See you then","mine":false}""") =
        """{"id":"$id","state":"open","with":$person,"child":$child,"lastMessageAt":"2026-12-10T15:00:00Z","lastMessage":$last,"unread":2,"flagged":true}"""

    private fun list(vararg rows: String, extra: String = "") =
        """{"threads":[${rows.joinToString(",")}],"unread":2,"notice":"Conversations are monitored by the school."$extra}"""

    private fun message(id: String, body: String = "Hello", mine: Boolean = false) =
        """{"id":"$id","body":"$body","mine":$mine,"createdAt":"2026-12-10T15:00:00Z","readAt":null,"senderId":"s1","flagged":true}"""

    private fun thread(state: String = "open", blocked: Boolean = false, child: String = this.child, archived: Boolean = false) =
        """{"id":"t1","state":"$state","blockedByMe":$blocked,"with":$person,"child":$child,
        "messages":[${message("m1")},${message("m2", "Message removed", mine = false)}],
        "cursor":"cur-1","more":true,"earliest":"m1","archived":$archived,"screening":"none"}"""

    @Test
    fun theListParsesExactlyTheListedFields() = runSuspend {
        val t = FakeTransport(ok(list(row(), row("t2", child = "null", last = "null"))))
        val l = (chat(t).list("tok", contacts = false) as ApiResult.Ok).value
        assertEquals(base, t.sent.single().url)
        assertEquals(HttpMethod.GET, t.sent.single().method)
        assertEquals("Conversations are monitored by the school.", l.notice)
        assertEquals(2, l.unread)
        assertTrue(l.contacts.isEmpty())
        val a = l.threads[0]
        assertEquals("t1", a.id)
        assertEquals(ChatState.OPEN, a.state)
        assertEquals("Teacher One", a.with.name)
        assertEquals("Teacher", a.with.role)
        assertEquals("Child One", a.child?.name)
        assertEquals("See you then", a.lastMessage?.body)
        assertEquals(2, a.unread)
        assertNull(l.threads[1].child, "a conversation with the office about no child")
        assertNull(l.threads[1].lastMessage)
    }

    @Test
    fun contactsAreAskedOnlyWhenWanted() = runSuspend {
        val contact = """{"id":"s2","name":"Office","role":"Office","child":null}"""
        val t = FakeTransport(ok(list(extra = ""","contacts":[$contact]""")))
        val l = (chat(t).list("tok", contacts = true) as ApiResult.Ok).value
        assertEquals("$base?contacts=1", t.sent.single().url)
        assertEquals("Office", l.contacts.single().name)
        assertNull(l.contacts.single().child)
    }

    @Test
    fun aConversationParsesItsPageAndAnUnknownStateReadsClosed() = runSuspend {
        val t = FakeTransport(ok(thread()), ok(thread(state = "paused")), ok(thread(state = "closed", child = "null")))
        val c = (chat(t).thread("tok", "t1", null, null) as ApiResult.Ok).value
        assertEquals("$base/t1", t.sent[0].url)
        assertEquals(listOf("m1", "m2"), c.messages.map { it.id })
        assertEquals("Message removed", c.messages[1].body, "shown as it comes")
        assertEquals("cur-1", c.cursor)
        assertTrue(c.more)
        assertEquals("m1", c.earliest)
        assertFalse(c.blockedByMe)
        assertFalse(c.closedToMe)
        assertEquals(ChatState.CLOSED, (chat(t).thread("tok", "t1", null, null) as ApiResult.Ok).value.state)
        val restricted = (chat(t).thread("tok", "t1", null, null) as ApiResult.Ok).value
        assertNull(restricted.child, "a restricted child's old conversation")
        assertTrue(restricted.closedToMe)
    }

    @Test
    fun blockedByMeIsNotTheNeutralClosedLineAndArchivedIs() = runSuspend {
        val t = FakeTransport(ok(thread(state = "closed", blocked = true)), ok(thread(archived = true)))
        val blocked = (chat(t).thread("tok", "t1", null, null) as ApiResult.Ok).value
        assertTrue(blocked.blockedByMe)
        assertFalse(blocked.closedToMe)
        assertTrue((chat(t).thread("tok", "t1", null, null) as ApiResult.Ok).value.closedToMe)
    }

    @Test
    fun cursorAndBeforeAreEncodedAndNeverSentTogether() = runSuspend {
        val t = FakeTransport(ok(thread()), ok(thread()))
        chat(t).thread("tok", "t1", "a b/c", null)
        chat(t).thread("tok", "t1", null, "m1")
        assertEquals("$base/t1?cursor=a%20b%2Fc", t.sent[0].url)
        assertEquals("$base/t1?before=m1", t.sent[1].url)
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)), chat(t).thread("tok", "t1", "c", "b"))
        assertEquals(2, t.sent.size)
    }

    @Test
    fun anIdTheAppWouldNotSendIsMissingAndNeverSent() = runSuspend {
        val t = FakeTransport()
        assertEquals(ApiResult.Failed(ApiError.NotFound), chat(t).thread("tok", "../x", null, null))
        assertEquals(ApiResult.Failed(ApiError.NotFound), chat(t).block("tok", "a b", true))
        assertEquals(ApiResult.Failed(ApiError.NotFound), chat(t).block("tok", "a".repeat(65), false))
        assertTrue(t.sent.isEmpty())
    }

    @Test
    fun theBlockBodyIsExactWithNoIdempotencyKeyAndIsSentOnce() = runSuspend {
        val t = FakeTransport(ok("""{"state":"closed","blockedByMe":true}"""), ok("""{"state":"open","blockedByMe":false}"""))
        assertEquals(ApiResult.Ok(BlockResult(ChatState.CLOSED, true)), chat(t).block("tok", "t1", true))
        assertEquals(ApiResult.Ok(BlockResult(ChatState.OPEN, false)), chat(t).block("tok", "t1", false))
        assertEquals("$base/t1/block", t.sent[0].url)
        assertEquals(HttpMethod.POST, t.sent[0].method)
        assertEquals("""{"action":"block"}""", t.sent[0].body)
        assertEquals("""{"action":"unblock"}""", t.sent[1].body)
        t.sent.forEach { r -> assertNull(r.headers.entries.firstOrNull { it.key.equals("Idempotency-Key", ignoreCase = true) }) }
        val failing = FakeTransport(status(503))
        assertTrue(chat(failing).block("tok", "t1", true) is ApiResult.Failed)
        assertEquals(1, failing.sent.size, "a block is never repeated by itself")
        val reads = FakeTransport(status(503))
        assertTrue(chat(reads).thread("tok", "t1", null, null) is ApiResult.Failed)
        assertEquals(1, reads.sent.size, "a polled read is never repeated by itself; the next tick is the retry")
    }

    @Test
    fun refusalsMapAsTheContractSays() = runSuspend {
        val cases = listOf(
            status(403) to ApiError.Forbidden(null),
            status(404) to ApiError.NotFound,
            status(409) to ApiError.Conflict(null),
            status(400) to ApiError.Invalid(null),
            status(429, headers = mapOf("Retry-After" to "60")) to ApiError.TooManyRequests(60),
        )
        cases.forEach { (answer, error) -> assertEquals(ApiResult.Failed(error), chat(FakeTransport(answer)).block("tok", "t1", false)) }
        assertEquals(ApiResult.Failed(ApiError.Forbidden(null)), chat(FakeTransport(status(403))).list("tok", false))
        assertEquals(ApiResult.Failed(ApiError.NotFound), chat(FakeTransport(status(404))).list("tok", false), "the add-on is off")
        assertEquals(ApiResult.Failed(ApiError.NotFound), chat(FakeTransport(status(404))).thread("tok", "t9", null, null), "another's conversation")
        val limited = FakeTransport(status(429, headers = mapOf("Retry-After" to "60")))
        assertEquals(ApiResult.Failed(ApiError.TooManyRequests(60)), chat(limited).list("tok", false))
    }

    @Test
    fun printingShowsIdsAndCountsNeverBodiesOrNames() = runSuspend {
        val t = FakeTransport(ok(list(row())), ok(thread()))
        val l = (chat(t).list("tok", false) as ApiResult.Ok).value
        val c = (chat(t).thread("tok", "t1", null, null) as ApiResult.Ok).value
        val all = listOf(l.toString(), l.threads.toString(), c.toString(), c.messages.toString(), c.with.toString(), c.child.toString())
        all.forEach { s ->
            listOf("Teacher One", "Child One", "See you then", "Hello", "Message removed", "monitored").forEach { assertFalse(it in s, "$it in $s") }
        }
        assertTrue("t1" in c.toString() && "2 messages" in c.toString())
    }

    private fun answer(features: String) = CapabilityAnswer.parse(
        """{"contract":{"version":1,"steps":["1.3"]},"minAppVersion":{"android":"0.1.0","ios":"0.1.0"},"role":"GUARDIAN",
        "features":{$features},"stepUp":{"proofs":["code"],"windowSeconds":300},"uploads":{"maxBytes":1048576,"maxFiles":3,"types":["application/pdf"]},
        "school":{"name":"S","timeZone":"America/Vancouver","locale":"en","currency":"CAD"}}""",
    )

    private fun source(t: FakeTransport, answer: CapabilityAnswer) =
        PlatformSource(api(t), { "tok" }, { CalendarDate(2026, 12, 7) }, capabilityFetcher = { ApiResult.Ok(answer) })

    @Test
    fun chatNeedsTheChatKeyAndABlockNeedsWriting() = runSuspend {
        val t = FakeTransport(ok(list()))
        val none = source(t, answer(""""inbox":{"read":true,"write":true}"""))
        none.capabilities()
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), none.chats())
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), none.chat("t1", null, null))
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), none.blockChat("t1", true))
        val reader = source(t, answer(""""chat":{"read":true,"write":false}"""))
        reader.capabilities()
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), reader.blockChat("t1", true))
        assertTrue(t.sent.isEmpty())
        assertTrue(reader.chats() is ApiResult.Ok)
        assertEquals(base, t.sent.single().url, "the list is read without contacts in 8a")
    }

    @Test
    fun onlyGuardiansGetChatAndPupilsAndStaffNever() {
        assertTrue(ChatGates.mayUse(Role.GUARDIAN, true))
        assertFalse(ChatGates.mayUse(Role.GUARDIAN, false))
        listOf(Role.STUDENT, Role.TEACHER, Role.STAFF, Role.PRINCIPAL, Role.VICE_PRINCIPAL, Role.BOARD, null).forEach {
            assertFalse(ChatGates.mayUse(it, true))
        }
        assertTrue(PlatformFeatures.CHAT in PlatformFeatures.WIRED)
        val engine = CapabilityEngine(answer(""""chat":{"read":true,"write":true}"""))
        assertTrue(engine.isVisibleFor(Role.GUARDIAN, Module.CHAT))
        Role.entries.filter { it != Role.GUARDIAN }.forEach { assertFalse(engine.isVisibleFor(it, Module.CHAT), "$it") }
        assertFalse(CapabilityEngine(answer(""""chat":{"read":true,"write":true}"""), com.starucation.core.capability.KillSwitches.of(Module.CHAT)).isVisibleFor(Role.GUARDIAN, Module.CHAT))
        Role.entries.forEach { assertEquals(it == Role.GUARDIAN, DemoSource.roleMayUse(it, Module.CHAT), "$it") }
    }

    @Test
    fun pollingWaitsStopsAfterThreeFailuresAndPausesOnRateLimits() {
        assertEquals(15_000L, ChatPolling.THREAD_MS)
        assertEquals(60_000L, ChatPolling.LIST_MS)
        assertEquals(15_000L, ChatPolling.nextDelay(ChatPolling.THREAD_MS, rateLimited = false))
        assertEquals(75_000L, ChatPolling.nextDelay(ChatPolling.THREAD_MS, rateLimited = true))
        assertEquals(120_000L, ChatPolling.nextDelay(ChatPolling.LIST_MS, rateLimited = true))
        assertFalse(ChatPolling.shouldStop(2))
        assertTrue(ChatPolling.shouldStop(3))
    }
}
