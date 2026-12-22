package com.starucation.core.data

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.EventsApi
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.capability.KillSwitches
import com.starucation.core.capability.PlatformFeatures

/** The capability answer [PlatformSource] last read, shared with the parts it hands whole features to. */
class CapabilityHolder {
    private var given: CapabilityAnswer = CapabilityAnswer.contractV1Only()

    /** The app config's kill switches: every data call reads the answer under them (SEC-1). */
    var killSwitches: KillSwitches = KillSwitches.NONE

    /** The answer every gate reads: the platform's answer under [killSwitches]. Setting it stores the answer as given. */
    var value: CapabilityAnswer
        get() = killSwitches.apply(given)
        set(v) { given = v }
}

/**
 * Events in real mode (step 1.2, feature `events`). Reading needs the answer to list `events`; a reply needs it for
 * writing. Without it nothing is sent and the area stays hidden.
 */
class PlatformEvents(
    private val api: EventsApi,
    private val token: () -> String,
    private val answers: CapabilityHolder,
) : EventsData {
    override suspend fun events(window: EventWindow): ApiResult<EventList> =
        if (answers.value.has(PlatformFeatures.EVENTS)) api.events(token(), window) else ApiResult.Failed(ApiError.NotOpenToApp)

    override suspend fun event(id: String): ApiResult<SchoolEvent> =
        if (answers.value.has(PlatformFeatures.EVENTS)) api.event(token(), id) else ApiResult.Failed(ApiError.NotOpenToApp)

    override suspend fun replyEvent(id: String, studentId: String, response: EventResponse): ApiResult<EventReplyResult> =
        if (answers.value.canWrite(PlatformFeatures.EVENTS)) api.reply(token(), id, studentId, response)
        else ApiResult.Failed(ApiError.NotOpenToApp)
}
