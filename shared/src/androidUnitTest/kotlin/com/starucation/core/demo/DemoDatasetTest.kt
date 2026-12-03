package com.starucation.core.demo

import com.starucation.core.api.ApiResult
import com.starucation.core.capability.CapabilityEngine
import com.starucation.core.capability.Module
import com.starucation.core.data.TodayItem
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role
import com.starucation.core.runSuspend
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DemoDatasetTest {
    private val text: String = listOf("demo/demo-v1.json", "shared/demo/demo-v1.json")
        .map(::File).first { it.exists() }.readText()
    private val data = DemoDataset.parse(text)

    private class Memory : DemoProgressStore {
        var saved: String? = null
        override fun load() = saved
        override fun save(json: String) { saved = json }
        override fun clear() { saved = null }
    }

    private fun source(personaId: String, store: Memory = Memory()) =
        DemoSource(data, DemoProgress(store), personaId, today = { CalendarDate(2026, 12, 3) }, nowIso = { "2026-12-03T10:00:00Z" })

    @Test
    fun threeSchoolsEveryRole() {
        assertEquals(listOf("river", "lycee", "arabic"), data.schools.map { it.id })
        assertTrue(data.schools.single { it.id == "arabic" }.rtl)
        data.schools.forEach { s -> assertEquals(Role.entries.toSet(), data.personasOf(s.id).map { it.role }.toSet()) }
    }

    @Test
    fun guardianTodayHasEverythingThatNeedsThem() = runSuspend {
        val today = (source("river-guardian").today(null) as ApiResult.Ok).value
        val kinds = today.items.map { it.kind }.toSet()
        assertTrue(TodayItem.Kind.HOMEWORK_DUE in kinds)
        assertTrue(TodayItem.Kind.TO_SIGN in kinds)
        assertTrue(TodayItem.Kind.TO_PAY in kinds)
        assertTrue(TodayItem.Kind.UNREAD_MESSAGES in kinds)
        assertTrue(today.lessons.isNotEmpty())
    }

    @Test
    fun childSwitcherOnlyForOwnChildren() = runSuspend {
        val s = source("river-guardian")
        assertTrue(s.today("river-child-2") is ApiResult.Ok)
        assertTrue(s.today("lycee-child-1") is ApiResult.Failed)
    }

    @Test
    fun studentsNeverSeeFees() = runSuspend {
        val s = source("river-student")
        val today = (s.today(null) as ApiResult.Ok).value
        assertFalse(today.items.any { it.kind == TodayItem.Kind.TO_PAY })
        val engine = CapabilityEngine((s.capabilities() as ApiResult.Ok).value)
        assertFalse(engine.isVisibleFor(Role.STUDENT, Module.FEES))
        assertFalse(s.simulatePayment("river-child-1-inv-1"))
    }

    @Test
    fun principalSeesApprovals() = runSuspend {
        val today = (source("arabic-principal").today(null) as ApiResult.Ok).value
        assertTrue(today.items.any { it.kind == TodayItem.Kind.APPROVALS_WAITING && it.count >= 2 })
    }

    @Test
    fun progressPersistsUntilReset() = runSuspend {
        val store = Memory()
        val s = source("river-guardian", store)
        assertTrue(s.simulatePayment("river-child-1-inv-1"))
        val again = source("river-guardian", store)
        val items = (again.today(null) as ApiResult.Ok).value.items
        assertFalse(items.any { it.id == "river-child-1-inv-1" })
        DemoProgress(store).reset()
        val fresh = (source("river-guardian", store).today(null) as ApiResult.Ok).value.items
        assertTrue(fresh.any { it.id == "river-child-1-inv-1" })
    }

    @Test
    fun notificationsPageAndMarkRead() = runSuspend {
        val s = source("lycee-teacher")
        val page = (s.notifications(null, 2, false) as ApiResult.Ok).value
        assertEquals(2, page.items.size)
        assertEquals(2, page.unread)
        s.markAllRead()
        assertEquals(0, (s.notifications(null, 20, false) as ApiResult.Ok).value.unread)
    }

    @Test
    fun datasetRejectsMissingRole() {
        val broken = text.replace("\"role\": \"BOARD\"", "\"role\": \"TEACHER\"")
        assertTrue(runCatching { DemoDataset.parse(broken) }.isFailure)
    }
}
