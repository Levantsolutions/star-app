package com.starucation.app

import com.starucation.core.state.ChildMemory
import android.content.SharedPreferences
import com.starucation.app.ui.displaySizeKey
import com.starucation.core.session.AccountScope
import com.starucation.core.session.SchoolSession
import kotlin.concurrent.withLock

/**
 * The app's settings kept under an account's key (D-199). When an account's answer first carries its school, what was
 * kept under the earlier key goes, so nothing stays readable under a key that no longer matches. The display size and
 * the last child chosen under the earlier key (the id alone) are removed, not carried: that key may have been another
 * school's account, and nothing on the phone can tell them apart (a 401 keeps the lock owner, whose text two schools'
 * accounts can share). The person sets the size again once. Only the lock choice moves, and only when it is "on"
 * ([AppLockStores]). The offline copy and the held checkouts never move: [AppGraph] removes them.
 */
internal object AccountKeys {
    fun claim(prefs: SharedPreferences, s: SchoolSession) {
        if (!AccountScope.isScoped(s)) return
        val earlier = displaySizeKey("user:" + AccountScope.earlierPerson(s))
        if (earlier == displaySizeKey("user:" + AccountScope.person(s))) return
        prefs.edit().remove(earlier).remove(earlier + CHILD).commit()
    }

    /** The account's last child goes (sign-out, a refused session); [person] is [AccountScope.person]. */
    fun forgetChild(prefs: SharedPreferences, person: String) = forgetChildOf(prefs, account(person))

    /** The account's last child goes; [account] is [account] of the person (D-208). */
    fun forgetChildOf(prefs: SharedPreferences, account: String) {
        prefs.edit().remove(account + CHILD).commit() // on disk before the wipe ends (D-205)
    }

    /**
     * A one-way key for the account of [person] ([AccountScope.person]): its display size's key, which its last child's
     * key extends. Held in memory to match a refusal to its account without keeping an id (D-208).
     */
    fun account(person: String): String = displaySizeKey("user:$person")

    /**
     * Every last-child entry goes: when nothing can tell whose they are (the lock's key gone, "Sign in again instead",
     * D-153), whoever signs in next may be someone else. The display sizes stay (settings, D-056).
     */
    fun forgetChildren(prefs: SharedPreferences) {
        val edit = prefs.edit()
        prefs.all.keys.filter { it.startsWith(DISPLAY) && it.endsWith(CHILD) }.forEach(edit::remove)
        edit.commit() // on disk before the wipe ends (D-205)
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

/**
 * The last child chosen for a real session (D-058), a one-way hash under the account's key (D-199). Every read and write
 * is under the account lock with the wipes and only while [live] says the session was not wiped (D-152), so a choice
 * that lands after sign-out, a refused session or a 401 writes nothing, and the wipe's removal cannot be undone (D-205).
 */
internal class SessionChildMemory(
    private val prefs: SharedPreferences,
    private val lock: java.util.concurrent.locks.ReentrantLock,
    private val live: () -> Boolean,
    private val key: String,
) : com.starucation.core.state.ChildMemory {
    private fun hash(id: String) = java.security.MessageDigest.getInstance("SHA-256").digest(id.toByteArray())
        .joinToString("") { "%02x".format(it) }

    override fun isLast(childId: String): Boolean = lock.withLock { live() && prefs.getString(key, null) == hash(childId) }

    override fun remember(childId: String) = lock.withLock { if (live()) prefs.edit().putString(key, hash(childId)).apply() }
}

/** A refusal's mark (D-219): kept apart from [AccountKeys], under the same preferences. */
internal object RefusedMark {
    /**
     * A refusal for good whose wipe has not run yet (D-219): [account]'s one-way key, on disk before the wipe is queued,
     * so a process that ends before the wipe still wipes at the next read of the session. Nothing else is kept. Each
     * refused account has its own entry, oldest first, the newest [KEPT] (D-221): a second refusal before the first
     * one's wipe never overwrites it.
     */
    fun mark(prefs: SharedPreferences, account: String, vararg others: String?) = synchronized(this) {
        // One-way keys of the same account, apart by a space; entries apart by ';' (no key holds either).
        val more = others.filterNotNull()
        require((listOf(account) + more).none { ' ' in it || ';' in it || it.isEmpty() || it == ALL }) { "not an account key" }
        val before = marks(prefs)
        // Marked again: its keys are merged, never dropped, and it moves to the newest (D-221 review).
        val prior = before.firstOrNull { it.first() == account }.orEmpty()
        val entry = (listOf(account) + more + prior.drop(1)).distinct()
        var all = before.filterNot { it.first() == account } + listOf(entry)
        // Past the newest [KEPT], the oldest are not dropped: one entry asks the next start to wipe every account
        // (the safe way), as a refusal whose mark is gone would otherwise open (D-221 review).
        if (all.size > KEPT) all = listOf(listOf(ALL)) + all.filterNot { it.first() == ALL }.takeLast(KEPT - 1)
        write(prefs.edit(), all)
    }

    /** Every refused account no wipe has settled yet, oldest first: each its keys, its own first (D-221). */
    fun marks(prefs: SharedPreferences): List<List<String>> =
        prefs.getString(REFUSED, null).orEmpty().split(';')
            .map { entry -> entry.split(' ').filter(String::isNotEmpty) }.filter { it.isNotEmpty() }

    /**
     * A mark goes once its wipe has run: [account]'s own, or every one when null (a wipe of every account, which then
     * also takes each marked account's last child under each of its keys, as its own wipe would have). One lock with
     * [mark], so a mark written between the read and the write is never removed with it (D-219 review round 1).
     */
    fun settle(prefs: SharedPreferences, account: String? = null) = synchronized(this) {
        val all = marks(prefs)
        if (all.isEmpty()) return@synchronized
        if (account == null) {
            // In one commit with the marks' removal (D-221 review): every marked key's last child.
            val edit = prefs.edit()
            all.flatten().forEach { edit.remove(it + CHILD) }
            write(edit, emptyList())
        } else if (all.any { it.first() == account }) {
            // Every key of the entries it drops loses its last child in the same commit (D-226 review): only the first
            // key's child was forgotten before, and the others would no longer be named by any mark.
            val edit = prefs.edit()
            all.filter { it.first() == account }.flatten().forEach { if (it != ALL) edit.remove(it + CHILD) }
            write(edit, all.filterNot { it.first() == account })
        }
    }

    private fun write(edit: SharedPreferences.Editor, all: List<List<String>>) {
        if (all.isEmpty()) edit.remove(REFUSED) else edit.putString(REFUSED, all.joinToString(";") { it.joinToString(" ") })
        edit.commit()
    }

    private const val REFUSED = "refused.account"
    private const val KEPT = 16
    private const val CHILD = ".child"

    /** The entry that asks the next start to wipe every account: no key is it (keys are hex after a dot). */
    const val ALL = "*"
}
