package com.starucation.core.api

import com.starucation.core.FakeTransport
import com.starucation.core.PLATFORM
import com.starucation.core.capability.Access
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.capability.PlatformFeatures
import com.starucation.core.data.CapabilityHolder
import com.starucation.core.data.PlatformSigning
import com.starucation.core.data.SignFieldType
import com.starucation.core.data.SignValue
import com.starucation.core.data.SigningApiCodes
import com.starucation.core.data.SigningRules
import com.starucation.core.data.SigningSession
import com.starucation.core.data.SigningState
import com.starucation.core.data.StrokePoint
import com.starucation.core.host.ApiHost
import com.starucation.core.net.HttpMethod
import com.starucation.core.net.HttpResponse
import com.starucation.core.ok
import com.starucation.core.runSuspend
import com.starucation.core.status
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** Wiring step 8c-1: signing routes, listed fields only, the PDF in memory, the exact sign body, refusals and gating. */
class SigningApiTest {
    private fun api(t: FakeTransport) = MobileApi(t, ApiHost.production, "0.1.0", delay = {})
    private fun signing(t: FakeTransport) = SigningApi(api(t))
    private val base = "https://app.starucation.com/api/v1/mobile/signing"

    private fun item(id: String = "e1", state: String = "ready") =
        """{"id":"$id","title":"Trip consent","status":"SENT","state":"$state","turn":true,"senderName":"Teacher One",
        "documentTitle":"Trip form","sentAt":"2026-12-01T09:00:00Z","expiresAt":null,"completedAt":null,"email":"x","certificate":"y"}"""

    private val sig = """{"id":"f1","type":"SIGNATURE","page":1,"x":10,"y":80,"width":30,"height":5,"required":true,"label":null,"value":null,"completedAt":null}"""
    private val text = """{"id":"f2","type":"TEXT","page":2,"x":10,"y":20,"width":30,"height":5,"required":false,"label":"Note","value":null,"completedAt":null}"""
    private val date = """{"id":"f3","type":"DATE","page":2,"x":50,"y":80,"width":20,"height":5,"required":true,"label":null,"value":null,"completedAt":null}"""
    private val box = """{"id":"f4","type":"CHECKBOX","page":1,"x":5,"y":5,"width":3,"height":3,"required":true,"label":"I agree","value":null,"completedAt":null}"""
    private val done = """{"id":"f5","type":"TEXT","page":1,"x":5,"y":5,"width":3,"height":3,"required":true,"label":"Done","value":"Answered","completedAt":"2026-12-01T09:00:00Z"}"""

    private fun session(state: String = "ready", turn: Boolean = true, docUrl: String? = "/api/v1/mobile/signing/e1/document", fields: String = "$sig,$text,$date,$box") =
        """{"session":{"state":"$state","turn":$turn,"today":"2026-12-14","documentUrl":${docUrl?.let { "\"$it\"" } ?: "null"},
        "envelope":{"id":"e1","title":"Trip consent","message":"Please sign","status":"SENT","pageCount":2,
          "pages":[{"width":612,"height":792},{"width":612,"height":792}],"sentAt":"2026-12-01T09:00:00Z","expiresAt":null,
          "completedAt":null,"senderName":"Teacher One","documentTitle":"Trip form","fileName":"trip.pdf","voidReason":null,"school":"z"},
        "signer":{"id":"s1","name":"Guardian One","role":"SIGNER","orderIndex":0,"status":"VIEWED","viewedAt":null,"signedAt":null,
          "declinedAt":null,"declineReason":null,"email":"x","ip":"y"},
        "fields":[$fields],
        "waitingFor":[{"name":"Teacher One","role":"APPROVER","status":"PENDING","email":"x"}],"audit":[]}}"""

    private fun parsed(body: String = session()): SigningSession =
        SigningApi.parseSession(Json.parseToJsonElement(body).jsonObject["session"]!!.jsonObject)

    private val pdf = "%PDF-1.7\n...".encodeToByteArray()
    private fun pdfAnswer(bytes: ByteArray? = pdf, type: String = "application/pdf") =
        HttpResponse(200, PLATFORM + mapOf("Content-Type" to type), bytes = bytes)

    private val drawn = SignValue.Drawn(300.0, 100.0, listOf(listOf(StrokePoint(1.234, 2.0, 0), StrokePoint(3.0, 4.567, 16))))
    private val good = mapOf("f1" to drawn, "f4" to SignValue.Checked)

    @Test
    fun theListParsesExactlyTheListedFields() = runSuspend {
        val t = FakeTransport(ok("""{"items":[${item()},${item("e2", "signed")},${item()}],"truncated":true}"""))
        val l = (signing(t).list("tok") as ApiResult.Ok).value
        assertEquals(base, t.sent.single().url)
        assertEquals(HttpMethod.GET, t.sent.single().method)
        assertEquals(2, l.items.size, "a repeated id shows once")
        assertTrue(l.truncated)
        val a = l.items[0]
        assertEquals(SigningState.READY, a.state)
        assertEquals("Teacher One", a.senderName)
        assertEquals(SigningState.SIGNED, l.items[1].state)
        assertFalse(a.toString().contains("Trip"), "toString prints ids and states only")
    }

    @Test
    fun anUnknownStateIsClosed() = runSuspend {
        val l = (signing(FakeTransport(ok("""{"items":[${item(state = "archived")}],"truncated":false}"""))).list("tok") as ApiResult.Ok).value
        assertEquals(SigningState.CLOSED, l.items.single().state)
    }

    @Test
    fun aSessionParsesTheListedFieldsAndNeverTheDocumentUrl() = runSuspend {
        val t = FakeTransport(ok(session()))
        val s = (signing(t).session("tok", "e1") as ApiResult.Ok).value
        assertEquals("$base/e1", t.sent.single().url)
        assertTrue(s.documentAvailable)
        assertEquals(2, s.envelope.pageCount)
        assertEquals(612.0, s.envelope.pages[0].width)
        assertEquals("Guardian One", s.signer.name)
        assertEquals(4, s.fields.size)
        assertEquals(SignFieldType.DATE, s.fields[2].type)
        assertEquals("Teacher One", s.waitingFor.single().name)
        assertFalse(s.toString().contains("Guardian") || s.toString().contains("Trip"))
        assertFalse(s.envelope.toString().contains("Trip"))
        assertFalse(s.signer.toString().contains("Guardian"))
        assertFalse((signing(FakeTransport(ok(session(docUrl = null)))).session("tok", "e1") as ApiResult.Ok).value.documentAvailable)
    }

    @Test
    fun anAnsweredFieldShowsItsValueOnlyForTextAndDate() {
        val drawnAnswered = sig.replace("\"value\":null", "\"value\":{\"kind\":\"typed\",\"typed\":\"Teacher One\"}")
        val s = parsed(session(fields = "$done,$drawnAnswered"))
        assertTrue(s.fields[0].answered)
        assertEquals("Answered", s.fields[0].shown)
        assertTrue(s.fields[1].answered)
        assertNull(s.fields[1].shown, "a signature value is never kept as text")
    }

    @Test
    fun aBadPageOrPositionIsUnreadable() = runSuspend {
        val bad = session(fields = sig.replace("\"page\":1", "\"page\":0"))
        assertEquals(ApiResult.Failed(ApiError.Unexpected), signing(FakeTransport(ok(bad))).session("tok", "e1"))
        val str = session(fields = sig.replace("\"x\":10", "\"x\":\"10\""))
        assertEquals(ApiResult.Failed(ApiError.Unexpected), signing(FakeTransport(ok(str))).session("tok", "e1"))
    }

    @Test
    fun anIdTheAppWouldNotPutInAPathIsNeverSent() = runSuspend {
        val t = FakeTransport()
        assertEquals(ApiResult.Failed(ApiError.NotFound), signing(t).session("tok", "../x"))
        assertEquals(ApiResult.Failed(ApiError.NotFound), signing(t).document("tok", "a/b"))
        assertEquals(ApiResult.Failed(ApiError.NotFound), signing(t).sign("tok", "a b", parsed(), good))
        assertTrue(t.sent.isEmpty())
    }

    @Test
    fun theDocumentIsReadAsBytesFromTheAppsOwnRoute() = runSuspend {
        val t = FakeTransport(pdfAnswer())
        val r = signing(t).document("tok", "e1")
        assertContentEquals(pdf, (r as ApiResult.Ok).value)
        val req = t.sent.single()
        assertEquals("$base/e1/document", req.url)
        assertEquals(HttpMethod.GET, req.method)
        assertTrue(req.binary)
        assertEquals("application/pdf, application/json", req.headers["Accept"])
        assertEquals("no-store", req.headers["Cache-Control"])
    }

    @Test
    fun aDocumentThatIsNotAPdfIsNeverShown() = runSuspend {
        val notPdf = ApiResult.Failed(ApiError.Invalid(SigningApiCodes.NOT_PDF))
        assertEquals(notPdf, signing(FakeTransport(pdfAnswer("<html>".encodeToByteArray()))).document("tok", "e1"))
        assertEquals(notPdf, signing(FakeTransport(pdfAnswer(type = "text/html"))).document("tok", "e1"))
        assertEquals(notPdf, signing(FakeTransport(pdfAnswer(bytes = null))).document("tok", "e1"), "over the size limit")
        assertEquals(notPdf, signing(FakeTransport(pdfAnswer("%PD".encodeToByteArray()))).document("tok", "e1"))
        assertIs<ApiResult.Ok<ByteArray>>(signing(FakeTransport(pdfAnswer(type = "application/PDF; x=y"))).document("tok", "e1"))
    }

    @Test
    fun documentRefusalsReadAsTheContractSays() = runSuspend {
        suspend fun doc(r: HttpResponse) = signing(FakeTransport(r)).document("tok", "e1")
        assertEquals(ApiResult.Failed(ApiError.Conflict(SigningApiCodes.GONE)), doc(status(410)))
        assertIs<ApiError.Conflict>((doc(status(409, """{"error":"x","code":"checksum"}""")) as ApiResult.Failed).error)
        assertEquals(ApiResult.Failed(ApiError.NotFound), doc(status(404)))
        assertEquals(ApiResult.Failed(ApiError.SignInAgain), doc(status(401)))
        assertIs<ApiError.Forbidden>((doc(status(403)) as ApiResult.Failed).error)
    }

    @Test
    fun theSignBodyCarriesOnlyTheListedFields() = runSuspend {
        val t = FakeTransport(ok(session(state = "signed", turn = false)))
        val values = good + ("f2" to SignValue.Text("  Back at 4  "))
        val r = signing(t).sign("tok", "e1", parsed(), values)
        assertEquals(SigningState.SIGNED, (r as ApiResult.Ok).value.state)
        val req = t.sent.single()
        assertEquals("$base/e1/sign", req.url)
        assertEquals(HttpMethod.POST, req.method)
        assertNull(req.headers["Idempotency-Key"])
        assertEquals(
            """{"fields":{"f1":{"kind":"drawn","width":300.0,"height":100.0,"strokes":[[[1.23,2.0,0],[3.0,4.57,16]]]},""" +
                """"f2":"Back at 4","f3":"2026-12-14","f4":true},"consent":true}""",
            req.body,
        )
    }

    @Test
    fun aTypedSignatureIsTrimmedAndAnAnsweredFieldIsNeverSent() {
        val body = SigningApi.signBody(parsed(session(fields = "$sig,$done")), mapOf("f1" to SignValue.Typed("  Guardian One ")))
        assertEquals("""{"fields":{"f1":{"kind":"typed","typed":"Guardian One"}},"consent":true}""", body)
    }

    @Test
    fun signIsRefusedHereWhenRulesAreNotMet() = runSuspend {
        val t = FakeTransport()
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)), signing(t).sign("tok", "e1", parsed(), mapOf("f1" to drawn)), "checkbox missing")
        assertEquals(
            ApiResult.Failed(ApiError.Invalid(null)),
            signing(t).sign("tok", "e1", parsed(), good + ("zz" to SignValue.Checked)),
            "a field that is not the person's own",
        )
        assertEquals(ApiResult.Failed(ApiError.Conflict(null)), signing(t).sign("tok", "e1", parsed(session(turn = false)), good))
        assertEquals(ApiResult.Failed(ApiError.Conflict(null)), signing(t).sign("tok", "e1", parsed(session(docUrl = null)), good))
        assertEquals(ApiResult.Failed(ApiError.NotFound), signing(t).sign("tok", "e2", parsed(), good), "another envelope's session")
        assertTrue(t.sent.isEmpty())
    }

    @Test
    fun signRefusalsAreNeverRetried() = runSuspend {
        val step = status(403, """{"error":"x","code":"step_up_required"}""")
        val t = FakeTransport(step)
        assertEquals(ApiResult.Failed(ApiError.StepUpRequired), signing(t).sign("tok", "e1", parsed(), good))
        assertEquals(1, t.sent.size)
        val five = FakeTransport(status(503), status(503))
        assertIs<ApiError.Server>((signing(five).sign("tok", "e1", parsed(), good) as ApiResult.Failed).error)
        assertEquals(1, five.sent.size, "a POST is never repeated")
        assertIs<ApiError.Conflict>((signing(FakeTransport(status(409))).sign("tok", "e1", parsed(), good) as ApiResult.Failed).error)
        val missing = status(422, """{"error":"x","errors":{},"missing":["f4"]}""")
        assertIs<ApiError.Invalid>((signing(FakeTransport(missing)).sign("tok", "e1", parsed(), good) as ApiResult.Failed).error)
        assertIs<ApiError.TooManyRequests>((signing(FakeTransport(status(429))).sign("tok", "e1", parsed(), good) as ApiResult.Failed).error)
    }

    @Test
    fun anUnreadableSuccessStandsAsSigned() = runSuspend {
        val r = signing(FakeTransport(ok("{}"))).sign("tok", "e1", parsed(), good)
        val s = (r as ApiResult.Ok).value
        assertEquals(SigningState.SIGNED, s.state)
        assertFalse(s.turn)
    }

    @Test
    fun valuesAreRedacted() {
        assertFalse(SignValue.Typed("Guardian One").toString().contains("Guardian"))
        assertFalse(SignValue.Text("secret").toString().contains("secret"))
        assertFalse(drawn.toString().contains("1.234"))
    }

    @Test
    fun signStaysOffUntilEveryPageIsShownAndEveryRequiredFieldIsValid() {
        val s = parsed()
        assertFalse(SigningRules.canSign(s, 2, setOf(1), good), "page 2 not shown")
        assertTrue(SigningRules.canSign(s, 2, setOf(1, 2), good))
        assertFalse(SigningRules.canSign(s, 0, emptySet(), good), "nothing rendered")
        assertFalse(SigningRules.canSign(s, 1, setOf(1), good), "fewer pages rendered than the envelope has")
        assertFalse(SigningRules.canSign(s, 2, setOf(1, 2), mapOf("f1" to drawn)), "required checkbox missing")
        assertFalse(SigningRules.canSign(s, 2, setOf(1, 2), mapOf("f1" to SignValue.Typed("  "), "f4" to SignValue.Checked)))
        val dot = SignValue.Drawn(300.0, 100.0, listOf(listOf(StrokePoint(1.0, 1.0, 0))))
        assertFalse(SigningRules.canSign(s, 2, setOf(1, 2), mapOf("f1" to dot, "f4" to SignValue.Checked)), "a single dot is no signature")
        assertFalse(SigningRules.canSign(s, 2, setOf(1, 2), good + ("f2" to SignValue.Checked)), "a value of the wrong kind")
        assertFalse(SigningRules.canSign(parsed(session(turn = false)), 2, setOf(1, 2), good))
        assertFalse(SigningRules.canSign(parsed(session(state = "waiting")), 2, setOf(1, 2), good))
        assertFalse(SigningRules.canSign(parsed(session(docUrl = null)), 2, setOf(1, 2), good))
        val other = sig.replace("SIGNATURE", "STAMP").replace("\"f1\"", "\"f9\"")
        val withOther = parsed(session(fields = "$sig,$box,$other"))
        assertEquals(SignFieldType.OTHER, withOther.fields[2].type)
        assertFalse(SigningRules.canSign(withOther, 2, setOf(1, 2), good), "a required field the app cannot fill")
        assertEquals(listOf("f1", "f2", "f4"), SigningRules.toFill(s).map { it.id }, "DATE takes the school's date")
    }

    @Test
    fun signingIsGatedByTheCapabilityAnswer() = runSuspend {
        val holder = CapabilityHolder()
        val t = FakeTransport(ok(session()), pdfAnswer(), ok(session(state = "signed", turn = false)))
        val p = PlatformSigning(SigningApi(api(t)), { "tok" }, holder)
        val closed = ApiResult.Failed(ApiError.NotOpenToApp)
        assertEquals(closed, p.signingList())
        assertEquals(closed, p.signingSession("e1"))
        assertEquals(closed, p.signingDocument("e1"))
        assertEquals(closed, p.sign("e1", parsed(), good))
        holder.value = CapabilityAnswer.contractV1Only().copy(featureKeys = mapOf(PlatformFeatures.SIGNING to Access(read = true, write = false)))
        assertIs<ApiResult.Ok<SigningSession>>(p.signingSession("e1"))
        assertIs<ApiResult.Ok<ByteArray>>(p.signingDocument("e1"))
        assertEquals(closed, p.sign("e1", parsed(), good), "reading alone never signs")
        holder.value = CapabilityAnswer.contractV1Only().copy(featureKeys = mapOf(PlatformFeatures.SIGNING to Access(read = true, write = true)))
        assertIs<ApiResult.Ok<SigningSession>>(p.sign("e1", parsed(), good))
        assertEquals(3, t.sent.size)
        assertTrue(PlatformFeatures.SIGNING in PlatformFeatures.WIRED, "the area opens with its screens (8c-2)")
    }
    @Test
    fun aMovedSchoolIsNotReadAsAGoneDocument() = runSuspend {
        val moved = signing(FakeTransport(status(410, """{"error":"x","code":"host_moved"}"""))).document("tok", "e1")
        assertFalse(moved == ApiResult.Failed(ApiError.Conflict(SigningApiCodes.GONE)))
    }

    @Test
    fun theDocumentIsNeverRepeatedByTheClient() = runSuspend {
        val t = FakeTransport(status(503), status(503))
        assertIs<ApiError.Server>((signing(t).document("tok", "e1") as ApiResult.Failed).error)
        assertEquals(1, t.sent.size)
    }

    @Test
    fun aSessionForAnotherEnvelopeIsUnreadable() = runSuspend {
        assertEquals(ApiResult.Failed(ApiError.Unexpected), signing(FakeTransport(ok(session()))).session("tok", "e9"))
    }

    @Test
    fun aDrawnValueMustBeFiniteAndBounded() = runSuspend {
        val s = parsed()
        fun ok(d: SignValue.Drawn) = SigningRules.canSign(s, 2, setOf(1, 2), mapOf("f1" to d, "f4" to SignValue.Checked))
        val p = StrokePoint(1.0, 1.0, 0)
        assertFalse(ok(SignValue.Drawn(300.0, 100.0, listOf(listOf(p, StrokePoint(Double.NaN, 1.0, 5))))))
        assertFalse(ok(SignValue.Drawn(Double.POSITIVE_INFINITY, 100.0, listOf(listOf(p, p)))))
        assertFalse(ok(SignValue.Drawn(300.0, 100.0, listOf(listOf(p, StrokePoint(2.0, 2.0, -1))))))
        assertFalse(ok(SignValue.Drawn(300.0, 100.0, listOf(List(SigningRules.MAX_POINTS + 1) { p }))))
        assertTrue(ok(SignValue.Drawn(300.0, 100.0, listOf(List(SigningRules.MAX_POINTS) { p }))))
        val t = FakeTransport()
        val nan = mapOf("f1" to SignValue.Drawn(Double.NaN, 1.0, listOf(listOf(p, p))), "f4" to SignValue.Checked)
        assertEquals(ApiResult.Failed(ApiError.Invalid(null)), signing(t).sign("tok", "e1", s, nan), "refused, never a crash")
        assertTrue(t.sent.isEmpty())
    }

    @Test
    fun aFieldOnAPageTheDocumentDoesNotHaveKeepsSignOff() {
        val s = parsed(session(fields = "$sig,${box.replace("\"page\":1", "\"page\":3")}"))
        assertFalse(SigningRules.canSign(s, 2, setOf(1, 2), good))
        assertTrue(SigningRules.canSign(s, 3, setOf(1, 2, 3), good))
    }
}
