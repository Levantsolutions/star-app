package com.starucation.core.approvals

import com.starucation.core.data.LeaveRequest
import com.starucation.core.data.StaffNotice
import com.starucation.core.data.StaffNoticeAction
import com.starucation.core.format.plusDays
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role

/**
 * Who sees and does what in leave, the office's family notices (wiring step 7b, D-092) and event fee reviews (7c,
 * D-093). The capability answer is a hint: every route still authorizes on its own, and a 403 on a list hides that
 * list without a word.
 */
object StaffGates {
    /** The roles that may ask for their direct reports' leave. Never BOARD, which the platform refuses `team`. */
    val TEAM_ROLES: Set<Role> = setOf(Role.TEACHER, Role.STAFF, Role.VICE_PRINCIPAL, Role.PRINCIPAL)

    /** The roles the contract lets read the office's family notices (with `school.operations` or `school.people`). */
    val NOTICE_ROLES: Set<Role> = setOf(Role.PRINCIPAL, Role.VICE_PRINCIPAL, Role.STAFF, Role.BOARD)

    /** The roles the contract lets review event fees (`events.fees`); anyone else gets 403. */
    val FEE_ROLES: Set<Role> = setOf(Role.PRINCIPAL, Role.VICE_PRINCIPAL)

    fun mayAskTeam(role: Role?): Boolean = role in TEAM_ROLES

    /** Approve and Reject show only where the platform says this person decides the request, and leave is writable. */
    fun mayDecide(request: LeaveRequest, canWrite: Boolean): Boolean = canWrite && request.canDecide

    /** Cancel shows only where the platform says this person may cancel the request, and leave is writable. */
    fun mayCancel(request: LeaveRequest, canWrite: Boolean): Boolean = canWrite && request.canCancel

    /** The family notices section opens only for the office roles while the answer lists `approvals`. */
    fun mayReadNotices(role: Role?, approvalsListed: Boolean): Boolean = approvalsListed && role in NOTICE_ROLES

    /** The fee reviews section opens only for a principal or vice principal while the answer lists `events.fees`. */
    fun mayReadFees(role: Role?, feesListed: Boolean): Boolean = feesListed && role in FEE_ROLES

    /**
     * What the office may do to [notice]: nothing unless it is open and `approvals` is writable. When the family
     * member's link no longer allows the notice, only Cancel.
     */
    fun noticeActions(notice: StaffNotice, canWrite: Boolean): List<StaffNoticeAction> = when {
        !canWrite || !notice.open -> emptyList()
        !notice.authorGrants -> listOf(StaffNoticeAction.CANCEL)
        else -> listOf(StaffNoticeAction.ACKNOWLEDGE, StaffNoticeAction.CANCEL)
    }

    /** The range the office list asks for: [today] and the next 13 days, well inside the contract's 31. */
    fun noticeRange(today: CalendarDate): Pair<CalendarDate, CalendarDate> = today to today.plusDays(StaffNoticeAction.RANGE_DAYS - 1)
}
