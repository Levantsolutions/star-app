package com.starucation.core.api

import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.parseObject
import com.starucation.core.json.strOrNull
import com.starucation.core.net.HttpResponse

/**
 * The platform's own `error` text of a refusal, as plain text: control and bidi characters removed, trimmed, at most
 * [MAX_ERROR_TEXT] characters; null when there is none. Shown only where the decision log allows it (a slip's 422,
 * D-120); everywhere else the app uses its own words (D-098).
 */
internal fun platformErrorText(response: HttpResponse): String? =
    try {
        parseObject(response.body).strOrNull("error")
            ?.filterNot { it.isISOControl() || it in BIDI_CONTROLS }?.trim()?.take(MAX_ERROR_TEXT)?.takeIf { it.isNotEmpty() }
    } catch (ignored: JsonShapeException) {
        null
    }

private const val MAX_ERROR_TEXT = 300
private val BIDI_CONTROLS = setOf('\u202A', '\u202B', '\u202C', '\u202D', '\u202E', '\u2066', '\u2067', '\u2068', '\u2069')
