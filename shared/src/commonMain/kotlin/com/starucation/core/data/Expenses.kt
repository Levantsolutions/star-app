package com.starucation.core.data

import com.starucation.core.format.plusDays
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Money

/** The person's claims, the school's categories (from the platform's list) and the school's currency. */
data class ExpenseClaims(val claims: List<ExpenseClaim>, val categories: List<ExpenseCategory>, val currency: String)

data class ExpenseCategory(val id: String, val name: String)

/** One claim. [category] is the category's name as the school wrote it; [incurred] is the day the money was spent. */
data class ExpenseClaim(
    val id: String,
    val title: String,
    val amount: Money,
    val category: String?,
    val incurred: CalendarDate?,
    val status: ExpenseStatus,
)

/** The platform's claim states, in its own order. Settling happens on the website. */
enum class ExpenseStatus(val wire: String) {
    DRAFT("DRAFT"), SUBMITTED("SUBMITTED"), IN_REVIEW("IN_REVIEW"), ADJUSTMENT_REQUESTED("ADJUSTMENT_REQUESTED"),
    APPROVED("APPROVED"), REJECTED("REJECTED"), SETTLED_EXTERNALLY("SETTLED_EXTERNALLY");

    companion object {
        fun fromWire(value: String): ExpenseStatus? = entries.firstOrNull { it.wire.equals(value, ignoreCase = true) }
    }
}

/** A claim as the person fills it in. The receipt photo travels separately and is never part of this. */
data class NewExpenseClaim(val title: String, val amount: Money, val categoryId: String?, val incurred: CalendarDate) {
    enum class Problem { TITLE, AMOUNT, CATEGORY, DATE }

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
        else -> null
    }

    companion object {
        const val MAX_TITLE = 120
        /** The largest amount the platform stores, 2^53 - 1 minor units; the platform's own rules may refuse less. */
        const val MAX_AMOUNT_MINOR = 9_007_199_254_740_991L
        const val MAX_DAYS_BACK = 365
    }
}
