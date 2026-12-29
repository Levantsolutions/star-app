package com.starucation.app.ui.screens

import com.starucation.core.state.Load
import com.starucation.core.state.keepsScreen
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.Announcement
import com.starucation.core.data.CalendarMonth
import com.starucation.core.data.ChildPage
import com.starucation.core.data.FamilyData
import com.starucation.core.data.MonthId
import com.starucation.core.data.Timetable
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** What the child page, the announcements, the timetable and the calendar screens show. Held in memory only; nothing of it is saved (docs/SECURITY.md). */
data class FamilyState(
    /** The child whose page is open, and that page. */
    val pageFor: String? = null,
    val page: Load<ChildPage> = Load.Loading,
    val announcements: Load<List<Announcement>> = Load.Loading,
    val timetable: Load<Timetable> = Load.Loading,
    /** The month the calendar shows (null: the school's current month), and that month. */
    val calendarMonth: MonthId? = null,
    val calendar: Load<CalendarMonth> = Load.Loading,
)

/**
 * The family part of the shell (wiring step 3a): one linked child's page and the school's announcements. Kept apart
 * from [ShellModel] so each stays small; it reports refusals through [onError], so sign-in and update screens still
 * follow from any call.
 */
class FamilyModel(
    private val source: FamilyData,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val onError: (ApiError) -> Unit,
) {
    private val _state = MutableStateFlow(FamilyState())
    val state: StateFlow<FamilyState> = _state

    /** Opens a child's page. Another child's page never shows while this one loads. */
    fun openChild(id: String) {
        val current = _state.value
        if (current.pageFor != id) _state.value = current.copy(pageFor = id, page = Load.Loading)
        scope.launch { refreshChild(id) }
    }

    /** Closing the page drops it from memory. */
    fun closeChild() {
        _state.value = _state.value.copy(pageFor = null, page = Load.Loading)
    }

    suspend fun refreshChild(id: String) {
        val r = guarded { source.childPage(id) }
        if (_state.value.pageFor != id) return
        _state.value = _state.value.copy(page = r.toLoad(_state.value.page))
    }

    suspend fun refreshAnnouncements() {
        val r = guarded { source.announcements() }
        _state.value = _state.value.copy(announcements = r.toLoad(_state.value.announcements))
    }

    suspend fun refreshTimetable() {
        val r = guarded { source.timetable() }
        _state.value = _state.value.copy(timetable = r.toLoad(_state.value.timetable))
    }

    /** Moves the calendar to [month]. Another month's items never show while this one loads. */
    fun showMonth(month: MonthId) {
        val current = _state.value
        if (current.calendarMonth != month) _state.value = current.copy(calendarMonth = month, calendar = Load.Loading)
        scope.launch { refreshCalendar() }
    }

    suspend fun refreshCalendar() {
        val month = _state.value.calendarMonth
        val r = guarded { source.calendar(month) }
        if (_state.value.calendarMonth != month) return
        _state.value = _state.value.copy(calendar = r.toLoad(_state.value.calendar))
    }

    /** Anything the client throws shows as a problem on screen, never a crash or an endless spinner. */
    private suspend fun <T> guarded(call: suspend () -> ApiResult<T>): ApiResult<T> =
        try {
            call()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (ignored: Exception) {
            ApiResult.Failed(ApiError.Unexpected)
        }

    private fun <T> ApiResult<T>.toLoad(previous: Load<T>): Load<T> = when (this) {
        is ApiResult.Ok -> Load.Ready(value, now())
        is ApiResult.Failed -> {
            onError(error)
            // Offline: keep what is on screen rather than blanking it.
            if (previous is Load.Ready && keepsScreen(error)) previous.copy(problem = error) else Load.Failed(error)
        }
    }
}
