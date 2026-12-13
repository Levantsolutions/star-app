package com.starucation.app

import com.starucation.app.ui.screens.FamilyModel
import com.starucation.app.ui.screens.Load
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.Announcement
import com.starucation.core.data.CalendarMonth
import com.starucation.core.data.ChildPage
import com.starucation.core.data.FamilyData
import com.starucation.core.data.MonthId
import com.starucation.core.data.Timetable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** A client that throws instead of answering must show a problem, never crash or spin for ever. */
class FamilyModelTest {
    private class Throwing : FamilyData {
        override suspend fun childPage(id: String): ApiResult<ChildPage> = error("boom")
        override suspend fun announcements(): ApiResult<List<Announcement>> = throw IllegalArgumentException("boom")
        override suspend fun timetable(): ApiResult<Timetable> = error("boom")
        override suspend fun calendar(month: MonthId?): ApiResult<CalendarMonth> = error("boom")
    }

    private fun model(errors: MutableList<ApiError>) =
        FamilyModel(Throwing(), CoroutineScope(Dispatchers.Unconfined), now = { 0L }) { errors += it }

    @Test
    fun aThrowingChildPageShowsAProblem() = runBlocking {
        val errors = mutableListOf<ApiError>()
        val m = model(errors)
        m.openChild("c1")
        m.refreshChild("c1")
        assertEquals(Load.Failed(ApiError.Unexpected), m.state.value.page)
        assertEquals(ApiError.Unexpected, errors.last())
    }

    @Test
    fun throwingAnnouncementsShowAProblem() = runBlocking {
        val errors = mutableListOf<ApiError>()
        val m = model(errors)
        m.refreshAnnouncements()
        assertEquals(Load.Failed(ApiError.Unexpected), m.state.value.announcements)
        assertEquals(listOf<ApiError>(ApiError.Unexpected), errors)
    }

    @Test
    fun aThrowingTimetableShowsAProblem() = runBlocking {
        val errors = mutableListOf<ApiError>()
        val m = model(errors)
        m.refreshTimetable()
        assertEquals(Load.Failed(ApiError.Unexpected), m.state.value.timetable)
        assertEquals(listOf<ApiError>(ApiError.Unexpected), errors)
    }

    @Test
    fun aThrowingCalendarShowsAProblemForTheMonthChosen() = runBlocking {
        val errors = mutableListOf<ApiError>()
        val m = model(errors)
        m.showMonth(MonthId(2027, 1))
        assertEquals(MonthId(2027, 1), m.state.value.calendarMonth)
        assertEquals(Load.Failed(ApiError.Unexpected), m.state.value.calendar)
        assertEquals(listOf<ApiError>(ApiError.Unexpected), errors)
    }
}
