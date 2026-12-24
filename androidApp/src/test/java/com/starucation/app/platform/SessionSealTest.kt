package com.starucation.app.platform

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The lock layer's rules for the saved session and the offline copy (MASVS-GAP-7, D-142), with a software key. */
class SessionSealTest {
    private val keys = SoftKeys()
    private val lock = LockLayer(keys, MapEntries())
    private var offlineCleared = 0
    private val seal = SessionSeal(lock) { offlineCleared++ }

    @Test
    fun aLockedOnPersonsSessionIsSealedAndOpensOnlyWhileOpen() {
        val stored = seal.session(wanted = true, name = "sessions", text = "{token}")
        assertTrue(stored.sealed)
        assertFalse(stored.text.contains("{token}"))
        assertEquals("{token}", seal.sessionFromStore("sessions", stored.text))
        lock.close()
        assertNull(seal.sessionFromStore("sessions", stored.text))
    }

    @Test
    fun aSealThatFailsAfterTheNewKeyWritesNothingInTheClear() {
        // The liaison's L2 on D-249: the new key is made, then its seal fails (here the IV's random). The call fails, so
        // nothing of the session is written; it is never handed back in the clear. The layer stays on and consistent.
        val failsSecond = object : java.security.SecureRandom() {
            var calls = 0
            override fun nextBytes(bytes: ByteArray) {
                if (++calls == 2) error("no entropy for the IV")
                super.nextBytes(bytes)
            }
        }
        val layer = LockLayer(keys, MapEntries(), failsSecond)
        lateinit var sealing: SessionSeal
        val held = Held { sealing }
        sealing = SessionSeal(layer, held) { offlineCleared++ }
        held.stored = "{ref}" // a checkout kept in the clear while the lock was off
        assertFailsWith<LockLayer.SealFailed> { sealing.session(wanted = true, name = "sessions", text = "{token}") }
        // The checkout is kept, sealed under the new key (the liaison's nit G).
        val kept = assertNotNull(held.stored, "the checkout is kept")
        assertTrue(layer.isSealed(kept), "sealed under the new key, not left in the clear")
        assertEquals("{ref}", sealing.copyFromStore("checkout:held", kept))
        assertTrue(layer.active(), "the layer stays on, with the new key")
        assertTrue(layer.isOpen())
        assertEquals(1, offlineCleared, "the offline copy, unreadable under the new key, goes")
        // The next save seals as usual.
        assertTrue(sealing.session(wanted = true, name = "sessions", text = "{token}").sealed)
    }

    @Test
    fun theFirstSealWipesAnOfflineCopyLeftInTheClear() {
        seal.session(wanted = true, name = "sessions", text = "{token}")
        assertEquals(1, offlineCleared)
    }

    @Test
    fun aLockedOffPersonsSessionIsStoredAsBeforeAndTheKeyGoes() {
        seal.session(wanted = true, name = "sessions", text = "{token}")
        val stored = seal.session(wanted = false, name = "sessions", text = "{token}")
        assertFalse(stored.sealed)
        assertEquals("{token}", stored.text)
        assertFalse(lock.active())
        assertNull(keys.pair)
        assertEquals(2, offlineCleared)
    }

    @Test
    fun aPhoneThatCannotHoldTheKeyStoresAsBefore() {
        keys.canHold = false
        val stored = seal.session(wanted = true, name = "sessions", text = "{token}")
        assertFalse(stored.sealed)
        assertEquals("{token}", stored.text)
        assertFalse(lock.active())
    }

    @Test
    fun aSecondSaveWhileOpenKeepsTheSameDataKey() {
        val first = seal.session(wanted = true, name = "sessions", text = "{a}")
        seal.session(wanted = true, name = "sessions", text = "{b}")
        // The copy sealed under the first save still opens: no new data key, no second wipe.
        assertEquals("{a}", seal.sessionFromStore("sessions", first.text))
        assertEquals(1, offlineCleared)
    }

    @Test
    fun withTheLayerOnACopyIsSealedAndNotWrittenWhileLocked() {
        seal.session(wanted = true, name = "sessions", text = "{token}")
        val sealed = seal.copyToStore("copy:home", "child data")!!
        assertTrue(lock.isSealed(sealed))
        assertEquals("child data", seal.copyFromStore("copy:home", sealed))
        lock.close()
        assertNull(seal.copyToStore("copy:home", "child data"))
        assertNull(seal.copyFromStore("copy:home", sealed))
    }

    @Test
    fun withTheLayerOnACopyInTheClearIsNotRead() {
        seal.session(wanted = true, name = "sessions", text = "{token}")
        assertNull(seal.copyFromStore("copy:home", "child data"))
    }

    @Test
    fun withTheLayerOffCopiesAreAsBefore() {
        assertEquals("child data", seal.copyToStore("copy:home", "child data"))
        assertEquals("child data", seal.copyFromStore("copy:home", "child data"))
        assertEquals("{token}", seal.sessionFromStore("sessions", "{token}"))
    }

    @Test
    fun itNeverPrintsTheSession() =
        assertEquals("Stored(sealed=true)", seal.session(wanted = true, name = "sessions", text = "{token}").toString())

    @Test
    fun aSignInWhileLockedSealsUnderANewDataKeyAndWipesTheOldCopy() {
        seal.session(wanted = true, name = "sessions", text = "{old}")
        val oldCopy = seal.copyToStore("copy:home", "old child data")!!
        lock.close() // locked, then the person signs in again (a 401)
        val stored = seal.session(wanted = true, name = "sessions", text = "{new}")
        assertTrue(stored.sealed)
        assertEquals("{new}", seal.sessionFromStore("sessions", stored.text))
        assertNull(seal.copyFromStore("copy:home", oldCopy))
        assertEquals(2, offlineCleared)
    }

    @Test
    fun aCopyWrittenAsTheLockClosesIsNotWrittenAndNothingThrows() {
        seal.session(wanted = true, name = "sessions", text = "{token}")
        lock.close()
        assertNull(seal.copyToStore("copy:home", "child data"))
        assertNull(lock.sealOrNull("copy:home", "child data"))
    }

    @Test
    fun aKeyAndroidEndedIsReplacedWhenTheLockIsTurnedOnAgain() {
        seal.session(wanted = true, name = "sessions", text = "{token}")
        keys.gone = true // as after a new fingerprint on Android 8 to 10
        lock.close()
        keys.gone = false
        keys.pair = null // ensure() makes a new pair, as the real one does for an ended key
        val stored = seal.session(wanted = true, name = "sessions", text = "{token}")
        lock.close()
        assertTrue(lock.open(lock.unlockCipher()))
        assertEquals("{token}", seal.sessionFromStore("sessions", stored.text))
    }

    @Test
    fun aKeyMadeAheadForAPersonWhoseLockIsOffDoesNotStay() {
        lock.prepare()
        seal.session(wanted = false, name = "sessions", text = "{token}")
        assertNull(keys.pair)
        assertEquals(0, offlineCleared)
    }

    /** A checkout entry as the app stores it, carried across a change of data key (D-154). */
    private open class Held(val seal: () -> SessionSeal) : SessionSeal.Carried {
        var stored: String? = null
        override val name = "checkout:held"
        override fun takeOut(): String? = stored?.let { seal().copyFromStore("checkout:held", it) }
        override fun putBack(plain: String?) {
            stored = plain?.let { seal().copyToStore("checkout:held", it) }
        }
        override fun putBackSealed(sealed: String?) { stored = sealed }
    }

    /** As [Held], with another window's lock landing just before each put-back (D-261). */
    private class ClosedBeforePutBack(seal: () -> SessionSeal, val lock: LockLayer) : Held(seal) {
        override fun putBack(plain: String?) { lock.close(); super.putBack(plain) }
        override fun putBackSealed(sealed: String?) { lock.close(); super.putBackSealed(sealed) }
    }

    @Test
    fun aFailedClearOfTheOfflineCopyNeverStoresTheSessionInTheClear() {
        // The liaison's L-1 (D-263): the new key and the seals succeed, then clearing the offline copy throws (the store
        // refused). The session is still stored sealed, the layer stays on, and the checkout is kept sealed.
        lateinit var carrying: SessionSeal
        val held = Held { carrying }
        carrying = SessionSeal(lock, held) { offlineCleared++; error("the offline store refused") }
        held.stored = "{ref}"
        val session = carrying.session(wanted = true, name = "sessions", text = "{token}")
        assertTrue(session.sealed, "sealed, never handed back in the clear")
        assertFalse(session.text.contains("{token}"))
        assertTrue(lock.active(), "the layer stays on")
        assertTrue(lock.isSealed(assertNotNull(held.stored)), "the checkout is kept sealed")
        assertEquals(1, offlineCleared, "the clear was tried")
    }

    @Test
    fun aFailedClearAfterAFailedSealStillReportsTheSealsFailure() {
        // D-263: on the seal-failure path too, the offline copy's failed clear never stands in for SealFailed, which the
        // save takes quietly (anything else would escape the save, D-249 MED-1).
        val failsSecond = object : java.security.SecureRandom() {
            var calls = 0
            override fun nextBytes(bytes: ByteArray) {
                if (++calls == 2) error("no entropy for the IV")
                super.nextBytes(bytes)
            }
        }
        val layer = LockLayer(keys, MapEntries(), failsSecond)
        val sealing = SessionSeal(layer) { error("the offline store refused") }
        assertFailsWith<LockLayer.SealFailed> { sealing.session(wanted = true, name = "sessions", text = "{token}") }
    }

    @Test
    fun aCloseJustAfterTheNewKeysHoldKeepsTheSessionAndTheCheckoutSealed() {
        // D-261 (cold review 3): another window's lock lands right after the hold, while the offline copy is cleared, one
        // thread: the session is still stored sealed and the checkout kept sealed (nothing was left to seal after the hold).
        lateinit var carrying: SessionSeal
        val held = Held { carrying }
        carrying = SessionSeal(lock, held) { offlineCleared++; lock.close() }
        held.stored = "{ref}"
        val session = carrying.session(wanted = true, name = "sessions", text = "{token}")
        assertTrue(session.sealed, "the session is still sealed, not stored in the clear")
        assertTrue(lock.active(), "the layer stays on")
        val stored = assertNotNull(held.stored, "the checkout is kept")
        assertTrue(lock.isSealed(stored))
        assertTrue(lock.open(lock.unlockCipher()))
        assertEquals("{ref}", carrying.copyFromStore("checkout:held", stored))
        assertEquals("{token}", carrying.sessionFromStore("sessions", session.text))
    }

    @Test
    fun aCloseAfterTheNewKeyStillKeepsTheCheckoutSealedUnderIt() {
        // D-261 (D-249's L-c): a sign-in makes a new data key while a checkout is held in the clear; another window's lock
        // closes the key before the checkout is stored again. It is kept, sealed under the new key, and opens at the unlock.
        lateinit var carrying: SessionSeal
        val held = ClosedBeforePutBack({ carrying }, lock)
        carrying = SessionSeal(lock, held) { offlineCleared++ }
        held.stored = "{ref}" // kept while the lock was off
        val session = carrying.session(wanted = true, name = "sessions", text = "{token}")
        assertTrue(session.sealed, "the session is sealed")
        assertFalse(lock.isOpen(), "the other window's lock closed the key")
        val stored = assertNotNull(held.stored, "the checkout is kept")
        assertTrue(lock.isSealed(stored), "sealed, not in the clear")
        assertFalse(stored.contains("{ref}"))
        assertTrue(lock.open(lock.unlockCipher()), "the unlock")
        assertEquals("{ref}", carrying.copyFromStore("checkout:held", stored), "it opens under the session's key")
        assertEquals("{token}", carrying.sessionFromStore("sessions", session.text))
    }

    @Test
    fun aCheckoutInTheClearIsSealedWhenTheLockTurnsOnAndOpensAgainWhenItTurnsOff() {
        lateinit var carrying: SessionSeal
        val held = Held { carrying }
        carrying = SessionSeal(lock, held) { offlineCleared++ }
        held.stored = "{ref}" // kept while the lock was off
        carrying.session(wanted = true, name = "sessions", text = "{token}")
        assertTrue(lock.isSealed(held.stored!!), "sealed under the new key")
        assertEquals("{ref}", carrying.copyFromStore("checkout:held", held.stored!!))
        carrying.session(wanted = false, name = "sessions", text = "{token}")
        assertEquals("{ref}", held.stored, "back in the clear, still there")
    }

    @Test
    fun aCheckoutSealedUnderAKeyThatIsClosedCannotBeCarriedAndIsDropped() {
        lateinit var carrying: SessionSeal
        val held = Held { carrying }
        carrying = SessionSeal(lock, held) { offlineCleared++ }
        carrying.session(wanted = true, name = "sessions", text = "{token}")
        held.putBack("{ref}")
        lock.close() // a 401 closed the key; the next sign-in makes a new one
        carrying.session(wanted = true, name = "sessions", text = "{token}")
        assertNull(held.stored, "unreadable under the old key: dropped, not left behind")
    }

    @Test
    fun aCheckoutSealedForItsNameDoesNotOpenUnderAnotherName() {
        seal.session(wanted = true, name = "sessions", text = "{token}")
        val stored = seal.copyToStore("checkout:held", "{ref}")!!
        assertNull(seal.copyFromStore("copy:today", stored))
    }
}
