package com.starucation.app

import com.starucation.app.ui.AppLanguage
import com.starucation.app.ui.components.StarIcons
import com.starucation.app.ui.isolate
import com.starucation.app.ui.leftToRight
import com.starucation.app.ui.standalone
import com.starucation.core.format.TextDir
import com.starucation.core.format.firstStrongDirection
import com.starucation.app.ui.screens.greetingName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** The four languages, isolation of names inside sentences, and icons that turn round in Arabic. */
class LanguageTest {
    @Test
    fun theFourLanguagesAndTheFallback() {
        assertEquals(listOf("en", "ar", "fr", "de"), AppLanguage.entries.map { it.tag })
        assertEquals(AppLanguage.FR, AppLanguage.of(Locale.CANADA_FRENCH))
        assertEquals(AppLanguage.DE, AppLanguage.of(Locale.forLanguageTag("de-AT")))
        assertEquals(AppLanguage.AR, AppLanguage.of(Locale.forLanguageTag("ar-QA-u-nu-latn")))
        // A phone in a language the app does not have shows English.
        assertEquals(AppLanguage.EN, AppLanguage.of(Locale.forLanguageTag("es")))
        assertEquals(null, AppLanguage.fromTag(null))
        assertEquals(null, AppLanguage.fromTag("es"))
    }

    @Test
    fun textStandingAloneKeepsItsOwnDirection() {
        // A11Y-4: no isolate around it, so its first strong letter sets the line's direction, and nothing that could
        // reorder it survives.
        val title = standalone("\u2068Trip to the museum!\u2069")
        assertEquals("Trip to the museum!", title)
        assertEquals(TextDir.LTR, firstStrongDirection(title, TextDir.RTL))
        assertEquals("abc", standalone("a\u202Eb\u202Cc"))
        assertEquals(TextDir.RTL, firstStrongDirection(standalone("رحلة إلى المتحف"), TextDir.LTR))
    }

    @Test
    fun theGreetingIsolatesTheName() {
        assertEquals("أ. هالة", greetingName("أ. هالة المنصور"))
        assertEquals("Ms Helen", greetingName("Ms Helen Ashford"))
        assertEquals("Mme Claire", greetingName("Mme Claire Delorme"))
        assertEquals("Chloe", greetingName("Chloe Hughes"))
        assertEquals("", greetingName(null))
        // First strong isolate ... pop directional isolate: the name keeps its own direction in either language.
        val english = String.format(Locale.ENGLISH, "Good morning, %1\$s", isolate(greetingName("أ. هالة المنصور")))
        assertEquals("Good morning, \u2068أ. هالة\u2069", english)
        val arabic = String.format(Locale.forLanguageTag("ar"), "صباح الخير، %1\$s", isolate(greetingName("Ms Helen Ashford")))
        assertEquals("صباح الخير، \u2068Ms Helen\u2069", arabic)
        assertEquals("\u2066CAD 12.99\u2069", leftToRight("CAD 12.99"))
    }

    @Test
    fun directionalIconsTurnRoundInArabic() {
        assertTrue(StarIcons.back.autoMirror)
        assertTrue(StarIcons.forward.autoMirror)
    }
}

/** Every area has its own icon, so two entries on one screen never look alike. */
class ModuleIconTest {
    @Test
    fun noTwoAreasShareAnIcon() {
        val byIcon = com.starucation.core.capability.Module.entries.groupBy { StarIcons.module(it).name }
        val shared = byIcon.filterValues { it.size > 1 }
        assertTrue("shared icons: $shared", shared.isEmpty())
    }
}

/** No tile shares the main action's colour, so a tile never looks like the screen's button (owner, Step B). */
class TileColourTest {
    @Test
    fun noTileIsTheActionBlue() {
        for (dark in listOf(false, true)) {
            com.starucation.app.ui.theme.StarColors.dark = dark
            val action = com.starucation.app.ui.theme.StarColors.action
            val same = com.starucation.core.capability.Module.entries.filter { com.starucation.app.ui.components.TileAccents.of(it).solid == action }
            assertTrue("tiles in the action blue: $same", same.isEmpty())
        }
        com.starucation.app.ui.theme.StarColors.dark = false
    }
}
