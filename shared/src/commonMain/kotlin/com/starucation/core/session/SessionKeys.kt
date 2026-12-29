package com.starucation.core.session

/** [s]'s key from before it learnt its school (D-199), or null when it is the same as its own key. */
fun earlierKeyOf(s: SchoolSession): String? = AccountKeyHashes.earlierKeyOf(s)

/** The end told for [token]'s session, if any (D-230). */
fun SessionLock.endOf(token: String): SessionEnd? = Refusals.tokenKey(token).let { k -> sessionEnds.value.lastOrNull { it.tokenKey == k } }

/**
 * A locked session's one-way keys (D-224): its own, and its earlier one ([earlierKeyOf]) when it differs. A refusal also
 * reads a shown session's keys through it (D-226), where its token's hash goes unused.
 */
class LockedKeys private constructor(val account: String, val earlier: String?, private val token: String) {
    companion object {
        fun of(s: SchoolSession) =
            LockedKeys(AccountKeyHashes.account(AccountScope.person(s)), earlierKeyOf(s), Refusals.tokenKey(s.token))
    }

    /** The locked session's token's one-way key, matched against the ends told by other windows (D-230). */
    val tokenKey: String get() = token

    /** True when [token] is the locked session's own: the same session, whatever key it was noted under since (D-225). */
    fun isFor(token: String): Boolean = Refusals.tokenKey(token) == this.token

    /** One-way keys only, but kept out of any text all the same. */
    override fun toString() = "LockedKeys"
}
