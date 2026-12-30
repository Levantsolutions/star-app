import CryptoKit
import Foundation
import StarCore

/// I5b (D-322): the core's SignatureVerifier on iOS, Ed25519 through CryptoKit, as Tink's Ed25519Verify is on Android.
/// It only checks a signature against a pinned public key: no private key, no signing. A key that is not 32 bytes, a
/// signature that is not 64, or one that does not verify is false, never an error the caller could show.
final class StarSignatureCheck: NSObject, SignatureVerifier {
    func verifyEd25519(publicKey: KotlinByteArray, message: KotlinByteArray, signature: KotlinByteArray) -> Bool {
        guard let key = try? Curve25519.Signing.PublicKey(rawRepresentation: StarSignatureCheck.data(publicKey)) else {
            return false
        }
        return key.isValidSignature(StarSignatureCheck.data(signature), for: StarSignatureCheck.data(message))
    }

    static func data(_ bytes: KotlinByteArray) -> Data {
        Data((0..<bytes.size).map { UInt8(bitPattern: bytes.get(index: $0)) })
    }
}
