package com.starucation.app

import com.starucation.app.ui.screens.ShellModel
import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.starucation.app.screenshots.AsTheAppDoes
import com.starucation.app.screenshots.SAVED_AT
import com.starucation.app.screenshots.SCREEN_CLOCK
import com.starucation.app.screenshots.ShotChats
import com.starucation.app.screenshots.ShotMemory
import com.starucation.app.screenshots.inboxMail
import com.starucation.app.screenshots.inboxSource
import com.starucation.app.screenshots.startNew
import com.starucation.app.ui.monthNames
import com.starucation.app.ui.screens.ChatContent
import com.starucation.core.state.ChatModel
import com.starucation.app.ui.screens.ChatView
import com.starucation.app.ui.screens.ConcernView
import com.starucation.app.ui.screens.LabelledField
import com.starucation.app.ui.screens.LanguageChoice
import com.starucation.core.state.Load
import com.starucation.app.ui.screens.RaiseConcernScreen
import com.starucation.app.ui.screens.Shell
import com.starucation.core.state.ShellModel
import com.starucation.core.nav.Tab
import com.starucation.app.ui.screens.noticeWriting
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.core.capability.KillSwitches
import com.starucation.core.capability.Module
import com.starucation.core.data.MailFolder
import com.starucation.core.data.NoticeKind
import com.starucation.core.data.SchoolDataSource
import com.starucation.core.data.SlipDecision
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.demo.DemoSource
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals

/**
 * D-248 review T1: the private modifier's effect on every real screen's private field, drawn as the app draws it (the
 * source test pins where the modifier is written; this pins what the drawn field carries). Every editable field on each
 * screen is no text to autofill (ContentDataType.None), shows autofill an empty fillable value, and its data is
 * sensitive; each screen's fields are counted, so a field that is not drawn cannot pass by being absent. The screen is tall so every field is drawn at once.
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h4000dp-xhdpi")
class PrivateScreenFieldsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val data = DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())

    private fun draw(content: @Composable () -> Unit) {
        compose.setContent {
            AsTheAppDoes(1f) { StarTheme(StarThemeName.CLASSIC, familyFace = true, arabic = false) { content() } }
        }
        compose.waitForIdle()
    }

    /** Every editable field drawn: [count] of them, each no text to autofill and sensitive. */
    private fun everyFieldIsPrivate(screen: String, count: Int) {
        val fields = compose.onAllNodes(hasSetTextAction(), useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(count, fields.size, "$screen: the editable fields drawn")
        for ((k, node) in fields.withIndex()) {
            val config = node.config
            assertEquals(ContentDataType.None, config.getOrElseNullable(SemanticsProperties.ContentDataType) { null }, "$screen field $k: no text to autofill")
            assertEquals(true, config.getOrElseNullable(SemanticsProperties.IsSensitiveData) { null }, "$screen field $k: sensitive")
            // The S4 property itself: autofill is shown one empty value, never the text.
            assertEquals("", config.getOrElseNullable(SemanticsProperties.FillableData) { null }?.textValue?.toString(), "$screen field $k: no fillable text")
        }
    }

    private fun source(wrap: (SchoolDataSource) -> SchoolDataSource = { it }): Pair<SchoolDataSource, com.starucation.core.demo.DemoPersona> {
        val persona = data.personasOf("river").first { it.role == Role.GUARDIAN }
        val demo = DemoSource(
            data, DemoProgress(ShotMemory()), persona.id, today = { CalendarDate(2026, 12, 7) }, nowIso = { "" }, nowTime = { "09:40" },
        )
        return wrap(demo) to persona
    }

    private fun model(source: SchoolDataSource) =
        ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { KillSwitches.NONE }, {}, {}, now = { SAVED_AT }, hourOfDay = { 9 }, clock = SCREEN_CLOCK)

    /** The guardian's shell at [tab], as the app draws it in the demo. */
    private fun shell(tab: Tab, focus: String? = null, wrap: (SchoolDataSource) -> SchoolDataSource = { it }, prepare: (ShellModel) -> Unit) {
        val (source, _) = source(wrap)
        val model = model(source).also(prepare)
        draw {
            Shell(
                model, StarThemeName.CLASSIC, {}, demoBar = null, settings = null,
                initialTab = tab, initialFocus = focus, language = LanguageChoice(null) {},
            )
        }
    }

    @Test
    fun theConcernsFieldIsPrivate() {
        val (source, _) = source()
        val model = model(source)
        draw { Box(Modifier.fillMaxSize().background(StarColors.canvas)) { RaiseConcernScreen(PaddingValues(0.dp), model, startWith = ConcernView.FORM) } }
        everyFieldIsPrivate("concern", 1)
    }

    @Test
    fun theNoticeNoteIsPrivate() {
        val (source, persona) = source()
        val model = model(source)
        val child = persona.children.first()
        runBlocking { model.notices.refresh() }
        model.notices.write(child, NoticeKind.ABSENCE)
        draw {
            val state by model.notices.state.collectAsState()
            val months = monthNames()
            LazyColumn { noticeWriting(state, child, months, model.notices) }
        }
        everyFieldIsPrivate("notice", 1)
    }

    @Test
    fun theLabelledFieldIsPrivate() {
        var value by mutableStateOf("")
        draw { LabelledField("Reason", value, { value = it }, hint = "", isError = false, keyboard = KeyboardOptions(), singleLine = false) }
        everyFieldIsPrivate("labelled field", 1)
    }

    @Test
    fun theSlipsAnswersAndTheSignersNameArePrivate() = shell(Tab.Feature(Module.FORMS), focus = SLIP) { m ->
        m.forms.open(SLIP)
        val child = (m.forms.state.value.detail as Load.Ready).value.slip!!.children.first().id
        m.forms.choose(child, SlipDecision.GRANTED)
    }.also { everyFieldIsPrivate("slip", SLIP_TEXT_FIELDS) }

    @Test
    fun theInboxReplyIsPrivate() = shell(Tab.Feature(Module.MESSAGES), wrap = { inboxSource(it, false) }) { m ->
        m.inbox.open(MailFolder.INBOX)
        m.inbox.startReply(inboxMail(false).first())
        m.inbox.editReply("Thank you")
    }.also { everyFieldIsPrivate("inbox reply", 1) }

    @Test
    fun aNewMessagesFieldsArePrivate() = shell(Tab.Feature(Module.MESSAGES), wrap = { inboxSource(it, false) }) { m ->
        startNew(m, arabic = false, tried = false)
    }.also { everyFieldIsPrivate("new message", NEW_MESSAGE_FIELDS) }

    @Test
    fun theChatComposerIsPrivate() {
        val chat = ChatModel(ShotChats(null), CoroutineScope(Dispatchers.Unconfined), { 0L }) { }.also {
            runBlocking {
                it.refreshList()
                it.open("chat-1")
                it.refreshThread()
            }
            it.composer.edit("Thank you")
        }
        draw { ChatContent(PaddingValues(0.dp), chat, ChatView(reads = true, canWrite = true, zone = "America/Toronto", polling = false)) }
        everyFieldIsPrivate("chat", 1)
    }
}

private const val SLIP = "demo-form-trip-slip"

/** The demo slip's two text answers (contact, notes) and the signer's name. */
private const val SLIP_TEXT_FIELDS = 3

/** A new message's subject and text, and the search over the people and groups. */
private const val NEW_MESSAGE_FIELDS = 3
