package com.starucation.core.data

import com.starucation.core.model.Money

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
data class EventChild(val studentId: String, val name: String, val response: EventResponse?, val charge: EventCharge?)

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
