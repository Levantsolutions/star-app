package com.starucation.core.data

import com.starucation.core.capability.KillSwitches

import com.starucation.core.api.ApiResult
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.capability.Module
import com.starucation.core.expenses.ReceiptFile
import com.starucation.core.expenses.ReceiptLimits
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Me
import com.starucation.core.model.Money
import com.starucation.core.model.NotificationPage

/**
 * The one interface every screen reads from (section 0.1). [PlatformSource]
 * calls the real API and is the default; DemoSource reads the bundled made-up
 * dataset. Screens are written once against this interface.
 */
interface SchoolDataSource :
    SignaturesData, FeesData, ApprovalsData, TeachingData, HomeworkData, ExpensesData, ConcernsData, FamilyData, EventsData,
    FormsData, NoticesData, InboxData, GradesData, TeacherWorkData, LeaveData, StaffNoticesData,
    FeeReviewsData, ChatData, SigningData {
    val mode: Mode

    suspend fun me(): ApiResult<Me>
    suspend fun capabilities(): ApiResult<CapabilityAnswer>
    suspend fun children(): ApiResult<List<Child>>
    suspend fun today(childId: String?): ApiResult<TodaySnapshot>
    suspend fun notifications(before: String?, limit: Int, unreadOnly: Boolean): ApiResult<NotificationPage>
    suspend fun markRead(ids: List<String>): ApiResult<Unit>
    suspend fun markAllRead(): ApiResult<Unit>

    /** The app config's kill switches, for the source's own gates; real mode applies them to every data call (SEC-1). */
    fun useKillSwitches(switches: KillSwitches) {}

    enum class Mode { PLATFORM, DEMO }
}

/** Documents to sign (journey 14.1). One interface per feature keeps each small. */
interface SignaturesData {
    /** Documents waiting for the person's signature (theirs or a child's), unsigned first. */
    suspend fun documentsToSign(): ApiResult<List<SignRequest>>

    /** Signs one document. The signature is the person's own act, so it is never done in bulk. */
    suspend fun sign(id: String): ApiResult<Unit>
}

/** The approvals inbox (journey 14.6): expense claims, leave requests and documents to countersign. */
interface ApprovalsData {
    /** Requests waiting for the person, undecided first. */
    suspend fun approvals(): ApiResult<List<ApprovalRequest>>

    /** Decides one request. Each request is decided on its own; there is no "approve all". */
    suspend fun decide(id: String, decision: Decision): ApiResult<Unit>
}

/** Homework, and handing it in with a photo (journey 14.3). */
interface HomeworkData {
    /** The student's homework, or a guardian's children's (read only); not yet handed in first. */
    suspend fun homework(): ApiResult<List<HomeworkTask>>

    /**
     * Hands in one piece of homework with one photo. The photo must already be a JPEG within
     * [com.starucation.core.photo.PhotoLimits] with no metadata; anything else is refused.
     */
    suspend fun submitHomework(id: String, photo: ByteArray): ApiResult<Unit>
}

/**
 * Expense claims (journey 14.5; contract step 1.3 part 1 and step 1.6, wiring step 7a). A claim is made as a draft with
 * receipts uploaded first, then submitted; approvers decide claims with a fresh step-up. No call here is repeated on its
 * own, and settling a claim stays on the website.
 */
interface ExpensesData {
    /** The person's own claims (newest first), the school's categories, its currency and whether they may decide claims. */
    suspend fun expenses(): ApiResult<ExpenseClaims>

    /** The claims waiting for this approver; never their own. Only for the approver roles when [expenses] says they may. */
    suspend fun expenseQueue(): ApiResult<ExpenseClaims>

    /** One claim the person may see. */
    suspend fun expenseClaim(id: String): ApiResult<ExpenseClaim>

    /** The receipt limits in force: the contract's, narrowed by the capability answer. */
    fun receiptLimits(): ReceiptLimits

    /** Uploads one checked receipt into the person's private document vault; answers its document id. */
    suspend fun uploadReceipt(file: ReceiptFile): ApiResult<String>

    /** Makes a draft claim naming receipts uploaded by [uploadReceipt]. */
    suspend fun createClaim(claim: NewExpenseClaim, receiptIds: List<String>): ApiResult<ExpenseClaim>

    /** Replaces the receipts of the person's own draft or sent-back claim. */
    suspend fun replaceReceipts(id: String, receiptIds: List<String>): ApiResult<ExpenseClaim>

    /** Sends the person's own draft or sent-back claim for approval. */
    suspend fun submitClaim(id: String): ApiResult<ExpenseClaim>

    /** Decides the current step of a claim (step-up `expenses.decide`: 403 `step_up_required` comes back as is). */
    suspend fun decideClaim(id: String, decision: ClaimDecision, comment: String?): ApiResult<ExpenseClaim>

    /** The code typed into the step-up prompt for a decision; sent only to the step-up route. */
    suspend fun confirmClaimStepUp(code: String): StepUpAnswer
}

/** Fees and payment (journey 14.2). */
interface FeesData {
    /** The fees of the person's children (guardians), open ones first. */
    suspend fun fees(): ApiResult<List<Invoice>>

    /**
     * Starts paying one invoice in full. Never pays without the person's own tap on that invoice. [idempotencyKey] names
     * this payment attempt (contract step 1.5): the same key only when the same attempt is sent again.
     */
    suspend fun checkout(invoiceId: String, idempotencyKey: String): ApiResult<CheckoutStep>

    /**
     * The result of a hosted checkout started from the app ([CheckoutStep.Hosted.ref]) for [invoiceId]. Only
     * [CheckoutStatus.PAID] means paid; the return from the browser tab alone never does.
     */
    suspend fun checkoutStatus(ref: String, invoiceId: String): ApiResult<CheckoutStatus>
}

/** A guardian's linked child. [summary] is the overview's line for home, when the source has one. */
data class Child(val id: String, val name: String, val className: String?, val summary: ChildSummary? = null) {
    /** A child's name and class stay out of logs and crash text (SEC-8). */
    override fun toString(): String = "Child(id=$id)"
}

/**
 * One invoice. [amount] is what is still owed; [receipt] is set once it is paid. [due] is the school day it is due, or
 * null when the source could not date it. [canPay] is whether the app offers "Pay"; the checkout route still decides.
 */
data class Invoice(
    val id: String,
    val title: String,
    val childName: String?,
    val amount: Money,
    val due: CalendarDate?,
    val receipt: Receipt?,
    val status: FeeStatus = if (receipt != null) FeeStatus.PAID else FeeStatus.PENDING,
    /** The school's invoice number, when the source has one. */
    val number: String? = null,
    val canPay: Boolean = receipt == null,
) {
    val paid: Boolean get() = status == FeeStatus.PAID

    /** Still owed: something left to pay and not paid, cancelled or refunded (a status added later counts as owed). */
    val open: Boolean get() = status !in SETTLED && amount.minor > 0

    /** Names, titles and numbers stay out of logs and crash text. */
    override fun toString(): String = "Invoice(id=$id, status=$status, amount=$amount, due=$due, paid=${receipt != null}, canPay=$canPay)"

    companion object {
        /** Open invoices first, then by due day (undated last). */
        val ORDER: Comparator<Invoice> = compareBy<Invoice> { !it.open }.thenBy(nullsLast()) { it.due }

        private val SETTLED = setOf(FeeStatus.PAID, FeeStatus.CANCELLED, FeeStatus.REFUNDED)
    }
}

/** A payment's receipt: its number, when the school issued one, and the amount paid. */
data class Receipt(val reference: String?, val amount: Money)

/** What happens after "Pay": the school's hosted checkout (real mode), or a finished simulated payment (demo). */
sealed interface CheckoutStep {
    /**
     * The provider's hosted card page (real mode), opened in the system browser tab, never in the app. [ref] reads the
     * result afterwards. Both stay in memory only and out of logs.
     */
    data class Hosted(val ref: String, val url: String) : CheckoutStep {
        override fun toString(): String = "Hosted(<redacted>)"
    }

    /** Demo only: no gateway, no card, no money moves. */
    data class Simulated(val receipt: Receipt) : CheckoutStep
}

/** `status` of `GET fees/checkout/{ref}`: only [PAID] means paid. */
enum class CheckoutStatus { PENDING, PAID, EXPIRED }

data class HomeworkTask(
    val id: String,
    val title: String,
    val subject: String,
    val childName: String?,
    /** Null when the school set no due date (a pupil's task in real mode). */
    val due: CalendarDate?,
    val submitted: Boolean,
    val canSubmit: Boolean,
    /** Marked by the teacher (a pupil's task in real mode); the marks are on Grades. */
    val marked: Boolean = false,
) {
    /** Kept out of logs and crash text (SEC-8, D-170): the child's name. */
    override fun toString() = "HomeworkTask(id=$id, due=${due?.iso()}, submitted=$submitted, marked=$marked)"
}

data class ApprovalRequest(
    val id: String,
    val kind: ApprovalKind,
    val title: String,
    val requestedBy: String,
    val amount: Money?,
    val decision: Decision?,
) {
    /** Kept out of logs and crash text (SEC-8, D-170): who asked. */
    override fun toString() = "ApprovalRequest(id=$id, kind=$kind, decision=$decision)"
}

enum class ApprovalKind { EXPENSE, LEAVE, SIGNATURE, OTHER }

enum class Decision { APPROVED, REJECTED }

/** A document to sign. [childName] is set when a guardian signs for a child. */
data class SignRequest(val id: String, val title: String, val childName: String?, val due: CalendarDate?, val signed: Boolean) {
    /** Kept out of logs and crash text (SEC-8, D-170): the child's name. */
    override fun toString() = "SignRequest(id=$id, due=${due?.iso()}, signed=$signed)"
}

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
data class Lesson(val start: String, val end: String, val subject: String, val room: String?, val teacher: String?) {
    /** Kept out of logs and crash text (SEC-8, D-170): the teacher's name. */
    override fun toString() = "Lesson(start=$start, end=$end)"
}
