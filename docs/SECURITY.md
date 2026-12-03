# Security self-assessment (OWASP MASVS, target Level 2)

Status as of 2026-12-03, M0 and M1 code. "Done" means implemented in code in this repository;
"Open" means not yet done. Nothing here has been tested on a device yet.

| Area | Control | State |
|---|---|---|
| Storage | Session token sealed with Tink AES-256-GCM under an Android Keystore key, bound to its entry name, in `noBackupFilesDir` | Done |
| Storage | Backup and device transfer disabled (`allowBackup=false`, extraction rules exclude everything) | Done |
| Storage | Sign-out wipes the session store, cache and downloads, unregisters the device and deletes the FCM token | Done |
| Storage | Offline cache limited to section 18, encrypted | Open: no cache yet beyond what is on screen |
| Crypto | Update bundles verified with Ed25519 against pinned keys before any parsing; no downgrade; schema checked; atomic apply; rollback after two failed starts | Done, unit-tested with real Ed25519 |
| Auth | Bearer token only, never cookies; any 401 clears the token, keeps drafts and place | Done |
| Auth | Two-step codes support paste and OS autofill; password managers not blocked | Done (needs device check) |
| Auth | Challenge expiry (5 min) and attempts (5) tracked client-side | Done |
| Network | TLS only; cleartext disabled in network security config; system trust store; no pinning (school addresses vary) | Done |
| Network | No redirects followed; no cookie store; no HTTP cache; timeouts on every request; only contract routes callable | Done |
| Network | Retries only for idempotent requests; 429 honours Retry-After | Done |
| Platform | Verified App Links on starucation.com only; no custom URL scheme carrying data | Done in manifest; site files are an owner action |
| Platform | Screenshots blocked on grades, safeguarding, payroll and health screens (FLAG_SECURE, recents) | Open: those screens arrive in M3 to M5 |
| Platform | Optional app lock after 5 minutes away | Done (needs device check) |
| Platform | Rooted or jailbroken devices: warn, do not block, record nothing | Open: wording ready (`rooted_warning`), check not wired |
| Privacy | No analytics, ads or tracking SDKs; privacy gate enforces | Done |
| Privacy | Push payloads content-free; unknown payloads ignored | Done |
| Privacy | Crash reporting off; redactor ready for an approved vendor | Done (no vendor) |
| Privacy | Logs and `toString()` of requests, responses and sessions never show tokens, bodies or query strings | Done |
| Code | Name, secret, palette, strings, no-AI and privacy gates in CI | Done |
| Code | R8 minification for release | Done in build file |
| Resilience | User-written text shown as plain text with bidi controls stripped and automatic direction | Done for notifications |

Independent review of the security-sensitive parts of this change is recorded in the PR.
