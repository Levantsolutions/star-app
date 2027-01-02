package com.starucation.core.ios

import com.starucation.core.host.ApiHost
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.session.SchoolSession

/** A process end at one store call: the call does not happen, and nothing after it does (D-338's order tests). */
internal class ProcessEnded : RuntimeException()

/** One Keychain store in memory, as Swift's StarSessionEntries keeps it: fails closed when it does not answer. */
internal class MemorySecureStore : IosSecureStore {
    val kept = mutableMapOf<String, String>()
    /** Every call that changes the store, in order: "put sessions", "delete session-key", "clear". */
    val calls = mutableListOf<String>()
    /** False: a Keychain that does not answer (nothing read, nothing written). */
    var answers = true
    /** The call at which the process ends, once. */
    var endAt: String? = null

    private fun call(name: String) {
        if (endAt == name) {
            endAt = null
            throw ProcessEnded()
        }
        calls += name
    }

    override fun readKept(entry: String): EntryRead = when {
        !answers -> EntryRead(EntryOutcome.UNREADABLE, null)
        entry in kept -> EntryRead(EntryOutcome.PRESENT, kept.getValue(entry))
        else -> EntryRead(EntryOutcome.MISSING, null)
    }

    override fun put(entry: String, words: String): Boolean {
        call("put $entry")
        if (!answers) return false
        kept[entry] = words
        return true
    }

    override fun delete(entry: String): Boolean {
        call("delete $entry")
        if (!answers) return false
        kept.remove(entry)
        return true
    }

    override fun clearStore(): Boolean {
        call("clear")
        if (!answers) return false
        kept.clear()
        return true
    }
}

/** The Keychain's stores by name, in memory, one each, made on first use. */
internal class MemorySecureStores {
    val byName = mutableMapOf<String, MemorySecureStore>()

    fun store(name: String): IosSecureStore = named(name)

    fun named(name: String): MemorySecureStore = byName.getOrPut(name) { MemorySecureStore() }
}

/** A demo session (D-338's tests): a demo person and school only. */
internal fun demoSession(id: String, expiresAtMillis: Long = Long.MAX_VALUE, role: Role = Role.GUARDIAN) =
    SchoolSession(ApiHost.production, "token-$id", expiresAtMillis, Me(id, "Demo Person", role, "River School", null, "river"))
