package com.starucation.core.session

/**
 * Who an account is on this phone, for every key of what it keeps (D-199, contract MOBILE-USER-ID-SCOPE). User ids are
 * unique only within a school, so an account is (`schoolId`, `id`) on this platform host. `schoolId` is opaque: it only
 * goes into these texts, which are hashed before anything is stored, so it is compared for equality and never parsed,
 * shown, logged or sent.
 *
 * While a server's answer has no `schoolId`, each key stays exactly the earlier one, so nothing kept is lost or mixed.
 * The scoped texts begin with a marker and a NUL, which no earlier owner text (it begins with the host's address) and no
 * platform id holds, and the school's id is written with its length, so no two accounts, and no scoped and earlier
 * account, share a text.
 */
object AccountScope {
    /** Owner of the offline copy, the held checkouts and kept work. */
    fun owner(s: SchoolSession): String = scoped(s) ?: earlierOwner(s)

    /** The owner before D-199 (D-131): host, id and school name. */
    fun earlierOwner(s: SchoolSession): String = s.host.origin + "|" + s.me.id + "|" + s.me.schoolName

    /** Who, for the display size and the last child chosen (hashed under "user:"). */
    fun person(s: SchoolSession): String = scoped(s) ?: earlierPerson(s)

    /** The person before D-199: the id alone. */
    fun earlierPerson(s: SchoolSession): String = s.me.id

    /** For [SchoolSession.storageKey]. */
    fun storage(s: SchoolSession): String = scoped(s) ?: (s.host.origin + "|" + s.me.id)

    /** True when the key moved from the earlier one: the answer carries the school (what was kept may need moving). */
    fun isScoped(s: SchoolSession): Boolean = s.me.schoolId != null

    private fun scoped(s: SchoolSession): String? = s.me.schoolId?.let { school ->
        SCOPED + s.host.origin + SEP + school.length + ":" + school + SEP + s.me.id
    }

    private const val SEP = "\u0000"
    private const val SCOPED = "scoped$SEP"
}
