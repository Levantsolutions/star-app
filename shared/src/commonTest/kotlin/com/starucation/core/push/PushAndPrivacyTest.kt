package com.starucation.core.push

import com.starucation.core.privacy.Redactor
import com.starucation.core.session.stableHash
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals

class PushAndPrivacyTest {
    @Test
    fun onlyTheContentFreeKindsAreAccepted() {
        assertEquals(PushMessage.NewNotifications, parsePush(mapOf("kind" to "notifications", "v" to "1")))
        assertEquals(PushMessage.ConfigChanged, parsePush(mapOf("kind" to "config", "v" to "1")))
        assertEquals(PushMessage.Ignored, parsePush(mapOf("kind" to "notifications", "v" to "2")))
        assertEquals(PushMessage.Ignored, parsePush(mapOf("kind" to "notifications", "v" to "1", "name" to "x")))
    }

    @Test
    fun anythingElseIsIgnored() {
        // TEST-8: an empty message, a missing or wrong version, an unknown kind, a known kind in other letters.
        for (data in listOf(
            emptyMap(),
            mapOf("kind" to "notifications"),
            mapOf("v" to "1"),
            mapOf("kind" to "chat", "v" to "1"),
            mapOf("kind" to "Notifications", "v" to "1"),
            mapOf("kind" to "", "v" to "1"),
            mapOf("kind" to "config", "v" to " 1"),
        )) {
            assertEquals(PushMessage.Ignored, parsePush(data), data.toString())
        }
    }

    @Test
    fun aPushNeverCarriesContent() {
        // Any field beyond kind and v (a title, a body, a child) means it is not ours, even with a known kind.
        for (extra in listOf("title", "body", "child", "studentId", "message")) {
            assertEquals(PushMessage.Ignored, parsePush(mapOf("kind" to "notifications", "v" to "1", extra to "x")), extra)
        }
    }

    @Test
    fun redactorRemovesPersonalData() {
        val out = Redactor.scrub("""GET https://s.example.org/api?child=42 failed for jo@example.org "Hello Sam" Bearer abc.def id=AbCdEfGhIjKlMnOpQrStUvWxYz 1234567""")
        listOf("child=42", "jo@example.org", "Hello Sam", "abc.def", "AbCdEfGhIjKlMnOpQrStUvWxYz", "1234567").forEach {
            assertFalse(it in out, "leaked $it: $out")
        }
    }

    @Test
    fun storageKeysAreOpaqueAndStable() {
        assertEquals(stableHash("a"), stableHash("a"))
        assertNotEquals(stableHash("a"), stableHash("b"))
        assertEquals(16, stableHash("x").length)
    }
}
