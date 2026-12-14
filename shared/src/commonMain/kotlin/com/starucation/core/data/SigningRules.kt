package com.starucation.core.data

/**
 * When Sign may be offered (wiring step 8c, as agreed for signing): only on the account's turn of an open envelope whose
 * document can be shown, after every page of it has been shown, with every required field of the account's own holding
 * a valid value. A DATE field takes the school's date and needs nothing typed. An unknown field type can never be
 * filled, so a required one keeps Sign off (the web is the way then).
 */
object SigningRules {
    /** Whether the person can act on [session] at all (otherwise the document is shown read only). */
    fun open(session: SigningSession): Boolean =
        session.state == SigningState.READY && session.turn && session.documentAvailable

    /** The fields the person fills in: their own, not yet answered, and not DATE (the school's date goes in). */
    fun toFill(session: SigningSession): List<SignField> =
        session.fields.filter { !it.answered && it.type != SignFieldType.DATE }

    /** Whether [value] is a valid value for [field]. */
    fun valid(field: SignField, value: SignValue?): Boolean = when (field.type) {
        SignFieldType.SIGNATURE, SignFieldType.INITIALS -> when (value) {
            is SignValue.Typed -> value.text.isNotBlank()
            is SignValue.Drawn -> drawn(value)
            else -> false
        }
        SignFieldType.TEXT -> value is SignValue.Text && value.text.isNotBlank()
        SignFieldType.CHECKBOX -> value == SignValue.Checked
        SignFieldType.DATE -> true
        SignFieldType.OTHER -> false
    }

    /** The required fields still without a valid value, in order. */
    fun missing(session: SigningSession, values: Map<String, SignValue>): List<SignField> =
        session.fields.filter { it.required && !it.answered && !valid(it, values[it.id]) }

    /** Whether every page 1..[pageCount] has been shown. A document of no pages has nothing to show and never counts. */
    fun allShown(pageCount: Int, shown: Set<Int>): Boolean = pageCount > 0 && (1..pageCount).all { it in shown }

    /**
     * Whether Sign may be pressed: [open], the document of [renderedPages] (and at least the envelope's own page count)
     * all shown, nothing required missing, and every value given valid for its field.
     */
    fun canSign(session: SigningSession, renderedPages: Int, shown: Set<Int>, values: Map<String, SignValue>): Boolean {
        if (!open(session)) return false
        val pages = maxOf(renderedPages, session.envelope.pageCount)
        if (renderedPages < 1 || !allShown(pages, shown)) return false
        if (missing(session, values).isNotEmpty()) return false
        val byId = session.fields.associateBy { it.id }
        return values.all { (id, v) -> byId[id]?.let { !it.answered && valid(it, v) } == true }
    }

    private fun drawn(value: SignValue.Drawn): Boolean =
        value.width > 0 && value.height > 0 && value.strokes.any { it.size >= 2 }
}
