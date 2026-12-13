package com.starucation.core.data

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.FeesApi
import com.starucation.core.api.map
import com.starucation.core.capability.PlatformFeatures
import com.starucation.core.model.CalendarDate

/**
 * Fees in real mode (step 1.2, feature `fees`; wiring step 4a). The list is read only while the answer lists `fees`.
 * Paying is not wired yet (step 4b), so no invoice offers "Pay" and a checkout sends nothing.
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

    override suspend fun checkout(invoiceId: String): ApiResult<CheckoutStep> = ApiResult.Failed(ApiError.NotOpenToApp)

    private fun invoiceOf(f: FeeItem, zone: String?) = Invoice(
        id = f.id,
        title = f.description,
        childName = f.childName,
        amount = f.open,
        due = schoolDay(f.dueAt, zone),
        receipt = if (f.status == FeeStatus.PAID) Receipt(f.receipts.lastOrNull(), f.paid) else null,
        status = f.status,
        number = f.number,
        canPay = false,
    )
}
