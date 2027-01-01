package com.starucation.core.ios

import com.starucation.core.model.Role
import com.starucation.core.ok
import com.starucation.core.state.MINIMAL_DEMO
import com.starucation.core.state.RoutedTransport
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * I8b1 (D-338): the platform's part of sign-out and the pending sign-outs' retry, over the graph's transport: the held
 * one while IOS_REQUESTS_ALLOWED is false (D-339), so nothing is sent and each token stays pending. Each test builds
 * its own run; a fake transport only shows that a confirmed sign-out drops its token.
 */
class IosSignOutTest {
    private val stores = MemorySecureStores()

    private fun run() = IosSessionRun(stores::store)

    /** The graph over the process's own default transport, StarCoreBridge.transport(): held while the switch is off. */
    private fun heldGraph(run: IosSessionRun) = IosAppGraph(MINIMAL_DEMO, MemoryDemoProgressStore(), "0.1.0", sessions = run)

    private fun fakeGraph(run: IosSessionRun, transport: RoutedTransport) =
        IosAppGraph(MINIMAL_DEMO, MemoryDemoProgressStore(), "0.1.0", transport = { transport }, sessions = run)

    @Test
    fun aSignOutOverTheHeldTransportSendsNothingAndKeepsItsToken() = runBlocking<Unit> {
        assertFalse(IOS_REQUESTS_ALLOWED)
        val a = demoSession("a", role = Role.STUDENT)
        val shared = run()
        val g = heldGraph(shared)
        g.saveSession(a)
        g.signOut(a)
        g.awaitSignOutsSettled()
        assertEquals(listOf(a.token), shared.store.pendingTokens(), "offline: kept for the next start (D-030)")
        assertEquals(null, g.savedSession())
    }

    @Test
    fun aConfirmedSignOutUnregistersTheDeviceEndsTheSessionsAndDropsItsToken() = runBlocking<Unit> {
        val a = demoSession("a")
        val transport = RoutedTransport().apply {
            answer("/mobile/device", ok("{}"))
            answer("/auth/native/sign-out", ok("{}"))
        }
        val shared = run()
        val g = fakeGraph(shared, transport)
        g.saveSession(a)
        g.signOut(a)
        g.awaitSignOutsSettled()
        assertEquals(2, transport.sent.size)
        assertTrue(transport.sent[0].endsWith("/api/v1/mobile/device"), "the device first, while the token still works")
        assertTrue(transport.sent[1].endsWith("/api/auth/native/sign-out"))
        assertEquals(emptyList(), shared.store.pendingTokens())
    }

    @Test
    fun thePendingSignOutsAreRetriedOnceForTheRunAndHeldTheyStayPending() = runBlocking<Unit> {
        val shared = run()
        assertTrue(shared.store.keepPending("t1"))
        val g = heldGraph(shared)
        g.retryPendingSignOut()
        g.retryPendingSignOut()
        heldGraph(shared).retryPendingSignOut()
        g.awaitSignOutsSettled()
        assertEquals(listOf("t1"), shared.store.pendingTokens(), "offline over the held transport: still pending")
        val transport = RoutedTransport().apply { answer("/auth/native/sign-out", ok("{}"), ok("{}")) }
        val other = IosSessionRun(MemorySecureStores()::store)
        assertTrue(other.store.keepPending("t2"))
        val f = fakeGraph(other, transport)
        f.retryPendingSignOut()
        f.retryPendingSignOut()
        f.awaitSignOutsSettled()
        assertEquals(1, transport.sent.size, "once for the run, whichever window asks")
        assertEquals(emptyList(), other.store.pendingTokens())
    }
}
