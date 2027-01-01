package com.starucation.core.ios

import com.starucation.core.api.ApiError
import com.starucation.core.api.SignInAnswer
import com.starucation.core.net.HttpMethod
import com.starucation.core.net.HttpRequest
import com.starucation.core.net.NetworkUnavailable
import com.starucation.core.state.MINIMAL_DEMO
import com.starucation.core.state.RoutedTransport
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame

/**
 * I8b1a (D-339): no request leaves an iOS build until the owner says yes. The app's transport is the held one, which
 * opens nothing, and the graph's own default reaches it with no fake in between.
 */
class IosRequestHoldTest {
    @Test
    fun theSwitchIsOffAndTheAppsTransportIsTheHeldOne() {
        assertFalse(IOS_REQUESTS_ALLOWED)
        assertSame<Any>(HeldTransport, StarCoreBridge.transport())
    }

    @Test
    fun theHeldTransportSendsNothingAndAnswersNoNetwork() = runBlocking<Unit> {
        assertFailsWith<NetworkUnavailable> {
            HeldTransport.execute(HttpRequest(HttpMethod.POST, "https://app.starucation.com/api/mobile/v1/auth/login", emptyMap()))
        }
    }

    @Test
    fun aSignInOverTheGraphsOwnDefaultIsRefusedAsOffline() = runBlocking<Unit> {
        // The graph as the app makes it: its default transport, no fake.
        val api = IosAppGraph(MINIMAL_DEMO, MemoryDemoProgressStore(), "0.1.0").api()
        assertEquals(SignInAnswer.Failed(ApiError.Offline), api.signIn("demo@example.invalid", "not-a-password"))
    }

    @Test
    fun aFakeTransportStillReachesTheGraphThroughItsParameter() {
        var made = 0
        val graph = IosAppGraph(MINIMAL_DEMO, MemoryDemoProgressStore(), "0.1.0", transport = { made++; RoutedTransport() })
        graph.api()
        assertEquals(1, made)
    }
}
