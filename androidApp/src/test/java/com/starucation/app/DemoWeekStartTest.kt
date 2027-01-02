package com.starucation.app

import com.starucation.app.ui.screens.weekStartOf
import com.starucation.core.api.ApiResult
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.demo.DemoProgressStore
import com.starucation.core.demo.DemoSource
import com.starucation.core.model.CalendarDate
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals

/**
 * I10b (D-373, the liaison's ruling 2): each demo school's capability answer gives its locale tag, the platform's own
 * demo file's, so the demo timetable's week starts as that school's by the app's CLDR 49 table: Sunday at the Vancouver
 * school (en-CA), Monday at the Paris one (en-IE) and Monday at the Qatar one (en-AE: CLDR 49 puts the Emirates on
 * Monday; G13 attempt 2 on #300, before Saturday by JDK 21). Before the demo gave a tag, the week followed the phone.
 */
class DemoWeekStartTest {
    private val data: DemoDataset by lazy {
        DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())
    }

    private object Memory : DemoProgressStore {
        override fun load(): String? = null
        override fun save(json: String) = Unit
        override fun clear() = Unit
    }

    private fun localeOf(personaId: String): String? = runBlocking {
        val source = DemoSource(data, DemoProgress(Memory), personaId, today = { CalendarDate(2027, 1, 5) }, nowIso = { "" })
        (source.capabilities() as ApiResult.Ok).value.schoolLocale
    }

    @Test
    fun eachDemoSchoolsWeekStartsAsItsCountrysDoes() {
        val expected = mapOf("river-guardian" to ("en-CA" to 7), "lycee-guardian" to ("en-IE" to 1), "arabic-guardian" to ("en-AE" to 1))
        for ((persona, want) in expected) {
            val tag = localeOf(persona)
            assertEquals(want.first, tag, persona)
            assertEquals(want.second, weekStartOf(tag), persona)
        }
    }
}
