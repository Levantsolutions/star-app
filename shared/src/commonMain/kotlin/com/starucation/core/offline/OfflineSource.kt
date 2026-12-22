package com.starucation.core.offline


import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.MobileApi
import com.starucation.core.capability.Module
import com.starucation.core.data.Lesson
import com.starucation.core.data.SchoolDataSource
import com.starucation.core.data.TodayItem
import com.starucation.core.data.TodaySnapshot
import com.starucation.core.json.arrOrEmpty
import com.starucation.core.json.int
import com.starucation.core.json.intOrNull
import com.starucation.core.json.long
import com.starucation.core.json.objOrNull
import com.starucation.core.json.objects
import com.starucation.core.json.parseObject
import com.starucation.core.json.str
import com.starucation.core.json.strOrNull
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Money
import com.starucation.core.model.NotificationItem
import com.starucation.core.model.NotificationPage
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The limited offline cache (prompt section 18): the last Today snapshot and the first page of notifications
 * (at most 50). The platform stores it encrypted (SecureStore) and wipes it on sign-out and on school change.
 */
interface OfflineStore {
    fun read(name: String): String?
    fun write(name: String, value: String)
    fun clear()
}

/**
 * Where the offline store's work runs. The core has no thread library, so the phone supplies one that moves the work
 * to its IO threads (PERF-6); [Here] runs it where the caller is (tests, and any platform without one).
 */
interface StoreThread {
    suspend fun <T> run(block: () -> T): T

    object Here : StoreThread {
        override suspend fun <T> run(block: () -> T): T = block()
    }
}

/**
 * Reading works offline: when the phone has no connection, Today and the notifications list come from the
 * last saved copy and [savedAt] tells the screen how old it is ("Last updated 09:40"). Only reading: signing,
 * paying, approving and every other action always go to [inner] and fail plainly when offline; nothing is
 * queued or retried. Only an offline answer falls back to the copy; a refusal (signed out, forbidden) never does.
 */
class OfflineSource(
    private val inner: SchoolDataSource,
    private val store: OfflineStore,
    /** Where the store's encrypt, write, read and decrypt run: off the main thread on the phone (PERF-6). */
    private val io: StoreThread = StoreThread.Here,
    private val now: () -> Long,
) : SchoolDataSource by inner {

    /** When the copy now on screen was saved, or null while the app is showing live data. */
    var savedAt: Long? = null
        private set

    override suspend fun today(childId: String?): ApiResult<TodaySnapshot> {
        val name = "today:" + (childId ?: "-")
        val live = inner.today(childId)
        // The last Today shown is also kept as the latest, so a cold start with no network (no child chosen yet, the
        // children list not read) still shows it (STATE-1).
        if (live is ApiResult.Ok) io.run { store.write(LATEST_TODAY, OfflineCodec.stamp(now(), OfflineCodec.encodeToday(live.value))) }
        val fallback = if (childId == null) LATEST_TODAY else name
        return readThrough(name, live, OfflineCodec::encodeToday, OfflineCodec::decodeToday, fallback)
    }

    override suspend fun notifications(before: String?, limit: Int, unreadOnly: Boolean): ApiResult<NotificationPage> {
        val live = inner.notifications(before, limit, unreadOnly)
        // Only the first page of the full list is kept, and never more than the last 50.
        if (before != null || unreadOnly) return live
        return readThrough(
            "notifications", live, { OfflineCodec.encodeNotifications(it, MAX_NOTIFICATIONS) }, OfflineCodec::decodeNotifications,
        )
    }

    private suspend fun <T> readThrough(
        name: String, live: ApiResult<T>, encode: (T) -> String, decode: (String) -> T, offlineName: String = name,
    ): ApiResult<T> =
        when {
            live is ApiResult.Ok -> {
                io.run { store.write(name, OfflineCodec.stamp(now(), encode(live.value))) }
                savedAt = null
                live
            }
            live is ApiResult.Failed && live.error is ApiError.Offline -> {
                val (saved, value) = io.run {
                    val saved = store.read(offlineName)?.let { runCatching { OfflineCodec.unstamp(it) }.getOrNull() }
                    saved to saved?.let { runCatching { decode(it.second) }.getOrNull() }
                }
                // No copy for this one: the time of another one shown before is not left behind (STATE-13).
                if (saved == null || value == null) { savedAt = null; live } else { savedAt = saved.first; ApiResult.Ok(value) }
            }
            else -> live
        }

    /** Sign-out and school change: nothing saved stays behind. */
    fun wipe() {
        store.clear()
        savedAt = null
    }

    companion object {
        const val MAX_NOTIFICATIONS = 50
        private const val LATEST_TODAY = "today:latest"
    }
}

/** Plain JSON for the saved copies: only the fields the screens show. */
internal object OfflineCodec {
    fun stamp(at: Long, body: String): String = buildJsonObject {
        put("savedAt", at)
        put("body", body)
    }.toString()

    fun unstamp(text: String): Pair<Long, String> = parseObject(text).let { it.long("savedAt") to it.str("body") }

    fun encodeToday(t: TodaySnapshot): String = buildJsonObject {
        put("date", t.date.iso())
        put("items", buildJsonArray {
            t.items.forEach { i ->
                add(buildJsonObject {
                    put("kind", i.kind.name)
                    put("id", i.id)
                    put("title", i.title)
                    i.detail?.let { put("detail", it) }
                    put("count", i.count)
                    i.due?.let { put("due", it.iso()) }
                    i.amount?.let { put("amount", buildJsonObject { put("minor", it.minor); put("currency", it.currency) }) }
                    put("target", i.target.key)
                })
            }
        })
        put("lessons", buildJsonArray {
            t.lessons.forEach { l ->
                add(buildJsonObject {
                    put("start", l.start); put("end", l.end); put("subject", l.subject)
                    l.room?.let { put("room", it) }
                    l.teacher?.let { put("teacher", it) }
                })
            }
        })
    }.toString()

    fun decodeToday(text: String): TodaySnapshot {
        val o = parseObject(text)
        return TodaySnapshot(
            date = CalendarDate.parse(o.str("date")),
            items = o.arrOrEmpty("items").objects().map { i ->
                TodayItem(
                    kind = TodayItem.Kind.valueOf(i.str("kind")),
                    id = i.str("id"),
                    title = i.str("title"),
                    detail = i.strOrNull("detail"),
                    count = i.intOrNull("count") ?: 1,
                    due = i.strOrNull("due")?.let(CalendarDate::parse),
                    amount = i.objOrNull("amount")?.let { Money(it.long("minor"), it.str("currency")) },
                    target = Module.entries.first { it.key == i.str("target") },
                )
            },
            lessons = o.arrOrEmpty("lessons").objects().map { l ->
                Lesson(l.str("start"), l.str("end"), l.str("subject"), l.strOrNull("room"), l.strOrNull("teacher"))
            },
        )
    }

    fun encodeNotifications(p: NotificationPage, max: Int): String = buildJsonObject {
        put("unread", p.unread)
        put("items", buildJsonArray {
            p.items.take(max).forEach { n ->
                add(buildJsonObject {
                    put("id", n.id); put("type", n.type); put("body", n.body)
                    n.link?.let { put("link", it) }
                    n.readAt?.let { put("readAt", it) }
                    put("createdAt", n.createdAt)
                    n.route?.let { r -> put("route", buildJsonObject { put("screen", r.screen); r.id?.let { put("id", it) } }) }
                })
            }
        })
    }.toString()

    fun decodeNotifications(text: String): NotificationPage {
        val o: JsonObject = parseObject(text)
        return NotificationPage(
            items = o.arrOrEmpty("items").objects().map { n ->
                NotificationItem(
                    n.str("id"), n.str("type"), n.str("body"), n.strOrNull("link"), n.strOrNull("readAt"), n.str("createdAt"),
                    // Read back through the same checks as a live answer, so the saved copy can open nothing a live one could not.
                    route = MobileApi.parseNotificationRoute(n["route"]),
                )
            },
            unread = o.int("unread"),
            // The saved copy has no next page: older notifications need the connection.
            next = null,
        )
    }
}
