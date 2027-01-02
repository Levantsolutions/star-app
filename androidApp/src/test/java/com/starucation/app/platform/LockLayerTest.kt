package com.starucation.app.platform

import org.junit.Test
import java.security.KeyPairGenerator
import java.util.concurrent.CountDownLatch
import javax.crypto.Cipher
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The lock layer (MASVS-GAP-7, D-142) with a software key in place of the Keystore. The fake follows the real key's
 * contract: sealing needs no prompt, opening needs the cipher the prompt hands back, a key that is gone throws [LockKeys.Gone].
 * What only a phone shows (the prompt really guarding the key, a removed screen lock, a new fingerprint) is in the
 * owner's device round (docs/HANDOFF.md).
 */
class LockLayerTest {
    private val keys = SoftKeys()
    private val entries = MapEntries()
    private val layer = LockLayer(keys, entries)

    @Test
    fun aSealedValueOpensOnlyWhileTheLayerIsOpen() {
        assertTrue(layer.turnOn())
        val sealed = layer.seal("sessions", "token-and-person")
        assertTrue(layer.isSealed(sealed))
        assertFalse(sealed.contains("token-and-person"))
        assertEquals("token-and-person", layer.unseal("sessions", sealed))
        layer.close()
        assertFalse(layer.isOpen())
        assertNull(layer.unseal("sessions", sealed))
        assertFailsWith<IllegalStateException> { layer.seal("sessions", "x") }
    }

    @Test
    fun theCipherFromThePromptOpensItAgain() {
        layer.turnOn()
        val sealed = layer.seal("sessions", "token")
        layer.close()
        assertTrue(layer.open(layer.unlockCipher()))
        assertEquals("token", layer.unseal("sessions", sealed))
    }

    @Test
    fun aValueIsBoundToItsName() {
        layer.turnOn()
        val sealed = layer.seal("copy:a", "child data")
        assertNull(layer.unseal("copy:b", sealed))
    }

    @Test
    fun aTamperedValueDoesNotOpen() {
        layer.turnOn()
        val sealed = layer.seal("sessions", "token")
        val flipped = sealed.dropLast(2) + (if (sealed.last() == 'A') "BB" else "AA")
        assertNull(layer.unseal("sessions", flipped))
    }

    @Test
    fun aWrongCipherNeverOpensAndKeepsNothing() {
        layer.turnOn()
        layer.close()
        val stranger = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val wrong = Cipher.getInstance(SoftKeys.RSA).apply { init(Cipher.DECRYPT_MODE, stranger.private, SoftKeys.OAEP) }
        assertFalse(layer.open(wrong))
        assertFalse(layer.isOpen())
    }

    @Test
    fun aKeyThatIsGoneSaysSo() {
        layer.turnOn()
        layer.close()
        keys.gone = true
        assertFailsWith<LockKeys.Gone> { layer.unlockCipher() }
        assertFalse(layer.isOpen())
    }

    @Test
    fun withNoWrappedKeyThereIsNothingToOpen() {
        assertFalse(layer.active())
        assertFailsWith<LockKeys.Gone> { layer.unlockCipher() }
    }

    @Test
    fun aPhoneThatCannotHoldTheKeyIsNeverSealed() {
        val none = LockLayer(SoftKeys(canHold = false), entries)
        assertFalse(none.turnOn())
        assertFalse(none.active())
        assertFalse(none.isOpen())
    }

    @Test
    fun turningItOnAgainMakesANewDataKeySoOldValuesNoLongerOpen() {
        layer.turnOn()
        val old = layer.seal("copy:x", "old")
        layer.turnOn()
        assertNull(layer.unseal("copy:x", old))
        assertNotEquals(old, layer.seal("copy:x", "old"))
    }

    @Test
    fun turningItOffRemovesTheWrappedKeyAndTheKeyPair() {
        layer.turnOn()
        layer.turnOff()
        assertFalse(layer.active())
        assertFalse(layer.isOpen())
        assertNull(keys.pair)
        assertTrue(entries.map.isEmpty())
    }

    @Test
    fun theWrappedKeyIsNotTheDataKeyInTheClear() {
        layer.turnOn()
        val stored = entries.map.values.single()
        // A wrapped 32-byte key under RSA-2048 is 256 bytes: base64 well over 300 characters.
        assertTrue(stored.length > 300)
    }

    /** The real keys, with each data key the layer is handed at an open kept, so a test can see it zeroed (D-249 MEM-1). */
    private class GivenKeys(private val inner: SoftKeys = SoftKeys()) : LockKeys by inner {
        val given = mutableListOf<ByteArray>()
        val wrapped = mutableListOf<ByteArray>()
        override fun wrap(secret: ByteArray): ByteArray = inner.wrap(secret).also { wrapped += secret }
        override fun unwrap(cipher: Cipher, wrapped: ByteArray): ByteArray = inner.unwrap(cipher, wrapped).also { given += it }
    }

    @Test
    fun anOpenOverAnOpenKeyZeroesTheKeyItReplaces() {
        val given = GivenKeys()
        val layer = LockLayer(given, MapEntries())
        assertTrue(layer.turnOn())
        val sealed = layer.seal("sessions", "token")
        assertTrue(layer.open(layer.unlockCipher()))
        assertTrue(layer.open(layer.unlockCipher()))
        val (first, second) = given.given
        assertTrue(first.all { it == 0.toByte() }, "the key held before the second open is zeroed")
        assertFalse(second.all { it == 0.toByte() }, "the key held now is not")
        assertEquals("token", layer.unseal("sessions", sealed), "and it still opens what was sealed")
    }

    @Test
    fun turningItOnOverAnOpenKeyZeroesTheKeyItReplaces() {
        val given = GivenKeys()
        val layer = LockLayer(given, MapEntries())
        assertTrue(layer.turnOn())
        assertTrue(layer.open(layer.unlockCipher()))
        assertTrue(layer.turnOn())
        assertTrue(given.given.single().all { it == 0.toByte() }, "the opened key is zeroed by the new data key")
        assertTrue(layer.isOpen())
    }

    @Test
    fun aNewKeyThatCannotBeStoredIsZeroed() {
        // D-249 review nit: the lock's store refuses the wrapped key; the new data key is not left in memory.
        val given = GivenKeys()
        val refusing = object : LockEntries by MapEntries() {
            override fun write(name: String, value: String) = error("store refused")
        }
        val layer = LockLayer(given, refusing)
        assertFailsWith<IllegalStateException> { layer.turnOn() }
        assertTrue(given.wrapped.single().all { it == 0.toByte() }, "the key it made is zeroed")
        assertFalse(layer.isOpen())
    }

    @Test
    fun itNeverPrintsAKey() = assertEquals("LockLayer(open=false)", layer.toString())

    /** Entries whose first read is held between what it saw and its answer, until the test lets it go (D-402). */
    private class HeldFirstRead(private val inner: MapEntries) : LockEntries by inner {
        val reading = CountDownLatch(1)
        val release = CountDownLatch(1)
        @Volatile private var held = false

        override fun read(name: String): String? {
            val seen = inner.read(name)
            if (!held) {
                held = true
                reading.countDown()
                release.await()
            }
            return seen
        }
    }

    @Test
    fun aFirstReadThatRacedATurnOnIsNeverKept() {
        // D-402: active() is read on the main thread at a lock without the layer's lock (AppLockStores.sealsSession);
        // a background save's turn-on lands while that first read, which saw no wrapped key, is held
        val entries = HeldFirstRead(MapEntries())
        val layer = LockLayer(keys, entries)
        var raced: Boolean? = null
        val main = thread { raced = layer.active() }
        entries.reading.await()
        assertTrue(layer.turnOn())
        entries.release.countDown()
        main.join()
        assertTrue(layer.active(), "on, with a wrapped key kept: the raced read of none is never kept")
        assertEquals(true, raced, "the raced read answers with the turn-on's")
    }

    @Test
    fun aFirstReadThatRacedATurnOffIsNeverKept() {
        val kept = MapEntries()
        assertTrue(LockLayer(keys, kept).turnOn())
        val entries = HeldFirstRead(kept)
        val layer = LockLayer(keys, entries)
        var raced: Boolean? = null
        val main = thread { raced = layer.active() }
        entries.reading.await()
        layer.turnOff()
        entries.release.countDown()
        main.join()
        assertFalse(layer.active(), "off, with no wrapped key: the raced read of one is never kept")
        assertEquals(false, raced, "the raced read answers with the turn-off's")
    }
}
