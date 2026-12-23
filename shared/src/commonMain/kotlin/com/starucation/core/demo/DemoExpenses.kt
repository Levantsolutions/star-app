package com.starucation.core.demo

import com.starucation.core.json.JsonShapeException
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.capability.Module
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.data.ClaimDecision
import com.starucation.core.data.ClaimReceipt
import com.starucation.core.data.ExpenseCategory
import com.starucation.core.data.ExpenseClaim
import com.starucation.core.data.ExpenseClaims
import com.starucation.core.data.ExpenseStatus
import com.starucation.core.data.ExpensesData
import com.starucation.core.data.NewExpenseClaim
import com.starucation.core.format.plusDays
import com.starucation.core.json.long
import com.starucation.core.json.str
import com.starucation.core.json.strOrNull
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Money
import com.starucation.core.expenses.ReceiptFile
import com.starucation.core.expenses.ReceiptLimits
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Expense claims in the demo (journey 14.5), for one persona; [DemoSource] hands its [ExpensesData] calls here. */
internal class DemoExpenses(
    private val data: DemoDataset,
    private val progress: DemoProgress,
    personaId: String,
    private val today: () -> CalendarDate,
) : ExpensesData {
    private val persona = data.personas.first { it.id == personaId }
    private val school = data.school(persona.schoolId)

    private fun mayClaim() = DemoSource.roleMayUse(persona.role, Module.EXPENSES) && Module.EXPENSES in school.modules

    private fun categories(): List<ExpenseCategory> =
        data.expenseCategories.filter { it.schoolId == school.id }.map { ExpenseCategory(it.id, it.name) }

    /** Drafts made in this visit: kept in memory only, until submitted (then in [progress]) or the demo closes. */
    private val drafts = mutableListOf<ExpenseClaim>()
    private var receipts = 0

    /** The dataset's claims for this persona, then the ones made in this demo, newest first; drafts on top. */
    override suspend fun expenses(): ApiResult<ExpenseClaims> {
        if (!mayClaim()) return ApiResult.Failed(ApiError.NotFound)
        val date = today()
        val categories = categories()
        val names = categories.associate { it.id to it.name }
        val given = data.expenseClaims.filter { it.forId == persona.id }.map {
            ExpenseClaim(
                it.id, it.title, it.amount, it.category?.let(names::get), it.incurredDaysAgo?.let { ago -> date.plusDays(-ago) },
                ExpenseStatus.fromWire(it.status) ?: ExpenseStatus.SUBMITTED,
            )
        }
        // A claim kept from earlier that cannot be read back (a damaged store) is left out, never thrown (D-186).
        val made = progress.madeClaims().mapNotNull { c ->
            try {
                if (c.str("for") != persona.id) return@mapNotNull null
                ExpenseClaim(
                    c.str("id"), c.str("title"), Money(c.long("amountMinor"), c.str("currency")),
                    c.strOrNull("category")?.let(names::get), CalendarDate.parse(c.str("incurred")), ExpenseStatus.SUBMITTED,
                )
            } catch (ignored: JsonShapeException) {
                null
            } catch (ignored: IllegalArgumentException) {
                null
            }
        }
        val madeIds = made.map { it.id }.toSet()
        val all = (given + made).sortedWith(compareByDescending<ExpenseClaim> { it.incurred }.thenByDescending { it.id in madeIds })
        return ApiResult.Ok(ExpenseClaims(drafts.reversed() + all, categories, school.currency, mineCount = drafts.size + all.size))
    }

    /** The demo decides expense claims on the approvals screen, as before. */
    override suspend fun expenseQueue(): ApiResult<ExpenseClaims> = ApiResult.Failed(ApiError.NotOpenToApp)

    override suspend fun expenseClaim(id: String): ApiResult<ExpenseClaim> {
        val list = when (val r = expenses()) { is ApiResult.Ok -> r.value.claims; is ApiResult.Failed -> return r }
        return list.firstOrNull { it.id == id }?.let { ApiResult.Ok(it) } ?: ApiResult.Failed(ApiError.NotFound)
    }

    override fun receiptLimits(): ReceiptLimits = ReceiptLimits.CONTRACT

    /** The receipt is checked and then dropped: the demo keeps no file, only a made-up document id. */
    override suspend fun uploadReceipt(file: ReceiptFile): ApiResult<String> {
        if (!mayClaim()) return ApiResult.Failed(ApiError.NotFound)
        val limits = receiptLimits()
        if (!limits.sendable(file)) return ApiResult.Failed(ApiError.Invalid("receipt"))
        receipts++
        return ApiResult.Ok("demo-receipt-$receipts")
    }

    override suspend fun createClaim(claim: NewExpenseClaim, receiptIds: List<String>): ApiResult<ExpenseClaim> {
        if (!mayClaim()) return ApiResult.Failed(ApiError.NotFound)
        if (claim.amount.currency != school.currency) return ApiResult.Failed(ApiError.Invalid("currency"))
        claim.problem(today(), categories())?.let { return ApiResult.Failed(ApiError.Invalid(it.name.lowercase())) }
        val names = categories().associate { it.id to it.name }
        val n = progress.madeClaims().count { it.str("for") == persona.id } + drafts.size + 1
        val draft = ExpenseClaim(
            id = "${persona.id}-made-$n", title = claim.title.trim(), amount = claim.amount, category = claim.categoryId?.let(names::get),
            incurred = claim.incurred, status = ExpenseStatus.DRAFT, description = claim.description?.trim()?.takeIf { it.isNotEmpty() },
            receipts = receiptIds.map { ClaimReceipt(it, null, null) }, categoryId = claim.categoryId,
        )
        drafts += draft
        return ApiResult.Ok(draft)
    }

    override suspend fun replaceReceipts(id: String, receiptIds: List<String>): ApiResult<ExpenseClaim> {
        val i = drafts.indexOfFirst { it.id == id }
        if (i < 0) return ApiResult.Failed(ApiError.Conflict(null))
        drafts[i] = drafts[i].copy(receipts = receiptIds.map { ClaimReceipt(it, null, null) })
        return ApiResult.Ok(drafts[i])
    }

    /** Stores the claim's details as submitted, never a receipt. A draft without a receipt is refused, as on the platform. */
    override suspend fun submitClaim(id: String): ApiResult<ExpenseClaim> {
        val draft = drafts.firstOrNull { it.id == id } ?: return ApiResult.Failed(ApiError.Conflict(null))
        if (draft.receipts.isEmpty()) return ApiResult.Failed(ApiError.Invalid(null))
        drafts.remove(draft)
        progress.addClaim(
            buildJsonObject {
                put("id", draft.id)
                put("for", persona.id)
                put("title", draft.title)
                put("amountMinor", draft.amount.minor)
                put("currency", draft.amount.currency)
                draft.categoryId?.let { put("category", it) }
                put("incurred", (draft.incurred ?: today()).iso())
            }
        )
        return ApiResult.Ok(draft.copy(status = ExpenseStatus.SUBMITTED))
    }

    override suspend fun decideClaim(id: String, decision: ClaimDecision, comment: String?): ApiResult<ExpenseClaim> =
        ApiResult.Failed(ApiError.NotOpenToApp)

    override suspend fun confirmClaimStepUp(code: String): StepUpAnswer = StepUpAnswer.Confirmed(byRecoveryCode = false, until = "")
}
