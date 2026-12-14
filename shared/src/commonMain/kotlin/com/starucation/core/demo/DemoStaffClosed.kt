package com.starucation.core.demo

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.data.BlockResult
import com.starucation.core.data.ChatConversation
import com.starucation.core.data.ChatData
import com.starucation.core.data.ChatList
import com.starucation.core.data.FeeDecision
import com.starucation.core.data.FeeReviews
import com.starucation.core.data.FeeReviewsData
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
 * Event fee reviews (7c) and chat (8a: the demo dataset has no conversations) are closed the same way.
 */
object DemoStaffClosed : LeaveData, StaffNoticesData, FeeReviewsData, ChatData {
    private val closed = ApiResult.Failed(ApiError.NotOpenToApp)

    override suspend fun leave(): ApiResult<List<LeaveRequest>> = closed
    override suspend fun teamLeave(): ApiResult<List<LeaveRequest>> = closed
    override suspend fun leaveCalendar(year: Int, month: Int): ApiResult<LeaveCalendar> = closed
    override suspend fun requestLeave(request: NewLeave): ApiResult<LeaveRequest> = closed
    override suspend fun actOnLeave(id: String, action: LeaveAction, comment: String?): ApiResult<LeaveRequest> = closed
    override suspend fun confirmApprovalStepUp(code: String): StepUpAnswer = StepUpAnswer.Failed(ApiError.NotOpenToApp)
    override suspend fun staffNotices(from: CalendarDate, to: CalendarDate): ApiResult<StaffNotices> = closed
    override suspend fun actOnStaffNotice(kind: NoticeKind, id: String, action: StaffNoticeAction): ApiResult<Unit> = closed
    override suspend fun feeReviews(): ApiResult<FeeReviews> = closed
    override suspend fun reviewFee(id: String, decision: FeeDecision, note: String?): ApiResult<FeeDecision> = closed
    override suspend fun chats(): ApiResult<ChatList> = closed
    override suspend fun chat(id: String, cursor: String?, before: String?): ApiResult<ChatConversation> = closed
    override suspend fun blockChat(id: String, block: Boolean): ApiResult<BlockResult> = closed
}
