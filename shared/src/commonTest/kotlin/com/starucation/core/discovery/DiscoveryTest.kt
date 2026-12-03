package com.starucation.core.discovery

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DiscoveryTest {
    @Test
    fun normalisesTypedAddresses() {
        assertEquals("https://school.example.org", SchoolAddress.parse(" School.Example.org/login ")?.origin)
        assertEquals("https://school.example.org", SchoolAddress.parse("https://school.example.org/")?.origin)
        assertEquals("https://school.example.org:8443", SchoolAddress.parse("school.example.org:8443")?.origin)
        assertEquals("https://school.example.org", SchoolAddress.parse("school.example.org:443")?.origin)
    }

    @Test
    fun rejectsUnsafeAddresses() {
        listOf(
            "http://school.example.org", "ftp://school.example.org", "https://user:pw@school.example.org",
            "https://evil.example@school.example.org", "localhost", "https://192.168.1.10", "school",
            "https://-bad.example.org", "javascript:alert(1)", "https://school.example.org:99999", "",
            "https://exa mple.org", "https://\u212Aids.example.org", "school.example.org:+443", "school.example.org:0443",
        ).forEach { assertNull(SchoolAddress.parse(it), it) }
    }

    @Test
    fun localHostsOnlyWhenAllowed() {
        assertNull(SchoolAddress.parse("https://dev.localhost"))
        assertEquals("https://dev.localhost:3000", SchoolAddress.parse("https://dev.localhost:3000", allowLocalHosts = true)?.origin)
    }

    @Test
    fun signInIdDomain() {
        assertEquals("river.example.org", signInIdDomain("parent@River.example.org"))
        assertNull(signInIdDomain("p12345"))
        assertNull(signInIdDomain("x@"))
    }

    @Test
    fun invitationLinkOnlyFromStarucationHost() {
        assertEquals(
            "https://river.example.org",
            schoolFromInvitationLink("https://starucation.com/app/join?school=https%3A%2F%2Friver.example.org&x=1")?.origin,
        )
        assertNull(schoolFromInvitationLink("https://starucation.com.evil.org/app/join?school=https%3A%2F%2Fa.example.org"))
        assertNull(schoolFromInvitationLink("https://starucation.com/app/join?school=http%3A%2F%2Fa.example.org"))
    }
}
