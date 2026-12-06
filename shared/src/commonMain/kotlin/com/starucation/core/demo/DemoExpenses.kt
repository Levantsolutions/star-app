package com.starucation.core.demo

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.capability.Module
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
import com.starucation.core.photo.PhotoLimits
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

    /** The dataset's claims for this persona, then the ones made in this demo, newest first. */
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
        val made = progress.madeClaims().filter { it.str("for") == persona.id }.map {
            ExpenseClaim(
                it.str("id"), it.str("title"), Money(it.long("amountMinor"), it.str("currency")),
                it.strOrNull("category")?.let(names::get), CalendarDate.parse(it.str("incurred")), ExpenseStatus.SUBMITTED,
            )
        }
        val madeIds = made.map { it.id }.toSet()
        val all = (given + made).sortedWith(compareByDescending<ExpenseClaim> { it.incurred }.thenByDescending { it.id in madeIds })
        return ApiResult.Ok(ExpenseClaims(all, categories, school.currency))
    }

    /** The receipt is checked and then dropped: the demo keeps the claim's details, never the photo. */
    override suspend fun submitExpense(claim: NewExpenseClaim, receipt: ByteArray): ApiResult<Unit> {
        if (!mayClaim()) return ApiResult.Failed(ApiError.NotFound)
        if (claim.amount.currency != school.currency) return ApiResult.Failed(ApiError.Invalid("currency"))
        claim.problem(today(), categories())?.let { return ApiResult.Failed(ApiError.Invalid(it.name.lowercase())) }
        if (!PhotoLimits.acceptable(receipt)) return ApiResult.Failed(ApiError.Invalid("receipt"))
        val n = progress.madeClaims().count { it.str("for") == persona.id } + 1
        progress.addClaim(
            buildJsonObject {
                put("id", "${persona.id}-made-$n")
                put("for", persona.id)
                put("title", claim.title.trim())
                put("amountMinor", claim.amount.minor)
                put("currency", claim.amount.currency)
                claim.categoryId?.let { put("category", it) }
                put("incurred", claim.incurred.iso())
            }
        )
        return ApiResult.Ok(Unit)
    }
}
