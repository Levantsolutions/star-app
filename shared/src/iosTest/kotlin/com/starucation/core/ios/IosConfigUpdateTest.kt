package com.starucation.core.ios

import com.starucation.core.host.ApiHost
import com.starucation.core.net.HttpMethod
import com.starucation.core.net.HttpRequest
import com.starucation.core.net.HttpResponse
import com.starucation.core.net.HttpTransport
import com.starucation.core.runSuspend
import com.starucation.core.update.PinnedKey
import com.starucation.core.update.PinnedKeys
import com.starucation.core.update.UpdateOutcome
import kotlinx.io.files.Path
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** I6 (D-325): the launch and foreground update asks Android's question of Android's host and route, and no other. */
class IosConfigUpdateTest {
    private val keys = PinnedKeys("dev", mapOf("k1" to PinnedKey(1, ByteArray(32) { 1 })))
    private val sent = mutableListOf<HttpRequest>()
    private var status = 500
    private val transport = object : HttpTransport {
        override suspend fun execute(request: HttpRequest): HttpResponse {
            sent += request
            return HttpResponse(status)
        }
    }

    private fun store() = IosConfigStore(Path(SystemTemporaryDirectory, "config-update-" + Random.nextLong().toULong()))

    @Test
    fun aBuildWithNoPinnedKeysNeverFetches() = runSuspend {
        val update = IosConfigUpdate.create(transport, ApiHost.production, "0.1.0", null, { _, _, _ -> true }, store())
        assertFalse(update.due())
        assertNull(update.runIfDue())
        assertTrue(sent.isEmpty())
    }

    @Test
    fun aDueUpdateAsksTheConfigRouteOfTheBuildsHostWithAndroidsHeaders() = runSuspend {
        val update = IosConfigUpdate.create(transport, ApiHost.production, "0.1.0", keys, { _, _, _ -> true }, store(),
            nowMillis = { 1_800_000_000_000 })
        assertTrue(update.due())  // none succeeded in the last day
        assertEquals(UpdateOutcome.FAILED, update.runIfDue()?.outcome)
        val r = sent.single()
        assertEquals(HttpMethod.GET, r.method)
        assertEquals(ApiHost.PRODUCTION + "/api/public/app-config", r.url)
        assertEquals(mapOf("Accept" to "application/json", "X-App-Version" to "0.1.0"), r.headers)
        assertNull(r.body)
        assertTrue(update.due())  // a failed run leaves it due, for the next launch or foreground
    }

    @Test
    fun aRunThatThrowsFailsOnlyThatRun() = runSuspend {
        val throwing = object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse = error("no network")
        }
        val update = IosConfigUpdate.create(throwing, ApiHost.production, "0.1.0", keys, { _, _, _ -> true }, store())
        assertEquals(UpdateOutcome.FAILED, update.runIfDue()?.outcome)
    }
}
