package com.starucation.app.screenshots

import com.starucation.app.ui.screens.ShellModel
import com.starucation.app.StarTestRunner
import android.app.Application
import android.content.res.Configuration
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.starucation.app.ui.screens.InboxScreen
import com.starucation.core.state.ShellModel
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.app.withLatinDigits
import com.starucation.core.data.MailFolder
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.demo.DemoProgressStore
import com.starucation.core.demo.DemoSource
import com.starucation.core.expenses.ReceiptFile
import com.starucation.core.expenses.ReceiptType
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
 * A guardian's inbox reply with two attachments (wiring step 10a), scrolled to the end of the form so the rows,
 * Attach a file and Send are in view. English and Arabic, light and dark, and at 200% text. Kept apart from
 * [ScreenScreenshots], which is at its size limit; the demo data and the inbox stand-in are shared with it.
 */
abstract class InboxFilesScreenshots(private val lang: String) {
    @get:Rule
    val compose = createComposeRule()

    private val arabic = lang == "ar"
    private val school = if (arabic) "arabic" else "river"
    private val shotReply get() = if (arabic) "شكرًا، سنرسل الموافقة اليوم." else "Thank you, we will send the consent today."
    private val data: DemoDataset by lazy {
        DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())
    }

    @Test fun guardianInboxReplyFiles() = replyFilesShot("inbox_reply_files")
    @Test fun guardianInboxReplyFilesDark() = replyFilesShot("inbox_reply_files_dark", dark = true)
    @Test fun guardianInboxReplyFilesLargeText() = replyFilesShot("inbox_reply_files_text200", fontScale = 2f)

    private fun replyFilesShot(name: String, fontScale: Float = 1f, dark: Boolean = false) {
        val persona = data.personasOf(school).first { it.role == Role.GUARDIAN }
        val source = inboxSource(
            DemoSource(
                data, DemoProgress(Memory()), persona.id, today = { CalendarDate(2026, 12, 7) },
                nowIso = { hoursAgo -> SHOT_NOW.minusSeconds(hoursAgo * 3600L).toString() }, nowTime = { "09:40" },
            ),
            arabic,
        )
        compose.setContent {
            AsTheAppDoes(fontScale) {
                StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = arabic, dark = dark) {
                    val model = remember {
                        ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { com.starucation.core.capability.KillSwitches.NONE }, {}, {}, hourOfDay = { 9 }, clock = SHOT_CLOCK).also {
                            it.inbox.open(MailFolder.INBOX)
                            it.inbox.startReply(inboxMail(arabic).first())
                            it.inbox.editReply(shotReply)
                            // Made-up PDFs, as the picker hands them on: the rows show only their place and kind.
                            it.inbox.attach(List(2) { ReceiptFile("%PDF-1.4 made up".encodeToByteArray(), ReceiptType.PDF) })
                        }
                    }
                    val list = rememberLazyListState()
                    // Bring the end of the replied-to message (its form) to the foot of the screen, whatever the text
                    // size: find the message's item, then scroll its bottom into view.
                    LaunchedEffect(Unit) {
                        val key = inboxMail(arabic).first().id
                        var index = 0
                        while (list.layoutInfo.visibleItemsInfo.none { it.key == key } && index < FIND_LIMIT) list.scrollToItem(++index)
                        list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.let {
                            val end = list.layoutInfo.viewportEndOffset - list.layoutInfo.afterContentPadding
                            list.scrollBy((it.offset + it.size - end).toFloat())
                        }
                    }
                    Box(Modifier.fillMaxSize().background(StarColors.canvas)) {
                        InboxScreen(PaddingValues(0.dp), model, list = list)
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/demo_guardian_${name}_$lang.png")
    }

    /** Arabic shows Western digits, as in the app; the activity's result registry is handed on for the file picker. */
    @Composable
    private fun AsTheAppDoes(fontScale: Float, content: @Composable () -> Unit) {
        val base = LocalContext.current
        val current = LocalConfiguration.current
        val density = LocalDensity.current
        val config = remember { Configuration(current).apply { setLocale(withLatinDigits(locales[0])); this.fontScale = fontScale } }
        val context = remember { base.createConfigurationContext(config) }
        val registry = checkNotNull(LocalActivityResultRegistryOwner.current)
        CompositionLocalProvider(
            LocalActivityResultRegistryOwner provides registry,
            LocalContext provides context, LocalConfiguration provides config,
            LocalDensity provides Density(density.density, fontScale),
        ) { content() }
    }

    private class Memory : DemoProgressStore {
        private var saved: String? = null
        override fun load() = saved
        override fun save(json: String) { saved = json }
        override fun clear() { saved = null }
    }
}

/** How many items the shot looks through for the replied-to message. */
private const val FIND_LIMIT = 10

/** 2026-12-07 09:40 at the River school (Vancouver), the demo's fixed day, as in [ScreenScreenshots]. */
private val SHOT_CLOCK: Clock = Clock.fixed(Instant.parse("2026-12-07T17:40:00Z"), ZoneOffset.UTC)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class EnglishInboxFilesScreenshots : InboxFilesScreenshots("en")

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "ar-w412dp-h915dp-xhdpi")
class ArabicInboxFilesScreenshots : InboxFilesScreenshots("ar")
