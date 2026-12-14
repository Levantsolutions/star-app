package com.starucation.core.data

import com.starucation.core.api.ApiResult
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.model.CalendarDate

/**
 * Leave (journey 14.5; contract step 1.3 part 1, feature `leave`, wiring step 7b). A request is made for oneself; a
 * manager approves or rejects a direct report's, and the person may cancel their own. Every decision and every cancel
 * needs a fresh step-up (`approval.decide`). No call here is repeated on its own.
 */
interface LeaveData {
    /** The person's own requests. */
    suspend fun leave(): ApiResult<List<LeaveRequest>>

    /** A manager's direct reports' requests. 403 for anyone who manages no one, and always for BOARD. */
    suspend fun teamLeave(): ApiResult<List<LeaveRequest>>

    /** Who is out in [month] (`YYYY-MM`): the person and their direct reports, or the whole school for HR. */
    suspend fun leaveCalendar(year: Int, month: Int): ApiResult<LeaveCalendar>

    /** Requests leave for oneself. */
    suspend fun requestLeave(request: NewLeave): ApiResult<LeaveRequest>

    /** Approves, rejects or cancels one request (step-up `approval.decide`: 403 `step_up_required` comes back as is). */
    suspend fun actOnLeave(id: String, action: LeaveAction, comment: String?): ApiResult<LeaveRequest>

    /** The code typed into the step-up prompt for a leave or notice action; sent only to the step-up route. */
    suspend fun confirmApprovalStepUp(code: String): StepUpAnswer
}

enum class LeaveType(val wire: String) {
    ANNUAL("ANNUAL"), SICK("SICK"), UNPAID("UNPAID"), STUDY("STUDY"), RELIGIOUS("RELIGIOUS"), OTHER("OTHER");

    companion object {
        fun of(wire: String): LeaveType? = entries.firstOrNull { it.wire == wire }
    }
}

enum class LeaveStatus(val wire: String) {
    PENDING("PENDING"), APPROVED("APPROVED"), REJECTED("REJECTED"), CANCELLED("CANCELLED");

    companion object {
        fun of(wire: String): LeaveStatus? = entries.firstOrNull { it.wire == wire }
    }
}

/** What a person may do to a request. Each one needs a fresh step-up. */
enum class LeaveAction(val wire: String) {
    APPROVE("approve"), REJECT("reject"), CANCEL("cancel");

    companion object {
        /** openapi `PATCH leave`: `comment` maxLength 500. */
        const val MAX_COMMENT = 500

        /** The comment to send: trimmed, null when empty. */
        fun commentOf(comment: String?): String? = comment?.trim()?.takeIf { it.isNotEmpty() }

        fun commentFits(comment: String?): Boolean = (commentOf(comment)?.length ?: 0) <= MAX_COMMENT
    }
}

/**
 * One leave request (openapi `Leave`). [daysTenths] is the platform's count of working days in tenths, so a half day
 * stays exact without a double; it is a count, never money. [decided] and [created] are the school's days.
 * [canDecide] and [canCancel] are the platform's word on what this person may do.
 */
data class LeaveRequest(
    val id: String,
    val type: LeaveType,
    val start: CalendarDate,
    val end: CalendarDate,
    val daysTenths: Int,
    val reason: String?,
    val status: LeaveStatus,
    val decided: CalendarDate?,
    val comment: String?,
    val created: CalendarDate?,
    val canDecide: Boolean,
    val canCancel: Boolean,
    val employee: String,
    val department: String?,
    val decidedBy: String?,
) {
    /** Ids, states and counts only: names, reasons and comments are a person's. */
    override fun toString(): String = "LeaveRequest(id=$id, type=$type, status=$status, days=$daysTenths/10)"
}

/** A request as the person fills it in. */
data class NewLeave(val type: LeaveType, val start: CalendarDate, val end: CalendarDate, val reason: String? = null) {
    enum class Problem { DATES, REASON }

    override fun toString(): String = "NewLeave(type=$type)"

    /** The reason to send: trimmed, null when empty. */
    val reasonToSend: String? get() = reason?.trim()?.takeIf { it.isNotEmpty() }

    /** The first thing the platform would refuse, checked before sending. Working days are counted by the platform. */
    fun problem(): Problem? = when {
        start > end -> Problem.DATES
        (reasonToSend?.length ?: 0) > MAX_REASON -> Problem.REASON
        else -> null
    }

    companion object {
        /** openapi `POST leave`: `reason` maxLength 1000. */
        const val MAX_REASON = 1000
    }
}

/** Who is out in one month (openapi `leave/calendar`). [wholeSchool] is the platform's `scope: all` (HR). */
data class LeaveCalendar(
    val year: Int,
    val month: Int,
    val from: CalendarDate,
    val to: CalendarDate,
    val wholeSchool: Boolean,
    val days: List<LeaveDay>,
    val entries: List<LeaveEntry>,
) {
    override fun toString(): String = "LeaveCalendar($year-$month, ${days.size} days, ${entries.size} entries)"
}

data class LeaveDay(val date: CalendarDate, val weekend: Boolean)

/** One person's leave in the month. [type] and [status] are null for a word this app does not know. */
data class LeaveEntry(
    val id: String,
    val name: String,
    val department: String?,
    val type: LeaveType?,
    val status: LeaveStatus?,
    val start: CalendarDate,
    val end: CalendarDate,
    val daysTenths: Int,
) {
    override fun toString(): String = "LeaveEntry(id=$id, status=$status)"
}
