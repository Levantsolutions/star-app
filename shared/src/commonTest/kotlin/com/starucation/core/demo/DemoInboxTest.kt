package com.starucation.core.demo

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.InboxApi
import com.starucation.core.expenses.ReceiptFile
import com.starucation.core.expenses.ReceiptLimits
import com.starucation.core.expenses.ReceiptType
import com.starucation.core.json.parseObject
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role
import com.starucation.core.runSuspend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The demo's reply with attachments (step 10a): nothing leaves the phone, and the platform's limits still apply. */
class DemoInboxTest {
    private val data = DemoDataset(
        schema = 1,
        schools = listOf(DemoSchool("school", "Demo School", "en", "en", rtl = false, "UTC", "CAD", "classic", emptySet())),
        personas = listOf(DemoPersona("guardian", "school", Role.GUARDIAN, "Guardian One", listOf("pupil-1"))),
        children = emptyList(), classes = emptyList(), pupils = emptyList(), lessons = emptyList(), homework = emptyList(),
        notifications = emptyList(), messages = emptyList(), invoices = emptyList(), signRequests = emptyList(), forms = emptyList(),
        expenseClaims = emptyList(), leave = emptyList(), approvals = emptyList(), grades = emptyList(),
    )

    private object Memory : DemoProgressStore {
        override fun load(): String? = null
        override fun save(json: String) = Unit
        override fun clear() = Unit
    }

    private val demo = DemoSource(data, DemoProgress(Memory), "guardian", today = { CalendarDate(2026, 12, 7) }, nowIso = { "" })

    private val item = InboxApi.parseItem(
        parseObject(
            """{"id":"r1","mailId":"m1","subject":"Trip letter","preview":"Please read","sender":{"id":"u1","name":"Teacher One","role":"TEACHER"},
            "recipients":[],"recipientCount":1,"recipientsWithheld":false,"createdAt":"2026-12-10T09:00:00Z","readAt":null,"starred":false,
            "archived":false,"replyCount":0,"isSystem":false,"parentId":null}"""
        )
    )
    private val pdf = ReceiptFile("%PDF-1.4 made up".encodeToByteArray(), ReceiptType.PDF)

    @Test
    fun aReplyWithFilesWithinTheLimitsIsAccepted() = runSuspend {
        assertTrue(demo.reply(item, "Hi", listOf(pdf, pdf)) is ApiResult.Ok)
        assertEquals(ReceiptLimits.INBOX, demo.attachmentLimits())
    }

    @Test
    fun tooManyOrMislabelledFilesAreRefused() = runSuspend {
        val invalid = ApiResult.Failed(ApiError.Invalid(null))
        assertEquals(invalid, demo.reply(item, "Hi", List(4) { pdf }))
        assertEquals(invalid, demo.reply(item, "Hi", listOf(ReceiptFile(pdf.bytes, ReceiptType.PNG))))
    }
}
