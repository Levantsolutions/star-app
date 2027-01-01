package com.starucation.core.state

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** I9c1 (D-351): the language rules both apps share; each of Android's DemoLanguageTest cases, by tag. */
class LanguagePickTest {
    @Test
    fun theSchoolsLanguageUnlessOneWasChosen() {
        assertEquals("ar", demoLanguageTag(keptTag = null, showingTag = "en", schoolTag = "ar"))
        assertEquals("fr", demoLanguageTag(keptTag = null, showingTag = "en", schoolTag = "fr"))
        assertEquals("de", demoLanguageTag(keptTag = null, showingTag = "ar", schoolTag = "de"))
        // Already shown, chosen under More > Language, or a language the app does not have: nothing changes.
        assertNull(demoLanguageTag(keptTag = null, showingTag = "ar", schoolTag = "ar"))
        assertNull(demoLanguageTag(keptTag = "en", showingTag = "en", schoolTag = "ar"))
        assertNull(demoLanguageTag(keptTag = "de", showingTag = "de", schoolTag = "fr"))
        assertNull(demoLanguageTag(keptTag = null, showingTag = "en", schoolTag = "es"))
        assertNull(demoLanguageTag(keptTag = null, showingTag = "en", schoolTag = null))
        assertNull(demoLanguageTag(keptTag = null, showingTag = "en", schoolTag = "AR"))  // a tag, never read loosely
    }

    @Test
    fun sameAsPhoneInADemoFollowsThePhoneOnlyWhenNothingWasChosen() {
        // MainActivity.kt:317: `if (c == null && chosen == null) demoFollowsPhone = true else setLanguage(c)`
        assertEquals(LanguagePickOutcome.FOLLOW_PHONE_IN_DEMO, languagePick(pickTag = null, keptTag = null, inDemo = true))
        assertEquals(LanguagePickOutcome.KEEP, languagePick(pickTag = null, keptTag = "fr", inDemo = true))
        for (tag in APP_LANGUAGE_TAGS) {
            assertEquals(LanguagePickOutcome.KEEP, languagePick(pickTag = tag, keptTag = null, inDemo = true))
            assertEquals(LanguagePickOutcome.KEEP, languagePick(pickTag = tag, keptTag = "ar", inDemo = true))
        }
        // MainActivity.kt:304: outside a demo every pick is kept (setLanguage), "Same as phone" removing the kept one.
        assertEquals(LanguagePickOutcome.KEEP, languagePick(pickTag = null, keptTag = null, inDemo = false))
        assertEquals(LanguagePickOutcome.KEEP, languagePick(pickTag = "de", keptTag = null, inDemo = false))
    }

    @Test
    fun theRowsAreSameAsPhoneThenTheFourLanguagesEachInItself() {
        val rows = languageRows(usedTag = null)
        assertEquals(listOf(null, "en", "ar", "fr", "de"), rows.map { it.languageTag })
        assertEquals(listOf("language_system", "language_en", "language_ar", "language_fr", "language_de"), rows.map { it.wordKey })
        assertEquals(listOf(true, false, false, false, false), rows.map { it.isChosen })
        for (tag in APP_LANGUAGE_TAGS) {
            val marked = languageRows(usedTag = tag).filter { it.isChosen }
            assertEquals(listOf(tag), marked.map { it.languageTag })
        }
    }

    @Test
    fun theSummaryNamesTheLanguageInUseOrSameAsPhone() {
        assertEquals("language_system", languageSummaryKey(null))
        assertEquals("language_ar", languageSummaryKey("ar"))
        assertEquals("language_de", languageSummaryKey("de"))
        assertEquals("language_system", languageSummaryKey("es"))
    }

    @Test
    fun aKeptTagIsOneOfTheFourOrSameAsPhone() {
        for (tag in APP_LANGUAGE_TAGS) assertEquals(tag, keptLanguage(tag))
        for (other in listOf(null, "", "system", "es", "EN", "en-GB", " en")) assertNull(keptLanguage(other))
    }
}
