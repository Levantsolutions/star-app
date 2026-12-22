package com.starucation.core.api

import com.starucation.core.data.ChatTarget
import com.starucation.core.data.MailContact
import com.starucation.core.data.MailFolder
import com.starucation.core.data.MailGroup
import com.starucation.core.data.NewMail
import com.starucation.core.data.SignValue
import com.starucation.core.data.StrokePoint
import com.starucation.core.expenses.ReceiptFile
import com.starucation.core.expenses.ReceiptType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test

/**
 * Robustness of the chat, inbox and signing answers (F2). Bodies from ChatApiTest, ChatSendTest, InboxApiTest,
 * InboxRecipientsTest, InboxAttachmentsTest and SigningApiTest. The signing document is a PDF, not JSON, and has no
 * fuzz test here.
 */
class ParserFuzzMessagesTest {

    // ---- chat ----------------------------------------------------------------------------------

    private val person = """{"id":"s1","name":"Teacher One","role":"Teacher","email":"x"}"""
    private val child = """{"id":"c1","name":"Child One","grade":"5"}"""
    private val row = """{"id":"t1","state":"open","with":$person,"child":$child,"lastMessageAt":"2026-12-10T15:00:00Z",
        "lastMessage":{"body":"See you then","mine":false},"unread":2,"flagged":true}"""
    private val list = """{"threads":[$row],"unread":2,"notice":"Conversations are monitored by the school."}"""
    private val contacts = """{"threads":[],"unread":0,"contacts":[{"id":"s1","name":"Teacher One","role":"Class teacher",
        "child":{"id":"c1","name":"Child One"},"email":"x"},{"id":"s2","name":"Office","role":"School office","child":null}],"notice":"Monitored."}"""
    private fun message(id: String, body: String) =
        """{"id":"$id","body":"$body","mine":false,"createdAt":"2026-12-10T15:00:00Z","readAt":null,"senderId":"s1","flagged":true}"""
    private val thread = """{"id":"t1","state":"open","blockedByMe":false,"with":$person,"child":$child,
        "messages":[${message("m1", "Hello")},${message("m2", "Message removed")}],
        "cursor":"cur-1","more":true,"earliest":"m1","archived":false,"screening":"none"}"""
    private val blocked = """{"state":"closed","blockedByMe":true}"""
    private val chatSent =
        """{"message":{"id":"m9","body":"See you then","mine":true,"createdAt":"2026-12-14T15:00:00Z","readAt":null,"flagged":false},"threadId":"t1","cursor":"cur-9"}"""

    @Test fun chatList() = fuzz("chat", list) { ChatApi(it).list("tok", contacts = false) }

    @Test fun chatContacts() = fuzz("chat?contacts=1", contacts) { ChatApi(it).list("tok", contacts = true) }

    @Test fun chatThread() = fuzz("chat/{id}", thread) { ChatApi(it).thread("tok", "t1", null, null) }

    @Test fun chatBlock() = fuzz("chat/{id}/block", blocked) { ChatApi(it).block("tok", "t1", true) }

    @Test fun chatSend() {
        fuzz("chat send (reply)", chatSent) { ChatApi(it).send("tok", "See you then", ChatTarget.Reply("t1")) }
        fuzz("chat send (new)", chatSent) { ChatApi(it).send("tok", "Hello", ChatTarget.New("s1", "c1")) }
    }

    // ---- inbox ---------------------------------------------------------------------------------

    private val item = """{"id":"r1","mailId":"m1","subject":"Trip letter","preview":"Please read the letter",
        "sender":{"id":"u1","name":"Teacher One","role":"TEACHER"},"recipients":[{"id":"g1","name":"Guardian One","role":"GUARDIAN"}],
        "recipientCount":1,"recipientsWithheld":false,"createdAt":"2026-12-10T09:00:00Z","readAt":null,"starred":true,
        "archived":false,"replyCount":2,"isSystem":false,"parentId":null}"""
    private val page = """{"items":[$item],"total":1,"unread":1,"page":1,"pageSize":25}"""
    private val flagged = """{"id":"m9","recipients":1,"flagged":true,"heldFromGuardian":true,
        "notice":"  Thank you. The school's safeguarding lead will read this message first.\nThey may contact you.  "}"""
    private val directory = """{"users":[{"id":"u1","name":"Teacher One","role":"TEACHER","roleLabel":"Teacher"},
        {"id":"u2","name":"Child One","role":"STUDENT","roleLabel":"Student"}],
        "groups":[{"id":"class-guardians:c1","label":"Guardians of Class One","count":24},{"id":"class:c1","label":"Class One","count":25}],
        "readOnly":false,"monitored":false,"staffScreened":true}"""
    private val pdf = "%PDF-1.4 made up".encodeToByteArray()
    private val mail = NewMail(listOf(MailContact("u1", "Teacher One", "TEACHER", "Teacher")),
        listOf(MailGroup("class-guardians:c1", "Guardians of Class One", 24)), "Trip", "Hi")

    @Test fun inboxPage() = fuzz("inbox", page) { InboxApi(it).page("tok", MailFolder.INBOX, 1) }

    @Test fun inboxRecipients() = fuzz("inbox/recipients", directory) { InboxApi(it).recipients("tok") }

    @Test fun inboxReply() {
        fuzz("inbox reply (json)", flagged) { InboxApi(it).reply("tok", "m1", "Thank you, we will be there.") }
        fuzz("inbox reply (multipart)", flagged) { InboxApi(it).reply("tok", "m1", "Hi", listOf(ReceiptFile(pdf, ReceiptType.PDF))) }
    }

    @Test fun inboxSend() {
        fuzz("inbox send (json)", flagged) { InboxApi(it).send("tok", mail) }
        fuzz("inbox send (multipart)", flagged) { InboxApi(it).send("tok", mail, listOf(ReceiptFile(pdf, ReceiptType.PDF))) }
    }

    // ---- signing -------------------------------------------------------------------------------

    private fun item(id: String, state: String) =
        """{"id":"$id","title":"Trip consent","status":"SENT","state":"$state","turn":true,"senderName":"Teacher One",
        "documentTitle":"Trip form","sentAt":"2026-12-01T09:00:00Z","expiresAt":null,"completedAt":null,"email":"x","certificate":"y"}"""

    private val sig = """{"id":"f1","type":"SIGNATURE","page":1,"x":10,"y":80,"width":30,"height":5,"required":true,"label":null,"value":null,"completedAt":null}"""
    private val text = """{"id":"f2","type":"TEXT","page":2,"x":10,"y":20,"width":30,"height":5,"required":false,"label":"Note","value":null,"completedAt":null}"""
    private val date = """{"id":"f3","type":"DATE","page":2,"x":50,"y":80,"width":20,"height":5,"required":true,"label":null,"value":null,"completedAt":null}"""
    private val box = """{"id":"f4","type":"CHECKBOX","page":1,"x":5,"y":5,"width":3,"height":3,"required":true,"label":"I agree","value":null,"completedAt":null}"""
    private val done = """{"id":"f5","type":"TEXT","page":1,"x":5,"y":5,"width":3,"height":3,"required":true,"label":"Done","value":"Answered","completedAt":"2026-12-01T09:00:00Z"}"""

    private fun session(fields: String, state: String = "ready", turn: Boolean = true) =
        """{"session":{"state":"$state","turn":$turn,"today":"2026-12-14","documentUrl":"/api/v1/mobile/signing/e1/document",
        "envelope":{"id":"e1","title":"Trip consent","message":"Please sign","status":"SENT","pageCount":2,
          "pages":[{"width":612,"height":792},{"width":612,"height":792}],"sentAt":"2026-12-01T09:00:00Z","expiresAt":null,
          "completedAt":null,"senderName":"Teacher One","documentTitle":"Trip form","fileName":"trip.pdf","voidReason":null,"school":"z"},
        "signer":{"id":"s1","name":"Guardian One","role":"SIGNER","orderIndex":0,"status":"VIEWED","viewedAt":null,"signedAt":null,
          "declinedAt":null,"declineReason":null,"email":"x","ip":"y"},
        "fields":[$fields],
        "waitingFor":[{"name":"Teacher One","role":"APPROVER","status":"PENDING","email":"x"}],"audit":[]}}"""

    private val fields = listOf(sig, text, date, box, done)
    private fun fieldsFirst(i: Int) = (listOf(fields[i]) + fields.filterIndexed { j, _ -> j != i }).joinToString(",")

    private val drawn = SignValue.Drawn(300.0, 100.0, listOf(listOf(StrokePoint(1.234, 2.0, 0), StrokePoint(3.0, 4.567, 16))))

    @Test fun signingList() = fuzz("signing", """{"items":[${item("e1", "ready")},${item("e2", "signed")}],"truncated":true}""") {
        SigningApi(it).list("tok")
    }

    @Test fun signingSession() = fields.indices.forEach { i ->
        fuzz("signing/{id} (field $i first)", session(fieldsFirst(i))) { SigningApi(it).session("tok", "e1") }
    }

    @Test fun signingSign() {
        val open = SigningApi.parseSession(Json.parseToJsonElement(session("$sig,$text,$date,$box")).jsonObject["session"]!!.jsonObject)
        val values = mapOf("f1" to drawn, "f4" to SignValue.Checked, "f2" to SignValue.Text("  Back at 4  "))
        fuzz("signing/{id}/sign", session("$sig,$text,$date,$box", state = "signed", turn = false)) {
            SigningApi(it).sign("tok", "e1", open, values)
        }
    }
}
