package com.starucation.core.data

import com.starucation.core.api.ApiResult
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.capability.Module
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Me
import com.starucation.core.model.Money
import com.starucation.core.model.NotificationPage

/**
 * The one interface every screen reads from (section 0.1). [PlatformSource]
 * calls the real API and is the default; DemoSource reads the bundled made-up
 * dataset. Screens are written once against this interface.
 */
interface SchoolDataSource {
    val mode: Mode

    suspend fun me(): ApiResult<Me>
    suspend fun capabilities(): ApiResult<CapabilityAnswer>
    suspend fun children(): ApiResult<List<Child>>
    suspend fun today(childId: String?): ApiResult<TodaySnapshot>
    suspend fun notifications(before: String?, limit: Int, unreadOnly: Boolean): ApiResult<NotificationPage>
    suspend fun markRead(ids: List<String>): ApiResult<Unit>
    suspend fun markAllRead(): ApiResult<Unit>

    /** Documents waiting for the person's signature (theirs or a child's), unsigned first. */
    suspend fun documentsToSign(): ApiResult<List<SignRequest>>

    /** Signs one document. The signature is the person's own act, so it is never done in bulk. */
    suspend fun sign(id: String): ApiResult<Unit>

    enum class Mode { PLATFORM, DEMO }
}

data class Child(val id: String, val name: String, val className: String?)

/** A document to sign. [childName] is set when a guardian signs for a child. */
data class SignRequest(val id: String, val title: String, val childName: String?, val due: CalendarDate?, val signed: Boolean)

/** "What needs me now?" for one person (or one child, for guardians). */
data class TodaySnapshot(
    val date: CalendarDate,
    val items: List<TodayItem>,
    val lessons: List<Lesson>,
)

/** One line on Today. Every item opens the screen where it is acted on. */
data class TodayItem(
    val kind: Kind,
    val id: String,
    val title: String,
    val detail: String?,
    val count: Int = 1,
    val due: CalendarDate? = null,
    val amount: Money? = null,
    val target: Module,
) {
    enum class Kind { HOMEWORK_DUE, UNREAD_MESSAGES, UNREAD_NOTIFICATIONS, TO_SIGN, FORM_TO_FILL, TO_PAY, APPROVALS_WAITING, LEAVE_STATUS, EXPENSE_STATUS }
}

/** Times are "HH:mm" wall-clock in the school's zone, as the platform's timetable gives them. */
data class Lesson(val start: String, val end: String, val subject: String, val room: String?, val teacher: String?)
