package com.starucation.core.data

import com.starucation.core.api.ApiResult

/**
 * Raising a safeguarding concern (journey 14.7), open to every role. The concern goes to the school's designated
 * safeguarding lead; nothing of it is kept on the phone, in a log, a notification or a file name, whether it is
 * sent or not.
 */
interface ConcernsData {
    /** Sends one concern. The text must pass [ConcernText.fits]; anything else is refused before sending. */
    suspend fun raiseConcern(text: String): ApiResult<Unit>
}

object ConcernText {
    /** A few words at least, so an accidental tap never sends an empty concern. */
    const val MIN_CHARS = 10
    const val MAX_CHARS = 4000

    fun fits(text: String): Boolean = text.trim().length in MIN_CHARS..MAX_CHARS

    /** Keeps at most [MAX_CHARS] characters, never splitting a character made of two (an emoji, for example). */
    fun limit(text: String): String {
        if (text.length <= MAX_CHARS) return text
        val cut = text.take(MAX_CHARS)
        return if (cut.last().isHighSurrogate()) cut.dropLast(1) else cut
    }
}
