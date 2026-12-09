"""Derive the fixed test-signing key for Dev APK builds from the TEST_SIGNING_SEED secret (decision D-067).

Test builds only; the release signing path is separate and untouched. Run inside the Dev APK workflow:

    python3 derive_test_key.py <output-dir>

reads the seed from the environment variable TEST_SIGNING_SEED and writes <output-dir>/test-signing.p12 (PKCS#12)
and <output-dir>/store-password. Nothing is printed except the certificate's public SHA-256 fingerprint.

The key is the same on every run, and so is its certificate, byte for byte:
- private key: ECDSA P-256, d = (c mod (n - 1)) + 1, where c is 320 bits from HKDF-SHA256(seed, fixed salt,
  fixed label), the "extra random bits" method of FIPS 186-5 A.2.1;
- certificate: fixed subject, serial and validity dates, signed with deterministic ECDSA (RFC 6979), so the
  signature, and with it the whole certificate, never changes.
Only the store's password and container are new each run; Android compares the certificate, not the store.
"""

import datetime
import hashlib
import os
import sys

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives.kdf.hkdf import HKDF
from cryptography.hazmat.primitives.serialization import pkcs12
from cryptography.x509.oid import NameOID

SALT = b"starucation/test-signing/salt/v1"
LABEL = b"starucation test-signing key v1 (test builds only)"
ALIAS = "starucation-test"
SUBJECT = x509.Name([
    x509.NameAttribute(NameOID.COMMON_NAME, "STARUCATION test builds"),
    x509.NameAttribute(NameOID.ORGANIZATION_NAME, "Levant Solutions"),
])
SERIAL = 1
NOT_BEFORE = datetime.datetime(2026, 1, 1, tzinfo=datetime.timezone.utc)
NOT_AFTER = datetime.datetime(2051, 1, 1, tzinfo=datetime.timezone.utc)
# Order of the P-256 group.
N = 0xFFFFFFFF00000000FFFFFFFFFFFFFFFFBCE6FAADA7179E84F3B9CAC2FC632551
MIN_SEED_CHARS = 32


def derive_key(seed: bytes) -> ec.EllipticCurvePrivateKey:
    c = HKDF(algorithm=hashes.SHA256(), length=40, salt=SALT, info=LABEL).derive(seed)
    d = int.from_bytes(c, "big") % (N - 1) + 1
    return ec.derive_private_key(d, ec.SECP256R1())


def certificate(key: ec.EllipticCurvePrivateKey) -> x509.Certificate:
    return (
        x509.CertificateBuilder()
        .subject_name(SUBJECT)
        .issuer_name(SUBJECT)
        .public_key(key.public_key())
        .serial_number(SERIAL)
        .not_valid_before(NOT_BEFORE)
        .not_valid_after(NOT_AFTER)
        .sign(key, hashes.SHA256(), ecdsa_deterministic=True)
    )


def main() -> None:
    if len(sys.argv) != 2:
        sys.exit("usage: derive_test_key.py <output-dir>")
    seed = os.environ.get("TEST_SIGNING_SEED", "")
    if len(seed) < MIN_SEED_CHARS:
        sys.exit(
            "TEST_SIGNING_SEED is missing or shorter than 32 characters. Set it under Settings, Secrets and "
            "variables, Actions, Secrets, as a long random value."
        )
    key = derive_key(seed.encode("utf-8"))
    del seed
    cert = certificate(key)
    password = os.urandom(24).hex()
    out = sys.argv[1]
    os.makedirs(out, mode=0o700, exist_ok=True)
    store = pkcs12.serialize_key_and_certificates(
        ALIAS.encode(), key, cert, None, serialization.BestAvailableEncryption(password.encode())
    )
    for name, data in (("test-signing.p12", store), ("store-password", password.encode())):
        path = os.path.join(out, name)
        fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(fd, "wb") as f:
            f.write(data)
    fingerprint = hashlib.sha256(cert.public_bytes(serialization.Encoding.DER)).hexdigest()
    print(f"Test-signing certificate SHA-256: {fingerprint}")


if __name__ == "__main__":
    main()
