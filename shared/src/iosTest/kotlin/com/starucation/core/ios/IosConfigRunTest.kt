package com.starucation.core.ios

import com.starucation.core.api.ApiResult
import com.starucation.core.host.ApiHost
import com.starucation.core.net.HttpRequest
import com.starucation.core.net.HttpResponse
import com.starucation.core.net.HttpTransport
import com.starucation.core.runSuspend
import com.starucation.core.state.AppModel
import com.starucation.core.state.MINIMAL_DEMO
import com.starucation.core.state.Screen
import com.starucation.core.state.testPlatform
import com.starucation.core.update.ConfigVersion
import com.starucation.core.update.PinnedKey
import com.starucation.core.update.PinnedKeys
import com.starucation.core.update.StoredConfig
import com.starucation.core.update.UpdateOutcome
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.io.files.Path
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * I6b (D-334, the liaison's conditions): the launch and foreground run never asks anything in a build with no pinned
 * keys, runs one at a time and never waits; the graph reads the update-required state and the demo from a verified
 * stored config only, and a run while a demo is open changes nothing it shows.
 */
class IosConfigRunTest {
    private val keys = PinnedKeys("dev", mapOf("k1" to PinnedKey(1, ByteArray(32) { 1 })))
    private val sent = mutableListOf<HttpRequest>()
    private val transport = object : HttpTransport {
        override suspend fun execute(request: HttpRequest): HttpResponse {
            sent += request
            return HttpResponse(500)
        }
    }

    private fun store() = IosConfigStore(Path(SystemTemporaryDirectory, "config-run-" + Random.nextLong().toULong()))

    private fun keyed(store: IosConfigStore, over: HttpTransport = transport) = IosConfigRun({
        IosConfigUpdate.create(over, ApiHost.production, "0.1.0", keys, { _, _, _ -> true }, store, nowMillis = { NOW })
    }, Dispatchers.Unconfined)

    private fun graph(run: IosConfigRun) = IosAppGraph(MINIMAL_DEMO, MemoryDemoProgressStore(), "0.1.0", config = run)

    private fun payload(ios: String = "0.1.0", kid: String = "k1", env: String = "dev") =
        """{"v":1,"typ":"starucation.app-config","env":"$env","kid":"$kid","epoch":1,"seq":1,""" +
            """"issuedAt":"2026-12-01T00:00:00Z","expiresAt":"2027-12-31T00:00:00Z",""" +
            """"minAppVersion":{"android":"0.1.0","ios":"$ios"},"contractVersion":"1","strings":{},"kill":{}}"""

    private fun stored(text: String, demo: String? = OTHER_DEMO) = StoredConfig(ConfigVersion(1, 1), text, demo)

    @Test
    // runBlocking, not runSuspend: the app's run answers on Dispatchers.Default, so the test waits for it (run 53169764411)
    fun theAppsOwnRunHasNoKeysAsksNothingAndUsesNothingStored() = runBlocking<Unit> {
        // The app's one run (IosConfig.run): unpinned, so the run ends with no summary and there is nothing to read.
        assertNull(IosConfig.run.refresh().await())
        assertNull(IosConfig.run.verified())
        val g = IosAppGraph(MINIMAL_DEMO, MemoryDemoProgressStore(), "0.1.0")
        assertFalse(g.updateRequiredByConfig())
        assertEquals(RIVER, schoolOf(g))
    }

    @Test
    fun withNoPinnedKeysTheRunReachesTheUpdateAndTheFetchIsNeverCalled() = runSuspend {
        // The same refresh, with keys, does reach the fetch: so what keeps the request away is the missing keys alone.
        val withKeys = keyed(store())
        assertEquals(UpdateOutcome.FAILED, withKeys.refresh().await()?.outcome)
        assertEquals(1, sent.size)
        sent.clear()
        val none = IosConfigRun({ IosConfigUpdate.create(transport, ApiHost.production, "0.1.0", null, { _, _, _ -> true }, store()) },
            Dispatchers.Unconfined)
        assertNull(none.refresh().await())
        assertNull(none.verified())
        assertTrue(sent.isEmpty(), "no pinned keys: no request")
    }

    @Test
    fun aSecondRunWhileOneIsGoingAsksNothingAndTheCallerNeverWaits() = runSuspend {
        val gate = CompletableDeferred<Unit>()
        val held = object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse {
                sent += request
                gate.await()
                return HttpResponse(500)
            }
        }
        val run = keyed(store(), held)
        val first = run.refresh()  // returns at once, its run waiting on the network
        assertFalse(first.isCompleted)
        assertEquals(1, sent.size)
        assertNull(run.refresh().await(), "a second run while one is going is skipped")
        assertEquals(1, sent.size)
        gate.complete(Unit)
        assertEquals(UpdateOutcome.FAILED, first.await()?.outcome)
    }

    @Test
    // runBlocking, not runSuspend: eight threads are awaited (run 53169764411)
    fun everyGraphSharesTheProcesssOneRunAndItsOneUpdate() = runBlocking<Unit> {
        val first = IosAppGraph(MINIMAL_DEMO, MemoryDemoProgressStore(), "0.1.0")
        val second = IosAppGraph(MINIMAL_DEMO, MemoryDemoProgressStore(), "0.1.0")
        assertSame(IosConfig.run, first.config)
        assertSame(first.config, second.config)
        // Made once on first use, even when two threads ask at once: one update, so one lock and one store.
        val run = keyed(store())
        val made = coroutineScope { List(8) { async(Dispatchers.Default) { run.update } }.awaitAll() }
        made.forEach { assertSame(made.first(), it) }
    }

    @Test
    fun aLaunchAsksTwiceAndRunsOnce() = runSuspend {
        // The process start and the first activation ask at once: the second finds the first's run going.
        val gate = CompletableDeferred<Unit>()
        val held = object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse {
                sent += request
                gate.await()
                return HttpResponse(304)
            }
        }
        val s = store()
        s.commit(stored(payload()))
        s.updateState { it.copy(etag = "e1") }
        val run = keyed(s, held)
        val atStart = run.refresh()
        assertNull(run.refresh().await(), "the first activation's ask, while the start's run is going")
        gate.complete(Unit)
        assertEquals(UpdateOutcome.UP_TO_DATE, atStart.await()?.outcome)
        // Asked again once that run has ended, the update is not due: still one request in all.
        assertNull(run.refresh().await())
        assertEquals(1, sent.size)
        assertEquals(3, run.asked())
    }

    @Test
    fun aVerifiedConfigAsksForANewerAppAndGivesItsDemo() {
        val s = store()
        s.commit(stored(payload(ios = "9.0.0")))
        val g = graph(keyed(s))
        assertTrue(g.updateRequiredByConfig())
        assertEquals(LAKE, schoolOf(g))
    }

    @Test
    fun aVerifiedConfigForThisVersionAsksNothing() {
        val s = store()
        s.commit(stored(payload(ios = "0.1.0")))
        assertFalse(graph(keyed(s)).updateRequiredByConfig())
    }

    @Test
    fun aStoreHoldingNoneGivesTheBundledDemoAndFalse() {
        val g = graph(keyed(store()))
        assertFalse(g.updateRequiredByConfig())
        assertEquals(RIVER, schoolOf(g))
    }

    @Test
    fun aDamagedConfigGivesTheBundledDemoAndFalse() {
        val s = store()
        s.commit(stored("{ not a config"))
        val g = graph(keyed(s))
        assertFalse(g.updateRequiredByConfig())
        assertEquals(RIVER, schoolOf(g))
    }

    @Test
    fun aRefusedConfigGivesTheBundledDemoAndFalse() {
        // A key this build does not pin, another environment, and a version rolled back (blocked): each refused.
        for (text in listOf(payload(ios = "9.0.0", kid = "k2"), payload(ios = "9.0.0", env = "prod"))) {
            val s = store()
            s.commit(stored(text))
            val g = graph(keyed(s))
            assertFalse(g.updateRequiredByConfig(), text)
            assertEquals(RIVER, schoolOf(g), text)
        }
        val s = store()
        s.commit(stored(payload(ios = "9.0.0")))
        s.updateState { it.copy(blocked = setOf(ConfigVersion(1, 1))) }
        val g = graph(keyed(s))
        assertFalse(g.updateRequiredByConfig())
        assertEquals(RIVER, schoolOf(g))
    }

    @Test
    fun aVerifiedConfigWhoseDemoDoesNotParseGivesTheBundledDemo() {
        val s = store()
        s.commit(stored(payload(ios = "9.0.0"), demo = "{ not a demo"))
        val g = graph(keyed(s))
        assertTrue(g.updateRequiredByConfig(), "the config itself is verified")
        assertEquals(RIVER, schoolOf(g))
    }

    @Test
    fun aRunWhileADemoIsOpenChangesNothingItShows() = runSuspend {
        val s = store()
        val g = graph(keyed(s))
        val model = AppModel(g, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, testPlatform())
        model.startDemo("river-guardian")
        val open = assertNotNull(model.screen.value as? Screen.Demo)
        // A verified config with another demo lands while the demo is open.
        s.commit(stored(payload()))
        assertEquals(RIVER, (open.source.me() as ApiResult.Ok).value.schoolName, "the open demo keeps what it showed")
        // The next demo started reads the new one, as on Android.
        model.startDemo("river-guardian")
        val next = assertNotNull(model.screen.value as? Screen.Demo)
        assertEquals(LAKE, (next.source.me() as ApiResult.Ok).value.schoolName)
    }

    private fun schoolOf(g: IosAppGraph) = g.demoDataset().school("river").name

    private companion object {
        const val NOW = 1_800_000_000_000L
        const val RIVER = "Starucation River School"
        const val LAKE = "Starucation Lake School"
        val OTHER_DEMO = MINIMAL_DEMO.replace(RIVER, LAKE)
    }
}
