package com.starucation.app.ui.screens

import com.starucation.core.offline.OfflineSource
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.capability.CapabilityEngine
import com.starucation.core.capability.Module
import com.starucation.core.data.Child
import com.starucation.core.data.ApprovalRequest
import com.starucation.core.data.AttendanceRegister
import com.starucation.core.data.Mark
import com.starucation.core.data.CheckoutStep
import com.starucation.core.data.Decision
import com.starucation.core.data.ConcernsData
import com.starucation.core.data.ExpenseClaims
import com.starucation.core.model.CalendarDate
import com.starucation.core.data.HomeworkTask
import com.starucation.core.data.NewExpenseClaim
import com.starucation.core.data.Invoice
import com.starucation.core.data.Receipt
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
sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ready<T>(val value: T, val refreshedAtMillis: Long) : Load<T>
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
    val unread: Int = 0,
    val nextCursor: String? = null,
    val signRequests: Load<List<SignRequest>> = Load.Loading,
    /** The document just signed, for the confirmation line. */
    val justSigned: String? = null,
    val fees: Load<List<Invoice>> = Load.Loading,
    /** The receipt of the payment just made, shown when the person returns from the checkout. */
    val lastReceipt: Receipt? = null,
    val approvals: Load<List<ApprovalRequest>> = Load.Loading,
    val register: Load<AttendanceRegister?> = Load.Loading,
    /** Set once the register on screen has been saved in this visit. */
    val registerJustSaved: Boolean = false,
    val homework: Load<List<HomeworkTask>> = Load.Loading,
    /** The homework just handed in, for the confirmation line. */
    val justHandedIn: String? = null,
    val expenses: Load<ExpenseClaims> = Load.Loading,
    /** The school's IANA time zone from the platform, for the school's "today". */
    val schoolTimeZone: String? = null,
    /** The school's locale from the platform (BCP 47), for the order of the school's week. */
    val schoolLocale: String? = null,
    /** Set once a claim has been submitted in this visit, for the confirmation line. */
    val justClaimed: Boolean = false,
)

/**
 * State for the signed-in (or demo) shell. Built once per data source; every screen
 * reads fresh data on open and on pull-to-refresh, and refreshes on push (section 8).
 */
class ShellModel(
    private val source: SchoolDataSource,
    private val scope: CoroutineScope,
    private val killSwitches: () -> Set<Module>,
    private val onSignInAgain: () -> Unit,
    private val onUpdateRequired: () -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
    /** Hour of the day on the phone, for the home greeting. */
    val hourOfDay: () -> Int = { java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) },
    /** The child chosen last time on this phone, so home opens on them (D-058). */
    private val lastChild: ChildMemory = ChildMemory.None,
    /** The clock behind [today]; fixed in tests. */
    private val clock: java.time.Clock = java.time.Clock.systemUTC(),
) {
    private val _state = MutableStateFlow(ShellState())
    val state: StateFlow<ShellState> = _state
    val isDemo get() = source.mode == SchoolDataSource.Mode.DEMO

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

    fun start() {
        scope.launch {
            val me = source.me().orHandle() ?: return@launch
            val caps = source.capabilities().orHandle() ?: CapabilityAnswer.contractV1Only()
            val children = (source.children() as? ApiResult.Ok)?.value.orEmpty()
            _state.value = _state.value.copy(
                me = me, engine = CapabilityEngine(caps, killSwitches()), children = children, schoolTimeZone = caps.schoolTimeZone,
                schoolLocale = caps.schoolLocale,
                selectedChild = children.firstOrNull { lastChild.isLast(it.id) }?.id ?: children.firstOrNull()?.id,
            )
            refreshToday()
            refreshNotifications()
        }
    }

    fun selectChild(id: String) {
        lastChild.remember(id)
        _state.value = _state.value.copy(selectedChild = id, today = Load.Loading)
        scope.launch { refreshToday() }
    }

    fun refreshAll() { scope.launch { refreshToday(); refreshNotifications() } }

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
                notifications = Load.Ready(current + r.value.items, now()), nextCursor = r.value.next,
            ) else if (r is ApiResult.Failed) handle(r.error)
        }
    }

    fun markRead(ids: List<String>) = scope.launch {
        if (ids.isEmpty()) return@launch
        if (source.markRead(ids.take(100)) is ApiResult.Ok) refreshNotifications()
    }

    fun markAllRead() = scope.launch {
        if (source.markAllRead() is ApiResult.Ok) { refreshNotifications(); refreshToday() }
    }

    suspend fun refreshSignRequests() {
        val r = source.documentsToSign()
        _state.value = _state.value.copy(signRequests = r.toLoad(_state.value.signRequests))
    }

    /** One document, one tap: signing is the person's own act and is never done in bulk. */
    fun sign(id: String) = scope.launch {
        when (val r = source.sign(id)) {
            is ApiResult.Ok -> {
                _state.value = _state.value.copy(justSigned = id)
                refreshSignRequests()
                refreshToday()
            }
            is ApiResult.Failed -> {
                handle(r.error)
                _state.value = _state.value.copy(signRequests = Load.Failed(r.error))
            }
        }
    }

    suspend fun refreshFees() {
        val r = source.fees()
        _state.value = _state.value.copy(fees = r.toLoad(_state.value.fees))
    }

    /** Pays one invoice after the person's own tap. [openHosted] opens the school's checkout in the browser tab. */
    fun pay(invoiceId: String, openHosted: (String) -> Unit) = scope.launch {
        when (val r = source.checkout(invoiceId)) {
            is ApiResult.Ok -> when (val step = r.value) {
                is CheckoutStep.Hosted -> openHosted(step.url)
                is CheckoutStep.Simulated -> {
                    _state.value = _state.value.copy(lastReceipt = step.receipt)
                    refreshFees()
                    refreshToday()
                }
            }
            is ApiResult.Failed -> {
                handle(r.error)
                _state.value = _state.value.copy(fees = Load.Failed(r.error))
            }
        }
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
                _state.value = _state.value.copy(justHandedIn = id)
                refreshHomework()
                refreshToday()
                done(true)
            }
            is ApiResult.Failed -> {
                handle(r.error)
                _state.value = _state.value.copy(homework = Load.Failed(r.error))
                done(false)
            }
        }
    }

    suspend fun refreshExpenses() {
        val r = source.expenses()
        _state.value = _state.value.copy(expenses = r.toLoad(_state.value.expenses))
    }

    /** Submits a claim with a receipt that is already clean; [done] runs either way so the receipt can be dropped. */
    fun submitExpense(claim: NewExpenseClaim, receipt: ByteArray, done: (Boolean) -> Unit) = scope.launch {
        when (val r = source.submitExpense(claim, receipt)) {
            is ApiResult.Ok -> {
                _state.value = _state.value.copy(justClaimed = true)
                refreshExpenses()
                done(true)
            }
            is ApiResult.Failed -> {
                handle(r.error)
                _state.value = _state.value.copy(expenses = Load.Failed(r.error))
                done(false)
            }
        }
    }

    suspend fun refreshRegister() {
        val r = source.currentRegister()
        _state.value = _state.value.copy(register = r.toLoad(_state.value.register), registerJustSaved = false)
    }

    fun saveRegister(lessonKey: String, marks: Map<String, Mark>) = scope.launch {
        when (val r = source.saveRegister(lessonKey, marks)) {
            is ApiResult.Ok -> { refreshRegister(); _state.value = _state.value.copy(registerJustSaved = true) }
            is ApiResult.Failed -> {
                handle(r.error)
                _state.value = _state.value.copy(register = Load.Failed(r.error))
            }
        }
    }

    fun decide(id: String, decision: Decision) = scope.launch {
        when (val r = source.decide(id, decision)) {
            is ApiResult.Ok -> { refreshApprovals(); refreshToday() }
            is ApiResult.Failed -> {
                handle(r.error)
                _state.value = _state.value.copy(approvals = Load.Failed(r.error))
            }
        }
    }

    private fun <T> ApiResult<T>.orHandle(): T? = when (this) {
        is ApiResult.Ok -> value
        is ApiResult.Failed -> { handle(error); null }
    }

    private fun handle(error: ApiError) {
        if (error == ApiError.SignInAgain) onSignInAgain()
        if (error == ApiError.UpdateRequired) onUpdateRequired()
    }

    private fun <T> ApiResult<T>.toLoad(previous: Load<T>): Load<T> = when (this) {
        is ApiResult.Ok -> Load.Ready(value, now())
        is ApiResult.Failed -> { handle(error); keepOrFail(previous, error) }
    }

    /** Offline: keep what is on screen, marked with its time, rather than blanking it. */
    private fun <T> keepOrFail(previous: Load<T>, error: ApiError): Load<T> =
        if (previous is Load.Ready && error == ApiError.Offline) previous else Load.Failed(error)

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
