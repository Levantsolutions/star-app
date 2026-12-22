package com.starucation.app

import com.starucation.core.api.MobileApi
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.fees.CheckoutMemory
import com.starucation.core.host.ApiHost
import com.starucation.core.offline.OfflineStore
import com.starucation.core.session.SchoolSession

/**
 * What the app's ViewModel needs from the app graph: the platform, the saved session, the account's stores and the
 * demo. [AppGraph] is the real one; tests give a fake, so the start, the lock and the sign-in-again paths can be tested
 * without the Keystore or the network (D-133).
 */
interface AppServices {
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
}
