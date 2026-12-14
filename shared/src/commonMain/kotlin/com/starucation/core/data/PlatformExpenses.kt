package com.starucation.core.data

import com.starucation.core.api.AccountSecurityApi
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.ExpensesApi
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.capability.PlatformFeatures
import com.starucation.core.expenses.ReceiptFile
import com.starucation.core.expenses.ReceiptLimits
import com.starucation.core.model.CalendarDate

/**
 * Expense claims in real mode (step 1.3 part 1 and step 1.6, feature `expenses`, wiring step 7a). Reading needs the
 * answer to list `expenses`; uploading, making, submitting and deciding need it for writing. Without it nothing is sent
 * and the area stays hidden. Days are the school's ([schoolDay] in the answer's zone). The step-up code goes only to
 * the step-up route, and no proof is kept: the platform holds the step-up window.
 */
class PlatformExpenses(
    private val api: ExpensesApi,
    private val security: AccountSecurityApi,
    private val token: () -> String,
    private val answers: CapabilityHolder,
    private val schoolDay: (iso: String, zone: String?) -> CalendarDate?,
) : ExpensesData {
    private val reads get() = answers.value.has(PlatformFeatures.EXPENSES)
    private val writes get() = answers.value.canWrite(PlatformFeatures.EXPENSES)
    private val day: (String) -> CalendarDate? get() { val zone = answers.value.schoolTimeZone; return { schoolDay(it, zone) } }
    private val closed = ApiResult.Failed(ApiError.NotOpenToApp)

    override suspend fun expenses(): ApiResult<ExpenseClaims> =
        if (reads) api.list(token(), ExpensesApi.Scope.MINE, answers.value.schoolCurrency, day) else closed

    override suspend fun expenseQueue(): ApiResult<ExpenseClaims> =
        if (reads) api.list(token(), ExpensesApi.Scope.QUEUE, answers.value.schoolCurrency, day) else closed

    override suspend fun expenseClaim(id: String): ApiResult<ExpenseClaim> = if (reads) api.claim(token(), id, day) else closed

    override fun receiptLimits(): ReceiptLimits = ReceiptLimits.from(answers.value)

    override suspend fun uploadReceipt(file: ReceiptFile): ApiResult<String> {
        if (!writes) return closed
        val limits = receiptLimits()
        // Checked again here, so nothing outside the limits is ever sent, whichever screen called.
        if (!limits.sendable(file)) return ApiResult.Failed(ApiError.Invalid(RECEIPT))
        return api.uploadReceipt(token(), file)
    }

    override suspend fun createClaim(claim: NewExpenseClaim, receiptIds: List<String>): ApiResult<ExpenseClaim> =
        if (writes) api.create(token(), claim, receiptIds, day) else closed

    override suspend fun replaceReceipts(id: String, receiptIds: List<String>): ApiResult<ExpenseClaim> =
        if (writes) api.replaceReceipts(token(), id, receiptIds, day) else closed

    override suspend fun submitClaim(id: String): ApiResult<ExpenseClaim> = if (writes) api.submit(token(), id, day) else closed

    override suspend fun decideClaim(id: String, decision: ClaimDecision, comment: String?): ApiResult<ExpenseClaim> =
        if (writes) api.decide(token(), id, decision, comment, day) else closed

    override suspend fun confirmClaimStepUp(code: String): StepUpAnswer = security.stepUp(token(), code)

    private companion object {
        const val RECEIPT = "receipt"
    }
}
