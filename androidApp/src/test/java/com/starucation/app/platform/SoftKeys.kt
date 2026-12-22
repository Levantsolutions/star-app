package com.starucation.app.platform

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.spec.MGF1ParameterSpec
import javax.crypto.Cipher
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource

/**
 * A software stand-in for the app lock's Keystore key (D-142), with the real key's contract: sealing needs no prompt,
 * opening needs the cipher the prompt hands back, a key that is gone throws [LockKeys.Gone].
 */
internal class SoftKeys(var canHold: Boolean = true) : LockKeys {
    var pair: KeyPair? = null
    var gone = false
    /** Wrapping the data key fails, as a Keystore that refuses at turn-on would. */
    var failWrap = false
    override fun supported() = canHold
    override fun ensure(): Boolean {
        if (!canHold) return false
        if (pair == null) pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        return true
    }
    override fun wrap(secret: ByteArray): ByteArray =
        if (failWrap) throw java.security.GeneralSecurityException("refused") else Cipher.getInstance(RSA).apply { init(Cipher.ENCRYPT_MODE, pair!!.public, OAEP) }.doFinal(secret)
    override fun unwrapCipher(): Cipher {
        val p = pair
        if (gone || p == null) throw LockKeys.Gone()
        return Cipher.getInstance(RSA).apply { init(Cipher.DECRYPT_MODE, p.private, OAEP) }
    }
    override fun unwrap(cipher: Cipher, wrapped: ByteArray): ByteArray = cipher.doFinal(wrapped)
    override fun delete() { pair = null }

    companion object {
        const val RSA = "RSA/ECB/OAEPWithSHA-256AndMGF1Padding"
        val OAEP = OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT)
    }
}

internal class MapEntries : LockEntries {
    val map = mutableMapOf<String, String>()
    override fun read(name: String) = map[name]
    override fun write(name: String, value: String) { map[name] = value }
    override fun delete(name: String) { map.remove(name) }
}
