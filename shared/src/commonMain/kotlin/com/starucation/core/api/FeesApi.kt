package com.starucation.core.api

import com.starucation.core.data.CheckoutStatus
import com.starucation.core.data.CheckoutStep
import com.starucation.core.data.FeeItem
import com.starucation.core.data.FeeStatus
import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.arr
import com.starucation.core.json.bool
import com.starucation.core.json.long
import com.starucation.core.json.objects
import com.starucation.core.json.str
import com.starucation.core.model.Money
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The fee list of contract v1 step 1.2 (feature `fees`; wiring step 4a) and paying by card, step 1.5 (`fees.checkout`;
 * wiring step 4b). The list sends no filter, so nothing about a child travels in the URL. Only the fields of contract
 * 21e0ab03 are read; others are ignored. Only the card provider (`STRIPE`) is used: no card data ever passes through the
 * app, which opens the provider's own page in the system browser tab.
 */
class FeesApi(private val api: MobileApi) {

    /** `GET /api/v1/mobile/fees`. A 422 (a total too large to answer) reads as invalid, as every 422 does. */
    suspend fun fees(token: String): ApiResult<List<FeeItem>> = api.call(ContractV1.FEES, token, parse = ::parseFees)

    /**
     * `POST /api/v1/mobile/fees/checkout` with `{ paymentId, provider: "STRIPE" }` and [idempotencyKey] in its header.
     * An answer whose `ref` or `provider` is not as the contract says, or whose `url` is not Stripe's hosted checkout
     * page, reads as [ApiError.Unexpected], so nothing is opened.
     */
    suspend fun checkout(token: String, paymentId: String, idempotencyKey: String): ApiResult<CheckoutStep.Hosted> {
        if (paymentId.isEmpty() || paymentId.length > PAYMENT_ID_MAX) return ApiResult.Failed(ApiError.NotFound)
        val body = buildJsonObject {
            put("paymentId", paymentId)
            put("provider", PROVIDER_CARD)
        }.toString()
        return api.call(ContractV1.FEES_CHECKOUT, token, body = body, idempotencyKey = idempotencyKey, parse = ::parseCheckout)
    }

    /**
     * `GET /api/v1/mobile/fees/checkout/{ref}`. A ref that is not the contract's is never sent; an answer for another ref
     * or another invoice reads as [ApiError.Unexpected].
     */
    suspend fun checkoutStatus(token: String, ref: String, paymentId: String): ApiResult<CheckoutStatus> {
        if (!isRef(ref)) return ApiResult.Failed(ApiError.NotFound)
        return api.call(ContractV1.FEES_CHECKOUT_STATUS, token, pathId = ref) { parseStatus(it, ref, paymentId) }
    }

    companion object {
        const val PROVIDER_CARD = "STRIPE"
        private const val PAYMENT_ID_MAX = 64
        private const val URL_MAX = 2048
        private val REF = Regex("^[A-Za-z0-9_-]{22}$")

        /** The only page the app opens for a card payment: Stripe's hosted checkout (the platform's card driver). */
        const val CARD_CHECKOUT_PREFIX = "https://checkout.stripe.com/"

        fun isRef(ref: String): Boolean = REF.matches(ref)

        /**
         * True only for an https URL on exactly `checkout.stripe.com`: no other host, port, user part, upper case,
         * space, control character or backslash, so no reading of the URL can land anywhere else.
         */
        fun isCardCheckoutUrl(url: String): Boolean =
            url.length <= URL_MAX && url.startsWith(CARD_CHECKOUT_PREFIX) && url.all { it in '!'..'~' && it != '\\' }

        /** `{ ref, url, provider, instructions }`; `instructions` is null for card and is not read. */
        fun parseCheckout(o: JsonObject): CheckoutStep.Hosted {
            val ref = o.str("ref")
            val url = o.str("url")
            if (!isRef(ref)) throw JsonShapeException("ref is not the contract's")
            if (o.str("provider") != PROVIDER_CARD) throw JsonShapeException("provider is not card")
            if (!isCardCheckoutUrl(url)) throw JsonShapeException("url is not the card checkout page")
            return CheckoutStep.Hosted(ref, url)
        }

        /** `{ ref, status: pending|paid|expired, paymentId }`, for the ref and invoice asked about only. */
        fun parseStatus(o: JsonObject, ref: String, paymentId: String): CheckoutStatus {
            if (o.str("ref") != ref || o.str("paymentId") != paymentId) throw JsonShapeException("answer is for another checkout")
            return when (o.str("status")) {
                "pending" -> CheckoutStatus.PENDING
                "paid" -> CheckoutStatus.PAID
                "expired" -> CheckoutStatus.EXPIRED
                else -> throw JsonShapeException("unknown checkout status")
            }
        }

        /** `{ items, summary, currency }`: the items only. The totals are not shown, so they are not read. */
        fun parseFees(o: JsonObject): List<FeeItem> = o.arr("items").objects().map(::parseItem)

        /** `Payment` plus `receipts[{ id, number }]`. */
        fun parseItem(p: JsonObject): FeeItem {
            val currency = p.str("currency")
            return FeeItem(
                id = p.str("id"),
                number = p.str("invoiceNumber"),
                description = p.str("description"),
                childName = p.str("studentName"),
                status = FeeStatus.fromWire(p.str("status")),
                open = Money(p.long("openMinor"), currency),
                paid = Money(p.long("paidMinor"), currency),
                dueAt = p.str("dueDate"),
                receipts = p.arr("receipts").objects().map { it.str("number") },
                canPay = p.bool("canPay"),
            )
        }
    }
}
