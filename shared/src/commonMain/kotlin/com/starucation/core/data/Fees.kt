package com.starucation.core.data

import com.starucation.core.model.Money

/**
 * One invoice of a linked child as `GET fees` lists it (contract v1 step 1.2, `Payment` plus `receipts`). Only the fields
 * the screen shows are kept. [open] and [paid] are integer minor units in the invoice's own currency; [dueAt] is an
 * instant, dated in the school's zone by the screen's source.
 */
data class FeeItem(
    val id: String,
    val number: String,
    val description: String,
    val childName: String,
    val status: FeeStatus,
    val open: Money,
    val paid: Money,
    val dueAt: String,
    /** The numbers of its printable receipts, in the platform's order. */
    val receipts: List<String>,
    /** The platform's hint that the invoice can be paid; paying is step 1.5 (`fees.checkout`). */
    val canPay: Boolean,
) {
    /** Names, titles and numbers stay out of logs and crash text. */
    override fun toString(): String = "FeeItem(id=$id, status=$status, open=$open, paid=$paid, receipts=${receipts.size}, canPay=$canPay)"
}
