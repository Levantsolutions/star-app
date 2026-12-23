package com.starucation.app.ui.screens

import com.starucation.core.fees.CheckoutMemory
import com.starucation.core.offline.OfflineSource
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.Refusal
import com.starucation.core.capability.KillSwitches
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.capability.CapabilityEngine
import com.starucation.core.capability.Module
import com.starucation.core.data.Child
import com.starucation.core.data.ApprovalRequest
import com.starucation.core.data.Decision
import com.starucation.core.data.ConcernsData
import com.starucation.core.model.CalendarDate
import com.starucation.core.data.HomeworkTask
import com.starucation.core.data.Invoice
import com.starucation.core.data.SchoolDataSource
import com.starucation.core.data.SignRequest
import com.starucation.core.data.TodaySnapshot
import com.starucation.core.model.Me
import com.starucation.core.model.NotificationItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Loading state of one piece of a screen. Screens show skeletons, never spinners, while LOADING. */
/**
 * A refresh failure that keeps what is on screen (STATE-7, approved in D-121): no network, the service unreachable
 * (a captive portal), a server error or "busy". In memory only; the offline copy (D-059) stays Offline-only.
 */
fun keepsScreen(error: ApiError): Boolean =
    error == ApiError.Offline || error == ApiError.ServiceUnreachable || error is ApiError.Server || error is ApiError.TooManyRequests

sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    /**
     * [problem] is set when a refresh failed for a passing reason (no network, the service unreachable, busy or
     * failing) and the data already shown was kept, in memory only (STATE-5, STATE-7; D-121): the screen says so.
     */
    data class Ready<T>(val value: T, val refreshedAtMillis: Long, val problem: ApiError? = null) : Load<T>
    data class Failed(val error: ApiError) : Load<Nothing>
}

data class ShellState(
    val me: Me? = null,
    val engine: CapabilityEngine = CapabilityEngine(CapabilityAnswer.contractV1Only()),
    val children: List<Child> = emptyList(),
    val selectedChild: String? = null,
    val today: Load<TodaySnapshot> = Load.Loading,
    /** When the Today on screen was saved, if the phone is offline and it is the saved copy; null when live. */
    val todaySavedAt: Long? = null,
    /** The same for the notifications list. */
    val notificationsSavedAt: Long? = null,
    val notifications: Load<List<NotificationItem>> = Load.Loading,
    /** Why the next page of notifications did not come (STATE-11). */
    val moreProblem: ApiError? = null,
    /** Why the last sign, hand-in or decision did not go through, until one does (STATE-4). */
    val actionProblem: ApiError? = null,
    /** Why the last mark-as-read did not go through, until one does (STATE-9). */
    val readProblem: ApiError? = null,
    val unread: Int = 0,
    val nextCursor: String? = null,
    val signRequests: Load<List<SignRequest>> = Load.Loading,
    /** The document just signed, for the confirmation line. */
    val justSigned: String? = null,
    val fees: Load<List<Invoice>> = Load.Loading,
    val approvals: Load<List<ApprovalRequest>> = Load.Loading,
    val homework: Load<List<HomeworkTask>> = Load.Loading,
    /** The homework just handed in, for the confirmation line. */
    val justHandedIn: String? = null,
    /** The school's IANA time zone from the platform, for the school's "today". */
    val schoolTimeZone: String? = null,
    /** The school's locale from the platform (BCP 47), for the order of the school's week. */
    val schoolLocale: String? = null,
)

/** What one account keeps on this phone for the shell. */
class ShellMemory(
    /** The child chosen last time on this phone, so home opens on them (D-058). */
    val lastChild: ChildMemory = ChildMemory.None,
    /** The open card checkouts kept across the app being closed (D-113). */
    val checkouts: CheckoutMemory = CheckoutMemory.None,
    /** The person as the saved session knows them: used when a start finds no network (STATE-1). */
    val knownMe: Me? = null,
    /** Each live `GET /me` answer at the start, so a session saved without its school learns it (D-199). */
    val onMe: (Me) -> Unit = {},
)

/**
 * State for the signed-in (or demo) shell. Built once per data source; every screen
 * reads fresh data on open and on pull-to-refresh, and refreshes on push (section 8).
 */
class ShellModel(
    private val source: SchoolDataSource,
    private val scope: CoroutineScope,
    private val killSwitches: () -> KillSwitches,
    /** The session ended: null to sign in again, or the refusal that ended it for good (a pupil's `student_web_only`). */
    private val onSignInAgain: (Refusal?) -> Unit,
    private val onUpdateRequired: () -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
    /** Hour of the day on the phone, for the home greeting. */
    val hourOfDay: () -> Int = { java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) },
    /** What this account keeps on the phone: the last child and the open card checkouts; nothing in the demo. */
    private val memory: ShellMemory = ShellMemory(),
    /** The clock behind [today]; fixed in tests. */
    private val clock: java.time.Clock = java.time.Clock.systemUTC(),
) {
    /** True once [start] read the person and the capability answer from the platform. */
    private var startedLive = false

    private val _state = MutableStateFlow(ShellState())
    val state: StateFlow<ShellState> = _state
    val isDemo get() = source.mode == SchoolDataSource.Mode.DEMO

    /**
     * The platform's web address, where marking happens (wiring step 6b); null in the demo, which opens no web page. Set
     * once after construction, to keep the constructor's parameters under detekt's limit.
     */
    var webOrigin: String? = null

    /**
     * Where a safeguarding concern goes (journey 14.7). The screen sends it directly and keeps no copy: the model
     * holds no concern in its state, so nothing of it outlives the screen.
     */
    val concerns: ConcernsData get() = source

    /** The child page and the announcements (wiring step 3a). */
    val family = FamilyModel(source, scope, now) { handle(it) }

    /** School events and the replies for each child (wiring step 3d-1). */
    val events = EventsModel(source, scope, now) { handle(it) }

    /** Forms and permission slips (wiring step 3d-2). */
    val forms = FormsModel(source, scope, now) { handle(it) }

    /** The guardian's absence notices and pickup changes, on home and the child page (wiring step 3d-3a). */
    val notices = NoticesModel(source, scope, now) { handle(it) }

    /** The school inbox, read only (wiring step 3d-4a). */
    val inbox = InboxModel(source, scope, now) { handle(it) }

    /** Expense claims, the approver's queue and deciding with step-up (wiring step 7a). */
    val expenses = ExpensesModel(source, scope, now) { handle(it) }

    /** Leave: own requests, a manager's team, the month, and acting with step-up (wiring step 7b). */
    val leave = LeaveModel(source, scope, now, { today }) { handle(it) }

    /** The office's family notices on the approvals screen, acted on with step-up (wiring step 7b). */
    val staffNotices = StaffNoticesModel(source, { source.confirmApprovalStepUp(it) }, scope, now) { handle(it) }

    /**
     * Event fee reviews on the approvals screen, approved or rejected with step-up `event.fee_approve` (wiring step 7c).
     * The step-up route takes only the code; the platform knows the action.
     */
    val feeReviews = FeeReviewsModel(source, { source.confirmApprovalStepUp(it) }, scope, now) { handle(it) }

    /**
     * A guardian's chat: the conversations, one conversation, and block or unblock (wiring step 8a, D-094). Memory only,
     * dropped when the screens close and with this model on sign-out.
     */
    val chat = ChatModel(source, scope, now) { handle(it) }

    /**
     * Documents to sign, signed with step-up `consent.sign` (wiring step 8c-2, D-097). Memory only: the document's
     * bytes and everything typed or drawn go when the screens close and with this model on sign-out.
     */
    val signing = SigningModel(source, { source.confirmStepUp(it) }, scope, now) { handle(it) }

    /** A pupil's marked work and overall average, read only (wiring step 5). */
    val grades = GradesModel(source, scope, now) { handle(it) }
    val teaching = TeachingModel(source, scope, now) { handle(it) }

    /** A teacher's assessments and grading queue, read only (wiring step 6b). */
    val teacherWork = TeacherWorkModel(source, scope, now) { handle(it) }

    /** Paying a fee by card outside the app (wiring step 4b). The list and Today are read again after a payment. */
    val pay = PayModel(source, scope, PayModel::newPaymentKey, memory.checkouts, now, { handle(it) }) { refreshFees(); refreshToday() }

    /** Now, from the same clock as [today], so whether an event has ended is the same in tests. */
    val instant: java.time.Instant get() = clock.instant()

    /**
     * Today in the school's time zone, as the platform gives it, so "Today" and "Yesterday" on a claim mean the
     * school's day wherever the phone is. Until the school's zone is known (or if it is not a valid zone), the phone's.
     */
    val today: CalendarDate
        get() {
            val zone = _state.value.schoolTimeZone?.let { runCatching { java.time.ZoneId.of(it) }.getOrNull() } ?: java.time.ZoneId.systemDefault()
            return java.time.LocalDate.now(clock.withZone(zone)).let { CalendarDate(it.year, it.monthValue, it.dayOfMonth) }
        }

    init {
        // In force before any call, even one a screen starts before [start] has read the capability answer (SEC-1).
        source.useKillSwitches(killSwitches())
    }

    fun start() {
        scope.launch {
            val me = when (val r = source.me()) {
                is ApiResult.Ok -> r.value.also { startedLive = true; memory.onMe(it) }
                is ApiResult.Failed -> {
                    handle(r.error)
                    // No network or a passing failure at start: carry on as the saved session knows the person, so
                    // Today and notifications (and their offline copies) still load; pull to refresh starts again.
                    if (isRetryable(r.error) && memory.knownMe != null) memory.knownMe else return@launch
                }
            }
            val caps = source.capabilities().orHandle() ?: CapabilityAnswer.contractV1Only()
            val children = childrenOrHandle()
            // Read again just before the screens take them, so a config applied meanwhile (pull to refresh) is the one
            // both the screens and the source use.
            val switches = killSwitches()
            source.useKillSwitches(switches)
            _state.value = _state.value.copy(
                me = me, engine = CapabilityEngine(caps, switches), children = children, schoolTimeZone = caps.schoolTimeZone,
                schoolLocale = caps.schoolLocale,
                selectedChild = children.firstOrNull { memory.lastChild.isLast(it.id) }?.id ?: children.firstOrNull()?.id,
            )
            refreshToday()
            refreshNotifications()
        }
    }

    fun selectChild(id: String) {
        memory.lastChild.remember(id)
        _state.value = _state.value.copy(selectedChild = id, today = Load.Loading)
        scope.launch { refreshToday() }
    }

    /** Pull to refresh; a start that found no network is run again (STATE-1). */
    fun refreshAll() { if (!startedLive) start() else scope.launch { refreshToday(); refreshNotifications() } }

    /** Applies the kill switches of the config in use now, after a pull to refresh synced it (D-114). */
    fun applyKillSwitches() {
        val switches = killSwitches()
        source.useKillSwitches(switches)
        _state.value = _state.value.copy(engine = _state.value.engine.withKillSwitches(switches))
    }

    suspend fun refreshToday() {
        val r = source.today(_state.value.selectedChild)
        _state.value = _state.value.copy(today = r.toLoad(_state.value.today), todaySavedAt = (source as? OfflineSource)?.savedAt)
    }

    suspend fun refreshNotifications() {
        when (val r = source.notifications(null, PAGE, false)) {
            is ApiResult.Ok -> _state.value = _state.value.copy(
                notifications = Load.Ready(r.value.items, now()), unread = r.value.unread, nextCursor = r.value.next,
                notificationsSavedAt = (source as? OfflineSource)?.savedAt,
            )
            is ApiResult.Failed -> { handle(r.error); _state.value = _state.value.copy(notifications = keepOrFail(_state.value.notifications, r.error)) }
        }
    }

    fun loadMoreNotifications() {
        val cursor = _state.value.nextCursor ?: return
        val current = (_state.value.notifications as? Load.Ready)?.value ?: return
        scope.launch {
            val r = source.notifications(cursor, PAGE, false)
            if (r is ApiResult.Ok) _state.value = _state.value.copy(
                notifications = Load.Ready(current + r.value.items, now()), nextCursor = r.value.next, moreProblem = null,
            ) else if (r is ApiResult.Failed) {
                handle(r.error)
                // A line under the list says the next page did not come (STATE-11); the button stays to try again.
                _state.value = _state.value.copy(moreProblem = r.error)
            }
        }
    }

    fun markRead(ids: List<String>) = scope.launch {
        if (ids.isEmpty()) return@launch
        if (readSettled(source.markRead(ids.take(100)))) refreshNotifications()
    }

    fun markAllRead() = scope.launch {
        if (readSettled(source.markAllRead())) { refreshNotifications(); refreshToday() }
    }

    /**
     * A mark-as-read answer: a refusal goes through the shell like any other (a 401 signs out, a 426 shows the update
     * screen; SEC-7) and leaves a line on the notifications screen until the next one works (STATE-9).
     */
    private fun readSettled(r: ApiResult<Unit>): Boolean {
        val error = (r as? ApiResult.Failed)?.error
        if (error != null) handle(error)
        _state.value = _state.value.copy(readProblem = error)
        return error == null
    }

    suspend fun refreshSignRequests() {
        val r = source.documentsToSign()
        _state.value = _state.value.copy(signRequests = r.toLoad(_state.value.signRequests))
    }

    /** One document, one tap: signing is the person's own act and is never done in bulk. */
    fun sign(id: String) = scope.launch {
        when (val r = source.sign(id)) {
            is ApiResult.Ok -> {
                _state.value = _state.value.copy(justSigned = id, actionProblem = null)
                refreshSignRequests()
                refreshToday()
            }
            is ApiResult.Failed -> {
                handle(r.error)
                // The list stays; the action's own problem shows above it (STATE-4).
                _state.value = _state.value.copy(
                    actionProblem = r.error,
                    signRequests = _state.value.signRequests.takeIf { it is Load.Ready } ?: Load.Failed(r.error),
                )
            }
        }
    }

    suspend fun refreshFees() {
        val r = source.fees()
        _state.value = _state.value.copy(fees = r.toLoad(_state.value.fees))
    }

    suspend fun refreshApprovals() {
        val r = source.approvals()
        _state.value = _state.value.copy(approvals = r.toLoad(_state.value.approvals))
    }

    suspend fun refreshHomework() {
        val r = source.homework()
        _state.value = _state.value.copy(homework = r.toLoad(_state.value.homework))
    }

    /** Hands in homework with a photo that is already clean; [done] runs either way so the photo can be dropped. */
    fun submitHomework(id: String, photo: ByteArray, done: (Boolean) -> Unit) = scope.launch {
        when (val r = source.submitHomework(id, photo)) {
            is ApiResult.Ok -> {
                _state.value = _state.value.copy(justHandedIn = id, actionProblem = null)
                refreshHomework()
                refreshToday()
                done(true)
            }
            is ApiResult.Failed -> {
                handle(r.error)
                // The list stays; the action's own problem shows above it (STATE-4).
                _state.value = _state.value.copy(
                    actionProblem = r.error,
                    homework = _state.value.homework.takeIf { it is Load.Ready } ?: Load.Failed(r.error),
                )
                done(false)
            }
        }
    }

    fun decide(id: String, decision: Decision) = scope.launch {
        when (val r = source.decide(id, decision)) {
            is ApiResult.Ok -> { _state.value = _state.value.copy(actionProblem = null); refreshApprovals(); refreshToday() }
            is ApiResult.Failed -> {
                handle(r.error)
                // The list stays; the action's own problem shows above it (STATE-4).
                _state.value = _state.value.copy(
                    actionProblem = r.error,
                    approvals = _state.value.approvals.takeIf { it is Load.Ready } ?: Load.Failed(r.error),
                )
            }
        }
    }

    /** The children, or none: a refusal goes through the shell too (SEC-7), except "not for this account". */
    private suspend fun childrenOrHandle(): List<Child> = when (val r = source.children()) {
        is ApiResult.Ok -> r.value
        is ApiResult.Failed -> {
            if (r.error != ApiError.NotOpenToApp) handle(r.error)
            emptyList()
        }
    }

    private fun <T> ApiResult<T>.orHandle(): T? = when (this) {
        is ApiResult.Ok -> value
        is ApiResult.Failed -> { handle(error); null }
    }

    /** A refusal from a screen that calls its source itself (the concern): the shell acts on it as on its own. */
    fun report(error: ApiError) = handle(error)

    /** The feature on screen, set by the shell, so a sign-in again can bring the person back to it (D-131). */
    var currentModule: Module? = null

    private fun handle(error: ApiError) {
        if (error == ApiError.SignInAgain) onSignInAgain(null)
        // A pupil refused mid-session (contract step pupil): never retried, the session ends on the refusal's screen.
        if (error == ApiError.Forbidden(Refusal.STUDENT_WEB_ONLY.code)) onSignInAgain(Refusal.STUDENT_WEB_ONLY)
        if (error == ApiError.UpdateRequired) onUpdateRequired()
    }

    private fun <T> ApiResult<T>.toLoad(previous: Load<T>): Load<T> = when (this) {
        is ApiResult.Ok -> Load.Ready(value, now())
        is ApiResult.Failed -> { handle(error); keepOrFail(previous, error) }
    }

    /** Offline: keep what is on screen, marked with its time, rather than blanking it. */
    private fun <T> keepOrFail(previous: Load<T>, error: ApiError): Load<T> =
        if (previous is Load.Ready && keepsScreen(error)) previous.copy(problem = error) else Load.Failed(error)

    companion object { const val PAGE = 20 }
}

/**
 * Remembers which child was chosen last. Implementations keep only a one-way hash of the child's id, never the id
 * itself, so nothing about the child is readable from the phone's settings file.
 */
interface ChildMemory {
    fun isLast(childId: String): Boolean
    fun remember(childId: String)

    object None : ChildMemory {
        override fun isLast(childId: String) = false
        override fun remember(childId: String) = Unit
    }
}
