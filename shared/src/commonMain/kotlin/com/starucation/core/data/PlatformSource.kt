package com.starucation.core.data

import com.starucation.core.api.AccountSecurityApi
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.CalendarApi
import com.starucation.core.api.EventsApi
import com.starucation.core.api.ExpensesApi
import com.starucation.core.api.LeaveApi
import com.starucation.core.api.StaffNoticesApi
import com.starucation.core.api.ChatApi
import com.starucation.core.api.SigningApi
import com.starucation.core.api.FeeReviewsApi
import com.starucation.core.api.PupilApi
import com.starucation.core.api.FeesApi
import com.starucation.core.api.FamilyApi
import com.starucation.core.api.FormsApi
import com.starucation.core.api.InboxApi
import com.starucation.core.api.NoticesApi
import com.starucation.core.api.MobileApi
import com.starucation.core.api.TeacherApi
import com.starucation.core.api.TeacherWorkApi
import com.starucation.core.api.TimetableApi
import com.starucation.core.api.WeekApi
import com.starucation.core.api.map
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.capability.KillSwitches
import com.starucation.core.capability.Module
import com.starucation.core.capability.PlatformFeatures
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Me
import com.starucation.core.model.NotificationPage

/**
 * The production data source. It calls only routes in the app contract.
 * Features whose routes are not open to the app token answer
 * [ApiError.NotOpenToApp]; the capability engine keeps them hidden in real mode.
 */
class PlatformSource(
    private val api: MobileApi,
    private val token: () -> String,
    private val today: () -> CalendarDate,
    /** Returns the capability answer once the endpoint exists (APIs needed #2); null until then. */
    private val capabilityFetcher: (suspend () -> ApiResult<CapabilityAnswer>)? = null,
    /** The calendar day of a platform instant in the school's zone (the second argument; null if unknown). */
    private val schoolDay: (iso: String, zone: String?) -> CalendarDate? = { iso, _ -> utcDay(iso) },
    /**
     * The capability answer last read through [capabilities]. Guardian routes are called only while it lists their
     * feature, so another role never calls them and a school without the feature never sees a refusal for it.
     */
    private val answers: CapabilityHolder = CapabilityHolder(),
    /** Step-up for forms, expenses and leave; the app passes one that reports a used recovery code (D-115). */
    security: AccountSecurityApi = AccountSecurityApi(api),
) : SchoolDataSource, EventsData by PlatformEvents(EventsApi(api), token, answers),
    FormsData by PlatformForms(FormsApi(api), security, token, answers),
    NoticesData by PlatformNotices(NoticesApi(api), token, answers), InboxData by PlatformInbox(InboxApi(api), token, answers),
    FeesData by PlatformFees(FeesApi(api), token, answers, schoolDay), TeachingData by PlatformTeaching(TeacherApi(api), token, answers),
    TeacherWorkData by PlatformTeacherWork(TeacherWorkApi(api), token, answers),
    ExpensesData by PlatformExpenses(ExpensesApi(api), security, token, answers, schoolDay),
    LeaveData by PlatformLeave(LeaveApi(api), security, token, answers, schoolDay),
    StaffNoticesData by PlatformStaffNotices(StaffNoticesApi(api), token, answers, schoolDay),
    FeeReviewsData by PlatformFeeReviews(FeeReviewsApi(api), token, answers),
    ChatData by PlatformChat(ChatApi(api), token, answers),
    SigningData by PlatformSigning(SigningApi(api), token, answers) {
    override val mode = SchoolDataSource.Mode.PLATFORM

    private val family = FamilyApi(api)
    private val timetables = TimetableApi(api)
    private val calendars = CalendarApi(api)
    private val weeks = WeekApi(api)
    private val pupils = PupilApi(api)

    private val answer: CapabilityAnswer get() = answers.value

    override suspend fun me(): ApiResult<Me> = api.me(token())

    override fun useKillSwitches(switches: KillSwitches) { answers.killSwitches = switches }

    override suspend fun capabilities(): ApiResult<CapabilityAnswer> {
        val result = capabilityFetcher?.invoke() ?: ApiResult.Ok(CapabilityAnswer.contractV1Only())
        if (result is ApiResult.Ok) answers.value = result.value
        return result
    }

    /** The guardian's linked children, from the overview (step 1.2, feature `family`). */
    override suspend fun children(): ApiResult<List<Child>> =
        if (answer.has(PlatformFeatures.FAMILY)) family.children(token()) else ApiResult.Failed(ApiError.NotOpenToApp)

    override suspend fun childPage(id: String): ApiResult<ChildPage> =
        if (answer.has(PlatformFeatures.FAMILY)) family.child(token(), id) else ApiResult.Failed(ApiError.NotOpenToApp)

    override suspend fun announcements(): ApiResult<List<Announcement>> =
        if (answer.has(PlatformFeatures.ANNOUNCEMENTS)) family.announcements(token()) else ApiResult.Failed(ApiError.NotOpenToApp)

    /** The children's published timetable (step 1.2, feature `timetable`). */
    override suspend fun timetable(): ApiResult<Timetable> = when {
        answer.has(PlatformFeatures.TIMETABLE) -> timetables.timetable(token())
        answer.has(PlatformFeatures.PUPIL) -> pupils.timetable(token())
        else -> ApiResult.Failed(ApiError.NotOpenToApp)
    }

    /** A month of the family calendar (step 1.2, feature `calendar`). */
    override suspend fun calendar(month: MonthId?): ApiResult<CalendarMonth> =
        if (answer.has(PlatformFeatures.CALENDAR)) calendars.calendar(token(), month) else ApiResult.Failed(ApiError.NotOpenToApp)

    /**
     * Today: unread notifications, and for a guardian (feature `family`) the chosen child's open homework and the
     * invoices due this week or overdue, from `GET family/week`. With no child chosen, the week's first child.
     */
    override suspend fun today(childId: String?): ApiResult<TodaySnapshot> {
        val page = if (!notificationsOn) null else when (val r = api.notifications(token(), limit = 1, unreadOnly = true)) {
            is ApiResult.Failed -> return r
            is ApiResult.Ok -> r.value
        }
        val unread = if (page != null && page.unread > 0) listOf(
            TodayItem(
                kind = TodayItem.Kind.UNREAD_NOTIFICATIONS, id = "notifications",
                title = "", detail = null, count = page.unread, target = Module.NOTIFICATIONS,
            )
        ) else emptyList()
        if (answer.has(PlatformFeatures.PUPIL)) {
            val due = when (val r = pupils.dueSoon(token())) {
                is ApiResult.Failed -> return r
                is ApiResult.Ok -> r.value
            }
            return ApiResult.Ok(TodaySnapshot(today(), unread + dueItems(due, answer.schoolTimeZone, schoolDay), emptyList()))
        }
        if (!answer.has(PlatformFeatures.FAMILY)) return ApiResult.Ok(TodaySnapshot(today(), unread, emptyList()))
        val week = when (val r = weeks.week(token())) {
            is ApiResult.Failed -> return r
            is ApiResult.Ok -> r.value
        }
        val child = week.children.firstOrNull { it.id == (childId ?: week.children.firstOrNull()?.id) }
        // What is left to pay leaves Today when fees are switched off (SEC-1); the week lists it otherwise, as before.
        val feesOff = PlatformFeatures.FEES in answers.killSwitches.keys || Module.FEES in answers.killSwitches.areas
        val items = weekItems(child, answer.schoolTimeZone, schoolDay).filter { it.kind != TodayItem.Kind.TO_PAY || !feesOff }
        return ApiResult.Ok(TodaySnapshot(today(), unread + items, emptyList()))
    }

    /**
     * Notifications are served before the capability answer is read (contract v1), so they are gated on the kill switch
     * alone, not on the answer listing the key.
     */
    private val notificationsOn: Boolean get() = PlatformFeatures.NOTIFICATIONS !in answers.killSwitches.keys

    override suspend fun notifications(before: String?, limit: Int, unreadOnly: Boolean): ApiResult<NotificationPage> =
        if (notificationsOn) api.notifications(token(), before, limit, unreadOnly) else ApiResult.Failed(ApiError.NotOpenToApp)

    override suspend fun markRead(ids: List<String>): ApiResult<Unit> =
        if (notificationsOn) api.markRead(token(), ids).map { } else ApiResult.Failed(ApiError.NotOpenToApp)

    override suspend fun markAllRead(): ApiResult<Unit> =
        if (notificationsOn) api.markAllRead(token()).map { } else ApiResult.Failed(ApiError.NotOpenToApp)

    /** E-signature is not open to the app token yet (APIS-NEEDED #1); the capability engine hides it. */
    override suspend fun documentsToSign(): ApiResult<List<SignRequest>> = ApiResult.Failed(ApiError.NotOpenToApp)

    override suspend fun sign(id: String): ApiResult<Unit> = ApiResult.Failed(ApiError.NotOpenToApp)

    /** A pupil's own tasks (step pupil, feature `pupil`), read only: handing work in stays on the web. */
    override suspend fun homework(): ApiResult<List<HomeworkTask>> {
        if (!answer.has(PlatformFeatures.PUPIL)) return ApiResult.Failed(ApiError.NotOpenToApp)
        val zone = answer.schoolTimeZone
        return pupils.work(token()).map { tasks -> tasks.map { it.toHomework(zone, schoolDay) } }
    }

    /** A pupil's graded work (step pupil, feature `pupil`). */
    override suspend fun progress(): ApiResult<PupilProgress> =
        if (answer.has(PlatformFeatures.PUPIL)) {
            val zone = answer.schoolTimeZone
            pupils.progress(token()).map { p -> p.copy(graded = p.graded.map { g -> g.copy(gradedOn = g.gradedAt?.let { schoolDay(it, zone) }) }) }
        } else {
            ApiResult.Failed(ApiError.NotOpenToApp)
        }

    override suspend fun submitHomework(id: String, photo: ByteArray): ApiResult<Unit> = ApiResult.Failed(ApiError.NotOpenToApp)

    /** The platform has no route for a concern from the app yet: real mode says "not available" and sends nothing. */
    override suspend fun raiseConcern(text: String): ApiResult<Unit> = ApiResult.Failed(ApiError.NotOpenToApp)

    /**
     * Signature decisions are not open to the app token yet (wiring step 8). Expense claims are decided on the expenses
     * screen (wiring step 7a), leave on the leave screen and family notices in their own section (wiring step 7b), not here.
     */
    override suspend fun approvals(): ApiResult<List<ApprovalRequest>> = ApiResult.Failed(ApiError.NotOpenToApp)

    override suspend fun decide(id: String, decision: Decision): ApiResult<Unit> = ApiResult.Failed(ApiError.NotOpenToApp)
}

/** The child's open homework, soonest first, then what is due to pay (paying opens with wiring step 4). */
private fun weekItems(child: WeekChild?, zone: String?, schoolDay: (String, String?) -> CalendarDate?): List<TodayItem> {
    if (child == null) return emptyList()
    val homework = child.homework.filter { it.open }.sortedBy { it.dueAt }.map {
        TodayItem(
            TodayItem.Kind.HOMEWORK_DUE, it.id, it.title, it.subjectName ?: it.className,
            due = schoolDay(it.dueAt, zone), target = Module.CALENDAR,
        )
    }
    val payments = child.payments.filter { it.open.minor > 0 }.map {
        TodayItem(TodayItem.Kind.TO_PAY, it.id, it.description, null, due = schoolDay(it.dueDate, zone), amount = it.open, target = Module.FEES)
    }
    return homework + payments
}

/** A pupil's work due within a week, soonest first; a task with no due date comes last. */
private fun dueItems(due: List<PupilDue>, zone: String?, schoolDay: (String, String?) -> CalendarDate?): List<TodayItem> =
    due.map {
        TodayItem(TodayItem.Kind.HOMEWORK_DUE, it.id, it.title, it.className, due = it.dueAt?.let { at -> schoolDay(at, zone) }, target = Module.HOMEWORK)
    }
        .sortedWith(compareBy(nullsLast()) { it.due })

private fun PupilTask.toHomework(zone: String?, schoolDay: (String, String?) -> CalendarDate?) = HomeworkTask(
    id = id, title = title, subject = subjectName ?: className.orEmpty(), childName = null,
    due = dueAt?.let { schoolDay(it, zone) },
    submitted = attempt == AttemptState.HANDED_IN || attempt == AttemptState.MARKED,
    canSubmit = false, marked = attempt == AttemptState.MARKED,
)

/** The UTC day of an ISO instant, used until the app gives the school's zone; null when it is not one. */
internal fun utcDay(iso: String): CalendarDate? =
    if (iso.length >= DATE_LENGTH && iso.endsWith("Z")) runCatching { CalendarDate.parse(iso.take(DATE_LENGTH)) }.getOrNull() else null

private const val DATE_LENGTH = 10
