package com.starucation.app

import com.starucation.app.ui.screens.EventsModel
import com.starucation.app.ui.screens.Load
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.EventCharge
import com.starucation.core.data.EventChild
import com.starucation.core.data.EventCounts
import com.starucation.core.data.EventList
import com.starucation.core.data.EventReplyResult
import com.starucation.core.data.EventResponse
import com.starucation.core.data.EventWindow
import com.starucation.core.data.EventsData
import com.starucation.core.data.ReleasedCharge
import com.starucation.core.data.SchoolEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The events screen's state: a reply updates the page and the list, a refusal shows, and a throw never crashes. */
class EventsModelTest {
    private fun event(id: String = "e1") = SchoolEvent(
        id = id, title = "Fair", description = "", place = "Hall", startsAt = "2027-01-10T16:00:00Z", endsAt = "2027-01-10T18:00:00Z",
        audience = "school", className = null, groupName = null, capacity = null, cancelledAt = null,
        counts = EventCounts(1, 0, 0), myResponse = null,
        children = listOf(EventChild("s1", "Child One", null, null), EventChild("s2", "Child Two", null, null)), fee = null,
    )

    private class Fake(var reply: () -> ApiResult<EventReplyResult>, val event: SchoolEvent) : EventsData {
        val windows = mutableListOf<EventWindow>()
        val replies = mutableListOf<Pair<String, EventResponse>>()
        override suspend fun events(window: EventWindow): ApiResult<EventList> {
            windows += window
            return ApiResult.Ok(EventList(listOf(event), truncated = false))
        }
        override suspend fun event(id: String): ApiResult<SchoolEvent> = if (id == event.id) ApiResult.Ok(event) else ApiResult.Failed(ApiError.NotFound)
        override suspend fun replyEvent(id: String, studentId: String, response: EventResponse): ApiResult<EventReplyResult> {
            replies += studentId to response
            return reply()
        }
    }

    private class Throwing : EventsData {
        override suspend fun events(window: EventWindow): ApiResult<EventList> = error("boom")
        override suspend fun event(id: String): ApiResult<SchoolEvent> = throw IllegalArgumentException("boom")
        override suspend fun replyEvent(id: String, studentId: String, response: EventResponse): ApiResult<EventReplyResult> = error("boom")
    }

    private fun model(source: EventsData, errors: MutableList<ApiError>) =
        EventsModel(source, CoroutineScope(Dispatchers.Unconfined), now = { 0L }) { errors += it }

    @Test
    fun aReplyUpdatesThatChildTheCountsAndTheList() = runBlocking {
        val result = EventReplyResult(
            EventResponse.GOING, EventCounts(2, 0, 0), "s2", EventCharge("INV-1", "open"), listOf(ReleasedCharge("INV-0", "void")),
        )
        val fake = Fake({ ApiResult.Ok(result) }, event())
        val errors = mutableListOf<ApiError>()
        val m = model(fake, errors)
        m.refreshList()
        m.open("e1")
        m.reply("s2", EventResponse.GOING)
        assertEquals(listOf("s2" to EventResponse.GOING), fake.replies)
        val page = (m.state.value.detail as Load.Ready).value
        assertEquals(EventCounts(2, 0, 0), page.counts)
        assertEquals(EventResponse.GOING, page.children[1].response)
        assertEquals("INV-1", page.children[1].charge?.invoiceNumber)
        assertNull("the other child is untouched", page.children[0].response)
        assertEquals(EventCounts(2, 0, 0), (m.state.value.list as Load.Ready).value.events.single().counts)
        assertEquals(listOf("INV-0"), m.state.value.released)
        assertNull(m.state.value.sending)
        assertTrue(errors.isEmpty())
    }

    @Test
    fun aRefusedReplyShowsAndChangesNothing() = runBlocking {
        val fake = Fake({ ApiResult.Failed(ApiError.Conflict("full")) }, event())
        val errors = mutableListOf<ApiError>()
        val m = model(fake, errors)
        m.open("e1")
        m.reply("s1", EventResponse.GOING)
        assertEquals(ApiError.Conflict("full"), m.state.value.replyProblem)
        assertNull((m.state.value.detail as Load.Ready).value.children[0].response)
        assertNull(m.state.value.sending)
        assertEquals(listOf<ApiError>(ApiError.Conflict("full")), errors)
    }

    @Test
    fun noReplyWithoutAnOpenEvent() = runBlocking {
        val fake = Fake({ error("must not be called") }, event())
        val m = model(fake, mutableListOf())
        m.reply("s1", EventResponse.GOING)
        assertTrue(fake.replies.isEmpty())
    }

    @Test
    fun closingDropsThePage() = runBlocking {
        val m = model(Fake({ error("unused") }, event()), mutableListOf())
        m.open("e1")
        m.close()
        assertNull(m.state.value.openId)
        assertEquals(Load.Loading, m.state.value.detail)
    }

    @Test
    fun theWindowChosenIsTheOneAsked() = runBlocking {
        val fake = Fake({ error("unused") }, event())
        val m = model(fake, mutableListOf())
        m.showWindow(EventWindow.PAST)
        assertEquals(EventWindow.PAST, m.state.value.window)
        assertEquals(listOf(EventWindow.PAST), fake.windows)
    }

    @Test
    fun aThrowingSourceShowsAProblem() = runBlocking {
        val errors = mutableListOf<ApiError>()
        val m = model(Throwing(), errors)
        m.refreshList()
        assertEquals(Load.Failed(ApiError.Unexpected), m.state.value.list)
        m.open("e1")
        assertEquals(Load.Failed(ApiError.Unexpected), m.state.value.detail)
        m.reply("s1", EventResponse.MAYBE)
        assertEquals(ApiError.Unexpected, m.state.value.replyProblem)
        assertEquals(3, errors.size)
    }
}
