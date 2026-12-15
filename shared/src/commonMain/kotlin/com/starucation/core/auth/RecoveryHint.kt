package com.starucation.core.auth

/**
 * Suggests new recovery codes (D-115): after a step-up confirmed by a recovery code (the platform answers
 * `method: "recovery"`), or when sign-in reports few codes left. One prompt is shown once; Settings > Account keeps a
 * notice until new codes are issued or the person signs out. Held in memory only: no code, count or name is kept.
 */
class RecoveryHint(private val onChange: (Hint?) -> Unit = {}) {
    enum class Reason { USED_ONE, FEW_LEFT }

    /** [prompt] is true until the person has seen the one-time prompt. */
    data class Hint(val reason: Reason, val prompt: Boolean)

    /** The hint now, or null. Every change is also passed to `onChange`. */
    var current: Hint? = null
        private set(value) { field = value; onChange(value) }

    /** A step-up was confirmed by a recovery code: that code is spent. */
    fun recoveryCodeUsed() { current = Hint(Reason.USED_ONE, prompt = true) }

    /** Sign-in said few codes are left. A hint already shown for a used code stays as it is. */
    fun fewLeft() { if (current == null) current = Hint(Reason.FEW_LEFT, prompt = true) }

    /** The prompt was seen (OK, back or a tap outside); the Settings notice stays. */
    fun promptSeen() { current = current?.copy(prompt = false) }

    /** New recovery codes were issued, or the session ended. */
    fun clear() { current = null }
}
