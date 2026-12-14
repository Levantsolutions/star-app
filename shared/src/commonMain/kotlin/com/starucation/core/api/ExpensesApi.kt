package com.starucation.core.api

import com.starucation.core.data.ClaimDecision
import com.starucation.core.data.ClaimReceipt
import com.starucation.core.data.ClaimStep
import com.starucation.core.data.ExpenseCategory
import com.starucation.core.data.ExpenseClaim
import com.starucation.core.data.ExpenseClaims
import com.starucation.core.data.ExpenseStatus
import com.starucation.core.data.NewExpenseClaim
import com.starucation.core.expenses.ReceiptFile
import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.arr
import com.starucation.core.json.bool
import com.starucation.core.json.int
import com.starucation.core.json.intOrNull
import com.starucation.core.json.isPresent
import com.starucation.core.json.long
import com.starucation.core.json.obj
import com.starucation.core.json.objOrNull
import com.starucation.core.json.objects
import com.starucation.core.json.str
import com.starucation.core.json.strOrNull
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Money
import com.starucation.core.net.Multipart
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Step 1.3 part 1 (expenses) and step 1.6 (receipts), wiring step 7a, contract 21e0ab03. Only the listed fields the
 * screens use are read: no settlement, creation or update times, and people by name only. Money stays in integer
 * minor units with its currency. No call here is repeated on its own: a POST or PATCH that may have reached the
 * platform is never sent twice (the routes offer no `Idempotency-Key`), and the step-up code goes only to step-up.
 */
class ExpensesApi(private val api: MobileApi) {

    enum class Scope(val wire: String) { MINE("mine"), QUEUE("queue") }

    /** `GET expenses?scope=`: no status filter is sent. [day] turns a platform instant into the school's day. */
    suspend fun list(token: String, scope: Scope, currency: String?, day: (String) -> CalendarDate?): ApiResult<ExpenseClaims> =
        api.call(ContractV1.EXPENSES, token, query = "scope=${scope.wire}") { parseList(it, currency, day) }

    suspend fun claim(token: String, id: String, day: (String) -> CalendarDate?): ApiResult<ExpenseClaim> {
        if (!MobileApi.isPathId(id)) return ApiResult.Failed(ApiError.NotFound)
        return api.call(ContractV1.EXPENSE, token, pathId = id) { parseClaim(it.obj("claim"), day) }
    }

    /** `POST expenses/receipts`: one `file` part under a neutral name. Returns the document id to name on a claim. */
    suspend fun uploadReceipt(token: String, file: ReceiptFile): ApiResult<String> {
        val body = Multipart.singleFile("file", file.type.partName, file.type.mime, file.bytes)
        return api.upload(ContractV1.EXPENSE_RECEIPT_UPLOAD, token, body) { o ->
            o.obj("receipt").str("documentId").also { if (!MobileApi.isPathId(it)) throw JsonShapeException("document id") }
        }
    }

    /** `POST expenses`: a draft. `currency` is left out, so the platform takes the school's. */
    suspend fun create(token: String, claim: NewExpenseClaim, receiptIds: List<String>, day: (String) -> CalendarDate?): ApiResult<ExpenseClaim> {
        require(receiptIds.size <= MAX_RECEIPTS && receiptIds.all(MobileApi::isPathId)) { "receipts do not fit the contract" }
        val body = buildJsonObject {
            put("title", claim.title.trim())
            claim.description?.trim()?.takeIf { it.isNotEmpty() }?.let { put("description", it) }
            claim.categoryId?.let { put("categoryId", it) }
            put("amountCents", claim.amount.minor)
            put("incurredAt", claim.incurred.iso())
            if (receiptIds.isNotEmpty()) put("receipts", receiptRefs(receiptIds))
        }.toString()
        return api.call(ContractV1.EXPENSE_CREATE, token, body = body) { parseClaim(it.obj("claim"), day) }
    }

    /** `PATCH expenses/{id}`: the claim's receipts become exactly [receiptIds]. */
    suspend fun replaceReceipts(token: String, id: String, receiptIds: List<String>, day: (String) -> CalendarDate?): ApiResult<ExpenseClaim> {
        if (!MobileApi.isPathId(id)) return ApiResult.Failed(ApiError.NotFound)
        require(receiptIds.size <= MAX_RECEIPTS && receiptIds.all(MobileApi::isPathId)) { "receipts do not fit the contract" }
        val body = buildJsonObject { put("receipts", receiptRefs(receiptIds)) }.toString()
        return api.call(ContractV1.EXPENSE_RECEIPTS, token, body = body, pathId = id) { parseClaim(it.obj("claim"), day) }
    }

    suspend fun submit(token: String, id: String, day: (String) -> CalendarDate?): ApiResult<ExpenseClaim> {
        if (!MobileApi.isPathId(id)) return ApiResult.Failed(ApiError.NotFound)
        return api.call(ContractV1.EXPENSE_SUBMIT, token, body = "{}", pathId = id) { parseClaim(it.obj("claim"), day) }
    }

    /** `POST expenses/{id}/decide` (step-up `expenses.decide`): a 403 `step_up_required` comes back as is. */
    suspend fun decide(token: String, id: String, decision: ClaimDecision, comment: String?, day: (String) -> CalendarDate?): ApiResult<ExpenseClaim> {
        if (!MobileApi.isPathId(id)) return ApiResult.Failed(ApiError.NotFound)
        require(ClaimDecision.commentFits(decision, comment)) { "comment does not fit the contract" }
        val body = buildJsonObject {
            put("decision", decision.wire)
            comment?.trim()?.takeIf { it.isNotEmpty() }?.let { put("comment", it) }
        }.toString()
        return api.call(ContractV1.EXPENSE_DECIDE, token, body = body, pathId = id) { parseClaim(it.obj("claim"), day) }
    }

    companion object {
        /** The contract's bounds: 500 claims a list, 10 receipts a claim. */
        const val MAX_CLAIMS = 500
        const val MAX_RECEIPTS = 10

        private fun receiptRefs(ids: List<String>) = JsonArray(ids.map { buildJsonObject { put("documentId", it) } })

        /** The list. The currency of a new claim is the school's ([currency]), else that of the first claim. */
        fun parseList(json: JsonObject, currency: String?, day: (String) -> CalendarDate?): ExpenseClaims {
            val claims = json.arr("items").objects().map { parseClaim(it, day) }.distinctBy { it.id }.take(MAX_CLAIMS)
            val counts = json.obj("counts")
            return ExpenseClaims(
                claims = claims,
                categories = json.arr("categories").objects().map { ExpenseCategory(it.str("id"), it.str("name"), it.strOrNull("code")) }.distinctBy { it.id },
                currency = currency ?: claims.firstOrNull()?.amount?.currency.orEmpty(),
                canApprove = json.bool("canApprove"),
                mineCount = counts.int("mine").coerceAtLeast(0),
                queueCount = counts.int("queue").coerceAtLeast(0),
            )
        }

        fun parseClaim(o: JsonObject, day: (String) -> CalendarDate?): ExpenseClaim {
            val currency = o.str("currency")
            if (!CURRENCY.matches(currency)) throw JsonShapeException("currency")
            val status = ExpenseStatus.fromWire(o.str("status")) ?: throw JsonShapeException("status")
            val amount = o.long("amountCents")
            if (amount < 0) throw JsonShapeException("amount")
            return ExpenseClaim(
                id = o.str("id"),
                title = o.str("title"),
                amount = Money(amount, currency),
                category = o.objOrNull("category")?.str("name"),
                incurred = day(o.str("incurredAt")),
                status = status,
                number = o.intOrNull("number"),
                description = o.strOrNull("description")?.takeIf { it.isNotBlank() },
                mine = o.bool("mine"),
                claimant = o.objOrNull("claimant")?.strOrNull("name")?.takeIf { it.isNotBlank() },
                adjustmentNote = o.strOrNull("adjustmentNote")?.takeIf { it.isNotBlank() },
                receipts = o.arr("receipts").objects().map { r ->
                    ClaimReceipt(
                        id = r.str("id"),
                        amount = if (r["amountCents"].isPresent()) Money(r.long("amountCents"), currency) else null,
                        note = r.strOrNull("note")?.takeIf { it.isNotBlank() },
                    )
                },
                receiptsAmount = if (o["receiptsCents"].isPresent()) Money(o.long("receiptsCents"), currency) else null,
                steps = o.arr("steps").objects().map { s ->
                    ClaimStep(
                        order = s.int("orderIndex"),
                        label = s.str("label"),
                        status = s.str("status"),
                        decided = s.strOrNull("decidedAt")?.let(day),
                        comment = s.strOrNull("comment")?.takeIf { it.isNotBlank() },
                        approver = s.objOrNull("approver")?.strOrNull("name")?.takeIf { it.isNotBlank() },
                    )
                }.sortedBy { it.order },
                currentStep = o.objOrNull("currentStep")?.str("label"),
                submitted = o.strOrNull("submittedAt")?.let(day),
                categoryId = o.objOrNull("category")?.str("id"),
            )
        }

        private val CURRENCY = Regex("^[A-Z]{3}$")
    }
}
