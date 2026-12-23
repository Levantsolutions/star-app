package com.starucation.core.offline

import com.starucation.core.FakeTransport
import com.starucation.core.api.ParserFuzz
import com.starucation.core.json.parseObject
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.MobileApi
import com.starucation.core.capability.Module
import com.starucation.core.data.Lesson
import com.starucation.core.data.PlatformSource
import com.starucation.core.data.SchoolDataSource
import com.starucation.core.data.TodayItem
import com.starucation.core.data.TodaySnapshot
import com.starucation.core.host.ApiHost
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Money
import com.starucation.core.model.NotificationItem
import com.starucation.core.model.NotificationPage
import com.starucation.core.model.NotificationRoute
import com.starucation.core.runSuspend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class OfflineSourceTest {
    private class Memory : OfflineStore {
        val saved = mutableMapOf<String, String>()
        override fun read(name: String) = saved[name]
        override fun write(name: String, value: String) { saved[name] = value }
        override fun clear() = saved.clear()
    }

    /** A data source whose Today and notifications answers the test sets; every other call is never made. */
    private class Live : SchoolDataSource by PlatformSource(
        MobileApi(FakeTransport(), ApiHost.production, "0.1.0", delay = {}), { "t" }, { CalendarDate(2026, 12, 7) },
    ) {
        var today: ApiResult<TodaySnapshot> = ApiResult.Failed(ApiError.Offline)
        var notes: ApiResult<NotificationPage> = ApiResult.Failed(ApiError.Offline)
        var signed = 0
        override suspend fun today(childId: String?) = today
        override suspend fun notifications(before: String?, limit: Int, unreadOnly: Boolean) = notes
        override suspend fun sign(id: String): ApiResult<Unit> { signed++; return ApiResult.Failed(ApiError.Offline) }
    }

    private val snapshot = TodaySnapshot(
        CalendarDate(2026, 12, 7),
        listOf(
            TodayItem(TodayItem.Kind.TO_PAY, "f1", "Term 2 tuition", null, due = CalendarDate(2026, 12, 21), amount = Money(370000, "CAD"), target = Module.FEES),
            TodayItem(TodayItem.Kind.UNREAD_MESSAGES, "m", "", null, count = 2, target = Module.MESSAGES),
        ),
        listOf(Lesson("09:25", "10:10", "Science", "Lab 2", null)),
    )

    private fun note(i: Int) = NotificationItem("n$i", "general", "Note $i", null, null, "2026-12-0${1 + i % 9}T10:00:00Z")

    /**
     * A damaged saved copy (D-184): every D-146 hostile variant of the stamp and of the copy inside it. Offline, the
     * reader answers (the copy, or the offline failure as if there were none), never throws.
     */
    @Test
    fun aDamagedCopyIsNeverThrownBack() = runSuspend {
        val live = Live(); val store = Memory(); val source = OfflineSource(live, store) { 1L }
        live.today = ApiResult.Ok(snapshot)
        live.notes = ApiResult.Ok(NotificationPage(listOf(note(1).copy(link = "/x")), unread = 1, next = null))
        source.today("c1"); source.notifications(null, 50, false)
        live.today = ApiResult.Failed(ApiError.Offline); live.notes = ApiResult.Failed(ApiError.Offline)
        // Each entry the reader keeps, and the read that reads it back.
        val reads: Map<String, suspend () -> ApiResult<*>> = mapOf(
            "today:c1" to { source.today("c1") },
            "today:latest" to { source.today(null) },
            "notifications" to { source.notifications(null, 50, false) },
        )
        assertEquals(reads.keys, store.saved.keys, "the entries the reader keeps")
        val saved = store.saved.toMap()
        for ((name, read) in reads) {
            // The undamaged copy reads back, so the variants below reach the decoder.
            store.saved.clear(); store.saved[name] = saved.getValue(name)
            assertIs<ApiResult.Ok<*>>(read(), "$name: the undamaged copy")
            val stamped = saved.getValue(name)
            val inner = parseObject(stamped)
            val body = (inner["body"] as JsonPrimitive).content
            val variants = ParserFuzz.variants(stamped) + ParserFuzz.variants(body).map { JsonObject(inner + ("body" to JsonPrimitive(it))).toString() }
            for ((i, text) in variants.withIndex()) {
                store.saved.clear(); store.saved[name] = text
                try {
                    read()
                } catch (e: Throwable) {
                    fail("$name: variant $i threw ${e::class.simpleName}: ${text.take(200)}")
                }
            }
        }
    }

    @Test
    fun savesTodayAndShowsItOfflineWithItsTime() = runSuspend {
        val live = Live(); val store = Memory(); var clock = 1_000L
        val source = OfflineSource(live, store) { clock }
        live.today = ApiResult.Ok(snapshot)
        assertEquals(snapshot, (source.today("c1") as ApiResult.Ok).value)
        assertNull(source.savedAt)

        clock = 5_000L
        live.today = ApiResult.Failed(ApiError.Offline)
        assertEquals(snapshot, (source.today("c1") as ApiResult.Ok).value)
        assertEquals(1_000L, source.savedAt)
    }

    @Test
    fun eachChildHasItsOwnCopy() = runSuspend {
        val live = Live(); val source = OfflineSource(live, Memory()) { 1L }
        live.today = ApiResult.Ok(snapshot)
        source.today("c1")
        live.today = ApiResult.Failed(ApiError.Offline)
        assertIs<ApiResult.Failed>(source.today("c2"))
    }

    @Test
    fun aRefusalNeverFallsBackToTheCopy() = runSuspend {
        val live = Live(); val source = OfflineSource(live, Memory()) { 1L }
        live.today = ApiResult.Ok(snapshot)
        source.today(null)
        live.today = ApiResult.Failed(ApiError.SignInAgain)
        assertEquals(ApiError.SignInAgain, (source.today(null) as ApiResult.Failed).error)
        live.today = ApiResult.Failed(ApiError.Forbidden(null))
        assertIs<ApiResult.Failed>(source.today(null))
    }

    @Test
    fun keepsOnlyTheLastFiftyNotificationsAndOnlyTheFirstPage() = runSuspend {
        val live = Live(); val store = Memory(); val source = OfflineSource(live, store) { 1L }
        live.notes = ApiResult.Ok(NotificationPage((1..60).map(::note), unread = 3, next = "cursor"))
        source.notifications(null, 60, false)
        live.notes = ApiResult.Failed(ApiError.Offline)
        val page = (source.notifications(null, 60, false) as ApiResult.Ok).value
        assertEquals(50, page.items.size)
        assertEquals(3, page.unread)
        assertNull(page.next)
        assertIs<ApiResult.Failed>(source.notifications("cursor", 20, false))
        assertIs<ApiResult.Failed>(source.notifications(null, 20, true))
    }

    @Test
    fun theSavedCopyKeepsEachRouteThroughTheSameChecks() = runSuspend {
        val live = Live(); val source = OfflineSource(live, Memory()) { 1L }
        val routed = note(1).copy(route = NotificationRoute("event", "e1"))
        val bare = note(2).copy(link = "/portal")
        live.notes = ApiResult.Ok(NotificationPage(listOf(routed, bare), unread = 2, next = null))
        source.notifications(null, 20, false)
        live.notes = ApiResult.Failed(ApiError.Offline)
        val page = (source.notifications(null, 20, false) as ApiResult.Ok).value
        assertEquals(listOf(routed, bare), page.items)
    }

    @Test
    fun actionsAreNeverAnsweredFromTheCopy() = runSuspend {
        val live = Live(); val source = OfflineSource(live, Memory()) { 1L }
        assertIs<ApiResult.Failed>(source.sign("d1"))
        assertEquals(1, live.signed)
    }

    @Test
    fun wipeLeavesNothingBehind() = runSuspend {
        val live = Live(); val store = Memory(); val source = OfflineSource(live, store) { 1L }
        live.today = ApiResult.Ok(snapshot)
        source.today(null)
        assertTrue(store.saved.isNotEmpty())
        source.wipe()
        assertTrue(store.saved.isEmpty())
        live.today = ApiResult.Failed(ApiError.Offline)
        assertIs<ApiResult.Failed>(source.today(null))
    }

    @Test
    fun aDamagedCopyIsIgnored() = runSuspend {
        val live = Live(); val store = Memory(); val source = OfflineSource(live, store) { 1L }
        store.saved["today:-"] = "not json"
        assertIs<ApiResult.Failed>(source.today(null))
    }

    @Test
    fun aColdStartWithNoChildChosenShowsTheLatestToday() = runSuspend {
        val live = Live(); val store = Memory(); var clock = 1_000L
        val source = OfflineSource(live, store) { clock }
        live.today = ApiResult.Ok(snapshot)
        source.today("c1")
        clock = 9_000L
        live.today = ApiResult.Failed(ApiError.Offline)
        assertEquals(snapshot, (source.today(null) as ApiResult.Ok).value, "STATE-1: the children list could not be read")
        assertEquals(1_000L, source.savedAt)
    }

    @Test
    fun aMissingCopyNeverShowsAnotherOnesTime() = runSuspend {
        val live = Live(); val source = OfflineSource(live, Memory()) { 1_000L }
        live.today = ApiResult.Ok(snapshot)
        source.today("c1")
        live.today = ApiResult.Failed(ApiError.Offline)
        source.today("c1")
        assertEquals(1_000L, source.savedAt)
        assertIs<ApiResult.Failed>(source.today("c2"))
        assertNull(source.savedAt, "STATE-13: no copy for c2, so no time")
    }

    /** Runs at once but counts how often work was sent to it. */
    private class Counting : StoreThread {
        var sent = 0
        override suspend fun <T> run(block: () -> T): T { sent++; return block() }
    }

    @Test
    fun theStoresWorkRunsWhereItIsSent() = runSuspend {
        // PERF-6: on the phone the encrypt, write, read and decrypt go to the IO threads, not the main thread.
        val live = Live(); val io = Counting(); val source = OfflineSource(live, Memory(), io = io) { 1L }
        live.today = ApiResult.Ok(snapshot)
        source.today("c1")
        val afterSave = io.sent
        assertTrue(afterSave > 0, "saving went to the given thread")
        live.today = ApiResult.Failed(ApiError.Offline)
        assertEquals(snapshot, (source.today("c1") as ApiResult.Ok).value)
        assertTrue(io.sent > afterSave, "reading the copy went there too")
    }
}
