package com.starucation.core.api

import com.starucation.core.data.FeeItem
import com.starucation.core.data.FeeStatus
import com.starucation.core.json.arr
import com.starucation.core.json.bool
import com.starucation.core.json.long
import com.starucation.core.json.objects
import com.starucation.core.json.str
import com.starucation.core.model.Money
import kotlinx.serialization.json.JsonObject

/**
 * The fee list of contract v1 step 1.2 (feature `fees`; wiring step 4a). Read only: paying is step 1.5. The app sends no
 * filter, so the query is empty and nothing about a child travels in the URL. Only the fields of contract 21e0ab03 are
 * read; others are ignored.
 */
class FeesApi(private val api: MobileApi) {

    /** `GET /api/v1/mobile/fees`. A 422 (a total too large to answer) reads as invalid, as every 422 does. */
    suspend fun fees(token: String): ApiResult<List<FeeItem>> = api.call(ContractV1.FEES, token, parse = ::parseFees)

    companion object {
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
