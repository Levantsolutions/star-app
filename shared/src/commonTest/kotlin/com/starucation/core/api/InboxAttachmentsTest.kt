package com.starucation.core.api

import com.starucation.core.FakeTransport
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.data.MailSent
import com.starucation.core.data.PlatformSource
import com.starucation.core.expenses.ReceiptFile
import com.starucation.core.expenses.ReceiptLimits
import com.starucation.core.expenses.ReceiptType
import com.starucation.core.host.ApiHost
import com.starucation.core.json.parseObject
import com.starucation.core.model.CalendarDate
import com.starucation.core.net.FilePart
import com.starucation.core.net.Multipart
import com.starucation.core.ok
import com.starucation.core.runSuspend
import com.starucation.core.status
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Step 10a: attachments on an inbox reply (contract step 1.6): the multipart body, the limits, errors and gating. */
class InboxAttachmentsTest {
    private fun api(t: FakeTransport) = MobileApi(t, ApiHost.production, "0.1.0", delay = {})
    private fun inbox(t: FakeTransport) = InboxApi(api(t))

    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)
    private val pdf = "%PDF-1.4 made up".encodeToByteArray()
    private val sentOk = """{"id":"m9","recipients":1}"""

    private val item = """{"id":"r1","mailId":"m1","subject":"Trip letter","preview":"Please read the letter",
        "sender":{"id":"u1","name":"Teacher One","role":"TEACHER"},"recipients":[{"id":"g1","name":"Guardian One","role":"GUARDIAN"}],
        "recipientCount":1,"recipientsWithheld":false,"createdAt":"2026-12-10T09:00:00Z","readAt":null,"starred":true,
        "archived":false,"replyCount":2,"isSystem":false,"parentId":null}"""

    // ---- the body ------------------------------------------------------------------------------

    @Test
    fun aFormHoldsThePayloadThenEachFileInOrder() {
        val body = Multipart.form(
            "payload", """{"body":"Hi"}""", "file",
            listOf(FilePart("attachment.pdf", "application/pdf", pdf), FilePart("attachment.png", "image/png", png)),
            Random(1),
        )
        val boundary = body.contentType.substringAfter("boundary=")
        assertTrue(body.contentType.startsWith("multipart/form-data; boundary=starucation"))
        val text = body.bytes.decodeToString()
        val payload = "--$boundary\r\nContent-Disposition: form-data; name=\"payload\"\r\n\r\n{\"body\":\"Hi\"}\r\n"
        assertTrue(text.startsWith(payload))
        val first = text.indexOf("name=\"file\"; filename=\"attachment.pdf\"\r\nContent-Type: application/pdf\r\n\r\n%PDF-1.4 made up\r\n")
        val second = text.indexOf("name=\"file\"; filename=\"attachment.png\"\r\nContent-Type: image/png\r\n\r\n")
        assertTrue(first > 0 && second > first, "both files, in order")
        assertTrue(text.endsWith("--$boundary--\r\n"))
        assertEquals(3, text.split("--$boundary\r\n").size - 1, "one text part and two file parts")
        assertFalse(body.toString().contains("PDF"), "toString leaks")
        assertFalse(FilePart("attachment.pdf", "application/pdf", pdf).toString().contains("attachment"), "toString leaks")
    }

    @Test
    fun aSingleFileBodyIsUnchanged() {
        val body = Multipart.singleFile("file", "receipt.png", "image/png", png, Random(1))
        val b = body.contentType.substringAfter("boundary=")
        val head = "--$b\r\nContent-Disposition: form-data; name=\"file\"; filename=\"receipt.png\"\r\nContent-Type: image/png\r\n\r\n"
        val expected = head.encodeToByteArray() + png + "\r\n--$b--\r\n".encodeToByteArray()
        assertTrue(expected.contentEquals(body.bytes), "byte for byte as before step 10a")
    }

    @Test
    fun anUnsafeFieldOrFileNameIsRefused() {
        assertFailsWith<IllegalArgumentException> { Multipart.form("pay\"load", "{}", "file", emptyList()) }
        assertFailsWith<IllegalArgumentException> { Multipart.form("payload", "{}", "file", listOf(FilePart("../x.pdf", "application/pdf", pdf))) }
        assertFailsWith<IllegalArgumentException> { Multipart.form("payload", "{}", "file", listOf(FilePart("a.pdf", "application/pdf\r\nX: y", pdf))) }
    }

    @Test
    fun theBoundaryIsNeverInTheText() {
        // A payload that happens to hold the first boundary drawn forces a new one.
        val first = Multipart.form("payload", "{}", "file", emptyList(), Random(7)).contentType.substringAfter("boundary=")
        val body = Multipart.form("payload", "x--$first", "file", emptyList(), Random(7))
        assertFalse(body.contentType.endsWith(first))
        // A file holding it does the same.
        val inFile = Multipart.form("payload", "{}", "file", listOf(FilePart("a.pdf", "application/pdf", "--$first".encodeToByteArray())), Random(7))
        assertFalse(inFile.contentType.endsWith(first))
    }

    // ---- the request ---------------------------------------------------------------------------

    @Test
    fun aReplyWithFilesGoesAsMultipartToTheSameRoute() = runSuspend {
        val t = FakeTransport(status(201, sentOk))
        val r = inbox(t).reply("tok", "m1", " Hi ", listOf(ReceiptFile(pdf, ReceiptType.PDF), ReceiptFile(png, ReceiptType.PNG)))
        assertTrue(r is ApiResult.Ok)
        val sent = t.sent.single()
        assertEquals("https://app.starucation.com/api/v1/mobile/inbox", sent.url)
        assertNull(sent.body)
        val bytes = assertNotNull(sent.bytes)
        assertEquals(bytes.size.toString(), sent.headers["Content-Length"])
        val text = bytes.decodeToString()
        assertTrue("""name="payload"""" + "\r\n\r\n" + """{"body":"Hi","parentId":"m1"}""" in text)
        assertTrue("filename=\"attachment.pdf\"" in text && "filename=\"attachment.png\"" in text)
    }

    @Test
    fun aReplyWithoutFilesStaysJson() = runSuspend {
        val t = FakeTransport(status(201, sentOk))
        inbox(t).reply("tok", "m1", "Hi", emptyList())
        assertEquals("""{"body":"Hi","parentId":"m1"}""", t.sent.single().body)
    }

    @Test
    fun tooManyOrTooLargeTogetherIsNeverSent() = runSuspend {
        val t = FakeTransport(status(201, sentOk))
        val four = List(4) { ReceiptFile(pdf, ReceiptType.PDF) }
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)), inbox(t).reply("tok", "m1", "Hi", four))
        val half = ReceiptFile(pdf + ByteArray(2 * 1024 * 1024), ReceiptType.PDF)
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)), inbox(t).reply("tok", "m1", "Hi", listOf(half, half)))
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)), inbox(t).reply("tok", "m1", " ", listOf(ReceiptFile(pdf, ReceiptType.PDF))))
        assertTrue(t.sent.isEmpty())
        assertNull(InboxApi.replyUpload("{}", four))
        assertNotNull(InboxApi.replyUpload("{}", List(3) { ReceiptFile(pdf, ReceiptType.PDF) }))
    }

    @Test
    fun refusalsMapAndAreNeverRetried() = runSuspend {
        suspend fun reply(code: Int, body: String = """{"error":"x"}"""): Pair<ApiResult<MailSent>, Int> {
            val t = FakeTransport(status(code, body), status(code, body), status(code, body))
            return inbox(t).reply("tok", "m1", "Hi", listOf(ReceiptFile(pdf, ReceiptType.PDF))) to t.sent.size
        }
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)) to 1, reply(400))
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)) to 1, reply(422))
        assertEquals(ApiResult.Failed(ApiError.Invalid("too_large")) to 1, reply(413))
        assertEquals(ApiResult.Failed(ApiError.SignInAgain) to 1, reply(401))
        assertEquals(ApiResult.Failed(ApiError.NotFound) to 1, reply(404))
        assertEquals(1, reply(500).second)
        assertTrue(reply(429).first.let { it is ApiResult.Failed && it.error is ApiError.TooManyRequests })
    }

    @Test
    fun aSentAnswerThatCannotBeReadIsStillSent() = runSuspend {
        val t = FakeTransport(status(201, "not json"))
        val r = inbox(t).reply("tok", "m1", "Hi", listOf(ReceiptFile(pdf, ReceiptType.PDF)))
        assertEquals(ApiResult.Ok(MailSent.UNREADABLE), r)
        assertEquals(1, t.sent.size)
    }

    // ---- limits and gating ---------------------------------------------------------------------

    private fun answer(write: Boolean, uploads: String) = CapabilityAnswer.parse(
        """{"contract":{"version":1,"steps":["1.1","1.2","1.6"]},"minAppVersion":{"android":"0.1.0","ios":"0.1.0"},"role":"GUARDIAN",
            "features":{"inbox":{"read":true,"write":$write}},
            "stepUp":{"proofs":["code"],"windowSeconds":300},"uploads":$uploads,
            "school":{"name":"S","timeZone":"America/Vancouver","locale":"en"}}"""
    )

    private fun source(t: FakeTransport, answer: CapabilityAnswer) =
        PlatformSource(api(t), { "tok" }, { CalendarDate(2026, 12, 7) }, capabilityFetcher = { ApiResult.Ok(answer) })

    @Test
    fun theInboxLimitsAreTheContractsNarrowedNeverWidened() {
        val wide = ReceiptLimits.inbox(answer(true, """{"maxBytes":99999999,"maxFiles":10,"types":[]}"""))
        assertEquals(ReceiptLimits.INBOX, wide)
        val narrow = ReceiptLimits.inbox(answer(true, """{"maxBytes":1048576,"maxFiles":2,"types":["application/pdf"]}"""))
        assertEquals(1_048_576L, narrow.maxBytes)
        assertEquals(2, narrow.maxFiles)
        assertEquals(setOf(ReceiptType.PDF), narrow.types)
        assertEquals(ReceiptLimits.INBOX_MAX_TOTAL_BYTES, narrow.maxTotalBytes)
        assertEquals(3, ReceiptLimits.inbox(answer(true, """{"maxBytes":0,"maxFiles":0,"types":[]}""")).maxFiles)
        assertNull(ReceiptLimits.CONTRACT.maxTotalBytes, "a claim's receipts have no total")
    }

    @Test
    fun theTotalIsAllowedUpToExactlyFourMegabytes() {
        val total = ReceiptLimits.INBOX_MAX_TOTAL_BYTES.toInt()
        val a = ReceiptFile(pdf + ByteArray(total / 2 - pdf.size), ReceiptType.PDF)
        val b = ReceiptFile(pdf + ByteArray(total / 2 - pdf.size), ReceiptType.PDF)
        assertTrue(ReceiptLimits.INBOX.fitsTogether(listOf(a, b)))
        assertTrue(ReceiptLimits.INBOX.sendableAll(listOf(a, b)))
        val c = ReceiptFile(pdf + ByteArray(total / 2 - pdf.size + 1), ReceiptType.PDF)
        assertFalse(ReceiptLimits.INBOX.fitsTogether(listOf(a, c)))
        assertTrue(ReceiptLimits.CONTRACT.fitsTogether(listOf(a, c, c)), "no total on a claim")
    }

    @Test
    fun filesAreCheckedBeforeAnythingIsSent() = runSuspend {
        val m = InboxApi.parseItem(parseObject(item))
        val t = FakeTransport(status(201, sentOk))
        val pdfOnly = source(t, answer(true, """{"maxBytes":1048576,"maxFiles":3,"types":["application/pdf"]}"""))
        pdfOnly.capabilities()
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)), pdfOnly.reply(m, "Hi", listOf(ReceiptFile(png, ReceiptType.PNG))), "not a listed type")
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)), pdfOnly.reply(m, "Hi", listOf(ReceiptFile(png, ReceiptType.PDF))), "the label is not the bytes")
        assertTrue(t.sent.isEmpty())
        assertTrue(pdfOnly.reply(m, "Hi", listOf(ReceiptFile(pdf, ReceiptType.PDF))) is ApiResult.Ok)
        assertEquals(1, t.sent.size)
        assertEquals(setOf(ReceiptType.PDF), pdfOnly.attachmentLimits().types)
    }

    @Test
    fun aPhotoWithMetadataOrMoreFilesThanTheSchoolTakesIsNeverSent() = runSuspend {
        val m = InboxApi.parseItem(parseObject(item))
        val t = FakeTransport(status(201, sentOk))
        val two = source(t, answer(true, """{"maxBytes":1048576,"maxFiles":2,"types":[]}"""))
        two.capabilities()
        val exif = byteArrayOf(-1, -40, -1, -31, 0, 8, 0x45, 0x78, 0x69, 0x66, 0, 0, -1, -38, 0, 2, 0x11, -1, -39)
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)), two.reply(m, "Hi", listOf(ReceiptFile(exif, ReceiptType.JPEG))), "location could leave")
        val pdfFile = ReceiptFile(pdf, ReceiptType.PDF)
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)), two.reply(m, "Hi", List(3) { pdfFile }), "over the school's maxFiles")
        assertTrue(t.sent.isEmpty())
        assertTrue(two.reply(m, "Hi", List(2) { pdfFile }) is ApiResult.Ok)
    }

    @Test
    fun filesNeedTheFeatureForWriting() = runSuspend {
        val m = InboxApi.parseItem(parseObject(item))
        val t = FakeTransport(ok(sentOk))
        val reader = source(t, answer(false, """{"maxBytes":1048576,"maxFiles":3,"types":[]}"""))
        reader.capabilities()
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), reader.reply(m, "Hi", listOf(ReceiptFile(pdf, ReceiptType.PDF))))
        assertTrue(t.sent.isEmpty())
    }
}
