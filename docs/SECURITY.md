# Security self-assessment (OWASP MASVS, target Level 2)

Status as of 2026-12-03, M0 and M1 code. "Done" means implemented in code in this repository;
"Open" means not yet done. Nothing here has been tested on a device yet.

| Area | Control | State |
|---|---|---|
| Storage | Session token sealed with Tink AES-256-GCM under an Android Keystore key, bound to its entry name, in `noBackupFilesDir` | Done |
| Storage | Backup and device transfer disabled (`allowBackup=false`, extraction rules exclude everything) | Done |
| Storage | Sign-out unregisters the device, ends sessions (retried at next start if offline), deletes the FCM token, wipes the session store, cache and downloads | Done |
| Storage | Offline cache limited to section 18, encrypted | Open: no cache yet beyond what is on screen |
| Crypto | App config per MOBILE-API-2 decision 16: Ed25519 over the payload bytes against the environment's pinned current and next keys, small-order keys refused, `typ`, `env` and `kid` checked inside the signed bytes, (epoch, seq) never lower, expired bundles refused, rolled-back versions refused, demo file checked by SHA-256, atomic and serialised apply, rollback after two starts that never drew a frame | Done; core unit-tested with real Ed25519 |
| Auth | Bearer token only, never cookies; any 401 clears the token, keeps drafts and place | Done |
| Auth | Two-step codes support paste and OS autofill; password managers not blocked | Done (needs device check) |
| Auth | Challenge expiry (5 min) and attempts (5) tracked client-side | Done |
| Network | TLS only; cleartext disabled in network security config; system trust store; no pinning (school addresses vary) | Done |
| Network | No redirects followed; no cookie store; no HTTP cache; timeouts on every request; only contract routes callable | Done |
| Network | Retries only for idempotent requests; 429 honours Retry-After | Done |
| Network | **Address gap closed (owner decision, D-033).** The app talks only to hosts fixed at build time: app.starucation.com in release builds, the Dev host in Dev builds only. It never accepts a host from the person, a link, an invitation, a QR code or an API answer, so no link or look-alike server can receive a password. No school name or list is shown before sign-in. Discovery code and the App Link intent filter are removed | Done |
| Platform | Screenshots blocked on grades, safeguarding, payroll and health screens (FLAG_SECURE, recents) | Open: those screens arrive in M3 to M5 |
| Platform | Optional app lock after 5 minutes away, also after process death | Done (needs device check). Recents thumbnail is not hidden yet (with FLAG_SECURE work) |
| Platform | Rooted or jailbroken devices: warn, do not block, record nothing | Open: wording ready (`rooted_warning`), check not wired |
| Privacy | No analytics, ads or tracking SDKs; privacy gate enforces | Done |
| Privacy | Push payloads content-free; unknown payloads ignored | Done |
| Privacy | Crash reporting off; redactor ready for an approved vendor | Done (no vendor) |
| Privacy | Logs and `toString()` of requests, responses and sessions never show tokens, bodies or query strings | Done |
| Code | Name, secret, palette, strings, no-AI and privacy gates in CI | Done |
| Code | R8 minification for release | Done in build file |
| Resilience | User-written text shown as plain text with bidi controls stripped and automatic direction | Done for notifications |

## Independent review, 2026-12-03

A separate reviewer agent read the security-sensitive code and reported 12 findings (4 high, 4 medium, 4 low). Fixed in the same PR: invitation-link phishing path (shown host, links ignored after sign-in), unsigned envelope header, forgeable fallback key, rollback misfires and replays, app lock after process death, bundle store overlap and partial writes, privacy gate bypasses, sign-out order and offline retry, address look-alikes and ports, link replay on recreate, a no-AI pattern typo, and the gitleaks licence issue. Since then the address question is closed by the fixed-host rule (D-033), which supersedes the invitation-link fixes. Open: recents thumbnail hiding, pinning CI actions by commit SHA.

## Independent review, second round (2026-12-03)

A reviewer agent read the fixed-host and app-config changes: 9 findings (1 high, 2 medium, 6 low). All fixed in the same PR (D-040). The fixed-host rule was confirmed: release builds never use the Dev host, redirects are off, the demo path stays on the same host, signatures are checked before parsing, and no token is logged.

