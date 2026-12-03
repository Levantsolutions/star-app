package com.starucation.core.update

import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.int
import com.starucation.core.json.long
import com.starucation.core.json.parseObject
import com.starucation.core.json.str
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Data bundles the nightly update fetches (section 9). Data only, never code:
 * no bundle kind can carry scripts, web content or anything executable, and
 * the app never interprets bundle text as code (Apple guideline 2.5.2, Play policy).
 */
enum class BundleKind(
    val key: String,
    /** Payload schema versions this app build understands. */
    val supportedSchemas: Set<Int>,
    val maxBytes: Int,
    /** Small items still download on a metered network. */
    val smallItem: Boolean,
    /** Public bundles need no sign-in and carry no school or personal data. */
    val public: Boolean,
) {
    APP_CONFIG("app-config", setOf(1), 64 * 1024, smallItem = true, public = true),
    STRINGS("strings", setOf(1), 512 * 1024, smallItem = true, public = true),
    BRAND("brand", setOf(1), 32 * 1024, smallItem = false, public = true),
    DEMO("demo", setOf(1), 2 * 1024 * 1024, smallItem = false, public = true);

    companion object {
        fun fromKey(key: String): BundleKind? = entries.firstOrNull { it.key == key }
    }
}

/**
 * The signed envelope. PROPOSED FORMAT, pending the platform (docs/APIS-NEEDED.md #15):
 *
 * ```
 * {"kind":"strings","schema":1,"version":42,"keyId":"k2026a",
 *  "payload":"<base64 of the UTF-8 JSON payload>",
 *  "signature":"<base64 Ed25519 signature over the exact payload bytes>"}
 * ```
 *
 * The signature covers a fixed header with kind, schema, version and keyId, then the
 * exact payload bytes ([signedMessage]), so none of those fields can be swapped or
 * replayed with a raised version. Raw bytes avoid any JSON canonicalisation question.
 */
data class SignedEnvelope(
    val kind: BundleKind,
    val schema: Int,
    val version: Long,
    val keyId: String,
    val payload: ByteArray,
    val signature: ByteArray,
) {
    /** The exact bytes the platform signs: header line, then the payload. */
    fun signedMessage(): ByteArray = signedMessage(kind, schema, version, keyId, payload)

    override fun equals(other: Any?): Boolean = other is SignedEnvelope && kind == other.kind &&
        schema == other.schema && version == other.version && keyId == other.keyId &&
        payload.contentEquals(other.payload) && signature.contentEquals(other.signature)

    override fun hashCode(): Int = (kind.hashCode() * 31 + version.hashCode()) * 31 + payload.contentHashCode()

    companion object {
        fun signedMessage(kind: BundleKind, schema: Int, version: Long, keyId: String, payload: ByteArray): ByteArray =
            "starucation-bundle/1\n${kind.key}\n$schema\n$version\n$keyId\n".encodeToByteArray() + payload

        @OptIn(ExperimentalEncodingApi::class)
        fun parse(text: String): SignedEnvelope {
            val json = parseObject(text)
            val kind = BundleKind.fromKey(json.str("kind")) ?: throw JsonShapeException("unknown bundle kind")
            val version = json.long("version")
            if (version < 1) throw JsonShapeException("version must be positive")
            return SignedEnvelope(
                kind = kind,
                schema = json.int("schema"),
                version = version,
                keyId = json.str("keyId"),
                payload = try { Base64.decode(json.str("payload")) } catch (e: IllegalArgumentException) {
                    throw JsonShapeException("payload is not base64")
                },
                signature = try { Base64.decode(json.str("signature")) } catch (e: IllegalArgumentException) {
                    throw JsonShapeException("signature is not base64")
                },
            )
        }
    }
}

/** Platform crypto. Android: Tink Ed25519Verify. iOS: CryptoKit Curve25519.Signing. Tests: JDK Ed25519. */
fun interface SignatureVerifier {
    fun verifyEd25519(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean
}

/**
 * Public keys pinned in the app: the current key plus at most one rotation key.
 * Keys are build configuration (not secrets); the private keys never leave the platform.
 */
class PinnedKeys(private val keys: Map<String, ByteArray>) {
    init {
        require(keys.size in 1..2) { "pin one current key and at most one rotation key" }
        require(keys.values.all { it.size == 32 }) { "Ed25519 public keys are 32 bytes" }
        require(keys.values.none(::isWeakKey)) { "weak (small-order) public key" }
    }

    fun key(id: String): ByteArray? = keys[id]

    companion object {
        /**
         * Small-order Ed25519 points (libsodium's blocklist, sign bit cleared). A signature
         * can be forged for any message under such a key, so they are never pinned.
         */
        private val SMALL_ORDER = listOf(
            "0000000000000000000000000000000000000000000000000000000000000000",
            "0100000000000000000000000000000000000000000000000000000000000000",
            "26e8958fc2b227b045c3f489f2ef98f0d5dfac05d3c63339b13802886d53fc05",
            "c7176a703d4dd84fba3c0b760d10670f2a2053fa2c39ccc64ec7fd7792ac037a",
            "ecffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f",
            "edffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f",
            "eeffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f",
        )

        fun isWeakKey(key: ByteArray): Boolean {
            val masked = key.copyOf().also { it[31] = (it[31].toInt() and 0x7F).toByte() }
            val hex = masked.joinToString("") { ((it.toInt() and 0xFF) or 0x100).toString(16).substring(1) }
            return hex in SMALL_ORDER
        }
    }
}
