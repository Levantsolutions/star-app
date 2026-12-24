package com.starucation.app

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.starucation.app.screenshots.AsTheAppDoes
import com.starucation.app.ui.screens.DemoBar
import com.starucation.app.ui.screens.LanguageChoice
import com.starucation.app.ui.screens.Shell
import com.starucation.app.ui.screens.ShellModel
import com.starucation.app.ui.screens.Tab
import com.starucation.app.ui.screens.roleName
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.capability.KillSwitches
import com.starucation.core.capability.Module
import com.starucation.core.data.SchoolDataSource
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.demo.DemoProgressStore
import com.starucation.core.demo.DemoSource
import com.starucation.core.model.CalendarDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Proxy
import java.lang.reflect.WildcardType
import kotlin.coroutines.Continuation
import kotlin.test.assertTrue

/**
 * Error and offline sweep (D-172): with no connection, every screen of every demo role that loads something says so in
 * plain words and offers "Try again"; none goes blank, spins for ever or shows another screen's data.
 */
abstract class OfflineSweepTest(private val school: String) {
    @get:Rule val compose = createComposeRule()

    private val data = DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())

    private class Memory : DemoProgressStore {
        private var saved: String? = null
        override fun load() = saved
        override fun save(json: String) { saved = json }
        override fun clear() { saved = null }
    }

    /** [inner], except that every load that answers with an ApiResult answers "no connection". */
    private fun offline(inner: SchoolDataSource): SchoolDataSource =
        Proxy.newProxyInstance(SchoolDataSource::class.java.classLoader, arrayOf(SchoolDataSource::class.java)) { _, method, args ->
            val last = method.genericParameterTypes.lastOrNull()
            val answersApiResult = method.parameterTypes.lastOrNull() == Continuation::class.java &&
                ((last as? ParameterizedType)?.actualTypeArguments?.firstOrNull()?.let { (it as? WildcardType)?.lowerBounds?.firstOrNull() ?: it }
                    ?.typeName?.startsWith(ApiResult::class.java.name) == true)
            // The person and the capability answer are read once at the start (an offline start keeps the person and
            // falls back to contract v1, D-123), so they stay as online: here each screen's own load fails.
            if (answersApiResult && method.name !in setOf("me", "capabilities")) ApiResult.Failed(ApiError.Offline)
            else try { method.invoke(inner, *(args ?: emptyArray())) } catch (e: InvocationTargetException) { throw e.targetException }
        } as SchoolDataSource

    @Test
    fun everyScreenSaysSoAndOffersTryAgain() {
        val screens = data.personasOf(school).flatMap { p -> (listOf(Tab.More) + Module.entries.map { Tab.Feature(it) }).map { p to it } }
        var at by mutableStateOf(screens.first())
        var cut by mutableStateOf(false)
        compose.setContent {
            AsTheAppDoes(1f) {
                key(at, cut) {
                    val (persona, tab) = at
                    StarTheme(StarThemeName.CLASSIC, familyFace = persona.role.usesFamilyFace, arabic = school == "arabic") {
                        val model = remember {
                            val source = DemoSource(data, DemoProgress(Memory()), persona.id, today = { CalendarDate(2026, 12, 7) }, nowIso = { "2026-12-07T09:40:00Z" }, nowTime = { "09:40" })
                            ShellModel(if (cut) offline(source) else source, CoroutineScope(Dispatchers.Unconfined), { KillSwitches.NONE }, {}, {}, hourOfDay = { 9 })
                        }
                        Shell(model, StarThemeName.CLASSIC, {}, demoBar = { DemoBar(roleName(persona.role), {}, {}) }, settings = null, initialTab = tab, language = LanguageChoice(null) {})
                    }
                }
            }
        }
        val res = compose.activity().resources
        val tryAgain = res.getString(R.string.attendance_try_again)
        val offline = res.getString(R.string.problem_offline)
        val schoolName = data.school(school).name
        // The screen's own words: everything drawn before the top bar's school name (the bars and their badges follow).
        fun texts() = compose.onAllNodes(hasText("", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
            .flatMap { (it.config.getOrNull(SemanticsProperties.Text) ?: emptyList()).map { t -> t.text } }
            .filter { it.isNotBlank() }.takeWhile { it != schoolName }
        val problems = mutableListOf<String>()
        for (s in screens) {
            val where = "${s.first.role}/${(s.second as? Tab.Feature)?.module ?: s.second}"
            cut = false
            at = s
            compose.waitForIdle()
            val online = texts()
            cut = true
            compose.waitForIdle()
            val shown = texts()
            // A screen that shows the same offline as online loads nothing (More, a module not open yet): nothing to say.
            if (shown == online) continue
            if (shown.none { offline in it }) problems += "$where: no word that the connection is down (${shown.take(6)})"
            if (tryAgain !in shown) problems += "$where: no Try again"
        }
        assertTrue(problems.isEmpty(), "${problems.size} problems:\n" + problems.joinToString("\n"))
    }
}

private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.activity() =
    androidx.test.core.app.ApplicationProvider.getApplicationContext<Application>()

@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class EnglishOfflineSweepTest : OfflineSweepTest("river")

@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "ar-w412dp-h915dp-xhdpi")
class ArabicOfflineSweepTest : OfflineSweepTest("arabic")
