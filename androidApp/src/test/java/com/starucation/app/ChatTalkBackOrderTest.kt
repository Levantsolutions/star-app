package com.starucation.app

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.starucation.app.screenshots.AsTheAppDoes
import com.starucation.app.ui.screens.ChatContent
import com.starucation.app.ui.screens.ChatModel
import com.starucation.app.ui.screens.ChatView
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.BlockResult
import com.starucation.core.data.ChatChild
import com.starucation.core.data.ChatContact
import com.starucation.core.data.ChatConversation
import com.starucation.core.data.ChatData
import com.starucation.core.data.ChatList
import com.starucation.core.data.ChatMessage
import com.starucation.core.data.ChatPerson
import com.starucation.core.data.ChatPreview
import com.starucation.core.data.ChatSent
import com.starucation.core.data.ChatState
import com.starucation.core.data.ChatTarget
import com.starucation.core.data.ChatThread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertTrue

/**
 * TalkBack's order under the chat's bars (D-191). An open conversation and a new message end with a bar under the
 * list: the composer (the monitoring line, the field, Send), or the neutral line in its place after a 404. The demo has
 * no chat, so TalkBackOrderTest never opens one; this does, with made-up staff and children, and pages the list down
 * and back up: nothing a list lays out past its end, under a bar, is read, every stop has words, and the order follows
 * the page (D-181, D-187, D-189). Upright at 100% and 200% text and on a phone on its side, in English and Arabic.
 */
abstract class ChatTalkBackOrderTest(private val rtl: Boolean, private val fontScale: Float = 1f) {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun underTheComposer() = pages("conversation") { it.open(THREAD); it.refreshThread() }

    @Test
    fun underTheNeutralLine() = pages("conversation, can't send", bar = false) {
        it.open(THREAD)
        it.refreshThread()
        it.composer.edit(DRAFT)
        it.composer.send()
    }

    @Test
    fun underTheComposerOfANewMessage() = pages("new message") {
        it.composer.pick()
        it.composer.choose(CONTACT)
    }

    /** Opens the chat as [prepare] leaves it and checks every page of its list, down to the end and back up. The
     * composer's Send is on the path ([bar]), or the neutral line is, so the bar itself is read. */
    private fun pages(where: String, bar: Boolean = true, prepare: suspend (ChatModel) -> Unit) {
        talkBackOn()
        compose.setContent {
            AsTheAppDoes(fontScale) {
                StarTheme(StarThemeName.CLASSIC, familyFace = false, arabic = rtl) {
                    Box(Modifier.fillMaxSize().background(StarColors.canvas)) {
                        val chat = remember {
                            ChatModel(LongChat(), CoroutineScope(Dispatchers.Unconfined), { 0L }) { }.also { runBlocking { it.refreshList(); prepare(it) } }
                        }
                        ChatContent(PaddingValues(0.dp), chat, ChatView(reads = true, canWrite = true, zone = ZONE, polling = false))
                    }
                }
            }
        }
        compose.waitForIdle()
        val first = spoken()
        val barWords = string(if (bar) R.string.chat_send else R.string.chat_cant_send)
        assertTrue(first.any { it.words.contains(barWords) }, "$where: the bar is read (\"$barWords\"): ${first.map { it.words }}")
        val problems = orderProblems(where, first, rtl).toMutableList()
        var down = 0
        while (down < MAX_PAGES && scroll(down = true)) problems += orderProblems("$where (page ${++down + 1})", spoken(), rtl)
        var up = 0
        while (up < MAX_PAGES && scroll(down = false)) problems += orderProblems("$where (back up ${++up})", spoken(), rtl)
        if (where != "new message") assertTrue(down + up > 0, "$where: the conversation is long enough to page through")
        assertTrue(offTreeWithWords.isEmpty(), "$where: TalkBack is led to words outside the screen's tree: $offTreeWithWords")
        println("$where: $offTreeSeen links to a list item put aside for reuse (no words)")
        val distinct = problems.distinct()
        assertTrue(distinct.isEmpty(), "${distinct.size} problems:\n" + distinct.joinToString("\n"))
    }

    /** The page's stops. A stop the path links to outside the tree (a list's item put aside for reuse, D-191) must have
     * nothing to read: it is counted for the device round, never a word of it heard. */
    private fun spoken(): List<Spoken> {
        val path = compose.talkBackPath(compose.activity.window.decorView)
        path.offTree.filter { it.words.isNotBlank() }.forEach { offTreeWithWords += "\"${it.words}\" at ${it.bounds.toShortString()}" }
        offTreeSeen += path.offTree.size
        return path.order
    }

    private val offTreeWithWords = mutableListOf<String>()
    private var offTreeSeen = 0

    private fun string(id: Int) = compose.activity.resources.getString(id)

    /** Scrolls the page's list (a list, not the composer, which scrolls too at large text) one page; false at that end. */
    private fun scroll(down: Boolean): Boolean {
        val list = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.CollectionInfo), useUnmergedTree = true)
            .fetchSemanticsNodes().filter { it.config.getOrNull(SemanticsActions.ScrollBy) != null && !it.boundsInRoot.isEmpty }
            .maxByOrNull { it.boundsInRoot.height } ?: return false
        val range = list.config[SemanticsProperties.VerticalScrollAxisRange]
        if (if (down) range.value() >= range.maxValue() - 1f else range.value() <= 1f) return false
        compose.runOnIdle { list.config[SemanticsActions.ScrollBy].action?.invoke(0f, list.boundsInRoot.height * PAGE * if (down) 1 else -1) }
        compose.waitForIdle()
        return true
    }

    private companion object {
        const val MAX_PAGES = 40
        const val PAGE = 0.8f
    }
}

/** One long conversation with a made-up teacher about a made-up child; a send answers 404 (the neutral line). */
private class LongChat : ChatData {
    private val teacher = ChatPerson("staff-1", "Teacher One", "Class teacher")
    private val child = ChatChild("child-1", "Child One")
    private val thread = ChatThread(
        id = THREAD, state = ChatState.OPEN, with = teacher, child = child, lastMessageAt = "2026-12-14T15:20:00Z",
        lastMessage = ChatPreview("See you on Thursday.", mine = false), unread = 0,
    )
    private val messages = (1..MESSAGES).map { i ->
        ChatMessage(
            "m-$i", "Message $i about the reading book and the form for Thursday.", mine = i % 2 == 0,
            createdAt = "2026-12-14T%02d:%02d:00Z".format(8 + i / 60, i % 60), readAt = null,
        )
    }

    override suspend fun chats(): ApiResult<ChatList> = ApiResult.Ok(ChatList(listOf(thread), unread = 0, contacts = emptyList(), notice = NOTICE))

    override suspend fun chat(id: String, cursor: String?, before: String?): ApiResult<ChatConversation> =
        if (id != THREAD) ApiResult.Failed(ApiError.NotFound) else ApiResult.Ok(
            ChatConversation(
                id = THREAD, state = ChatState.OPEN, blockedByMe = false, with = teacher, child = child, messages = messages,
                cursor = "c-1", more = false, earliest = "2026-12-14T08:01:00Z", archived = false,
            ),
        )

    override suspend fun blockChat(id: String, block: Boolean): ApiResult<BlockResult> = ApiResult.Ok(BlockResult(ChatState.OPEN, blockedByMe = block))

    override suspend fun chatContacts(): ApiResult<ChatList> = ApiResult.Ok(ChatList(listOf(thread), unread = 0, contacts = listOf(CONTACT), notice = NOTICE))

    override suspend fun sendChat(body: String, to: ChatTarget): ApiResult<ChatSent> = ApiResult.Failed(ApiError.NotFound)
}

private val CONTACT = ChatContact("staff-1", "Teacher One", "Class teacher", ChatChild("child-1", "Child One"))
private const val THREAD = "chat-1"
private const val MESSAGES = 30
private const val DRAFT = "Thank you. Child One will bring the form back tomorrow."
private const val ZONE = "America/Toronto"
private const val NOTICE = "Messages are kept by the school and may be read by school leaders for safeguarding."

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class EnglishChatTalkBackOrderTest : ChatTalkBackOrderTest(rtl = false)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "ar-w412dp-h915dp-xhdpi")
class ArabicChatTalkBackOrderTest : ChatTalkBackOrderTest(rtl = true)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class EnglishLargeTextChatTalkBackOrderTest : ChatTalkBackOrderTest(rtl = false, fontScale = 2f)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "ar-w412dp-h915dp-xhdpi")
class ArabicLargeTextChatTalkBackOrderTest : ChatTalkBackOrderTest(rtl = true, fontScale = 2f)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w915dp-h412dp-land-xhdpi")
class EnglishSideOnChatTalkBackOrderTest : ChatTalkBackOrderTest(rtl = false)

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "ar-w915dp-h412dp-land-xhdpi")
class ArabicSideOnChatTalkBackOrderTest : ChatTalkBackOrderTest(rtl = true)
