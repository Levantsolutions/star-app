package com.starucation.app

import com.starucation.app.ui.screens.ShellModel
import com.starucation.core.state.ShellModel
import com.starucation.core.api.ApiResult
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.data.SchoolDataSource
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.demo.DemoProgressStore
import com.starucation.core.demo.DemoSource
import com.starucation.core.model.CalendarDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals

/** "Today" and "Yesterday" on an expense claim are the school's day, whatever the phone's zone. */
class SchoolTodayTest {
    private val data = DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())

    private object Memory : DemoProgressStore {
        override fun load(): String? = null
        override fun save(json: String) = Unit
        override fun clear() = Unit
    }

    /** 12:00 UTC on 7 December 2026: still the 7th in Vancouver (04:00), already the 8th in Auckland (01:00). */
    private val noonUtc = Clock.fixed(Instant.parse("2026-12-07T12:00:00Z"), ZoneOffset.UTC)

    private fun todayAt(zone: String?): CalendarDate {
        val demo = DemoSource(data, DemoProgress(Memory), "river-tch-3", today = { CalendarDate(2026, 12, 7) }, nowIso = { "" })
        val source = object : SchoolDataSource by demo {
            override suspend fun capabilities(): ApiResult<CapabilityAnswer> =
                ApiResult.Ok((demo.capabilities() as ApiResult.Ok).value.copy(schoolTimeZone = zone))
        }
        val model = ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { com.starucation.core.capability.KillSwitches.NONE }, {}, {}, clock = noonUtc)
        model.start()
        return model.today
    }

    @Test fun vancouverSchool() = assertEquals(CalendarDate(2026, 12, 7), todayAt("America/Vancouver"))

    @Test fun aucklandSchool() = assertEquals(CalendarDate(2026, 12, 8), todayAt("Pacific/Auckland"))

    @Test fun theDemoSchoolsOwnZone() = assertEquals(CalendarDate(2026, 12, 7), todayAt(data.school("river").timeZone))
}
