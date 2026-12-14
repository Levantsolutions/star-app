package com.starucation.core.data

import com.starucation.core.api.ApiResult
import com.starucation.core.model.CalendarDate

/**
 * The school office's family notices: absences and pickup changes sent by families (contract step 1.3 part 2, feature
 * `approvals`, wiring step 7b). The office acknowledges one (it has seen it; attendance is not marked) or cancels it,
 * each with a fresh step-up (`approval.decide`). Nothing of a notice is ever cached, logged or put in a notification.
 * Kept apart from the guardian's own [NoticesData].
 */
interface StaffNoticesData {
    /** The notices whose days meet [from]..[to] (at most 31 days). */
    suspend fun staffNotices(from: CalendarDate, to: CalendarDate): ApiResult<StaffNotices>

    /** Acknowledges or cancels one notice (403 `step_up_required` comes back as is). */
    suspend fun actOnStaffNotice(kind: NoticeKind, id: String, action: StaffNoticeAction): ApiResult<Unit>
}

enum class StaffNoticeAction(val wire: String) {
    ACKNOWLEDGE("acknowledge"), CANCEL("cancel");

    companion object {
        /** openapi `PATCH school/family-notices`: `id` maxLength 40. */
        const val MAX_ID = 40

        /** The range the app asks for: today and the next 13 days. The contract allows at most 31. */
        const val RANGE_DAYS = 14
        const val MAX_RANGE_DAYS = 31
    }
}

/** The notices of a range. [today] is the school's day as the platform gives it. */
data class StaffNotices(val today: CalendarDate, val from: CalendarDate, val to: CalendarDate, val notices: List<StaffNotice>) {
    override fun toString(): String = "StaffNotices(${notices.size} notices)"
}

/**
 * One notice as the office sees it, with exactly the fields the contract lists. The list shows the pupil, kind, status
 * and days only; the reason, note, collector and the people's names show on the notice's own page. [authorGrants] is
 * false when the family member's link no longer allows the notice: the office may then only cancel it. Plain text only.
 */
data class StaffNotice(
    val id: String,
    val kind: NoticeKind,
    val status: NoticeStatus,
    val firstDay: CalendarDate,
    val lastDay: CalendarDate,
    val reason: AbsenceReason?,
    val collectorName: String?,
    val collectorRelation: String?,
    val note: String?,
    val acknowledged: CalendarDate?,
    val cancelled: CalendarDate?,
    val created: CalendarDate?,
    val authorGrants: Boolean,
    val studentId: String,
    val studentName: String,
    val reportedBy: String,
    val reportedByRelation: String?,
    val acknowledgedBy: String?,
) {
    val open: Boolean get() = status == NoticeStatus.OPEN

    /** Ids and states only: a pupil's name, a family's note and the collector are never printed. */
    override fun toString(): String = "StaffNotice(id=$id, kind=$kind, status=$status, authorGrants=$authorGrants)"
}
