package com.starucation.core.data

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.FeesApi
import com.starucation.core.api.map
import com.starucation.core.capability.PlatformFeatures
import com.starucation.core.model.CalendarDate

/**
 * Fees in real mode (step 1.2, feature `fees`; wiring step 4a) and paying by card (step 1.5, `fees.checkout`; wiring
 * step 4b). The list is read only while the answer lists `fees`. An invoice offers "Pay" only when the platform says it
 * can be paid, something is owed, its status is one the app knows as payable and the answer lists `fees.checkout` for
 * writing; a checkout is sent only then. The screen also asks for a guardian (the contract's only paying role).
 */
class PlatformFees(
    private val api: FeesApi,
    private val token: () -> String,
    private val answers: CapabilityHolder,
    private val schoolDay: (iso: String, zone: String?) -> CalendarDate?,
) : FeesData {
    override suspend fun fees(): ApiResult<List<Invoice>> {
        if (!answers.value.has(PlatformFeatures.FEES)) return ApiResult.Failed(ApiError.NotOpenToApp)
        val zone = answers.value.schoolTimeZone
        return api.fees(token()).map { items -> items.map { invoiceOf(it, zone) }.sortedWith(Invoice.ORDER) }
    }

    override suspend fun checkout(invoiceId: String, idempotencyKey: String): ApiResult<CheckoutStep> {
        if (!answers.value.canWrite(PlatformFeatures.FEES_CHECKOUT)) return ApiResult.Failed(ApiError.NotOpenToApp)
        return api.checkout(token(), invoiceId, idempotencyKey)
    }

    override suspend fun checkoutStatus(ref: String, invoiceId: String): ApiResult<CheckoutStatus> {
        if (!answers.value.has(PlatformFeatures.FEES_CHECKOUT)) return ApiResult.Failed(ApiError.NotOpenToApp)
        return api.checkoutStatus(token(), ref, invoiceId)
    }

    private fun invoiceOf(f: FeeItem, zone: String?) = Invoice(
        id = f.id,
        title = f.description,
        childName = f.childName,
        amount = f.open,
        due = schoolDay(f.dueAt, zone),
        receipt = if (f.status == FeeStatus.PAID) Receipt(f.receipts.lastOrNull(), f.paid) else null,
        status = f.status,
        number = f.number,
        canPay = f.canPay && f.status in PAYABLE && f.open.minor > 0 && answers.value.canWrite(PlatformFeatures.FEES_CHECKOUT),
    )

    private companion object {
        val PAYABLE = setOf(FeeStatus.PENDING, FeeStatus.OVERDUE)
    }
}
