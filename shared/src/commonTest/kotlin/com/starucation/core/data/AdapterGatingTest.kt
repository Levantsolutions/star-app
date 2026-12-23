package com.starucation.core.data

import com.starucation.core.FakeTransport
import com.starucation.core.api.AccountSecurityApi
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.ChatApi
import com.starucation.core.api.ExpensesApi
import com.starucation.core.api.FeeReviewsApi
import com.starucation.core.api.FeesApi
import com.starucation.core.api.FormsApi
import com.starucation.core.api.InboxApi
import com.starucation.core.api.LeaveApi
import com.starucation.core.api.MobileApi
import com.starucation.core.api.NoticesApi
import com.starucation.core.api.StaffNoticesApi
import com.starucation.core.api.TeacherApi
import com.starucation.core.api.TeacherWorkApi
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.capability.PlatformFeatures
import com.starucation.core.expenses.ReceiptFile
import com.starucation.core.expenses.ReceiptType
import com.starucation.core.host.ApiHost
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Money
import com.starucation.core.net.HttpResponse
import com.starucation.core.runSuspend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The platform adapters' gates (D-176): each data call of a feature the platform's answer does not list sends nothing and
 * answers "not open to the app"; with the feature readable but not writable every write is refused the same way; with
 * it open the call goes out, with the session's current token. A gate that let a call through would reach a route
 * the school has not opened for this person.
 */
class AdapterGatingTest {
    private val day = CalendarDate(2026, 12, 7)
    private val closed = ApiResult.Failed(ApiError.NotOpenToApp)

    private fun answer(features: Map<String, Pair<Boolean, Boolean>>) = CapabilityAnswer.parse(
        """{"contract":{"version":1,"steps":["1.1","1.2","1.7"]},"role":"STAFF","features":{""" +
            features.entries.joinToString(",") { (k, rw) -> "\"$k\":{\"read\":${rw.first},\"write\":${rw.second}}" } +
            """},"school":{"name":"S","timeZone":"Asia/Qatar","locale":"en","currency":"QAR"}}""",
    )

    /** One adapter's calls, split into reads and writes, built over [api] with [token] and [holder]. */
    private class Adapter(val name: String, val feature: String, val reads: List<suspend () -> Any?>, val writes: List<suspend () -> Any?>)

    private fun adapters(api: MobileApi, token: () -> String, holder: CapabilityHolder): List<Adapter> {
        val security = AccountSecurityApi(api)
        val file = ReceiptFile("%PDF-1.4\n%%EOF\n".encodeToByteArray(), ReceiptType.PDF)
        val chat = PlatformChat(ChatApi(api), token, holder)
        val expenses = PlatformExpenses(ExpensesApi(api), security, token, holder) { _, _ -> null }
        val reviews = PlatformFeeReviews(FeeReviewsApi(api), token, holder)
        val fees = PlatformFees(FeesApi(api), token, holder) { _, _ -> null }
        val forms = PlatformForms(FormsApi(api), security, token, holder)
        val inbox = PlatformInbox(InboxApi(api), token, holder)
        val leave = PlatformLeave(LeaveApi(api), security, token, holder) { _, _ -> null }
        val staffNotices = PlatformStaffNotices(StaffNoticesApi(api), token, holder) { _, _ -> null }
        val notices = PlatformNotices(NoticesApi(api), token, holder)
        val work = PlatformTeacherWork(TeacherWorkApi(api), token, holder)
        val teaching = PlatformTeaching(TeacherApi(api), token, holder)
        return listOf(
            Adapter("chat", PlatformFeatures.CHAT,
                listOf({ chat.chats() }, { chat.chat("t1", null, null) }, { chat.chatContacts() }),
                listOf({ chat.blockChat("t1", true) }, { chat.sendChat("hello", ChatTarget.Reply("t1")) })),
            Adapter("expenses", PlatformFeatures.EXPENSES,
                listOf({ expenses.expenses() }, { expenses.expenseQueue() }, { expenses.expenseClaim("c1") }),
                listOf({ expenses.uploadReceipt(file) }, { expenses.createClaim(NewExpenseClaim("Glue", Money(500, "QAR"), "k1", day), emptyList()) },
                    { expenses.replaceReceipts("c1", listOf("r1")) }, { expenses.submitClaim("c1") },
                    { expenses.decideClaim("c1", ClaimDecision.APPROVED, null) })),
            Adapter("fee reviews", PlatformFeatures.EVENTS_FEES,
                listOf({ reviews.feeReviews() }), listOf({ reviews.reviewFee("e1", FeeDecision.APPROVE, null) })),
            Adapter("fees", PlatformFeatures.FEES, listOf({ fees.fees() }), emptyList()),
            Adapter("checkout", PlatformFeatures.FEES_CHECKOUT,
                listOf({ fees.checkoutStatus("ref_abcdefghijklmnopqr", "i1") }), listOf({ fees.checkout("i1", "idempotency-key-0001") })),
            Adapter("forms", PlatformFeatures.FORMS,
                listOf({ forms.forms() }, { forms.form("f1") }),
                listOf({ forms.signSlip("f1", SlipSignature(listOf("c1" to SlipDecision.GRANTED), "A Parent", "sum")) })),
            Adapter("inbox", PlatformFeatures.INBOX,
                listOf({ inbox.inbox(MailFolder.INBOX, 1) }),
                listOf({ inbox.recipients() }, { inbox.send(NewMail(listOf(MailContact("p1", "A", "TEACHER", "Teacher")), emptyList(), "Hi", "Body"), emptyList()) })),
            Adapter("leave", PlatformFeatures.LEAVE,
                listOf({ leave.leave() }, { leave.teamLeave() }, { leave.leaveCalendar(2026, 12) }),
                listOf({ leave.requestLeave(NewLeave(LeaveType.ANNUAL, day, day)) }, { leave.actOnLeave("l1", LeaveAction.APPROVE, null) })),
            Adapter("family notices", PlatformFeatures.NOTICES,
                listOf({ notices.familyNotices() }),
                listOf({ notices.cancelNotice("n1", NoticeKind.ABSENCE) },
                    { notices.sendNotice(NewNotice.Absence("c1", "2026-12-08", "2026-12-08", AbsenceReason.entries.first(), null)) })),
            Adapter("assignments", PlatformFeatures.TEACHER_ASSIGNMENTS, listOf({ work.assignments() }), emptyList()),
            Adapter("grading", PlatformFeatures.TEACHER_GRADING, listOf({ work.gradingQueue() }), emptyList()),
            Adapter("classes", PlatformFeatures.TEACHER_CLASSES, listOf({ teaching.teachingClasses() }, { teaching.roster("k1") }), emptyList()),
            Adapter("attendance", PlatformFeatures.TEACHER_ATTENDANCE,
                listOf({ teaching.register("k1", day) }),
                listOf({ teaching.saveRegister("k1", day, listOf(RegisterChange("e1", Mark.PRESENT, null))) })),
            Adapter("staff notices", PlatformFeatures.APPROVALS,
                listOf({ staffNotices.staffNotices(day, day) }),
                listOf({ staffNotices.actOnStaffNotice(NoticeKind.ABSENCE, "n1", StaffNoticeAction.ACKNOWLEDGE) })),
        )
    }

    private fun setUp(features: Map<String, Pair<Boolean, Boolean>>): Triple<FakeTransport, List<Adapter>, () -> Unit> {
        val t = FakeTransport(*Array(MANY) { HttpResponse(500, body = "{}") })
        val holder = CapabilityHolder().also { it.value = answer(features) }
        var token = "tok-1"
        return Triple(t, adapters(MobileApi(t, ApiHost.production, "0.1.0", delay = {}), { token }, holder)) { token = "tok-2" }
    }

    @Test
    fun withoutItsFeatureNothingIsSent() = runSuspend {
        val (t, adapters, _) = setUp(emptyMap())
        for (a in adapters) for ((i, call) in (a.reads + a.writes).withIndex()) {
            assertEquals(closed, call(), "${a.name} call $i answers not open without ${a.feature}")
        }
        assertTrue(t.sent.isEmpty(), "nothing sent without the features: ${t.sent.map { it.url }}")
    }

    @Test
    fun readableButNotWritableRefusesEveryWrite() = runSuspend {
        val probe = setUp(emptyMap()).second
        for (a in probe) {
            if (a.writes.isEmpty()) continue
            val (t, adapters, _) = setUp(mapOf(a.feature to (true to false)))
            for ((i, call) in adapters.first { it.name == a.name }.writes.withIndex()) {
                assertEquals(closed, call(), "${a.name} write $i is refused with ${a.feature} read only")
            }
            assertTrue(t.sent.isEmpty(), "${a.name}: no write sent with read only: ${t.sent.map { it.url }}")
        }
    }

    @Test
    fun openTheCallGoesOutWithTheCurrentToken() = runSuspend {
        val probe = setUp(emptyMap()).second
        for (a in probe) for (write in listOf(false, true)) {
            val calls = if (write) a.writes else a.reads
            for (i in calls.indices) {
                val (t, adapters, rotate) = setUp(mapOf(a.feature to (true to true), PlatformFeatures.STEP_UP to (true to true)))
                rotate()
                val call = adapters.first { it.name == a.name }.let { if (write) it.writes[i] else it.reads[i] }
                call()
                if (t.sent.isEmpty()) fail("${a.name} ${if (write) "write" else "read"} $i sent nothing with ${a.feature} open")
                val auth = t.sent.first().headers.entries.firstOrNull { it.key.equals("Authorization", ignoreCase = true) }?.value
                assertEquals("Bearer tok-2", auth, "${a.name} call $i carries the current token")
            }
        }
    }

    private companion object {
        const val MANY = 8
    }
}
