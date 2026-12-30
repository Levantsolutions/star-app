package com.starucation.core.state

import com.starucation.core.PLATFORM
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.demo.DemoProgressStore
import com.starucation.core.fees.CheckoutMemory
import com.starucation.core.host.ApiHost
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.net.HttpRequest
import com.starucation.core.net.HttpResponse
import com.starucation.core.net.HttpTransport
import com.starucation.core.offline.OfflineStore
import com.starucation.core.offline.StoreThread
import com.starucation.core.api.MobileApi
import com.starucation.core.api.Refusal
import com.starucation.core.session.AccountRefusals
import com.starucation.core.session.KeyWindows
import com.starucation.core.session.SchoolLearning
import com.starucation.core.session.AppServices
import com.starucation.core.session.SessionEnd
import com.starucation.core.session.LockedSession
import com.starucation.core.session.Refusals
import com.starucation.core.session.SchoolSession
import com.starucation.core.session.SessionLock
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable

/** Far in the future: 2100-01-01. */
internal const val FUTURE = 4_102_444_800_000L

internal fun demoSession(token: String = "T", id: String = "u1") =
    SchoolSession(ApiHost.production, token, FUTURE, Me(id, "Demo Person", Role.GUARDIAN, "River School", null, "river"))

/** Answers each request by the end of its path; anything not set gets a 503. */
internal class RoutedTransport : HttpTransport {
    val routes = mutableMapOf<String, ArrayDeque<HttpResponse>>()
    val sent = mutableListOf<String>()

    fun answer(pathEnd: String, vararg answers: HttpResponse) {
        routes.getOrPut(pathEnd) { ArrayDeque() }.addAll(answers)
    }

    override suspend fun execute(request: HttpRequest): HttpResponse {
        sent += request.url
        val path = request.url.substringBefore('?')
        val key = routes.keys.firstOrNull { path.endsWith(it) && routes.getValue(it).isNotEmpty() }
        return key?.let { routes.getValue(it).removeFirst() } ?: HttpResponse(503, PLATFORM)
    }
}

/** The app lock: sealed or not, and the key open or closed (D-142). Only what the state machine reads. */
internal class FakeLock(private val log: MutableList<String> = mutableListOf(), private val onLog: () -> Unit = {}) : SessionLock {
    var sealed = false
    var keyOpen = true
    var session: SchoolSession? = null
    var closed = 0
    override fun lockedSession(): LockedSession? =
        session?.takeIf { sealed && !keyOpen }?.let { LockedSession(it.me.role, it.expiresAtMillis, Refusals.tokenKey(it.token)) }
    override fun sealsSession() = sealed
    override fun closeLock() { log += "closeLock"; onLog(); keyOpen = false; closed++ }
    override val closes: Int get() = closed
    override fun forgetLockedSession(onlyFor: String?) { log += "forgetLockedSession"; onLog(); sealed = false; session = null }
    override fun forgetLockedAccount(onlyFor: String?) { log += "forgetLockedAccount"; onLog(); sealed = false; session = null }
    override fun noteSessionEnd(tokenKey: String, cause: SessionEnd.Cause, refusal: Refusal?, account: String?) {
        log += "tell:$cause"
        onLog()
    }
    override fun prepareLock() { log += "prepareLock"; onLog() }
    override val windows: KeyWindows = object : KeyWindows {
        override fun opened(window: SessionLock.Window) { log += "windows:opened"; onLog() }
        override fun closed(window: SessionLock.Window) { log += "windows:closed"; onLog() }
        override fun keep(window: SessionLock.Window, on: Boolean): Boolean { log += "windows:keep"; onLog(); return on }
        override fun recheck() { log += "windows:recheck"; onLog() }
    }
}

/** The app graph, in memory (D-133): the saved session, the lock, the demo and the platform's answers. */
internal class FakeServices(saved: SchoolSession? = null, var updateRequired: Boolean = false) : AppServices {
    val transport = RoutedTransport()
    /** Every call that saves, clears, wipes or tells, in order: the sign-out and clearing order is pinned by it. */
    val events = mutableListOf<String>()
    /** The screen at each of [events]' calls, when a test sets [screenNow] (D-208: the screen moves before the wipe). */
    val screens = mutableListOf<String>()
    var screenNow: () -> String = { "" }
    val lock = FakeLock(events) { screens += screenNow() }
    var stored: SchoolSession? = saved
    override val host = ApiHost.production
    override val demoProgress = DemoProgress(object : DemoProgressStore {
        override fun load(): String? = null
        override fun save(json: String) = Unit
        override fun clear() = Unit
    })
    override fun api() = MobileApi(transport, host, "0.1.0", delay = {})
    override fun updateRequiredByConfig() = updateRequired
    override fun demoDataset() = DemoDataset.parse(MINIMAL_DEMO)
    override fun savedSession(): SchoolSession? = if (lock.sealed && !lock.keyOpen) null else stored
    override fun saveSession(s: SchoolSession) { events += "save"; screens += screenNow(); stored = s; lock.session = s }
    override fun clearSession(token: String) { events += "clear"; screens += screenNow(); if (stored?.token == token) stored = null }
    override fun signOut(s: SchoolSession) { events += "signOut"; screens += screenNow(); stored = null; lock.session = null; lock.sealed = false }
    override fun dropRefusedSession(person: String?) { events += "dropRefused"; screens += screenNow(); stored = null }
    override fun offlineStore(s: SchoolSession): OfflineStore = object : OfflineStore {
        override fun read(name: String): String? = null
        override fun write(name: String, value: String) = Unit
        override fun clear() = Unit
    }
    override fun checkoutMemory(s: SchoolSession): CheckoutMemory = CheckoutMemory.None
    override val sessionLock: SessionLock get() = lock
    override val schoolLearning: SchoolLearning = SchoolLearning { _, _ -> events += "learn"; screens += screenNow() }
    override val accountRefusals: AccountRefusals = object : AccountRefusals {
        override fun drop(account: String?) { events += "drop"; screens += screenNow(); stored = null }
        override fun forgetChild(account: String) { events += "forgetChild"; screens += screenNow() }
        override fun mark(account: String, vararg others: String?) { events += "mark"; screens += screenNow() }
    }
    override suspend fun awaitSignOutsSettled() = Unit
}

/** What a test's app gives the model: nothing is moved off the caller's thread. */
internal fun testPlatform(concernClears: MutableList<Unit> = mutableListOf()) = AppPlatform(
    storeThread = object : StoreThread { override suspend fun <T> run(block: () -> T): T = block() },
    clearConcern = { concernClears += Unit },
    schoolDay = { _, _ -> CalendarDate(2026, 12, 29) },
    demoEnabled = true,
    now = { 1_798_529_400_000L },
)

/** A dispatcher that holds every task until [runAll]: a start whose reads have not come back is still Starting. */
internal class HeldDispatcher : CoroutineDispatcher() {
    private val tasks = ArrayDeque<Runnable>()
    override fun dispatch(context: CoroutineContext, block: Runnable) { tasks += block }
    fun runAll() { while (tasks.isNotEmpty()) tasks.removeFirst().run() }
}
