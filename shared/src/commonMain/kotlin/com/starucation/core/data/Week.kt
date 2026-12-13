package com.starucation.core.data

import com.starucation.core.model.Money

/**
 * The family's school week (contract v1 step 1.2, `GET family/week`, feature `family`; wiring step 3c-3): per linked
 * child, the week's homework with the child's state and the invoices due this week or overdue. Instants are the
 * platform's ISO text; the app reads their day in the school's zone.
 */
data class FamilyWeek(val from: String, val to: String, val children: List<WeekChild>, val generatedAt: String)

data class WeekChild(val id: String, val homework: List<WeekHomework>, val payments: List<WeekPayment>)

/** One homework row (openapi `WeekHomework`). [late]: due before this week began and not handed in. */
data class WeekHomework(
    val id: String,
    val title: String,
    val type: WorkType,
    val classId: String,
    val className: String,
    val subjectName: String?,
    val dueAt: String,
    val state: WorkState,
    val late: Boolean,
) {
    /** Still to be done by the child: not handed in and not graded. */
    val open: Boolean get() = state == WorkState.TODO || state == WorkState.STARTED || state == WorkState.MISSING
}

/** One invoice due this week or overdue. [status] is the platform's word; the app does not act on it. */
data class WeekPayment(
    val id: String,
    val invoiceNumber: String,
    val description: String,
    val open: Money,
    val status: String,
    val dueDate: String,
    val daysOverdue: Int,
    val canPay: Boolean,
)
