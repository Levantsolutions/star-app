package com.starucation.app.platform

import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.spec.MGF1ParameterSpec
import javax.crypto.Cipher
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource

/**
 * The app lock's Keystore key pair (MASVS-GAP-7, D-142). The private half opens only after the person authenticates,
 * once per authentication:
 * - Android 11 and later: a strong biometric or the phone's own PIN, pattern or password. A new fingerprint or face does
 *   not end the key: adding one needs that same PIN. Removing the screen lock ends it (Android).
 * - Android 8 to 10: the prompt cannot pair a key with the PIN there, so the key needs a strong biometric and a new
 *   fingerprint ends it. A phone with no strong biometric gets no key; its lock stays as before (D-142 residual).
 * Nothing here is logged; a failure says nothing about the key.
 */
class AndroidLockKeys(private val context: Context) : LockKeys {
    private val keyStore: KeyStore get() = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    override fun supported(): Boolean {
        val keyguard = context.getSystemService(KeyguardManager::class.java) ?: return false
        if (!keyguard.isDeviceSecure) return false
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ||
            BiometricManager.from(context).canAuthenticate(BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
    }

    @Suppress("TooGenericExceptionCaught")
    override fun ensure(): Boolean = try {
        // A key Android has ended (on Android 8 to 10, a new fingerprint) is replaced, not reused.
        if (keyStore.containsAlias(ALIAS) && !usable()) delete()
        if (!keyStore.containsAlias(ALIAS)) generate()
        true
    } catch (ignored: Exception) {
        false
    }

    private fun generate() {
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(KEY_BITS)
            .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA1)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
            .setUserAuthenticationRequired(true)
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
                    setInvalidatedByBiometricEnrollment(false)
                } else {
                    setInvalidatedByBiometricEnrollment(true)
                }
            }
            .build()
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, ANDROID_KEYSTORE).apply { initialize(spec) }.generateKeyPair()
    }

    override fun wrap(secret: ByteArray): ByteArray {
        // The public half is not limited by the Keystore: sealing needs no prompt. It is re-read as a plain key, as
        // Android's own guidance does, so the OAEP parameters match the private half's on every phone.
        val public = keyStore.getCertificate(ALIAS)?.publicKey ?: throw LockKeys.Gone()
        val plainPublic = java.security.KeyFactory.getInstance(public.algorithm)
            .generatePublic(java.security.spec.X509EncodedKeySpec(public.encoded))
        return Cipher.getInstance(RSA_OAEP).apply { init(Cipher.ENCRYPT_MODE, plainPublic, OAEP) }.doFinal(secret)
    }

    override fun unwrapCipher(): Cipher {
        val private = try {
            keyStore.getKey(ALIAS, null) as? PrivateKey
        } catch (e: java.security.UnrecoverableKeyException) {
            throw LockKeys.Gone().apply { initCause(e) }
        } ?: throw LockKeys.Gone()
        return try {
            Cipher.getInstance(RSA_OAEP).apply { init(Cipher.DECRYPT_MODE, private, OAEP) }
        } catch (e: KeyPermanentlyInvalidatedException) {
            throw LockKeys.Gone().apply { initCause(e) }
        }
    }

    private fun usable(): Boolean = try {
        unwrapCipher()
        true
    } catch (ignored: LockKeys.Gone) {
        false
    }

    override fun unwrap(cipher: Cipher, wrapped: ByteArray): ByteArray = cipher.doFinal(wrapped)

    @Suppress("TooGenericExceptionCaught")
    override fun delete() {
        try { keyStore.deleteEntry(ALIAS) } catch (ignored: Exception) { }
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "star_lock_key"
        const val KEY_BITS = 2048
        const val RSA_OAEP = "RSA/ECB/OAEPWithSHA-256AndMGF1Padding"
        val OAEP = OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT)
    }
}
