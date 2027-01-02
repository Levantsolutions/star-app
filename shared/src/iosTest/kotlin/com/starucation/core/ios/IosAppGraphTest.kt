package com.starucation.core.ios

import com.starucation.core.state.AppModel
import com.starucation.core.state.AppPlatform
import com.starucation.core.state.MINIMAL_DEMO
import com.starucation.core.state.RoutedTransport
import com.starucation.core.state.ScreenKind
import com.starucation.core.state.kind
import com.starucation.core.state.testPlatform
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** I8a (D-345): the iOS graph opens on Welcome with nothing saved, runs the demo, and keeps nothing on the phone. */
class IosAppGraphTest {
    private fun model(graph: IosAppGraph) = AppModel(
        graph, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined,
        testPlatform().let { AppPlatform(it.storeThread, it.clearConcern, it.schoolDay, demoEnabled = graph.offersDemo, now = it.now) },
    )

    @Test
    fun aStartFindsNoSessionAndTheDemoRuns() {
        val graph = IosAppGraph(MINIMAL_DEMO, MemoryDemoProgressStore(), "0.1.0")
        assertNull(graph.savedSession())
        assertFalse(graph.updateRequiredByConfig())
        val m = model(graph)
        assertEquals(ScreenKind.WELCOME, m.screen.value.kind())
        m.openDemo()
        assertEquals(ScreenKind.DEMO_PICKER, m.screen.value.kind())
        m.startDemo("arabic-guardian")
        assertEquals(ScreenKind.DEMO, m.screen.value.kind())
    }

    @Test
    fun aBuildWithoutTheDemoNeverOpensIt() {
        val graph = IosAppGraph(null, MemoryDemoProgressStore(), "0.1.0")
        assertFalse(graph.offersDemo)
        val m = model(graph)
        m.openDemo()
        assertEquals(ScreenKind.WELCOME, m.screen.value.kind())
    }

    @Test
    fun aDatasetThatDoesNotParseIsNoDemo() {
        for (text in listOf("", "{", "[]", "{\"schema\":1}")) {
            val graph = IosAppGraph(text, MemoryDemoProgressStore(), "0.1.0")
            assertFalse(graph.offersDemo, text)
            val m = model(graph)
            m.openDemo()
            assertEquals(ScreenKind.WELCOME, m.screen.value.kind())
        }
    }

    @Test
    fun oneTransportServesTheRun() {
        // R2's L1 on #267: the graph keeps one transport, as Android's does, however often the model asks for the API.
        var made = 0
        val graph = IosAppGraph(MINIMAL_DEMO, MemoryDemoProgressStore(), "0.1.0", transport = { made++; RoutedTransport() })
        assertEquals(0, made)
        graph.api()
        graph.api()
        assertEquals(1, made)
    }

    @Test
    fun theKeychainSeamKeepsNothingUntilI5d() {
        val store = IosAppGraph(MINIMAL_DEMO, MemoryDemoProgressStore(), "0.1.0").secureStore("session")
        assertFalse(store.put("sessions", "x"))
        assertNull(store.readWords("sessions"))
        assertFalse(store.delete("sessions"))
        assertFalse(store.clearStore())
    }

    @Test
    fun theDemoProgressLivesInMemoryOnly() {
        val store = MemoryDemoProgressStore()
        assertNull(store.load())
        store.save("{}")
        assertEquals("{}", store.load())
        store.clear()
        assertNull(store.load())
        // A new store (the next launch) starts empty: nothing was written anywhere.
        assertNull(MemoryDemoProgressStore().load())
        assertTrue(IosAppGraph(MINIMAL_DEMO, store, "0.1.0").offersDemo)
    }
}
