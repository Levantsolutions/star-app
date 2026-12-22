package com.starucation.core.api

import com.starucation.core.FakeTransport
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.capability.Module
import com.starucation.core.data.PlatformSource
import com.starucation.core.data.SlipDecision
import com.starucation.core.data.SlipMine
import com.starucation.core.data.SlipSignature
import com.starucation.core.data.SlipValue
import com.starucation.core.host.ApiHost
import com.starucation.core.model.CalendarDate
import com.starucation.core.net.HttpMethod
import com.starucation.core.ok
import com.starucation.core.runSuspend
import com.starucation.core.status
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FormsApiTest {
    private fun api(t: FakeTransport) = MobileApi(t, ApiHost.production, "0.1.0", delay = {})
    private fun forms(t: FakeTransport) = FormsApi(api(t))

    private val list = """{"items":[
        {"id":"f1","title":"Museum trip","description":null,"audience":"CLASS","className":"5A","status":"OPEN",
         "dueAt":"2026-12-20T17:00:00Z","permissionSlip":true,"fieldCount":0,"answered":false,"answeredAt":null,"extra":1},
        {"id":"f2","title":"Dietary needs","description":"Once a year","audience":"SCHOOL","className":null,"status":"OPEN",
         "dueAt":null,"permissionSlip":false,"fieldCount":2,"answered":true,"answeredAt":"2026-12-01T10:00:00Z"}],"other":"x"}"""

    private val slipDetail = """{"form":{"id":"f1","title":"Museum trip","description":"Coach trip","className":"5A","status":"OPEN",
        "dueAt":"2026-12-20T17:00:00Z","permissionSlip":true,"fields":[]},
        "myResponse":null,"canRespond":true,
        "slip":{"consentText":"I give permission.","formChecksum":"abc123","status":"OPEN","canSign":true,"withdrawOnly":false,
          "children":[{"id":"s1","name":"Child One","mine":null},
                      {"id":"s2","name":"Child Two","mine":{"decision":"GRANTED","signedAt":"2026-12-02T09:00:00Z"}}]}}"""

    private val formDetail = """{"form":{"id":"f2","title":"Dietary needs","description":null,"className":null,"status":"OPEN",
        "dueAt":null,"permissionSlip":false,
        "fields":[{"id":"a","label":"Allergies","helpText":"If any","type":"TEXT","required":true,"options":[]},
                  {"id":"b","label":"Meal","helpText":null,"type":"SELECT","required":false,"options":["Halal","Vegetarian"]}]},
        "myResponse":{"answers":{"a":"none"},"submittedAt":"2026-12-01T10:00:00Z"},"canRespond":false,"slip":null}"""

    private val signed = """{"signed":2,"granted":1,"declined":1,"signedAt":"2026-12-13T10:00:00Z"}"""

    private val signature = SlipSignature(listOf("s1" to SlipDecision.GRANTED, "s2" to SlipDecision.DECLINED), "Guardian Name", "abc123")

    // ---- parsing -------------------------------------------------------------------------------

    @Test
    fun readsTheList() = runSuspend {
        val t = FakeTransport(ok(list))
        val items = (forms(t).forms("tok") as ApiResult.Ok).value
        assertEquals(listOf("f1", "f2"), items.map { it.id })
        assertTrue(items[0].permissionSlip)
        assertNull(items[0].description)
        assertEquals("5A", items[0].className)
        assertFalse(items[0].answered)
        assertEquals(2, items[1].fieldCount)
        assertEquals("2026-12-01T10:00:00Z", items[1].answeredAt)
        assertEquals("https://app.starucation.com/api/v1/mobile/forms", t.sent.single().url)
    }

    @Test
    fun readsASlip() = runSuspend {
        val t = FakeTransport(ok(slipDetail))
        val d = (forms(t).form("tok", "f1") as ApiResult.Ok).value
        assertTrue(d.permissionSlip)
        assertFalse(d.answered)
        assertFalse(d.needsWeb)
        val slip = d.slip!!
        assertEquals("I give permission.", slip.consentText)
        assertEquals("abc123", slip.formChecksum)
        assertTrue(slip.canSign)
        assertNull(slip.children[0].mine)
        assertEquals(SlipMine(SlipDecision.GRANTED, "2026-12-02T09:00:00Z"), slip.children[1].mine)
        assertEquals("https://app.starucation.com/api/v1/mobile/forms/f1", t.sent.single().url)
    }

    @Test
    fun readsAFormWithoutItsAnswers() = runSuspend {
        val d = (forms(FakeTransport(ok(formDetail))).form("tok", "f2") as ApiResult.Ok).value
        assertNull(d.slip)
        assertTrue(d.answered)
        assertEquals("2026-12-01T10:00:00Z", d.answeredAt)
        assertFalse(d.canRespond)
        assertFalse(d.needsWeb, "its required question is TEXT, which the app answers (D-120)")
        assertEquals(listOf("a"), d.answerable.map { it.id }, "SELECT is not answered in the app")
        assertEquals(listOf("Halal", "Vegetarian"), d.fields[1].options)
        assertEquals("If any", d.fields[0].helpText)
    }

    @Test
    fun anIdOutsideThePatternIsNeverSent() = runSuspend {
        val t = FakeTransport()
        assertEquals(ApiResult.Failed(ApiError.NotFound), forms(t).form("tok", "../fees"))
        assertEquals(ApiResult.Failed(ApiError.NotFound), forms(t).signSlip("tok", "f/1", signature))
        assertTrue(t.sent.isEmpty())
    }

    @Test
    fun aSignatureSendsExactlyTheContractBody() = runSuspend {
        val t = FakeTransport(ok(signed))
        val r = (forms(t).signSlip("tok", "f1", signature) as ApiResult.Ok).value
        assertEquals(2, r.signed)
        assertEquals(1, r.granted)
        assertEquals(1, r.declined)
        val sent = t.sent.single()
        assertEquals(HttpMethod.POST, sent.method)
        assertEquals("https://app.starucation.com/api/v1/mobile/forms/f1/slip", sent.url)
        val json = Json.parseToJsonElement(sent.body!!).jsonObject
        // No answers when none were given, no drawn signature, nothing else.
        assertEquals(setOf("decisions", "signature", "consent", "formChecksum"), json.keys)
        assertTrue(json["consent"]!!.jsonPrimitive.boolean)
        assertEquals("abc123", json["formChecksum"]!!.jsonPrimitive.content)
        val sig = json["signature"]!!.jsonObject
        assertEquals(setOf("kind", "typed"), sig.keys)
        assertEquals("typed", sig["kind"]!!.jsonPrimitive.content)
        assertEquals("Guardian Name", sig["typed"]!!.jsonPrimitive.content)
        val decisions = json["decisions"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf(setOf("studentId", "decision")), decisions.map { it.keys }.distinct())
        assertEquals(listOf("s1:GRANTED", "s2:DECLINED"), decisions.map { "${it["studentId"]!!.jsonPrimitive.content}:${it["decision"]!!.jsonPrimitive.content}" })
    }

    @Test
    fun answersAreSentInTheirOwnShapes() = runSuspend {
        val t = FakeTransport(ok(signed))
        val values = linkedMapOf(
            "a" to SlipValue.Text("Peanuts"), "n" to SlipValue.Number(12.0), "h" to SlipValue.Number(3.5),
            "c" to SlipValue.Texts(listOf("Inhaler", "Glasses")),
        )
        forms(t).signSlip("tok", "f1", SlipSignature(signature.decisions, "Guardian Name", "abc123", values))
        val json = Json.parseToJsonElement(t.sent.single().body!!).jsonObject
        assertEquals(setOf("answers", "decisions", "signature", "consent", "formChecksum"), json.keys)
        assertEquals("""{"a":"Peanuts","n":12,"h":3.5,"c":["Inhaler","Glasses"]}""", json["answers"].toString(), "a whole number without a fraction")
    }

    @Test
    fun aSlipReadsTheGuardiansEarlierAnswersAndAFormDoesNot() = runSuspend {
        val withEarlier = slipDetail.replace(
            "\"myResponse\":null",
            "\"myResponse\":{\"answers\":{\"t\":\"0100\",\"n\":7,\"m\":[\"A\",\"B\"],\"bad\":{\"x\":1},\"mixed\":[\"A\",2],\"nil\":null},\"submittedAt\":\"2026-12-02T09:00:00Z\"}",
        )
        assertTrue(withEarlier != slipDetail, "the sample has a null myResponse to replace")
        val d = (forms(FakeTransport(ok(withEarlier))).form("tok", "f1") as ApiResult.Ok).value
        assertEquals(
            mapOf("t" to SlipValue.Text("0100"), "n" to SlipValue.Number(7.0), "m" to SlipValue.Texts(listOf("A", "B"))),
            d.earlier.values, "a value of another shape is skipped",
        )
        assertFalse("0100" in d.toString())
        val form = (forms(FakeTransport(ok(formDetail))).form("tok", "f2") as ApiResult.Ok).value
        assertTrue(form.earlier.values.isEmpty(), "a plain form's answers are not read")
    }

    @Test
    fun aRefusalKeepsTheSchoolsLineOutOfPrintAndEquality() = runSuspend {
        val t = FakeTransport(status(422, """{"error":"Required: Emergency phone"}"""))
        val r = forms(t).signSlip("tok", "f1", signature) as ApiResult.Failed
        val e = r.error as ApiError.Invalid
        assertEquals("Required: Emergency phone", e.message)
        assertEquals(ApiError.Invalid(null), e)
        assertFalse("Emergency" in e.toString())
    }

    @Test
    fun theTypedNameNeverPrints() {
        assertFalse("Guardian Name" in signature.toString())
    }

    @Test
    fun aBrokenAnswerIsUnexpectedNotACrash() = runSuspend {
        val brokenLists = listOf(
            list.replace(",\"fieldCount\":0", ""),
            list.replace("\"permissionSlip\":true", "\"permissionSlip\":\"yes\""),
            list.replace("\"items\":", "\"forms\":"),
        )
        brokenLists.forEach { assertEquals(ApiResult.Failed(ApiError.Unexpected), forms(FakeTransport(ok(it))).forms("t"), it) }
        val brokenDetails = listOf(
            slipDetail.replace("\"consentText\":\"I give permission.\",", ""),
            slipDetail.replace("\"formChecksum\":\"abc123\",", ""),
            slipDetail.replace("\"decision\":\"GRANTED\"", "\"decision\":\"MAYBE\""),
            slipDetail.replace("\"canRespond\":true,", ""),
            // A slip view on a form that is not a slip is not what the contract describes.
            slipDetail.replace("\"permissionSlip\":true", "\"permissionSlip\":false"),
            formDetail.replace("\"required\":true,", ""),
        )
        brokenDetails.forEach { assertEquals(ApiResult.Failed(ApiError.Unexpected), forms(FakeTransport(ok(it))).form("t", "f1"), it) }
        assertEquals(
            ApiResult.Failed(ApiError.Unexpected),
            forms(FakeTransport(ok(signed.replace(",\"signedAt\":\"2026-12-13T10:00:00Z\"", "")))).signSlip("t", "f1", signature),
        )
    }

    // ---- errors --------------------------------------------------------------------------------

    @Test
    fun refusalsKeepTheirMeaning() = runSuspend {
        assertEquals(ApiResult.Failed(ApiError.SignInAgain), forms(FakeTransport(status(401))).forms("t"))
        assertEquals(
            ApiResult.Failed(ApiError.Forbidden("forbidden")),
            forms(FakeTransport(status(403, """{"error":"x","code":"forbidden"}"""))).forms("t"),
        )
        // A draft, a form not addressed to the guardian, or another school's, is missing.
        assertEquals(ApiResult.Failed(ApiError.NotFound), forms(FakeTransport(status(404))).form("t", "f9"))
        assertEquals(
            ApiResult.Failed(ApiError.StepUpRequired),
            forms(FakeTransport(status(403, """{"error":"x","code":"step_up_required"}"""))).signSlip("t", "f1", signature),
        )
        assertEquals(ApiResult.Failed(ApiError.NotFound), forms(FakeTransport(status(404))).signSlip("t", "f1", signature))
        assertEquals(
            ApiResult.Failed(ApiError.Conflict("changed")),
            forms(FakeTransport(status(409, """{"error":"x","code":"changed"}"""))).signSlip("t", "f1", signature),
        )
        assertTrue((forms(FakeTransport(status(422))).signSlip("t", "f1", signature) as ApiResult.Failed).error is ApiError.Invalid)
        assertTrue(
            (forms(FakeTransport(status(429, headers = mapOf("Retry-After" to "60")))).signSlip("t", "f1", signature) as ApiResult.Failed)
                .error is ApiError.TooManyRequests,
        )
    }

    @Test
    fun aSignatureIsNotRetried() = runSuspend {
        val t = FakeTransport(status(503), ok(signed))
        assertTrue(forms(t).signSlip("t", "f1", signature) is ApiResult.Failed)
        assertEquals(1, t.sent.size)
    }

    // ---- permission gating ---------------------------------------------------------------------

    private fun answer(write: Boolean, vararg features: String) = CapabilityAnswer.parse(
        """{"contract":{"version":1,"steps":["1.1","1.2"]},"minAppVersion":{"android":"0.1.0","ios":"0.1.0"},"role":"GUARDIAN",
            "features":{${features.joinToString(",") { "\"$it\":{\"read\":true,\"write\":$write}" }}},
            "stepUp":{"proofs":["code"],"windowSeconds":300},"uploads":{"maxBytes":1,"maxFiles":1,"types":[]},
            "school":{"name":"S","timeZone":"America/Vancouver","locale":"en"}}"""
    )

    private fun source(t: FakeTransport, answer: CapabilityAnswer) =
        PlatformSource(api(t), { "tok" }, { CalendarDate(2026, 12, 7) }, capabilityFetcher = { ApiResult.Ok(answer) })

    @Test
    fun theSourcesStepUpReportsARecoveryCode() = runSuspend {
        var used = 0
        val t = FakeTransport(ok("""{"ok":true,"method":"recovery","until":"2026-12-07T10:00:00Z"}"""))
        val source = PlatformSource(api(t), { "tok" }, { CalendarDate(2026, 12, 7) }, security = AccountSecurityApi(api(t)) { used++ })
        source.confirmStepUp("abcd-efgh")
        assertEquals(1, used)
    }

    @Test
    fun noFormCallWithoutTheFeature() = runSuspend {
        val t = FakeTransport()
        val s = source(t, answer(true, "family", "events"))
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.forms())
        s.capabilities()
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.forms())
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.form("f1"))
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.signSlip("f1", signature))
        assertTrue(t.sent.isEmpty())
        assertFalse(Module.FORMS in answer(true, "events").features)
    }

    @Test
    fun readingWithoutWriteNeverSigns() = runSuspend {
        val t = FakeTransport(ok(list), ok(slipDetail))
        val s = source(t, answer(false, "forms"))
        s.capabilities()
        assertEquals(2, (s.forms() as ApiResult.Ok).value.size)
        assertEquals("f1", (s.form("f1") as ApiResult.Ok).value.id)
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.signSlip("f1", signature))
        assertEquals(2, t.sent.size)
        assertTrue(Module.FORMS in answer(false, "forms").features)
    }

    @Test
    fun writeOpensSigningAndTheCodeGoesOnlyToStepUp() = runSuspend {
        val t = FakeTransport(ok(signed), ok("""{"ok":true,"method":"totp","until":"2026-12-13T10:05:00Z"}"""))
        val s = source(t, answer(true, "forms"))
        s.capabilities()
        assertEquals(2, (s.signSlip("f1", signature) as ApiResult.Ok).value.signed)
        assertTrue(s.confirmStepUp("123456") is StepUpAnswer.Confirmed)
        assertTrue(t.sent[0].url.endsWith("/api/v1/mobile/forms/f1/slip"))
        assertTrue(t.sent[1].url.endsWith("/api/v1/mobile/step-up"))
    }
}
