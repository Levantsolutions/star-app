package com.starucation.core.data

import com.starucation.core.api.AccountSecurityApi
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.LeaveApi
import com.starucation.core.api.StaffNoticesApi
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.capability.PlatformFeatures
import com.starucation.core.model.CalendarDate

/**
 * Leave in real mode (step 1.3 part 1, feature `leave`, wiring step 7b). Reading needs the answer to list `leave`;
 * requesting, deciding and cancelling need it for writing. Without it nothing is sent. Days are the school's. The
 * step-up code goes only to the step-up route, and no proof is kept: the platform holds the step-up window.
 */
class PlatformLeave(
    private val api: LeaveApi,
    private val security: AccountSecurityApi,
    private val token: () -> String,
    private val answers: CapabilityHolder,
    private val schoolDay: (iso: String, zone: String?) -> CalendarDate?,
) : LeaveData {
    private val reads get() = answers.value.has(PlatformFeatures.LEAVE)
    private val writes get() = answers.value.canWrite(PlatformFeatures.LEAVE)
    private val day: (String) -> CalendarDate? get() { val zone = answers.value.schoolTimeZone; return { schoolDay(it, zone) } }
    private val closed = ApiResult.Failed(ApiError.NotOpenToApp)

    override suspend fun leave(): ApiResult<List<LeaveRequest>> = if (reads) api.list(token(), LeaveApi.Scope.MINE, day) else closed

    override suspend fun teamLeave(): ApiResult<List<LeaveRequest>> = if (reads) api.list(token(), LeaveApi.Scope.TEAM, day) else closed

    override suspend fun leaveCalendar(year: Int, month: Int): ApiResult<LeaveCalendar> =
        if (reads) api.calendar(token(), year, month) else closed

    override suspend fun requestLeave(request: NewLeave): ApiResult<LeaveRequest> = when {
        !writes -> closed
        // Checked again here, so nothing outside the contract is ever sent, whichever screen called.
        request.problem() != null -> ApiResult.Failed(ApiError.Invalid(null))
        else -> api.create(token(), request, day)
    }

    override suspend fun actOnLeave(id: String, action: LeaveAction, comment: String?): ApiResult<LeaveRequest> = when {
        !writes -> closed
        !LeaveAction.commentFits(comment) -> ApiResult.Failed(ApiError.Invalid(null))
        else -> api.act(token(), id, action, comment, day)
    }

    override suspend fun confirmApprovalStepUp(code: String): StepUpAnswer = security.stepUp(token(), code)
}

/**
 * The office's family notices in real mode (step 1.3 part 2, feature `approvals`, wiring step 7b). Reading needs the
 * answer to list `approvals`; acknowledging and cancelling need it for writing. A range over 31 days is never sent.
 */
class PlatformStaffNotices(
    private val api: StaffNoticesApi,
    private val token: () -> String,
    private val answers: CapabilityHolder,
    private val schoolDay: (iso: String, zone: String?) -> CalendarDate?,
) : StaffNoticesData {
    private val reads get() = answers.value.has(PlatformFeatures.APPROVALS)
    private val writes get() = answers.value.canWrite(PlatformFeatures.APPROVALS)
    private val day: (String) -> CalendarDate? get() { val zone = answers.value.schoolTimeZone; return { schoolDay(it, zone) } }
    private val closed = ApiResult.Failed(ApiError.NotOpenToApp)

    override suspend fun staffNotices(from: CalendarDate, to: CalendarDate): ApiResult<StaffNotices> = when {
        !reads -> closed
        !StaffNoticesApi.fits(from, to) -> ApiResult.Failed(ApiError.Invalid(null))
        else -> api.list(token(), from, to, day)
    }

    override suspend fun actOnStaffNotice(kind: NoticeKind, id: String, action: StaffNoticeAction): ApiResult<Unit> =
        if (writes) api.act(token(), kind, id, action) else closed
}
