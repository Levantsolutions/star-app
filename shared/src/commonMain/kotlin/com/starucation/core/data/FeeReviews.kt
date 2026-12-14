package com.starucation.core.data

import com.starucation.core.api.ApiResult
import com.starucation.core.model.Money

/**
 * The events whose proposed fee waits for a principal's or vice principal's review (contract step 1.3, feature
 * `events.fees`, wiring step 7c). Approving or rejecting needs a fresh step-up (`event.fee_approve`) for both decisions.
 * Nothing of an event is ever cached, logged or put in a notification. Money stays in integer minor units.
 */
interface FeeReviewsData {
    /** The upcoming events with a proposed fee that waits for review. */
    suspend fun feeReviews(): ApiResult<FeeReviews>

    /** Approves or rejects one event's proposed fee (403 `step_up_required` comes back as is). */
    suspend fun reviewFee(id: String, decision: FeeDecision, note: String?): ApiResult<FeeDecision>
}

enum class FeeDecision(val wire: String) {
    APPROVE("approve"), REJECT("reject");

    companion object {
        /** openapi `POST events/{id}/fee/review`: `note` maxLength 300; a reject needs at least 2 characters. */
        const val NOTE_MAX = 300
        const val REJECT_NOTE_MIN = 2

        fun of(wire: String): FeeDecision? = entries.firstOrNull { it.wire == wire }

        /** The note as it is sent: trimmed, and null when empty, so an empty note is never sent. */
        fun cleanNote(note: String?): String? = note?.trim()?.takeIf { it.isNotEmpty() }

        /**
         * True for a note the contract takes with [decision]: an approve's note is optional, a reject's is required;
         * either is at most 300 characters after trimming, and a reject's at least 2.
         */
        fun noteFits(decision: FeeDecision, note: String?): Boolean {
            val clean = cleanNote(note)
            return when (decision) {
                APPROVE -> clean == null || clean.length <= NOTE_MAX
                REJECT -> clean != null && clean.length in REJECT_NOTE_MIN..NOTE_MAX
            }
        }
    }
}

/** The list, and whether the platform cut it after the school's first 200 upcoming events (the rest are on the web). */
data class FeeReviews(val events: List<FeeReviewEvent>, val truncated: Boolean) {
    override fun toString(): String = "FeeReviews(${events.size} events, truncated=$truncated)"
}

/**
 * One event as the reviewer sees it, with exactly the fields the contract lists. Times are platform instants, read in
 * the school's zone on screen. Plain text only.
 */
data class FeeReviewEvent(
    val id: String,
    val title: String,
    val place: String,
    val startsAt: String,
    val endsAt: String,
    val audience: String,
    val className: String?,
    val groupName: String?,
    val capacity: Int?,
    val fee: FeeReviewFee,
) {
    /** Ids and states only: the title, place and names are never printed. */
    override fun toString(): String = "FeeReviewEvent(id=$id, held=${fee.held})"
}

/**
 * An event's fee: [amountMinor] is the fee in force (null before the first approval), [proposedMinor] the one waiting
 * for review, both in the currency's minor units. [held] is true for a new event that families do not see until its
 * fee is approved.
 */
data class FeeReviewFee(
    val amountMinor: Long?,
    val currency: String?,
    val dueOn: String?,
    val proposedMinor: Long?,
    val held: Boolean,
) {
    /** The fee in force as money, or null without an amount or a currency code the app can show. */
    val inForce: Money? get() = money(amountMinor)

    /** The proposed fee as money, or null without an amount or a currency code the app can show. */
    val proposed: Money? get() = money(proposedMinor)

    private fun money(minor: Long?): Money? =
        if (minor != null && currency != null && ISO_CURRENCY.matches(currency)) Money(minor, currency) else null

    override fun toString(): String = "FeeReviewFee(held=$held)"

    private companion object {
        val ISO_CURRENCY = Regex("^[A-Z]{3}$")
    }
}
