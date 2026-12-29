package com.starucation.core.session

import com.starucation.core.platform.platformSha256
import com.starucation.core.platform.toLowerHex

/**
 * The one-way keys the app keeps an account's settings and matches its refusals under (D-199, D-208, D-157), moved
 * from Android's `AccountKeys` and `displaySizeKey` in I3h (D-313) with the same output: SHA-256 of the UTF-8 text,
 * its first bytes as lower-case hex. No id is ever kept in the clear.
 */
object AccountKeyHashes {
    /** The key a display size is kept under: "displaySize." and 12 bytes of the hash of "user:<id>", "demo:<persona>" or "device". */
    fun displaySizeKey(who: String): String = "displaySize." + prefix(who, DISPLAY_KEY_BYTES)

    /** The account of [person] ([AccountScope.person]): its display size's key, which its last child's key extends (D-208). */
    fun account(person: String): String = displaySizeKey("user:$person")

    /** The lock choice's owner (D-157): 16 bytes of the hash of the account, by school and id once the answer carries it. */
    fun lockOwner(s: SchoolSession): String = prefix("lock:" + AccountScope.owner(s), OWNER_BYTES)

    /** The lock choice's owner before D-199: the same text as [lockOwner] while the answer had no school. */
    fun earlierLockOwner(s: SchoolSession): String = prefix("lock:" + AccountScope.earlierOwner(s), OWNER_BYTES)

    /** [s]'s key from before it learnt its school (D-199), or null when it is the same as its own key. */
    fun earlierKeyOf(s: SchoolSession): String? =
        account(AccountScope.earlierPerson(s)).takeIf { it != account(AccountScope.person(s)) }

    private fun prefix(text: String, bytes: Int): String =
        platformSha256().digest(text.encodeToByteArray()).copyOf(bytes).toLowerHex()

    private const val DISPLAY_KEY_BYTES = 12
    private const val OWNER_BYTES = 16
}
