package com.starucation.core.api

import com.starucation.core.data.MailFolder
import com.starucation.core.data.MailItem
import com.starucation.core.data.MailPage
import com.starucation.core.data.MailPerson
import com.starucation.core.data.MailRules
import com.starucation.core.data.MailSent
import com.starucation.core.expenses.ReceiptFile
import com.starucation.core.expenses.ReceiptLimits
import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.arr
import com.starucation.core.json.bool
import com.starucation.core.json.boolOrFalse
import com.starucation.core.json.int
import com.starucation.core.json.obj
import com.starucation.core.json.objects
import com.starucation.core.json.str
import com.starucation.core.json.strOrNull
import com.starucation.core.net.FilePart
import com.starucation.core.net.Multipart
import com.starucation.core.net.MultipartBody
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The inbox routes of contract v1 step 1.2 (feature `inbox`; wiring steps 3d-4a and 3d-4b): one page of a folder, and
 * a reply. The query holds only the folder and the page; search text never travels in a URL, and the app sends none.
 * Only the fields of contract 21e0ab03 are read; others are ignored.
 */
class InboxApi(private val api: MobileApi) {

    /** `GET /api/v1/mobile/inbox?folder=&page=&pageSize=`. A page below 1 is never sent: it reads as invalid. */
    suspend fun page(token: String, folder: MailFolder, page: Int): ApiResult<MailPage> {
        if (page < 1) return ApiResult.Failed(ApiError.Invalid(null))
        return api.call(ContractV1.INBOX, token, query = query(folder, page), parse = ::parsePage)
    }

    /**
     * `POST /api/v1/mobile/inbox` with exactly `{ body, parentId }`: no recipients, subject or reply-all. Without [files]
     * it goes as JSON; with them (step 1.6) as `multipart/form-data`, that object as JSON text in a `payload` field and one
     * `file` part for each file, named `attachment.<ext>`, never the person's file name. A body that is empty or over the
     * contract's limit, an empty parent, or files over the contract's count or total are never sent: they read as
     * invalid. Never retried (a POST is not idempotent). Any 2xx is a sent message, even when its answer cannot be read.
     */
    suspend fun reply(token: String, parentId: String, body: String, files: List<ReceiptFile> = emptyList()): ApiResult<MailSent> {
        val json = replyBody(parentId, body) ?: return ApiResult.Failed(ApiError.Invalid(null))
        if (files.isEmpty()) return api.call(ContractV1.INBOX_SEND, token, body = json, unreadable = MailSent.UNREADABLE, parse = ::parseSent)
        val upload = replyUpload(json, files) ?: return ApiResult.Failed(ApiError.Invalid(null))
        return api.upload(ContractV1.INBOX_SEND, token, upload, unreadable = MailSent.UNREADABLE, parse = ::parseSent)
    }

    companion object {
        /** The multipart body for [json] and [files], or null when the files break the contract's count or total. */
        fun replyUpload(json: String, files: List<ReceiptFile>): MultipartBody? {
            if (files.size > ReceiptLimits.INBOX_MAX_FILES || !ReceiptLimits.INBOX.fitsTogether(files)) return null
            return Multipart.form("payload", json, "file", files.map { FilePart(it.type.attachmentName, it.type.mime, it.bytes) })
        }

        /** The request body, or null when it must not be sent. */
        fun replyBody(parentId: String, body: String): String? {
            val text = MailRules.body(body) ?: return null
            if (parentId.isBlank()) return null
            return buildJsonObject {
                put("body", text)
                put("parentId", parentId)
            }.toString()
        }

        /**
         * 201 `{ id, recipients }`, plus `flagged`, `heldFromGuardian` and `notice` when the school's review flagged it.
         * Each field is read on its own: one of the wrong shape marks the answer unreadable but never drops the others,
         * so a notice is kept whenever it is a string.
         */
        fun parseSent(o: JsonObject): MailSent {
            var readable = true
            fun <T> read(field: () -> T): T? =
                try {
                    field()
                } catch (ignored: JsonShapeException) {
                    readable = false
                    null
                }
            val id = read { o.str("id") }
            val recipients = read { o.int("recipients") }
            val flagged = read { o.boolOrFalse("flagged") } ?: false
            val held = read { o.boolOrFalse("heldFromGuardian") } ?: false
            val notice = read { o.strOrNull("notice") }
            return MailSent(id, recipients, flagged, held, notice, readable)
        }

        fun query(folder: MailFolder, page: Int) = "folder=${folder.wire}&page=$page&pageSize=${MailFolder.PAGE_SIZE}"

        fun parsePage(o: JsonObject) = MailPage(
            items = o.arr("items").objects().map(::parseItem),
            total = o.int("total"),
            unread = o.int("unread"),
            page = o.int("page"),
            pageSize = o.int("pageSize"),
        )

        fun parseItem(o: JsonObject) = MailItem(
            id = o.str("id"),
            mailId = o.str("mailId"),
            subject = o.str("subject"),
            preview = o.str("preview"),
            sender = parsePerson(o.obj("sender")),
            recipients = o.arr("recipients").objects().map(::parsePerson),
            recipientCount = o.int("recipientCount"),
            recipientsWithheld = o.bool("recipientsWithheld"),
            createdAt = o.str("createdAt"),
            readAt = o.strOrNull("readAt"),
            starred = o.bool("starred"),
            archived = o.bool("archived"),
            replyCount = o.int("replyCount"),
            isSystem = o.bool("isSystem"),
            parentId = o.strOrNull("parentId"),
        )

        private fun parsePerson(o: JsonObject) = MailPerson(o.str("id"), o.str("name"), o.str("role"))
    }
}
