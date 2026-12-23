package com.starucation.core.demo

import com.starucation.core.api.ParserFuzz
import com.starucation.core.api.ApiResult
import com.starucation.core.json.JsonShapeException
import com.starucation.core.model.CalendarDate
import com.starucation.core.runSuspend
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import kotlin.test.Test
import kotlin.test.fail

/**
 * The demo data the app may take from a verified config update (D-186): any change to it either parses or is refused
 * with [JsonShapeException], the one failure every caller treats as "use the bundled copy". Anything else thrown
 * would escape the caller that catches only that (`AppGraph.demoDataset`) and stop the demo from opening. And what
 * parses is shown: every persona's Today, timetable, notifications and claims open without throwing.
 */
class DemoDatasetFuzzTest {
    private val text = listOf("demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText()

    @Test
    fun anyDamagedDemoIsRefusedAsAShapeOrParses() {
        val all = ParserFuzz.variants(text)
        val escaped = mutableListOf<String>()
        for ((i, variant) in all.withIndex()) {
            try {
                val data = DemoDataset.parse(variant)
                data.personas.forEach { p -> opens(data, p.id) }
            } catch (ignored: JsonShapeException) {
                // refused: the bundled copy is used
            } catch (e: Throwable) {
                if (e is AssertionError) throw e
                escaped += "variant $i: ${e::class.simpleName}: ${e.message?.take(80)}"
            }
        }
        if (escaped.isNotEmpty()) fail("${escaped.size} of ${all.size} variants threw something else:\n" + escaped.distinctBy { it.substringAfter(": ").substringBefore(":") }.take(20).joinToString("\n"))
    }

    private class Memory : DemoProgressStore {
        var saved: String? = null
        override fun load() = saved
        override fun save(json: String) { saved = json }
        override fun clear() { saved = null }
    }

    private fun source(data: DemoDataset, personaId: String, store: Memory = Memory()) =
        DemoSource(data, DemoProgress(store), personaId, today = { CalendarDate(2026, 12, 7) }, nowIso = { "2026-12-03T10:00:00Z" }, nowTime = { "09:00" })

    /** Opens the screens whose data the demo works out when shown, not when parsed. */
    private fun opens(data: DemoDataset, personaId: String, store: Memory = Memory()) = runSuspend {
        val s = source(data, personaId, store)
        s.today(null); s.timetable(); s.notifications(null, 50, false); s.expenses()
        Unit
    }

    @Test
    fun aLessonTimeTheTimetableCannotReadIsRefusedAtParse() {
        val bad = text.replaceFirst(Regex("\"start\"\\s*:\\s*\"[0-9:]+\""), "\"start\": \"9.25\"")
        kotlin.test.assertNotEquals(text, bad)
        kotlin.test.assertFailsWith<JsonShapeException> { DemoDataset.parse(bad) }
    }

    @Test
    fun aKeptClaimThatCannotBeReadIsLeftOut() = runSuspend {
        val data = DemoDataset.parse(text)
        val teacher = data.personas.first { it.id == "river-tch-3" } // has claims in the demo
        val store = Memory()
        DemoProgress(store).addClaim(buildJsonObject {
            put("for", teacher.id); put("id", "c1"); put("title", "Lab tape"); put("amountMinor", 500); put("currency", "CAD")
            put("incurred", "yesterday")
        })
        val claims = source(data, teacher.id, store).expenses()
        val list = (claims as ApiResult.Ok<com.starucation.core.data.ExpenseClaims>).value.claims
        kotlin.test.assertTrue(list.isNotEmpty() && list.none { it.id == "c1" }, "the damaged claim is left out")
    }
}
