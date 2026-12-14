package com.starucation.core.demo

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.data.LeaveAction
import com.starucation.core.data.LeaveCalendar
import com.starucation.core.data.LeaveData
import com.starucation.core.data.LeaveRequest
import com.starucation.core.data.NewLeave
import com.starucation.core.data.NoticeKind
import com.starucation.core.data.StaffNoticeAction
import com.starucation.core.data.StaffNotices
import com.starucation.core.data.StaffNoticesData
import com.starucation.core.model.CalendarDate

/**
 * The demo keeps its own leave screen (journey 14.5 placeholder) and has no office notices: these real-mode routes
 * answer "not open to the app", so nothing of them shows in the demo and nothing is sent anywhere (wiring step 7b).
 */
object DemoStaffClosed : LeaveData, StaffNoticesData {
    private val closed = ApiResult.Failed(ApiError.NotOpenToApp)

    override suspend fun leave(): ApiResult<List<LeaveRequest>> = closed
    override suspend fun teamLeave(): ApiResult<List<LeaveRequest>> = closed
    override suspend fun leaveCalendar(year: Int, month: Int): ApiResult<LeaveCalendar> = closed
    override suspend fun requestLeave(request: NewLeave): ApiResult<LeaveRequest> = closed
    override suspend fun actOnLeave(id: String, action: LeaveAction, comment: String?): ApiResult<LeaveRequest> = closed
    override suspend fun confirmApprovalStepUp(code: String): StepUpAnswer = StepUpAnswer.Failed(ApiError.NotOpenToApp)
    override suspend fun staffNotices(from: CalendarDate, to: CalendarDate): ApiResult<StaffNotices> = closed
    override suspend fun actOnStaffNotice(kind: NoticeKind, id: String, action: StaffNoticeAction): ApiResult<Unit> = closed
}
