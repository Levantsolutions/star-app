package com.starucation.core.privacy

import com.starucation.core.data.ChildPage
import com.starucation.core.model.Me
import com.starucation.core.model.NotificationItem
import com.starucation.core.model.Role
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** SEC-8: names and user text never print. */
class RedactionTest {
    @Test
    fun aChildsPageNeverPrintsTheName() {
        val page = ChildPage("c1", "Ava Hughes", emptyList(), emptyList(), emptyList())
        assertFalse("Ava" in page.toString())
        assertTrue("c1" in page.toString())
    }

    @Test
    fun thePersonNeverPrintsTheirNameOrSchool() {
        val me = Me("u1", "Sam Guardian", Role.GUARDIAN, "River School", null)
        assertFalse("Sam" in me.toString())
        assertFalse("River" in me.toString())
    }

    @Test
    fun aNotificationNeverPrintsItsBody() {
        val n = NotificationItem("n1", "message", "Ava was absent today", "/x", null, "2026-12-01T00:00:00Z")
        assertFalse("Ava" in n.toString())
    }

    @Test
    fun aChildAndAnAnnouncementNeverPrintNamesOrText() {
        assertFalse("Ava" in com.starucation.core.data.Child("c1", "Ava Hughes", "4A").toString())
        val a = com.starucation.core.data.Announcement("a1", "Trip", "Ava's class goes out", null, false, null, "Ms Teacher")
        assertFalse("Ava" in a.toString())
        assertFalse("Teacher" in a.toString())
    }
}
