package com.starucation.core.privacy

/**
 * Scrubs text before it can reach any diagnostic output (crash reports, logs).
 * Crash reporting is off until the owner approves a vendor; this is the filter
 * it must pass through when it is on (section 11): stack traces, app version,
 * OS version and screen name only.
 */
object Redactor {
    private val EMAIL = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val URL_QUERY = Regex("""(https?://[^\s?#]+)[?#][^\s]*""")
    private val BEARER = Regex("""(?i)bearer\s+[A-Za-z0-9._~+/=-]+""")
    private val LONG_TOKEN = Regex("""[A-Za-z0-9_\-]{24,}""")
    private val DIGITS = Regex("""\d{4,}""")
    private val QUOTED = Regex("\"[^\"]*\"|'[^']*'")

    fun scrub(text: String): String = text
        .replace(BEARER, "Bearer <redacted>")
        .replace(URL_QUERY, "$1")
        .replace(EMAIL, "<email>")
        .replace(QUOTED, "<text>")
        .replace(LONG_TOKEN, "<id>")
        .replace(DIGITS, "<n>")

    /** Exception messages can hold user text or IDs; only the class name and frames survive. */
    fun describe(error: Throwable): String = error::class.simpleName ?: "Error"
}
