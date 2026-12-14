package com.starucation.core.api

import com.starucation.core.data.FeeDecision
import com.starucation.core.data.FeeReviewEvent
import com.starucation.core.data.FeeReviewFee
import com.starucation.core.data.FeeReviews
import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.arr
import com.starucation.core.json.bool
import com.starucation.core.json.int
import com.starucation.core.json.isPresent
import com.starucation.core.json.long
import com.starucation.core.json.obj
import com.starucation.core.json.objects
import com.starucation.core.json.str
import com.starucation.core.json.strOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Step 1.3 (event fee reviews, feature `events.fees`), wiring step 7c, contract 21e0ab03. Exactly the listed fields are
 * read. The review POST carries `{ decision, note? }` only, with no Idempotency-Key, and is never repeated on its own;
 * the step-up code goes only to step-up.
 */
class FeeReviewsApi(private val api: MobileApi) {

    /** `GET events/fee-reviews`: PRINCIPAL or VICEPRINCIPAL only; anyone else 403. */
    suspend fun list(token: String): ApiResult<FeeReviews> = api.call(ContractV1.FEE_REVIEWS, token) { parseList(it) }

    /**
     * `POST events/{id}/fee/review` (step-up `event.fee_approve`): 200 `{ review: { id, decision } }`. An id the app
     * would not send in a path, or a note outside the contract's rules, is never sent.
     */
    suspend fun review(token: String, id: String, decision: FeeDecision, note: String?): ApiResult<FeeDecision> {
        if (!MobileApi.isPathId(id)) return ApiResult.Failed(ApiError.NotFound)
        if (!FeeDecision.noteFits(decision, note)) return ApiResult.Failed(ApiError.Invalid(null))
        return api.call(ContractV1.FEE_REVIEW, token, body = body(decision, note), pathId = id) { parseReview(it) }
    }

    companion object {
        /** The bound the contract gives: the platform cuts the list after the school's first 200 upcoming events. */
        const val MAX_EVENTS = 200

        /** `{ decision, note? }`: the note trimmed, and left out when empty. */
        fun body(decision: FeeDecision, note: String?): String = buildJsonObject {
            put("decision", decision.wire)
            FeeDecision.cleanNote(note)?.let { put("note", it) }
        }.toString()

        fun parseList(o: JsonObject): FeeReviews = FeeReviews(
            events = o.arr("events").objects().map(::parseEvent).distinctBy { it.id }.take(MAX_EVENTS),
            truncated = o.bool("truncated"),
        )

        fun parseEvent(o: JsonObject): FeeReviewEvent = FeeReviewEvent(
            id = o.str("id"),
            title = o.str("title"),
            place = o.str("place"),
            startsAt = o.str("startsAt"),
            endsAt = o.str("endsAt"),
            audience = o.str("audience"),
            className = o.strOrNull("className")?.takeIf { it.isNotBlank() },
            groupName = o.strOrNull("groupName")?.takeIf { it.isNotBlank() },
            capacity = if (o["capacity"].isPresent()) o.int("capacity") else null,
            fee = parseFee(o.obj("fee")),
        )

        private fun parseFee(o: JsonObject): FeeReviewFee = FeeReviewFee(
            amountMinor = if (o["amountMinor"].isPresent()) o.long("amountMinor") else null,
            currency = o.strOrNull("currency"),
            dueOn = o.strOrNull("dueOn"),
            proposedMinor = if (o["proposedMinor"].isPresent()) o.long("proposedMinor") else null,
            held = o.bool("held"),
        )

        fun parseReview(o: JsonObject): FeeDecision =
            FeeDecision.of(o.obj("review").str("decision")) ?: throw JsonShapeException("decision")
    }
}
