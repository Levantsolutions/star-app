package com.starucation.core.update

import com.google.crypto.tink.subtle.Ed25519Verify
import java.security.GeneralSecurityException

/** Ed25519 on every supported Android version (API 26+), through Tink. */
object TinkSignatureVerifier : SignatureVerifier {
    override fun verifyEd25519(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean =
        try {
            Ed25519Verify(publicKey).verify(signature, message)
            true
        } catch (ignored: GeneralSecurityException) {
            false
        }
}
