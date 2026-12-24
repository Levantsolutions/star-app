package com.starucation.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.starucation.app.screenshots.AsTheAppDoes
import com.starucation.app.screenshots.FakePages
import com.starucation.app.screenshots.NoNotices
import com.starucation.app.screenshots.ShotChats
import com.starucation.app.screenshots.ShotExpenses
import com.starucation.app.screenshots.ShotFees
import com.starucation.app.screenshots.ShotLeave
import com.starucation.app.screenshots.ShotNotices
import com.starucation.app.screenshots.SHOT_NOW
import com.starucation.app.screenshots.inboxMail
import com.starucation.app.screenshots.inboxSource
import com.starucation.app.screenshots.startNew
import com.starucation.app.ui.screens.InboxScreen
import com.starucation.app.ui.screens.ShellModel
import com.starucation.app.ui.screens.ChatContent
import com.starucation.app.ui.screens.ChatModel
import com.starucation.app.ui.screens.ChatView
import com.starucation.app.ui.screens.ExpenseAccess
import com.starucation.app.ui.screens.ExpensesContent
import com.starucation.app.ui.screens.ExpensesModel
import com.starucation.app.ui.screens.FeeAccess
import com.starucation.app.ui.screens.FeeReviewsModel
import com.starucation.app.ui.screens.LeaveAccess
import com.starucation.app.ui.screens.LeaveContent
import com.starucation.app.ui.screens.LeaveModel
import com.starucation.app.ui.screens.LeaveTab
import com.starucation.app.ui.screens.OfficeAccess
import com.starucation.app.ui.screens.OfficeNoticesContent
import com.starucation.app.ui.screens.RealApprovalsContent
import com.starucation.app.ui.screens.RealApprovalsView
import com.starucation.app.ui.screens.SigningContent
import com.starucation.app.ui.screens.SigningModel
import com.starucation.app.ui.screens.SigningView
import com.starucation.app.ui.screens.StaffNoticesModel
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.data.SignValue
import com.starucation.core.capability.KillSwitches
import com.starucation.core.data.MailFolder
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.demo.DemoProgressStore
import com.starucation.core.demo.DemoSource
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File


/*
 * The real-mode screens the demo never draws (D-192), from the screenshot tests' made-up data (placeholder names
 * only), shared by RealScreensTalkBackOrderTest and RealScreensA11ySweepTest so both look at the same screens.
 * Signing's list, page and fill (D-200) are drawn as SigningScreenshots draws them.
 * The inbox's list, a thread with its reply form, and a new message (D-201) are drawn as their screenshots draw them.
 */

private val scope = CoroutineScope(Dispatchers.Unconfined)

internal object RealScreens {
    val chatList: @Composable () -> Unit = { ChatContent(PaddingValues(0.dp), chat(), CHAT_VIEW) }
    val chatContacts: @Composable () -> Unit = { ChatContent(PaddingValues(0.dp), chat { it.composer.pick() }, CHAT_VIEW) }
    val expenses: @Composable () -> Unit = {
        val model = remember { ExpensesModel(ShotExpenses(), scope, { 0L }) { } }
        ExpensesContent(PaddingValues(0.dp), model, ExpenseAccess(Role.TEACHER, canWrite = true, camera = false), EXPENSES_DAY, null)
    }
    val myLeave: @Composable () -> Unit = { leave(Role.TEACHER) { } }
    val teamLeave: @Composable () -> Unit = { leave(Role.PRINCIPAL) { it.enter(Role.PRINCIPAL); it.show(LeaveTab.TEAM) } }
    val leaveCalendar: @Composable () -> Unit = { leave(Role.PRINCIPAL) { it.enter(Role.PRINCIPAL); it.show(LeaveTab.CALENDAR) } }
    val officeNotices: @Composable () -> Unit = {
        val model = remember { StaffNoticesModel(ShotNotices(), { StepUpAnswer.WrongCode }, scope, { 0L }) { } }
        OfficeNoticesContent(PaddingValues(0.dp), model, OfficeAccess(Role.STAFF, listed = true, canWrite = true), DAY)
    }
    val feeReviews: @Composable () -> Unit = { fees { } }
    val feeReview: @Composable () -> Unit = { fees { it.open(TRIP) } }
    val signingList: @Composable () -> Unit = { signing { } }
    val signingPage: @Composable () -> Unit = { signing { it.open(SigningFixtures.ID) } }
    val signingFill: @Composable () -> Unit = { signing(::filled) }
    val inboxList: @Composable () -> Unit = { inbox { it.inbox.open(MailFolder.INBOX) } }
    val inboxThread: @Composable () -> Unit = {
        inbox { it.inbox.open(MailFolder.INBOX); it.inbox.startReply(inboxMail(arabic = false).first()) }
    }
    val inboxCompose: @Composable () -> Unit = { inbox { startNew(it, arabic = false, tried = false) } }
}

/**
 * Draws [screen] as the app does ([fontScale], the language's direction) and as the Shell's Scaffold draws every
 * screen: the screen first, then the top bar over its top, a surface (D-189), so what scrolls up past the list's top is
 * covered as in the app. [underABar] off only to show what the bar does.
 */
@Composable
internal fun RealScreenFrame(rtl: Boolean, fontScale: Float, underABar: Boolean = true, screen: @Composable () -> Unit) {
    AsTheAppDoes(fontScale) {
        StarTheme(StarThemeName.CLASSIC, familyFace = false, arabic = rtl) {
            Box(Modifier.fillMaxSize().background(StarColors.canvas)) {
                Box(Modifier.padding(top = if (underABar) TOP_BAR else 0.dp)) { screen() }
                if (underABar) Surface(color = StarColors.surface) { Box(Modifier.fillMaxWidth().height(TOP_BAR)) }
            }
        }
    }
}

@Composable
private fun chat(prepare: (ChatModel) -> Unit = {}) = remember {
    ChatModel(ShotChats(null), scope, { 0L }) { }.also { runBlocking { it.refreshList() }; prepare(it) }
}

@Composable
private fun leave(role: Role, prepare: (LeaveModel) -> Unit) {
    val model = remember { LeaveModel(ShotLeave(), scope, { 0L }, { DAY }) { }.also(prepare) }
    LeaveContent(PaddingValues(0.dp), model, LeaveAccess(role, canWrite = true), DAY, null)
}

@Composable
private fun fees(prepare: (FeeReviewsModel) -> Unit) {
    val notices = remember { StaffNoticesModel(NoNotices, { StepUpAnswer.WrongCode }, scope, { 0L }) { } }
    val fees = remember { FeeReviewsModel(ShotFees(), { StepUpAnswer.WrongCode }, scope, { 0L }) { }.also { runBlocking { it.refresh() }; prepare(it) } }
    val view = RealApprovalsView(
        notices = OfficeAccess(Role.PRINCIPAL, listed = false, canWrite = false), fees = FeeAccess(Role.PRINCIPAL, listed = true, canWrite = true),
        today = DAY, zone = ZONE,
    )
    RealApprovalsContent(PaddingValues(0.dp), notices, fees, view)
}

/** Signing as its screenshots draw it (D-097): the made-up envelopes and two blank pages. */
@Composable
private fun signing(prepare: (SigningModel) -> Unit) {
    val model = remember {
        SigningModel(SigningFixtures.Fake(), { StepUpAnswer.WrongCode }, scope, { 0L }) { }.also { runBlocking { it.refreshList() }; prepare(it) }
    }
    SigningContent(PaddingValues(0.dp), model, SigningView(reads = true, zone = ZONE), focus = null) { FakePages }
}

/** One envelope opened, both pages drawn and shown, the name typed and the consent ticked: Sign is on. */
private fun filled(m: SigningModel) {
    m.open(SigningFixtures.ID)
    m.rendered(2)
    m.pageShown(1)
    m.pageShown(2)
    m.setValue("sig", SignValue.Typed("Parent One"))
    m.agree(true)
}

/**
 * The school inbox as its screenshots draw it (D-201): a guardian of the demo's English school, with the made-up mail,
 * people and groups of `inboxSource` in place of the demo's own.
 */
@Composable
private fun inbox(prepare: (ShellModel) -> Unit) {
    val model = remember {
        val data = DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())
        val persona = data.personasOf("river").first { it.role == Role.GUARDIAN }
        val demo = DemoSource(
            data, DemoProgress(NoProgress), persona.id, today = { CalendarDate(2026, 12, 7) },
            nowIso = { hoursAgo -> SHOT_NOW.minusSeconds(hoursAgo * 3600L).toString() }, nowTime = { "09:40" },
        )
        ShellModel(inboxSource(demo, arabic = false), scope, { KillSwitches.NONE }, {}, {}, hourOfDay = { 9 }).also(prepare)
    }
    InboxScreen(PaddingValues(0.dp), model)
}

private object NoProgress : DemoProgressStore {
    override fun load(): String? = null
    override fun save(json: String) = Unit
    override fun clear() = Unit
}

private const val TRIP = "fee-1"
private const val ZONE = "America/Toronto"
private val DAY = CalendarDate(2026, 12, 14)
private val EXPENSES_DAY = CalendarDate(2026, 12, 7)
private val CHAT_VIEW = ChatView(reads = true, canWrite = true, zone = ZONE, polling = false)
private val TOP_BAR = 64.dp
