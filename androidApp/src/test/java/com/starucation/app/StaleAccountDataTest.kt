package com.starucation.app

import android.app.Application
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.aead.AeadConfig
import com.starucation.app.StaleAccountData.OFFLINE_MAX_AGE_MILLIS
import com.starucation.app.platform.SecureStore
import com.starucation.core.fees.HeldCheckout
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D-139 (MASVS-GAP-8): what a 401 left goes once too old, at a start with no session that can be used. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class StaleAccountDataTest {
    private val app = RuntimeEnvironment.getApplication()
    private val key: Aead = run {
        AeadConfig.register()
        KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")).getPrimitive(Aead::class.java)
    }

    private fun store(name: String) = SecureStore(app, name) { SecureStore.OpenedKeyset(key, usingKeystore = true) }.also { it.clear() }

    private val day = 24L * 60 * 60 * 1000

    @Test
    fun theOfflineCopyIsTooOldAfterSevenDaysOrWhenDatedAhead() {
        assertFalse(StaleAccountData.offlineTooOld(NOW - OFFLINE_MAX_AGE_MILLIS, NOW))
        assertTrue(StaleAccountData.offlineTooOld(NOW - OFFLINE_MAX_AGE_MILLIS - 1, NOW))
        assertTrue(StaleAccountData.offlineTooOld(NOW + 1, NOW))
    }

    @Test
    fun anOldCopyGoesAndARecentOneStays() {
        val offline = store("t-offline"); val checkouts = store("t-checkout")
        offline.write("owner", "o"); offline.write("copy:today:latest", "demo")
        offline.write(StaleAccountData.WRITTEN, (NOW - 2 * day).toString())
        StaleAccountData.sweep(offline, checkouts, NOW)
        assertEquals("demo", offline.read("copy:today:latest"), "kept for the same person's return")

        offline.write(StaleAccountData.WRITTEN, (NOW - 8 * day).toString())
        StaleAccountData.sweep(offline, checkouts, NOW)
        assertNull(offline.read("copy:today:latest"))
        assertNull(offline.read("owner"))
    }

    @Test
    fun aCopyWithNoTimeStartsItsClockNow() {
        val offline = store("t-offline2"); val checkouts = store("t-checkout2")
        offline.write("owner", "o"); offline.write("copy:notifications", "demo")
        StaleAccountData.sweep(offline, checkouts, NOW)
        assertEquals(NOW.toString(), offline.read(StaleAccountData.WRITTEN))
        assertEquals("demo", offline.read("copy:notifications"))
        StaleAccountData.sweep(offline, checkouts, NOW + 8 * day)
        assertNull(offline.read("copy:notifications"))
    }

    @Test
    fun aCheckoutSealedUnderTheAppLockIsLeftForTheLock() {
        val offline = store("t-stale-off-sealed")
        val checkouts = store("t-stale-chk-sealed")
        checkouts.write("held", "sealed:made-up")
        StaleAccountData.sweep(offline, checkouts, NOW) { it.startsWith("sealed:") }
        assertEquals("sealed:made-up", checkouts.read("held"), "unreadable here, so not judged as broken (D-154)")
    }

    @Test
    fun checkoutsPastTheir24HoursGo() {
        val offline = store("t-offline3"); val checkouts = store("t-checkout3")
        val fresh = HeldCheckout(REF, "p1", NOW - 1000)
        val old = HeldCheckout(OTHER_REF, "p2", NOW - 2 * day)
        checkouts.write("held", HeldCheckout.encode(listOf(old, fresh)))
        StaleAccountData.sweep(offline, checkouts, NOW)
        assertEquals(listOf(fresh), HeldCheckout.decode(checkouts.read("held"), NOW))
        StaleAccountData.sweep(offline, checkouts, NOW + day)
        assertNull(checkouts.read("held"))
    }

    private companion object {
        const val NOW = 1_765_000_000_000L
        const val REF = "AbCdEfGhIjKlMnOpQr_-12"
        const val OTHER_REF = "zzzzzzzzzzzzzzzzzzzzzz"
    }
}
