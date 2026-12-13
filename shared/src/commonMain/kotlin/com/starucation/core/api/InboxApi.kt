package com.starucation.core.api

import com.starucation.core.data.MailFolder
import com.starucation.core.data.MailItem
import com.starucation.core.data.MailPage
import com.starucation.core.data.MailPerson
import com.starucation.core.json.arr
import com.starucation.core.json.bool
import com.starucation.core.json.int
import com.starucation.core.json.obj
import com.starucation.core.json.objects
import com.starucation.core.json.str
import com.starucation.core.json.strOrNull
import kotlinx.serialization.json.JsonObject

/**
 * The inbox route of contract v1 step 1.2 (feature `inbox`; wiring step 3d-4a): one page of a folder. The query holds
 * only the folder and the page; search text never travels in a URL, and the app sends none. Only the fields of
 * contract 21e0ab03 are read; others are ignored.
 */
class InboxApi(private val api: MobileApi) {

    /** `GET /api/v1/mobile/inbox?folder=&page=&pageSize=`. A page below 1 is never sent: it reads as invalid. */
    suspend fun page(token: String, folder: MailFolder, page: Int): ApiResult<MailPage> {
        if (page < 1) return ApiResult.Failed(ApiError.Invalid(null))
        return api.call(ContractV1.INBOX, token, query = query(folder, page), parse = ::parsePage)
    }

    companion object {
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
