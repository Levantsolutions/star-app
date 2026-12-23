package com.starucation.core.data

import com.starucation.core.api.ApiResult
import com.starucation.core.model.Money

/**
 * School events a guardian's children see, and the guardian's reply for one child (contract v1 step 1.2, feature
 * `events`; wiring step 3d-1). Every answer is read fresh and held in memory only (docs/SECURITY.md).
 */
interface EventsData {
    /** The upcoming or past events, at most 200 ([EventList.truncated] says when there were more). */
    suspend fun events(window: EventWindow): ApiResult<EventList>

    /** One event. An event the family does not see, or of another school, is [com.starucation.core.api.ApiError.NotFound]. */
    suspend fun event(id: String): ApiResult<SchoolEvent>

    /** Replies for one linked child. Never retried: the person taps again if it did not go through. */
    suspend fun replyEvent(id: String, studentId: String, response: EventResponse): ApiResult<EventReplyResult>
}

/** A guardian's reply to an event for one child (contract 21e0ab03 `GOING | MAYBE | NOT_GOING`). */
enum class EventResponse(val wire: String) {
    GOING("GOING"),
    MAYBE("MAYBE"),
    NOT_GOING("NOT_GOING");

    companion object {
        /** Null for a value the contract does not list. */
        fun of(wire: String): EventResponse? = entries.firstOrNull { it.wire == wire }
    }
}

/** Which events to list: `when=upcoming` (the platform's default) or `when=past`. */
enum class EventWindow(val wire: String) { UPCOMING("upcoming"), PAST("past") }

data class EventCounts(val going: Int, val maybe: Int, val notGoing: Int)

/** The fee invoice an event reply created for a child. `status` is the platform's word; the app does not show it yet. */
data class EventCharge(val invoiceNumber: String, val status: String)

/** One linked child who sees the event, with the guardian's reply for them. */
data class EventChild(val studentId: String, val name: String, val response: EventResponse?, val charge: EventCharge?) {
    /** Kept out of logs and crash text (SEC-8, D-170): the child's name. */
    override fun toString() = "EventChild(studentId=$studentId, response=$response)"
}

/** The event's price. `amount` is null when the platform gives no amount or currency. */
data class EventFee(val amount: Money?, val dueOn: String?, val awaitingApproval: Boolean)

/** A school event a linked child sees (openapi `Event`). Times are platform instants. */
data class SchoolEvent(
    val id: String,
    val title: String,
    val description: String,
    val place: String,
    val startsAt: String,
    val endsAt: String,
    val audience: String,
    val className: String?,
    val groupName: String?,
    val capacity: Int?,
    val cancelledAt: String?,
    val counts: EventCounts,
    val myResponse: EventResponse?,
    val children: List<EventChild>,
    val fee: EventFee?,
) {
    val cancelled get() = cancelledAt != null
}

data class EventList(val events: List<SchoolEvent>, val truncated: Boolean)

/** A released invoice after a reply: `kind` is the platform's word. */
data class ReleasedCharge(val invoiceNumber: String, val kind: String)

/** The answer to a reply. */
data class EventReplyResult(
    val response: EventResponse,
    val counts: EventCounts,
    val studentId: String?,
    val charge: EventCharge?,
    val released: List<ReleasedCharge>,
)
