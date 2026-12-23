package com.starucation.app

import android.content.SharedPreferences
import com.starucation.app.ui.displaySizeKey
import com.starucation.core.session.AccountScope
import com.starucation.core.session.SchoolSession

/**
 * The app's settings kept under an account's key (D-199). When an account's answer first carries its school, what was
 * kept under the earlier key moves to the (school, id) key or goes, so nothing stays readable under a key that no
 * longer matches. The display size moves: it is a setting, and the earlier key (the id alone) is the same for this
 * account. The last child chosen goes: it is about a child, and the earlier key may have been another school's
 * account. The lock choice moves only when it is the stricter one ([AppLockStores]). The offline copy and the held
 * checkouts never move: [AppGraph] removes them.
 */
internal object AccountKeys {
    fun claim(prefs: SharedPreferences, s: SchoolSession) {
        if (!AccountScope.isScoped(s)) return
        val earlier = displaySizeKey("user:" + AccountScope.earlierPerson(s))
        val now = displaySizeKey("user:" + AccountScope.person(s))
        if (earlier == now) return
        val edit = prefs.edit()
        val size = prefs.getString(earlier, null)
        if (size != null && !prefs.contains(now)) edit.putString(now, size)
        edit.remove(earlier).remove(earlier + CHILD).commit()
    }

    /**
     * Every last-child entry goes (sign-out, a refused session): the account's own, and any a screen still drawn under
     * the account's earlier key wrote after its school came (D-199). The display sizes stay (settings, D-056).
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
    /** [displaySizeKey]'s prefix. */
    private const val DISPLAY = "displaySize."
    private const val OWNER_BYTES = 16
}
