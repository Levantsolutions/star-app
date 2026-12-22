package com.starucation.core.api

import com.starucation.core.data.ClaimDecision
import com.starucation.core.data.LeaveAction
import com.starucation.core.data.LeaveType
import com.starucation.core.data.NewExpenseClaim
import com.starucation.core.data.NewLeave
import com.starucation.core.data.NoticeKind
import com.starucation.core.data.StaffNoticeAction
import com.starucation.core.expenses.ReceiptFile
import com.starucation.core.expenses.ReceiptType
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Money
import com.starucation.core.photo.ImageFixtures
import kotlin.test.Test

/**
 * Robustness of the staff answers (F2): expense claims, leave and the office's family notices. Bodies from
 * ExpensesApiTest, LeaveApiTest and StaffNoticesApiTest. [day] reads a day as the app does: null when it cannot.
 */
class ParserFuzzStaffTest {
    private val day: (String) -> CalendarDate? = { runCatching { CalendarDate.parse(it.take(10)) }.getOrNull() }

    // ---- expenses ------------------------------------------------------------------------------

    private val claim = """{"id":"c1","number":7,"title":"Printer paper","description":"For class","amountCents":4599,"currency":"CAD",
        "incurredAt":"2026-12-01T00:00:00Z","status":"DRAFT","adjustmentNote":null,"submittedAt":null,"settledAt":"2026-12-09T00:00:00Z",
        "createdAt":"2026-12-01T10:00:00Z","updatedAt":"2026-12-01T10:00:00Z","receiptsCents":4599,"mine":true,
        "claimant":{"name":"Staff One"},"category":{"id":"k1","name":"Supplies","code":"SUP"},
        "receipts":[{"id":"r1","amountCents":4599,"note":null,"createdAt":"2026-12-01T10:00:00Z"}],
        "steps":[{"orderIndex":2,"label":"Principal","status":"PENDING","decidedAt":null,"comment":null,"approver":null},
                 {"orderIndex":1,"label":"Office","status":"APPROVED","decidedAt":"2026-12-02T09:00:00Z","comment":"Fine","approver":{"name":"Office One"}}],
        "currentStep":null}"""
    private val claims = """{"items":[$claim],"categories":[{"id":"k1","name":"Supplies","code":"SUP"}],"canApprove":true,"counts":{"mine":1,"queue":0}}"""
    private val one = """{"claim":$claim}"""
    private val newClaim = NewExpenseClaim("  Printer paper ", Money(4599, "CAD"), "k1", CalendarDate(2026, 12, 1), description = " ")

    @Test fun expenses() = fuzz("expenses", claims) { ExpensesApi(it).list("tok", ExpensesApi.Scope.MINE, "CAD", day) }

    @Test fun expense() = fuzz("expenses/{id}", one) { ExpensesApi(it).claim("tok", "c1", day) }

    @Test fun expenseReceipt() = fuzz("expenses/receipts", """{"receipt":{"documentId":"d1"}}""") {
        ExpensesApi(it).uploadReceipt("tok", ReceiptFile(ImageFixtures.png(), ReceiptType.PNG))
    }

    @Test fun expenseCreate() = fuzz("expenses create", one) { ExpensesApi(it).create("tok", newClaim, listOf("d1", "d2"), day) }

    @Test fun expenseReceipts() = fuzz("expenses/{id} receipts", one) { ExpensesApi(it).replaceReceipts("tok", "c1", listOf("d3"), day) }

    @Test fun expenseSubmit() = fuzz("expenses/{id}/submit", one) { ExpensesApi(it).submit("tok", "c1", day) }

    @Test fun expenseDecide() = fuzz("expenses/{id}/decide", one) {
        ExpensesApi(it).decide("tok", "c1", ClaimDecision.REJECTED, "  Wrong receipt ", day)
    }

    // ---- leave ---------------------------------------------------------------------------------

    private val leave = """{"id":"l1","type":"ANNUAL","startDate":"2026-12-16","endDate":"2026-12-18","days":2.5,"reason":"Family visit",
        "status":"PENDING","decidedAt":null,"comment":null,"createdAt":"2026-12-10T10:00:00Z","canDecide":true,"canCancel":false,
        "employee":{"name":"Staff One","department":"Office"},"decidedBy":null}"""
    private val month = """{"month":"2026-12","from":"2026-12-01","to":"2026-12-31","scope":"team",
        "days":[{"date":"2026-12-05","weekend":true},{"date":"2026-12-07","weekend":false}],
        "entries":[{"id":"l1","name":"Staff One","department":null,"type":"SICK","status":"APPROVED","startDate":"2026-12-07",
        "endDate":"2026-12-08","days":1.5},{"id":"l2","name":"Staff Two","department":"Office","type":"NEW_KIND","status":"PENDING",
        "startDate":"2026-12-09","endDate":"2026-12-09","days":1}]}"""

    @Test fun leaveList() = fuzz("leave", """{"items":[$leave]}""") { LeaveApi(it).list("tok", LeaveApi.Scope.TEAM, day) }

    @Test fun leaveCreate() = fuzz("leave create", """{"item":$leave}""") {
        LeaveApi(it).create("tok", NewLeave(LeaveType.SICK, CalendarDate(2026, 12, 16), CalendarDate(2026, 12, 18), "  Unwell  "), day)
    }

    @Test fun leaveAct() = fuzz("leave action", """{"item":$leave}""") { LeaveApi(it).act("tok", "l1", LeaveAction.APPROVE, "  Fine ", day) }

    @Test fun leaveCalendar() = fuzz("leave/calendar", month) { LeaveApi(it).calendar("tok", 2026, 12) }

    // ---- the office's family notices -----------------------------------------------------------

    private val notice = """{"id":"n1","kind":"pickup","status":"OPEN","firstDay":"2026-12-15","lastDay":"2026-12-15","reason":null,
        "collectorName":"Collector One","collectorRelation":"RELATIVE","note":"After the club","acknowledgedAt":null,
        "cancelledAt":null,"createdAt":"2026-12-14T08:00:00Z","authorGrants":true,"student":{"id":"s1","name":"Child One"},
        "reportedBy":{"name":"Parent One","relation":"MOTHER"},"acknowledgedBy":null}"""
    private val notices = """{"today":"2026-12-14","from":"2026-12-14","to":"2026-12-27","notices":[$notice]}"""

    @Test fun staffNotices() = fuzz("school/family-notices", notices) {
        StaffNoticesApi(it).list("tok", CalendarDate(2026, 12, 14), CalendarDate(2026, 12, 27), day)
    }

    @Test fun staffNoticeAct() = fuzz("school/family-notices action", """{"ok":true}""") {
        StaffNoticesApi(it).act("tok", NoticeKind.ABSENCE, "n1", StaffNoticeAction.ACKNOWLEDGE)
    }
}
