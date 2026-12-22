package com.starucation.app.screenshots

import android.app.Application
import android.content.res.Configuration
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.starucation.app.ui.screens.ChatContent
import com.starucation.app.ui.screens.ChatModel
import com.starucation.app.ui.screens.ChatView
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.app.withLatinDigits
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Guardian chat in real mode (wiring step 8a, D-094): the conversations, one conversation, one the guardian blocked,
 * and a closed one with the neutral line. Wiring step 8b (D-095): the composer with a draft, the contact picker, writing
 * to a contact, "Not sent" and the neutral line after a 404. Made-up staff and children only. English and Arabic, light and dark, and at
 * 200% text. Nothing polls here: the model reads once before the screen draws.
 */
abstract class ChatScreenshots(private val lang: String) {
    @get:Rule
    val compose = createComposeRule()

    private val arabic = lang == "ar"

    private fun shot(name: String, dark: Boolean, fontScale: Float, content: @Composable () -> Unit) {
        compose.setContent {
            AsTheAppDoes(fontScale) {
                StarTheme(StarThemeName.CLASSIC, familyFace = false, arabic = arabic, dark = dark) {
                    Box(Modifier.fillMaxSize().background(StarColors.canvas)) { content() }
                }
            }
        }
        compose.waitForIdle()
        val suffix = (if (fontScale > 1f) "_text200" else "") + (if (dark) "_dark" else "")
        compose.onRoot().captureRoboImage("src/test/screenshots/${name}${suffix}_$lang.png")
    }

    /** Arabic shows Western digits, as in the app. */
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

    private fun chatScreen(
        name: String, dark: Boolean, fontScale: Float, open: String? = null, sendError: ApiError? = null, unreadable: Boolean = false, then: (ChatModel) -> Unit = {},
    ) =
        shot(name, dark, fontScale) {
            val chat = remember {
                ChatModel(ShotChats(sendError, unreadable), CoroutineScope(Dispatchers.Unconfined), { 0L }) { }.also {
                    runBlocking {
                        it.refreshList()
                        if (open != null) {
                            it.open(open)
                            it.refreshThread()
                        }
                    }
                    then(it)
                }
            }
            ChatContent(PaddingValues(0.dp), chat, ChatView(reads = true, canWrite = true, zone = ZONE, polling = false))
        }

    private fun listShot(dark: Boolean = false, fontScale: Float = 1f) = chatScreen("real_chat_list", dark, fontScale)
    @Test fun list() = listShot()
    @Test fun listDark() = listShot(dark = true)
    @Test fun listText200() = listShot(fontScale = 2f)

    private fun threadShot(dark: Boolean = false, fontScale: Float = 1f) = chatScreen("real_chat_thread", dark, fontScale, TEACHER)
    @Test fun thread() = threadShot()
    @Test fun threadDark() = threadShot(dark = true)
    @Test fun threadText200() = threadShot(fontScale = 2f)

    /** The guardian blocked this conversation: the line says so, with Unblock. */
    private fun blockedShot(dark: Boolean = false, fontScale: Float = 1f) = chatScreen("real_chat_blocked", dark, fontScale, OFFICE)
    @Test fun blocked() = blockedShot()
    @Test fun blockedDark() = blockedShot(dark = true)
    @Test fun blockedText200() = blockedShot(fontScale = 2f)

    /** A closed conversation: the same neutral line as a staff block or a restricted link. */
    private fun closedShot(dark: Boolean = false, fontScale: Float = 1f) = chatScreen("real_chat_closed", dark, fontScale, CLOSED)
    @Test fun closed() = closedShot()
    @Test fun closedDark() = closedShot(dark = true)
    @Test fun closedText200() = closedShot(fontScale = 2f)

    /** Wiring step 8b: the composer under a conversation, with a draft, the monitoring line above it and the count. */
    private fun draftShot(dark: Boolean = false, fontScale: Float = 1f) =
        chatScreen("real_chat_composer", dark, fontScale, TEACHER) { it.composer.edit(DRAFT) }
    @Test fun composer() = draftShot()
    @Test fun composerDark() = draftShot(dark = true)
    @Test fun composerText200() = draftShot(fontScale = 2f)

    /** "New message": the contacts the platform lists, each with their role and the child, or the office. */
    private fun pickerShot(dark: Boolean = false, fontScale: Float = 1f) =
        chatScreen("real_chat_contacts", dark, fontScale) { it.composer.pick() }
    @Test fun contacts() = pickerShot()
    @Test fun contactsDark() = pickerShot(dark = true)
    @Test fun contactsText200() = pickerShot(fontScale = 2f)

    /** Writing to one contact: the same composer, monitoring line and count. */
    private fun composeShot(dark: Boolean = false, fontScale: Float = 1f) =
        chatScreen("real_chat_compose", dark, fontScale) {
            it.composer.pick()
            it.composer.choose(TEACHER_CONTACT)
            it.composer.edit(DRAFT)
        }
    @Test fun compose() = composeShot()
    @Test fun composeDark() = composeShot(dark = true)
    @Test fun composeText200() = composeShot(fontScale = 2f)

    /** The answer never came and the message is not in the conversation: "Not sent", and the draft stays. */
    private fun notSentShot(dark: Boolean = false, fontScale: Float = 1f) =
        chatScreen("real_chat_not_sent", dark, fontScale, TEACHER, sendError = ApiError.Offline) {
            it.composer.edit(DRAFT)
            it.composer.send()
        }
    @Test fun notSent() = notSentShot()
    @Test fun notSentDark() = notSentShot(dark = true)
    @Test fun notSentText200() = notSentShot(fontScale = 2f)

    /** The answer never came and the check could not read the conversation either: "couldn't confirm", and the draft stays. */
    private fun unconfirmedShot(dark: Boolean = false, fontScale: Float = 1f) =
        chatScreen("real_chat_unconfirmed", dark, fontScale, TEACHER, sendError = ApiError.Offline, unreadable = true) {
            it.composer.edit(DRAFT)
            it.composer.send()
        }
    @Test fun unconfirmed() = unconfirmedShot()
    @Test fun unconfirmedDark() = unconfirmedShot(dark = true)
    @Test fun unconfirmedText200() = unconfirmedShot(fontScale = 2f)

    /** A 404 on send: the neutral line in place of the composer, the same words for every reason. */
    private fun cantSendShot(dark: Boolean = false, fontScale: Float = 1f) =
        chatScreen("real_chat_cant_send", dark, fontScale, TEACHER, sendError = ApiError.NotFound) {
            it.composer.edit(DRAFT)
            it.composer.send()
        }
    @Test fun cantSend() = cantSendShot()
    @Test fun cantSendDark() = cantSendShot(dark = true)
    @Test fun cantSendText200() = cantSendShot(fontScale = 2f)
}

/**
 * Made-up conversations: a teacher about Child One, the office about no child (blocked by the guardian), and a closed
 * one. A send answers [sendError] when given, else lands.
 */
private class ShotChats(private val sendError: ApiError?, private val unreadable: Boolean = false) : ChatData {
    // After a send, with [unreadable], every read of a conversation fails (the check after an uncertain answer).
    private var tried = false
    private val teacher = ChatPerson("staff-1", "Teacher One", "Class teacher")
    private val office = ChatPerson("staff-2", "Office", "School office")
    private val childOne = ChatChild("child-1", "Child One")
    private val childTwo = ChatChild("child-2", "Child Two")
    private val contacts = listOf(
        TEACHER_CONTACT,
        ChatContact("staff-3", "Teacher Two", "Class teacher", childTwo),
        ChatContact("staff-2", "Office", "School office", childOne),
        ChatContact("staff-2", "Office", "School office", null),
    )

    private val threads = listOf(
        ChatThread(
            id = TEACHER, state = ChatState.OPEN, with = teacher, child = childOne, lastMessageAt = "2026-12-14T15:20:00Z",
            lastMessage = ChatPreview("See you at the parents' evening on Thursday.", mine = false), unread = 2,
        ),
        ChatThread(
            id = OFFICE, state = ChatState.OPEN, with = office, child = null, lastMessageAt = "2026-12-10T14:05:00Z",
            lastMessage = ChatPreview("Thank you, that is sorted now.", mine = true), unread = 0,
        ),
        ChatThread(
            id = CLOSED, state = ChatState.CLOSED, with = teacher, child = childTwo, lastMessageAt = "2026-11-28T16:45:00Z",
            lastMessage = null, unread = 0,
        ),
    )

    private val messages = listOf(
        ChatMessage("m-1", "Good morning. Child One left a reading book in class.", mine = false, createdAt = "2026-12-14T14:02:00Z", readAt = null),
        ChatMessage("m-2", "Thank you, we will pick it up after school.", mine = true, createdAt = "2026-12-14T14:30:00Z", readAt = "2026-12-14T14:40:00Z"),
        ChatMessage("m-3", "Message removed", mine = false, createdAt = "2026-12-14T15:00:00Z", readAt = null),
        ChatMessage("m-4", "See you at the parents' evening on Thursday.", mine = false, createdAt = "2026-12-14T15:20:00Z", readAt = null),
    )

    override suspend fun chats(): ApiResult<ChatList> =
        ApiResult.Ok(ChatList(threads, unread = 2, contacts = emptyList(), notice = NOTICE))

    override suspend fun chat(id: String, cursor: String?, before: String?): ApiResult<ChatConversation> {
        if (unreadable && tried) return ApiResult.Failed(ApiError.Offline)
        val t = threads.firstOrNull { it.id == id } ?: return ApiResult.Failed(ApiError.NotFound)
        return ApiResult.Ok(
            ChatConversation(
                id = t.id, state = t.state, blockedByMe = id == OFFICE, with = t.with, child = t.child,
                messages = if (id == TEACHER) messages else messages.take(2), cursor = "c-1", more = id == TEACHER,
                earliest = "2026-12-14T14:02:00Z", archived = false,
            ),
        )
    }

    override suspend fun blockChat(id: String, block: Boolean): ApiResult<BlockResult> =
        ApiResult.Ok(BlockResult(ChatState.OPEN, blockedByMe = block))

    override suspend fun chatContacts(): ApiResult<ChatList> =
        ApiResult.Ok(ChatList(threads, unread = 2, contacts = contacts, notice = NOTICE))

    override suspend fun sendChat(body: String, to: ChatTarget): ApiResult<ChatSent> {
        tried = true
        sendError?.let { return ApiResult.Failed(it) }
        val message = ChatMessage("m-9", body, mine = true, createdAt = "2026-12-14T15:30:00Z", readAt = null)
        return ApiResult.Ok(ChatSent(message, TEACHER, "c-2"))
    }
}

private val TEACHER_CONTACT = ChatContact("staff-1", "Teacher One", "Class teacher", ChatChild("child-1", "Child One"))
private const val DRAFT = "Thank you. Child One will bring the form back tomorrow."
private const val TEACHER = "chat-1"
private const val OFFICE = "chat-2"
private const val CLOSED = "chat-3"
private const val ZONE = "America/Toronto"
private const val NOTICE = "Messages are kept by the school and may be read by school leaders for safeguarding."

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class EnglishChatScreenshots : ChatScreenshots("en")

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "ar-w412dp-h915dp-xhdpi")
class ArabicChatScreenshots : ChatScreenshots("ar")
