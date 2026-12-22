package com.starucation.app

import android.app.Application
import com.starucation.app.platform.SecureStore
import com.starucation.app.ui.Screen
import com.starucation.core.data.SchoolDataSource
import com.starucation.core.host.ApiHost
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.session.SchoolSession
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * B6b (PERF-1, PERF-2): the saved session opens off the main thread, so the cold-start lock is decided when that
 * session first shows. These pin the decision; the secure stores no longer unwrap their key when they are made.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ColdStartLockTest {
    // Only the type of the source matters here; nothing is ever called on it.
    private val noSource = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SchoolDataSource::class.java)) { _, _, _ ->
        error("not used")
    } as SchoolDataSource

    private fun signed(role: Role) = Screen.Signed(
        SchoolSession(ApiHost.production, "t", Long.MAX_VALUE, Me("p1", "Person", role, "School", null)), noSource,
    )

    private val staffLocks: (Role) -> Boolean = { it != Role.GUARDIAN && it != Role.STUDENT }

    @Test
    fun aSessionOpenedWithALockPendingIsHeldLockedFromItsFirstFrame() {
        assertTrue(holdForColdLock(signed(Role.STAFF), pending = true, staffLocks))
    }

    @Test
    fun noLockPendingNothingIsHeld() {
        assertFalse(holdForColdLock(signed(Role.STAFF), pending = false, staffLocks))
    }

    @Test
    fun aPersonWithTheLockOffIsNotHeld() {
        assertFalse(holdForColdLock(signed(Role.GUARDIAN), pending = true, staffLocks))
    }

    @Test
    fun screensWithNoSessionAreNeverHeld() {
        for (screen in listOf(Screen.Starting, Screen.Welcome, Screen.SignIn(again = true), Screen.UpdateRequired)) {
            assertFalse(holdForColdLock(screen, pending = true, staffLocks), screen.toString())
        }
    }

    @Test
    fun aSecureStoreUnwrapsItsKeyOnlyAtFirstUse() {
        // Robolectric has no Keystore: the key is given as one the Keystore wraps (a key in the clear is refused, D-139).
        val aead = com.google.crypto.tink.aead.AeadConfig.register().let {
            com.google.crypto.tink.KeysetHandle.generateNew(com.google.crypto.tink.KeyTemplates.get("AES256_GCM"))
                .getPrimitive(com.google.crypto.tink.Aead::class.java)
        }
        val store = SecureStore(RuntimeEnvironment.getApplication(), "cold-start-test") { SecureStore.OpenedKeyset(aead, usingKeystore = true) }
        val key = SecureStore::class.java.getDeclaredField("aead\$delegate").apply { isAccessible = true }.get(store) as Lazy<*>
        assertFalse(key.isInitialized(), "made at start: the Keystore is not touched yet")
        store.write("first", "use")
        assertTrue(key.isInitialized())
    }

    @Test
    fun aShownSessionLocksWhenAwayOrLeftLockedAndTheLockIsOn() {
        assertEquals(LockNow.LOCK, lockAtStart(signed(Role.STAFF), awayOrLeftLocked = true, staffLocks))
        assertEquals(LockNow.NONE, lockAtStart(signed(Role.GUARDIAN), awayOrLeftLocked = true, staffLocks))
        assertEquals(LockNow.NONE, lockAtStart(signed(Role.STAFF), awayOrLeftLocked = false, staffLocks))
    }

    @Test
    fun aSessionStillOpeningGetsAPendingLock() {
        assertEquals(LockNow.PENDING, lockAtStart(Screen.Starting, awayOrLeftLocked = true, staffLocks))
        assertEquals(LockNow.NONE, lockAtStart(Screen.Starting, awayOrLeftLocked = false, staffLocks))
    }

    @Test
    fun noSessionNoLock() {
        for (screen in listOf(Screen.Welcome, Screen.SignIn(again = true), Screen.UpdateRequired)) {
            assertEquals(LockNow.NONE, lockAtStart(screen, awayOrLeftLocked = true, staffLocks), screen.toString())
        }
    }
}
