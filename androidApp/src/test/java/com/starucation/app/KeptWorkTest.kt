package com.starucation.app

import com.starucation.app.ui.screens.KeptForAccount
import com.starucation.app.ui.screens.KeptHolder
import com.starucation.app.ui.screens.KeptWork
import com.starucation.app.ui.screens.NewDraft
import com.starucation.app.ui.screens.ShellModel
import com.starucation.app.ui.screens.WorkKeeping
import com.starucation.app.ui.screens.keep
import com.starucation.app.ui.screens.restore
import com.starucation.core.capability.KillSwitches
import com.starucation.core.capability.Module
import com.starucation.core.data.MailContact
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.demo.DemoProgressStore
import com.starucation.core.demo.DemoSource
import com.starucation.core.expenses.ReceiptFile
import com.starucation.core.expenses.ReceiptType
import com.starucation.core.host.ApiHost
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.session.SchoolSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** SEC-3 (D-131): a 401 keeps the screen and the words being written, for the same person only, for a while, text only. */
class KeptWorkTest {
    private fun session(person: String, school: String = "River School") =
        SchoolSession(ApiHost.production, "t-$person", Long.MAX_VALUE, Me(person, "Person", Role.GUARDIAN, school, null))

    private val work = KeptWork(module = Module.MESSAGES, chatThreadId = "t1", chatDraft = "About Friday")

    @Test
    fun theSamePersonGetsTheirWorkBack() {
        val kept = KeptForAccount(WorkKeeping.owner(session("p1")), work, at = 1_000L)
        assertEquals(work, WorkKeeping.forSession(kept, session("p1"), now = 1_000L + WorkKeeping.LIMIT_MS))
    }

    @Test
    fun anyoneElseGetsNothing() {
        val kept = KeptForAccount(WorkKeeping.owner(session("p1")), work, at = 1_000L)
        assertNull(WorkKeeping.forSession(kept, session("p2"), now = 2_000L), "another person")
        assertNull(WorkKeeping.forSession(kept, session("p1", school = "Lake School"), now = 2_000L), "the same id at another school")
    }

    @Test
    fun oldWorkOrAClockSetBackGetsNothing() {
        val kept = KeptForAccount(WorkKeeping.owner(session("p1")), work, at = 1_000L)
        assertNull(WorkKeeping.forSession(kept, session("p1"), now = 1_001L + WorkKeeping.LIMIT_MS))
        assertNull(WorkKeeping.forSession(kept, session("p1"), now = 999L))
        assertNull(WorkKeeping.forSession(null, session("p1"), now = 1_000L))
    }

    @Test
    fun aMessageKeepsItsWordsButNeverItsFiles() {
        val to = MailContact("c1", "Teacher One", "TEACHER", "Teacher")
        val photo = ReceiptFile(byteArrayOf(1, 2, 3), ReceiptType.JPEG)
        val kept = WorkKeeping.mailToKeep(NewDraft(to = listOf(to), subject = "Trip", text = "Ava will be late", files = listOf(photo), tried = true))!!
        assertEquals(listOf(to), kept.to)
        assertEquals("Trip", kept.subject)
        assertEquals("Ava will be late", kept.text)
        assertTrue(kept.files.isEmpty())
        assertFalse(kept.tried)
        assertNull(WorkKeeping.mailToKeep(NewDraft()), "nothing written, nothing kept")
    }

    @Test
    fun keptWorkNeverPrintsWhatWasWritten() {
        val text = (work.copy(newMail = NewDraft(subject = "Trip", text = "Ava will be late"))).toString()
        listOf("About Friday", "Trip", "Ava", "t1").forEach { assertFalse(it in text, "leaked $it: $text") }
    }

    private val data = DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())

    private object Memory : DemoProgressStore {
        override fun load(): String? = null
        override fun save(json: String) = Unit
        override fun clear() = Unit
    }

    private fun shell(): ShellModel {
        val demo = DemoSource(data, DemoProgress(Memory), "river-guardian", today = { CalendarDate(2026, 12, 7) }, nowIso = { "" })
        return ShellModel(demo, CoroutineScope(Dispatchers.Unconfined), { KillSwitches.NONE }, {}, {})
    }

    @Test
    fun whatOneShellKeepsTheNextGivesBack() {
        val before = shell()
        before.currentModule = Module.CHAT
        before.restore(KeptWork(newMail = NewDraft(subject = "Trip", text = "Ava will be late"), chatThreadId = "t1", chatDraft = "See you at 3"))
        val kept = before.keep()
        assertEquals(Module.CHAT, kept.module)
        assertEquals("See you at 3", kept.chatDraft)
        assertEquals("t1", kept.chatThreadId)
        assertEquals("Ava will be late", kept.newMail?.text)

        val after = shell()
        after.restore(kept)
        assertEquals("t1", after.chat.state.value.openId)
        assertEquals("See you at 3", after.chat.state.value.draft)
        assertEquals("Trip", after.inbox.compose.state.value.draft?.subject)
    }

    @Test
    fun aConversationWithNothingWrittenIsNotKept() {
        val m = shell()
        m.chat.open("t1")
        val kept = m.keep()
        assertNull(kept.chatThreadId)
        assertEquals("", kept.chatDraft)
    }

    @Test
    fun keptWorkIsHandedOverOnceToTheSameSession() {
        var clock = 1_000L
        val holder = KeptHolder { clock }
        holder.keepFor(session("p1"), work)
        val again = session("p1")
        holder.signedIn(again)
        assertNull(holder.take("another-token"), "only the session it was kept for")
        holder.keepFor(session("p1"), work)
        holder.signedIn(again)
        assertEquals(work, holder.take(again.token))
        assertNull(holder.take(again.token), "a shell made again (the lock, a language change) gets nothing")
    }

    @Test
    fun anotherPersonSigningInDropsIt() {
        val holder = KeptHolder { 1_000L }
        holder.keepFor(session("p1"), work)
        val other = session("p2")
        holder.signedIn(other)
        assertNull(holder.take(other.token))
        // And it is gone for good: the first person signing in afterwards gets nothing either.
        val first = session("p1")
        holder.signedIn(first)
        assertNull(holder.take(first.token))
    }

    @Test
    fun droppedWorkIsGone() {
        val holder = KeptHolder { 1_000L }
        holder.keepFor(session("p1"), work)
        holder.drop()
        val again = session("p1")
        holder.signedIn(again)
        assertNull(holder.take(again.token))
        assertFalse("p1" in holder.toString())
    }
}
