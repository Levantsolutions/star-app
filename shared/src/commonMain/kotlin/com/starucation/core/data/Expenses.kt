package com.starucation.core.data

import com.starucation.core.format.plusDays
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Money

/**
 * One list of claims (the person's own, or the approver's queue), the school's categories (from the platform's list)
 * and the school's currency. [canApprove] is the platform's word that the person may decide claims (step 1.3); the
 * counts are of both lists.
 */
data class ExpenseClaims(
    val claims: List<ExpenseClaim>,
    val categories: List<ExpenseCategory>,
    val currency: String,
    val canApprove: Boolean = false,
    val mineCount: Int = 0,
    val queueCount: Int = 0,
) {
    /** Ids and counts only: claims carry names and amounts. */
    override fun toString(): String = "ExpenseClaims(${claims.size} claims, ${categories.size} categories, canApprove=$canApprove)"
}

data class ExpenseCategory(val id: String, val name: String, val code: String? = null)

/**
 * One claim. [category] is the category's name as the school wrote it; [incurred] is the day the money was spent.
 * [mine] is true when the person filed it (only then may they submit it or change its receipts); [claimant] is the
 * filer's name on a claim in the queue. [currentStep] is the label of the step waiting for a decision, if any.
 */
data class ExpenseClaim(
    val id: String,
    val title: String,
    val amount: Money,
    val category: String?,
    val incurred: CalendarDate?,
    val status: ExpenseStatus,
    val number: Int? = null,
    val description: String? = null,
    val mine: Boolean = true,
    val claimant: String? = null,
    val adjustmentNote: String? = null,
    val receipts: List<ClaimReceipt> = emptyList(),
    val receiptsAmount: Money? = null,
    val steps: List<ClaimStep> = emptyList(),
    val currentStep: String? = null,
    val submitted: CalendarDate? = null,
    val categoryId: String? = null,
) {
    /** The person's own draft or a claim sent back to them: they may change its receipts and submit it. */
    val editable: Boolean get() = mine && (status == ExpenseStatus.DRAFT || status == ExpenseStatus.ADJUSTMENT_REQUESTED)

    /** Someone else's claim with a step waiting: the platform decides whether this person may decide it. */
    val awaitsDecision: Boolean get() = !mine && currentStep != null

    /** Ids, counts and states only: the title, amount, names and notes are a person's. */
    override fun toString(): String = "ExpenseClaim(id=$id, status=$status, receipts=${receipts.size}, steps=${steps.size})"
}

/** A receipt on a claim. The file itself never comes with a claim (step 1.6). */
data class ClaimReceipt(val id: String, val amount: Money?, val note: String?) {
    override fun toString(): String = "ClaimReceipt(id=$id)"
}

/** One approval step: its label, the platform's status word, and the approver by name once decided. */
data class ClaimStep(val order: Int, val label: String, val status: String, val decided: CalendarDate?, val comment: String?, val approver: String?) {
    override fun toString(): String = "ClaimStep(order=$order, status=$status)"
}

/** A decision on a claim's current step (step 1.3). A refusal or a request for changes needs a comment. */
enum class ClaimDecision(val wire: String, val needsComment: Boolean) {
    APPROVED("APPROVED", false), REJECTED("REJECTED", true), ADJUSTMENT_REQUESTED("ADJUSTMENT_REQUESTED", true);

    companion object {
        const val MAX_COMMENT = 1000

        /** The comment to send, trimmed; null when none is needed and none is typed. False when it does not fit. */
        fun commentFits(decision: ClaimDecision, comment: String?): Boolean {
            val text = comment?.trim().orEmpty()
            return text.length <= MAX_COMMENT && (!decision.needsComment || text.isNotEmpty())
        }
    }
}

/** The platform's claim states, in its own order. Settling happens on the website. */
enum class ExpenseStatus(val wire: String) {
    DRAFT("DRAFT"), SUBMITTED("SUBMITTED"), IN_REVIEW("IN_REVIEW"), ADJUSTMENT_REQUESTED("ADJUSTMENT_REQUESTED"),
    APPROVED("APPROVED"), REJECTED("REJECTED"), SETTLED_EXTERNALLY("SETTLED_EXTERNALLY");

    companion object {
        fun fromWire(value: String): ExpenseStatus? = entries.firstOrNull { it.wire.equals(value, ignoreCase = true) }
    }
}

/** A claim as the person fills it in. Receipts are uploaded first and named on it by their document ids. */
data class NewExpenseClaim(
    val title: String,
    val amount: Money,
    val categoryId: String?,
    val incurred: CalendarDate,
    val description: String? = null,
) {
    enum class Problem { TITLE, AMOUNT, CATEGORY, DATE, DESCRIPTION }

    override fun toString(): String = "NewExpenseClaim(category=$categoryId)"

    /**
     * The first thing the platform would refuse, checked before sending: a title of 2 to 120 characters, an amount
     * above zero and within the platform's cap, a category when the school has any, and a day that is not in the
     * future nor more than a year back.
     */
    fun problem(today: CalendarDate, categories: List<ExpenseCategory>): Problem? = when {
        title.trim().length !in 2..MAX_TITLE -> Problem.TITLE
        amount.minor <= 0 || amount.minor > MAX_AMOUNT_MINOR -> Problem.AMOUNT
        categories.isNotEmpty() && categories.none { it.id == categoryId } -> Problem.CATEGORY
        incurred > today || incurred < today.plusDays(-MAX_DAYS_BACK) -> Problem.DATE
        (description?.length ?: 0) > MAX_DESCRIPTION -> Problem.DESCRIPTION
        else -> null
    }

    companion object {
        const val MAX_TITLE = 120
        /** The largest amount the platform stores, 2^53 - 1 minor units; the platform's own rules may refuse less. */
        const val MAX_AMOUNT_MINOR = 9_007_199_254_740_991L
        const val MAX_DAYS_BACK = 365
        const val MAX_DESCRIPTION = 2000
    }
}
