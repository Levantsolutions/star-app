package com.starucation.app

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.LayoutDirection
import com.starucation.app.ui.AppLanguage
import com.starucation.app.ui.InLanguage
import com.starucation.app.ui.components.findActivity
import com.starucation.app.ui.demoLanguage
import com.starucation.core.demo.DemoDataset
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

/** The demo opens in its school's language unless a language was chosen (owner device test). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class DemoLanguageTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theSchoolsLanguageUnlessOneWasChosen() {
        assertEquals(AppLanguage.AR, demoLanguage(chosen = null, shown = AppLanguage.EN, schoolLanguage = "ar"))
        assertEquals(AppLanguage.FR, demoLanguage(chosen = null, shown = AppLanguage.EN, schoolLanguage = "fr"))
        // Already shown, chosen under More > Language, or a language the app does not have: nothing changes.
        assertNull(demoLanguage(chosen = null, shown = AppLanguage.AR, schoolLanguage = "ar"))
        assertNull(demoLanguage(chosen = AppLanguage.EN, shown = AppLanguage.EN, schoolLanguage = "ar"))
        assertNull(demoLanguage(chosen = AppLanguage.DE, shown = AppLanguage.DE, schoolLanguage = "fr"))
        assertNull(demoLanguage(chosen = null, shown = AppLanguage.EN, schoolLanguage = "es"))
        assertNull(demoLanguage(chosen = null, shown = AppLanguage.EN, schoolLanguage = null))
    }

    @Test
    fun theDemoSchoolsSpeakTheirOwnLanguages() {
        val data = DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())
        assertEquals(mapOf("river" to "en", "lycee" to "fr", "arabic" to "ar"), data.schools.associate { it.id to it.language })
    }

    @Test
    fun arabicTurnsTheLayoutAndKeepsWesternDigits() {
        var label = ""
        var direction = LayoutDirection.Ltr
        var digits = ""
        var activity: Any? = null
        compose.setContent {
            InLanguage(AppLanguage.AR) {
                label = stringResource(R.string.nav_more)
                direction = LocalLayoutDirection.current
                digits = String.format(LocalContext.current.resources.configuration.locales[0], "%d", 2026)
                activity = LocalContext.current.findActivity()
                Text(label)
            }
        }
        compose.waitForIdle()
        assertEquals("المزيد", label)
        assertEquals(LayoutDirection.Rtl, direction)
        assertEquals("2026", digits)
        assertSame(compose.activity, activity, "screens under the wrapper still find the activity")
    }

    @Test
    fun frenchAndNothing() {
        var french = ""
        var english = ""
        compose.setContent {
            InLanguage(AppLanguage.FR) { french = stringResource(R.string.nav_more) }
            InLanguage(null) { english = stringResource(R.string.nav_more) }
        }
        compose.waitForIdle()
        assertEquals("Plus", french)
        assertEquals("More", english)
    }
}
