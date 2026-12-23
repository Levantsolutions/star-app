package com.starucation.app

import android.content.SharedPreferences
import com.starucation.app.ui.displaySizeKey
import com.starucation.core.session.AccountScope
import com.starucation.core.session.SchoolSession

/**
 * The app's settings kept under an account's key (D-199). When an account's answer first carries its school, what was
 * kept under the earlier key moves to the (school, id) key or goes, so nothing stays readable under a key that no
 * longer matches. The display size moves only when the phone's last saved account was this one under its earlier key
 * (the lock choice's owner says so); otherwise the earlier key (the id alone) may have been another school's account,
 * and its entry goes. The last child chosen goes: it is about a child. The lock choice moves only when it is the
 * stricter one ([AppLockStores]). The offline copy and the held checkouts never move: [AppGraph] removes them.
 */
internal object AccountKeys {
    fun claim(prefs: SharedPreferences, s: SchoolSession) {
        if (!AccountScope.isScoped(s)) return
        val earlier = displaySizeKey("user:" + AccountScope.earlierPerson(s))
        val now = displaySizeKey("user:" + AccountScope.person(s))
        if (earlier == now) return
        val edit = prefs.edit()
        val size = prefs.getString(earlier, null)
        val sameAccount = prefs.getString(LOCK_OWNER, null) == earlierLockOwner(s)
        if (size != null && sameAccount && !prefs.contains(now)) edit.putString(now, size)
        edit.remove(earlier).remove(earlier + CHILD).commit()
    }

    /** The account's last child goes (sign-out, a refused session); [person] is [AccountScope.person]. */
    fun forgetChild(prefs: SharedPreferences, person: String) {
        prefs.edit().remove(displaySizeKey("user:$person") + CHILD).apply()
    }

    /**
     * Every last-child entry goes: when nothing can tell whose they are (the lock's key gone, "Sign in again instead",
     * D-153), whoever signs in next may be someone else. The display sizes stay (settings, D-056).
     */
    fun forgetChildren(prefs: SharedPreferences) {
        val edit = prefs.edit()
        prefs.all.keys.filter { it.startsWith(DISPLAY) && it.endsWith(CHILD) }.forEach(edit::remove)
        edit.apply()
    }

    /** The lock choice's owner (D-157): a one-way hash of the account, by school and id once the answer carries it. */
    fun lockOwner(s: SchoolSession): String = ownerHash("lock:" + AccountScope.owner(s))

    /** The lock choice's owner before D-199: the same text as [lockOwner] while the answer had no school. */
    fun earlierLockOwner(s: SchoolSession): String = ownerHash("lock:" + AccountScope.earlierOwner(s))

    private fun ownerHash(text: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray())
            .take(OWNER_BYTES).joinToString("") { "%02x".format(it) }

    private const val CHILD = ".child"
    /** [AppLockStores]' owner entry: which account's lock choice the settings hold. */
    private const val LOCK_OWNER = "appLock.owner"
    /** [displaySizeKey]'s prefix. */
    private const val DISPLAY = "displaySize."
    private const val OWNER_BYTES = 16
}
