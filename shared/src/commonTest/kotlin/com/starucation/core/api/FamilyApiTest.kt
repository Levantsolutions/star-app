package com.starucation.core.api

import com.starucation.core.FakeTransport
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.data.ChildSummary
import com.starucation.core.data.FeeStatus
import com.starucation.core.data.PlatformSource
import com.starucation.core.host.ApiHost
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Money
import com.starucation.core.ok
import com.starucation.core.runSuspend
import com.starucation.core.status
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FamilyApiTest {
    private fun api(t: FakeTransport) = MobileApi(t, ApiHost.production, "0.1.0", delay = {})
    private fun family(t: FakeTransport) = FamilyApi(api(t))

    private val card = """{"id":"c1","name":"Child One","status":"ACTIVE","relation":"PARENT",
        "enrollments":[{"className":"Year 4 Maple","subject":{"id":"s","name":"Science","colorHex":"#000"}},
                       {"className":"Year 4 Maple"},{"className":"Choir"}],
        "progressPct":140,"attendancePct":null,
        "attendance30":{"present":18,"absent":1,"late":1,"excused":0,"total":20,"pct":92.6},
        "riskLevel":"LOW","latestDecision":null,"feesDueCents":0,"feesDueCount":0,"overdueCount":0,"unknown":true}"""

    private val detail = """{"child":{"id":"c1","name":"Child One","status":"ACTIVE","relation":"PARENT"},
        "enrollments":[
          {"className":"Year 4 Maple","subject":{"id":"s","name":"Science","colorHex":"#000"},
           "teachers":[{"name":"Assistant","isLead":false},{"name":"Lead","isLead":true}],"progressPct":71.4,"attendancePct":null},
          {"subject":{"id":"x","name":"No class"}}],
        "progress":[],"gradedWork":[],"attendance":{"rows":[],"counts":null,"calendar":[]},"decisions":[],
        "credentials":[{"id":"cr1","type":"BADGE","title":"Reading","verificationId":"v","issuedAt":"2026-11-01T09:00:00Z","revokedAt":null,"issuedBy":"S"},
                       {"id":"cr2","type":"BADGE","title":"Old","verificationId":"w","issuedAt":"2026-01-01T09:00:00Z","revokedAt":"2026-02-01T09:00:00Z","issuedBy":"S"}],
        "fees":[{"id":"f1","invoiceNumber":"1","description":"Term 2","amountCents":370000,"currency":"CAD","status":"OVERDUE",
                 "paidMinor":0,"adjustedMinor":0,"openMinor":370000,"netPaidMinor":0,"dueDate":"2026-12-01T05:00:00.000Z",
                 "paidAt":null,"createdAt":"2026-11-01T00:00:00Z","studentId":"c1","studentName":"Child One","daysOverdue":6,"canPay":false},
                {"id":"f2","invoiceNumber":"2","description":"Trip","amountCents":1000,"currency":"CAD","status":"DISPUTED",
                 "paidMinor":0,"adjustedMinor":0,"openMinor":1000,"netPaidMinor":0,"dueDate":"2026-12-20T05:00:00.000Z",
                 "paidAt":null,"createdAt":"2026-11-01T00:00:00Z","studentId":"c1","studentName":"Child One","daysOverdue":0,"canPay":false}],
        "portfolio":[]}"""

    private fun announcement(id: String, pinned: Boolean, author: String = "null") =
        """{"id":"$id","title":"T $id","body":"B","audience":"SCHOOL","className":null,"pinned":$pinned,
            "publishedAt":"2026-12-0${id.last()}T08:00:00Z","expiresAt":null,"author":$author}"""

    // ---- parsing -------------------------------------------------------------------------------

    @Test
    fun overviewReadsEachChildCard() = runSuspend {
        val t = FakeTransport(ok("""{"children":[$card],"other":{}}"""))
        val child = (family(t).children("tok") as ApiResult.Ok).value.single()
        assertEquals("c1", child.id)
        assertEquals("Year 4 Maple", child.className)
        assertEquals(ChildSummary(attendancePct = 93, progressPct = 100, classNames = listOf("Year 4 Maple", "Choir")), child.summary)
        val req = t.sent.single()
        assertEquals("https://app.starucation.com/api/v1/mobile/family/overview", req.url)
        assertEquals("Bearer tok", req.headers["Authorization"])
    }

    @Test
    fun aChildWithNoAttendanceYetHasNoPercentage() = runSuspend {
        val noAttendance = card.replace("\"pct\":92.6", "\"pct\":null")
        val child = (family(FakeTransport(ok("""{"children":[$noAttendance]}"""))).children("t") as ApiResult.Ok).value.single()
        assertNull(child.summary?.attendancePct)
    }

    @Test
    fun childPageReadsOnlyTheListedParts() = runSuspend {
        val t = FakeTransport(ok(detail))
        val page = (family(t).child("tok", "c1") as ApiResult.Ok).value
        assertEquals("https://app.starucation.com/api/v1/mobile/family/children/c1", t.sent.single().url)
        assertEquals("Child One", page.name)
        val e = page.enrollments.single()
        assertEquals("Science", e.subject)
        assertEquals(listOf("Lead", "Assistant"), e.teachers, "the lead teacher first")
        assertEquals(71, e.progressPct)
        assertNull(e.attendancePct)
        assertEquals(listOf(false, true), page.credentials.map { it.revoked })
        assertEquals(Money(370000, "CAD"), page.fees[0].open)
        assertEquals(FeeStatus.OVERDUE, page.fees[0].status)
        assertEquals("2026-12-01T05:00:00.000Z", page.fees[0].dueAt)
        assertEquals(FeeStatus.OTHER, page.fees[1].status, "a status the app does not know is shown as other, not dropped")
    }

    @Test
    fun aBrokenAnswerIsUnexpectedNotACrash() = runSuspend {
        val textPercent = card.replace("\"pct\":92.6", "\"pct\":\"92\"")
        assertEquals(ApiResult.Failed(ApiError.Unexpected), family(FakeTransport(ok("""{"children":[$textPercent]}"""))).children("t"))
        assertEquals(ApiResult.Failed(ApiError.Unexpected), family(FakeTransport(ok("""{"child":{}}"""))).child("t", "c1"))
    }

    @Test
    fun announcementsPinnedFirstAuthorByNameOnly() = runSuspend {
        val t = FakeTransport(ok("""{"items":[${announcement("a3", false)},${announcement("a2", true, """{"id":"u9","name":"Head","role":"ADMIN"}""")},${announcement("a1", false)}]}"""))
        val list = (family(t).announcements("tok") as ApiResult.Ok).value
        assertEquals(listOf("a2", "a3", "a1"), list.map { it.id })
        assertEquals("Head", list[0].author)
        assertNull(list[1].author)
        assertEquals("https://app.starucation.com/api/v1/mobile/announcements?limit=200", t.sent.single().url)
    }

    // ---- errors --------------------------------------------------------------------------------

    @Test
    fun refusalsKeepTheirMeaning() = runSuspend {
        assertEquals(ApiResult.Failed(ApiError.SignInAgain), family(FakeTransport(status(401))).children("t"))
        assertEquals(
            ApiResult.Failed(ApiError.Forbidden("forbidden")),
            family(FakeTransport(status(403, """{"error":"x","code":"forbidden"}"""))).children("t"),
        )
        // Another school's child, or a child no longer linked, reads exactly like one that does not exist.
        assertEquals(ApiResult.Failed(ApiError.NotFound), family(FakeTransport(status(404))).child("t", "c9"))
    }

    @Test
    fun anIdOutsideThePatternIsNeverSent() = runSuspend {
        val t = FakeTransport()
        listOf("", "../me", "a/b", "c1?x=1", "x".repeat(65), "é").forEach {
            assertEquals(ApiResult.Failed(ApiError.NotFound), family(t).child("t", it))
        }
        assertTrue(t.sent.isEmpty())
    }

    @Test
    fun theLimitStaysWithinTheContract() = runSuspend {
        assertIs<IllegalArgumentException>(runCatching { family(FakeTransport()).announcements("t", 0) }.exceptionOrNull())
        assertIs<IllegalArgumentException>(runCatching { family(FakeTransport()).announcements("t", 201) }.exceptionOrNull())
    }

    // ---- permission gating ---------------------------------------------------------------------

    private fun answer(vararg features: String) = CapabilityAnswer.parse(
        """{"contract":{"version":1,"steps":["1.1","1.2"]},"minAppVersion":{"android":"0.1.0","ios":"0.1.0"},"role":"GUARDIAN",
            "features":{${features.joinToString(",") { "\"$it\":{\"read\":true,\"write\":false}" }}},
            "stepUp":{"proofs":["code"],"windowSeconds":300},"uploads":{"maxBytes":1,"maxFiles":1,"types":[]},
            "school":{"name":"S","timeZone":"America/Vancouver","locale":"en"}}"""
    )

    private fun source(t: FakeTransport, answer: CapabilityAnswer) =
        PlatformSource(api(t), { "tok" }, { CalendarDate(2026, 12, 7) }, capabilityFetcher = { ApiResult.Ok(answer) })

    @Test
    fun noFamilyCallWithoutTheFeature() = runSuspend {
        val t = FakeTransport()
        val s = source(t, answer("notifications"))
        // Before the capability answer is read, nothing is open either.
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.children())
        s.capabilities()
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.children())
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.childPage("c1"))
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.announcements())
        assertTrue(t.sent.isEmpty())
    }

    @Test
    fun eachFeatureOpensOnlyItsOwnRoutes() = runSuspend {
        val t = FakeTransport(ok("""{"children":[$card]}"""))
        val s = source(t, answer("family"))
        s.capabilities()
        assertIs<ApiResult.Ok<*>>(s.children())
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s.announcements())
        assertEquals(1, t.sent.size)

        val t2 = FakeTransport(ok("""{"items":[]}"""))
        val s2 = source(t2, answer("announcements"))
        s2.capabilities()
        assertEquals(ApiResult.Ok(emptyList()), s2.announcements())
        assertEquals(ApiResult.Failed(ApiError.NotOpenToApp), s2.childPage("c1"))
        assertFalse(t2.sent.any { "family" in it.url })
    }
}
