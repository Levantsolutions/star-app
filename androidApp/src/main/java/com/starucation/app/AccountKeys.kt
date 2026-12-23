package com.starucation.app

import android.content.SharedPreferences
import com.starucation.app.ui.displaySizeKey
import com.starucation.core.session.AccountScope
import com.starucation.core.session.SchoolSession

/**
 * The app's settings kept under an account's key (D-199). When an account's answer first carries its school, what was
 * kept under the earlier key moves to the (school, id) key or goes, so nothing stays readable under a key that no
 * longer matches: the display size moves (a setting, as the lock choice, which [AppLockStores] moves); the last child
 * chosen goes (it is about a child, and the earlier key, by id alone, could have been another school's account).
 * The offline copy and the held checkouts are not moved: their owner no longer matches, so they are wiped when the
 * account opens them, as for anyone else signing in.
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

    private const val CHILD = ".child"
}
