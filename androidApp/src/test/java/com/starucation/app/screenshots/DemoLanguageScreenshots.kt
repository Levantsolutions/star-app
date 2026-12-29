package com.starucation.app.screenshots

import com.starucation.app.ui.screens.ShellModel
import com.starucation.app.StarTestRunner
import android.app.Application
import android.content.res.Configuration
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.starucation.app.ui.AppLanguage
import com.starucation.app.ui.InLanguage
import com.starucation.app.ui.demoLanguage
import com.starucation.app.ui.schoolInstant
import com.starucation.app.ui.screens.DemoBar
import com.starucation.app.ui.screens.DemoPickerContent
import com.starucation.app.ui.screens.LanguageChoice
import com.starucation.app.ui.screens.Shell
import com.starucation.core.state.ShellModel
import com.starucation.core.nav.Tab
import com.starucation.app.ui.screens.roleName
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.app.withLatinDigits
import com.starucation.core.capability.Module
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.demo.DemoProgressStore
import com.starucation.core.demo.DemoSource
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * A phone in English opening a demo school (owner device test of dev.10): the demo shows the school's language, as
 * MainActivity does while no language was chosen under More > Language. The Lycée in French, the Arabic school in
 * Arabic (right to left), light and dark. Kept apart from [ScreenScreenshots], which is at its size limit.
 */
@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class DemoLanguageScreenshots {
    @get:Rule
    val compose = createComposeRule()

    private val data: DemoDataset by lazy {
        DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())
    }

    @Test fun demoLyceeInFrench() = inSchoolLanguage("lycee", "lycee_school_language")
    @Test fun demoLyceeInFrenchDark() = inSchoolLanguage("lycee", "lycee_school_language_dark", dark = true)
    @Test fun demoArabicSchoolInArabic() = inSchoolLanguage("arabic", "arabic_school_language")
    @Test fun demoArabicSchoolInArabicDark() = inSchoolLanguage("arabic", "arabic_school_language_dark", dark = true)

    // The role picker shows in the chosen school's language, as the demo after it (owner device test, dev.13).
    @Test fun pickerRiverInEnglish() = picker("river", "en")
    @Test fun pickerRiverInEnglishDark() = picker("river", "en", dark = true)
    @Test fun pickerArabicSchoolInArabic() = picker("arabic", "ar")
    @Test fun pickerArabicSchoolInArabicDark() = picker("arabic", "ar", dark = true)
    @Test fun pickerLyceeInFrench() = picker("lycee", "fr")
    @Test fun pickerLyceeInFrenchDark() = picker("lycee", "fr", dark = true)

    // German is no demo school's language: it shows when German was chosen under More > Language (the choice wins).
    @Test fun pickerInChosenGerman() = picker("river", "de", chosen = AppLanguage.DE)
    @Test fun pickerInChosenGermanDark() = picker("river", "de", chosen = AppLanguage.DE, dark = true)

    /** The role step of [schoolId] on an English phone, or in the language [chosen] under More > Language. */
    private fun picker(schoolId: String, lang: String, chosen: AppLanguage? = null, dark: Boolean = false) {
        val language = chosen ?: demoLanguage(chosen = null, shown = AppLanguage.EN, schoolLanguage = data.school(schoolId).language)
        compose.setContent {
            AsTheAppDoes {
                StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = language == AppLanguage.AR, dark = dark) {
                    InLanguage(language) { DemoPickerContent(data, schoolId, {}, {}, onReset = {}) }
                }
            }
        }
        compose.waitForIdle()
        val suffix = if (dark) "_dark" else ""
        compose.onRoot().captureRoboImage("src/test/screenshots/demo_choose_role_school_language$suffix" + "_$lang.png")
    }

    private fun inSchoolLanguage(schoolId: String, name: String, dark: Boolean = false) {
        val persona = data.personasOf(schoolId).first { it.role == Role.GUARDIAN }
        val zone = data.school(persona.schoolId).timeZone
        val source = DemoSource(
            data, DemoProgress(Memory()), persona.id, today = { CalendarDate(2026, 12, 7) },
            nowIso = { hoursAgo -> SHOT_NOW.minusSeconds(hoursAgo * 3600L).toString() }, nowTime = { "09:40" },
            atSchoolTime = { day, clock -> schoolInstant(zone, day, clock) },
        )
        val language = demoLanguage(chosen = null, shown = AppLanguage.EN, schoolLanguage = data.school(schoolId).language)
        compose.setContent {
            AsTheAppDoes {
                StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = language == AppLanguage.AR, dark = dark) {
                    InLanguage(language) {
                        val model = remember {
                            ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { com.starucation.core.capability.KillSwitches.NONE }, {}, {}, hourOfDay = { 9 }, clock = DEMO_CLOCK)
                        }
                        Shell(
                            model, StarThemeName.CLASSIC, {}, demoBar = { DemoBar(roleName(persona.role), {}, {}) }, settings = null,
                            initialTab = Tab.Feature(Module.TODAY), language = LanguageChoice(null) {},
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/demo_guardian_${name}_en.png")
    }

    /** As the app does (MainActivity.attachBaseContext); the activity's result registry is handed on. */
    @Composable
    private fun AsTheAppDoes(content: @Composable () -> Unit) {
        val base = LocalContext.current
        val current = LocalConfiguration.current
        val config = remember { Configuration(current).apply { setLocale(withLatinDigits(locales[0])) } }
        val context = remember { base.createConfigurationContext(config) }
        val registry = checkNotNull(LocalActivityResultRegistryOwner.current)
        CompositionLocalProvider(
            LocalActivityResultRegistryOwner provides registry,
            LocalContext provides context, LocalConfiguration provides config,
        ) { content() }
    }

    private class Memory : DemoProgressStore {
        private var saved: String? = null
        override fun load() = saved
        override fun save(json: String) { saved = json }
        override fun clear() { saved = null }
    }
}

/** 2026-12-07 09:40 at the River school (Vancouver), the demo's fixed day, as in [ScreenScreenshots]. */
private val DEMO_CLOCK: Clock = Clock.fixed(Instant.parse("2026-12-07T17:40:00Z"), ZoneOffset.UTC)
