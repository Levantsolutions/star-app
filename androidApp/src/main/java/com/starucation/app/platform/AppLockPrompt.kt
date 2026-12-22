package com.starucation.app.platform

import android.os.Build
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.starucation.app.R

/**
 * The prompt that opens the app lock's key (MASVS-GAP-7, D-142). The data key opens only with the cipher the prompt
 * hands back after the person authenticates, so a prompt that is skipped, faked or cancelled opens nothing. A failure
 * never unlocks and keeps nothing decrypted: the lock screen stays, and its button asks again.
 */
internal class AppLockPrompt(private val activity: FragmentActivity, private val lock: LockLayer) {
    /** Asks to unlock; [onOpened] runs once the data key is open, [onGone] when the key can never open again. */
    @Suppress("TooGenericExceptionCaught")
    fun open(onOpened: () -> Unit, onGone: () -> Unit) {
        val cipher = try {
            lock.unlockCipher()
        } catch (e: LockKeys.Gone) {
            onGone()
            return
        } catch (ignored: Exception) {
            // The Keystore failing for now: stay locked; the lock screen's button asks again.
            return
        }
        val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                val given = result.cryptoObject?.cipher ?: return
                if (lock.open(given)) onOpened()
            }
        })
        prompt.authenticate(info(withCredential = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R), BiometricPrompt.CryptoObject(cipher))
    }

    /** Asks the person to authenticate before the lock is turned on or off; [onOk] runs only after they did. */
    fun confirm(onOk: () -> Unit) {
        val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onOk()
        })
        // No key here, so the PIN is offered on every version, as the event-bound lock always did.
        prompt.authenticate(info(withCredential = true))
    }

    /**
     * Android 11 and later: a strong biometric or the phone's PIN, pattern or password. Before that the prompt cannot
     * pair a key with the PIN, so it asks for a strong biometric and offers Cancel (the key needs a biometric there).
     */
    private fun info(withCredential: Boolean): BiometricPrompt.PromptInfo =
        BiometricPrompt.PromptInfo.Builder()
            .setTitle(activity.getString(R.string.settings_app_lock))
            .apply {
                if (withCredential) {
                    setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
                } else {
                    setAllowedAuthenticators(BIOMETRIC_STRONG)
                    setNegativeButtonText(activity.getString(R.string.cancel))
                }
            }
            .build()
}
