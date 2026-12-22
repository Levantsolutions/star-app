package com.starucation.app

import com.starucation.core.api.MobileApi
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.fees.CheckoutMemory
import com.starucation.core.host.ApiHost
import com.starucation.core.model.Role
import com.starucation.core.offline.OfflineStore
import com.starucation.core.session.SchoolSession

/**
 * What the app's ViewModel needs from the app graph: the platform, the saved session, the account's stores and the
 * demo. [AppGraph] is the real one; tests give a fake, so the start, the lock and the sign-in-again paths can be tested
 * without the Keystore or the network (D-133).
 */
interface AppServices : SignOutsSettling {
    val host: ApiHost
    val demoProgress: DemoProgress
    fun api(): MobileApi
    fun updateRequiredByConfig(): Boolean
    fun demoDataset(): DemoDataset
    fun savedSession(): SchoolSession?
    fun saveSession(s: SchoolSession)
    fun clearSession()
    fun signOut(s: SchoolSession)
    fun dropRefusedSession(personId: String? = null)
    fun offlineStore(s: SchoolSession): OfflineStore
    fun checkoutMemory(s: SchoolSession): CheckoutMemory

    /**
     * The saved session when it is sealed under the app lock and the app is locked (D-142): only its role and expiry,
     * nothing personal. Null when there is no such session, or the lock is open.
     */
    fun lockedSession(): LockedSession? = null

    /** True while the session is sealed under the app lock (D-142). */
    fun sealsSession(): Boolean = false

    /** Drops the app lock's data key from memory: the sealed session cannot be read until the next unlock (D-142). */
    fun closeLock() = Unit

    /** The app lock's key is gone for good: the sealed session, the offline copy and the lock key go (D-142). */
    fun forgetLockedSession() = Unit
}

/** What a locked app knows of its saved session (D-142): the role for the lock screen's look, and when it expires. */
data class LockedSession(val role: Role?, val expiresAtMillis: Long) {
    fun isExpired(nowMillis: Long) = nowMillis >= expiresAtMillis
}

/** The part of [AppServices] a sign-in waits on (D-139). */
interface SignOutsSettling {
    /**
     * Returns once no sign-out call is on its way: an exposed token being ended, the start's pending sign-out retry or a
     * sign-out's platform part (D-139). The platform's sign-out ends every session of the account, so a sign-in waits for
     * this first (the ViewModel bounds the wait), or the new session would be ended with the old one.
     */
    suspend fun awaitSignOutsSettled()
}
