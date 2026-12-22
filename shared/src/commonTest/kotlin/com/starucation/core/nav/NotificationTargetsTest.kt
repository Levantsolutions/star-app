package com.starucation.core.nav

import com.starucation.core.FakeTransport
import com.starucation.core.api.ApiResult
import com.starucation.core.api.MobileApi
import com.starucation.core.capability.Access
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.capability.CapabilityEngine
import com.starucation.core.capability.Module
import com.starucation.core.host.ApiHost
import com.starucation.core.model.NotificationItem
import com.starucation.core.model.NotificationRoute
import com.starucation.core.model.Role
import com.starucation.core.ok
import com.starucation.core.runSuspend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NotificationTargetsTest {
    private val all = CapabilityEngine(CapabilityAnswer(Module.entries.associateWith { Access(read = true, write = true) }, "1.2"))

    private fun note(route: NotificationRoute?, link: String? = "/portal/fees") =
        NotificationItem("n1", "fee.due", "Child One: fee due", link, null, "2026-12-03T10:00:00Z", route)

    /** Through the real client, as the platform's answer arrives. */
    private fun parse(json: String): NotificationItem {
        val api = MobileApi(FakeTransport(ok("""{"items":[$json],"unread":0,"next":null}""")), ApiHost.production, "0.1.0", delay = {})
        var item: NotificationItem? = null
        runSuspend { item = (api.notifications("tok") as ApiResult.Ok).value.items.single() }
        return checkNotNull(item)
    }

    @Test
    fun parsesTheRouteBesideTheLink() {
        val item = parse("""{"id":"n1","type":"form.sent","body":"B","link":"/portal/forms","readAt":null,"createdAt":"c","route":{"screen":"form","id":"f_1-2"}}""")
        assertEquals(NotificationRoute("form", "f_1-2"), item.route)
        assertEquals("/portal/forms", item.link)
    }

    @Test
    fun aMissingNullOrMisshapenRouteReadsAsNullAndNeverFailsTheItem() {
        val base = """"id":"n1","type":"t","body":"B","link":null,"readAt":null,"createdAt":"c""""
        assertNull(parse("{$base}").route)
        assertNull(parse("""{$base,"route":null}""").route)
        assertNull(parse("""{$base,"route":"fees"}""").route)
        assertNull(parse("""{$base,"route":{}}""").route)
        assertNull(parse("""{$base,"route":{"screen":7}}""").route)
        assertNull(parse("""{$base,"route":{"screen":"Fees"}}""").route)
        assertNull(parse("""{$base,"route":{"screen":"https://x.example"}}""").route)
    }

    @Test
    fun anIdOutsideTheContractPatternIsDroppedAndTheScreenKept() {
        val base = """"id":"n1","type":"t","body":"B","link":null,"readAt":null,"createdAt":"c""""
        assertEquals(NotificationRoute("event", null), parse("""{$base,"route":{"screen":"event","id":"../x"}}""").route)
        assertEquals(NotificationRoute("event", null), parse("""{$base,"route":{"screen":"event","id":"${"a".repeat(65)}"}}""").route)
        assertEquals(NotificationRoute("event", null), parse("""{$base,"route":{"screen":"event","id":5}}""").route)
    }

    @Test
    fun eachPlatformScreenOpensItsAppScreen() {
        val g = Role.GUARDIAN
        assertEquals(NotificationTarget.Screen(Module.FEES, null), NotificationTargets.target(note(NotificationRoute("fees", null)), g, all, true))
        assertEquals(NotificationTarget.Screen(Module.MESSAGES, null), NotificationTargets.target(note(NotificationRoute("inbox", null)), g, all, true))
        assertEquals(NotificationTarget.Screen(Module.FORMS, "f1"), NotificationTargets.target(note(NotificationRoute("form", "f1")), g, all, true))
        assertEquals(NotificationTarget.Screen(Module.EVENTS, "e1"), NotificationTargets.target(note(NotificationRoute("event", "e1")), g, all, true))
        // The announcements screen has no single view: the id is not passed on.
        assertEquals(NotificationTarget.Screen(Module.ANNOUNCEMENTS, null), NotificationTargets.target(note(NotificationRoute("announcement", "a1")), g, all, true))
        assertEquals(NotificationTarget.Screen(Module.EXPENSES, null), NotificationTargets.target(note(NotificationRoute("expenses", null)), Role.STAFF, all, true))
        assertEquals(setOf("fees", "inbox", "form", "event", "announcement", "expenses"), NotificationTargets.knownScreens)
    }

    @Test
    fun anUnknownScreenOrNoRouteOffersTheWeb() {
        assertEquals(NotificationTarget.Web("/portal/fees"), NotificationTargets.target(note(NotificationRoute("timetable", null)), Role.GUARDIAN, all, true))
        assertEquals(NotificationTarget.Web("/portal/fees"), NotificationTargets.target(note(null), Role.GUARDIAN, all, true))
        assertEquals(NotificationTarget.None, NotificationTargets.target(note(null, link = null), Role.GUARDIAN, all, true))
    }

    @Test
    fun aScreenThePersonCannotOpenFallsBackToTheWeb() {
        // Forms and events are a guardian's screens in the app.
        assertEquals(NotificationTarget.Web("/portal/fees"), NotificationTargets.target(note(NotificationRoute("form", "f1")), Role.TEACHER, all, true))
        assertEquals(NotificationTarget.Web("/portal/fees"), NotificationTargets.target(note(NotificationRoute("event", "e1")), Role.STAFF, all, true))
        // A pupil never sees fees.
        assertEquals(NotificationTarget.Web("/portal/fees"), NotificationTargets.target(note(NotificationRoute("fees", null)), Role.STUDENT, all, true))
        // A feature the answer lacks, or a kill switch, hides the screen.
        val noFees = CapabilityEngine(CapabilityAnswer(mapOf(Module.MESSAGES to Access(true, true)), "1.2"))
        assertEquals(NotificationTarget.Web("/portal/fees"), NotificationTargets.target(note(NotificationRoute("fees", null)), Role.GUARDIAN, noFees, true))
        val paused = CapabilityEngine(CapabilityAnswer(Module.entries.associateWith { Access(true, true) }, "1.2"), killSwitches = com.starucation.core.capability.KillSwitches.of(Module.FEES))
        assertEquals(NotificationTarget.Web("/portal/fees"), NotificationTargets.target(note(NotificationRoute("fees", null)), Role.GUARDIAN, paused, true))
    }

    @Test
    fun withoutTheWebNothingOpens() {
        assertEquals(NotificationTarget.None, NotificationTargets.target(note(null), Role.GUARDIAN, all, webAvailable = false))
        // A screen the person cannot open, with no web to fall back on.
        assertEquals(NotificationTarget.None, NotificationTargets.target(note(NotificationRoute("form", "f1")), Role.TEACHER, all, webAvailable = false))
    }

    @Test
    fun onlyAPathOnTheSchoolsOwnAddressOpens() {
        assertTrue(NotificationTargets.isWebPath("/"))
        assertTrue(NotificationTargets.isWebPath("/portal/forms?tab=open#x"))
        // These stay in the path: the origin is fixed, so the host cannot change.
        assertTrue(NotificationTargets.isWebPath("/@evil.example"))
        assertTrue(NotificationTargets.isWebPath("/%2F%2Fevil.example"))
        assertTrue(NotificationTargets.isWebPath("/" + "a".repeat(511)), "512 characters is the limit")
        for (bad in listOf(
            "", "portal", "//evil.example/x", "/\\evil.example", "/a\\b", "https://evil.example/x", "javascript:alert(1)",
            "/a b", "/a\tb", "/a\nb", "/a\u0000b", "/a\u2028b", "/a\u00a0b", "/a\u0085b", "/" + "a".repeat(512),
        )) assertFalse(NotificationTargets.isWebPath(bad), bad)
        assertEquals(NotificationTarget.None, NotificationTargets.target(note(null, link = "https://evil.example/"), Role.GUARDIAN, all, true))
        assertEquals(NotificationTarget.None, NotificationTargets.target(note(null, link = "//evil.example/"), Role.GUARDIAN, all, true))
    }
}
