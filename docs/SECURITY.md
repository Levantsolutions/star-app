# Security controls in place

The controls implemented in this repository's code and CI as of 2026-12-04 (M0 and M1), measured
against OWASP MASVS Level 2. This file lists what is in place; planned work is tracked with the
platform team.

| Area | Control |
|---|---|
| Storage | Session token sealed with Tink AES-256-GCM under an Android Keystore key, bound to its entry name, in `noBackupFilesDir` |
| Storage | Backup and device transfer disabled (`allowBackup=false`, extraction rules exclude everything) |
| Storage | Sign-out unregisters the device, ends the sessions (retried at the next start if offline) and wipes the session store, cache and downloads |
| Storage | The offline copy (last Today and at most 50 notifications) is sealed like the session token, kept for one account at a time (signing in as someone else or to another school wipes it first) and wiped on sign-out; actions are never answered from it. Family pages and announcements are held in memory only, never in the offline copy, and dropped on sign-out (D-075) |
| Storage | Display size, light or dark, and the last child chosen are kept in the app's private settings under hashed keys; the child is kept only as a one-way hash of their id and removed on sign-out |
| Crypto | Signed app config: Ed25519 over the payload bytes against the environment's pinned current and next public keys, each bound to the one epoch it signs; small-order keys refused; type, environment and key id checked inside the signed bytes; versions never go lower; a newly fetched expired config and rolled-back configs refused (a held config past its expiry stays in use, marked stale, and keeps the version floor; D-114); demo file checked by SHA-256; atomic, serialised apply; rollback after two starts that never drew a frame |
| Crypto | Config keys are public verification keys only. No private key is ever in the app, this repository or GitHub settings; the platform signs and keeps its private keys |
| Crypto | Test builds only: signed with a fixed test key derived inside the Dev APK run from the `TEST_SIGNING_SEED` secret and deleted at the run's end, even on failure; never printed, uploaded or committed; the workflow cannot start from a pull request (CI gate). The release key is separate and not yet made (D-067) |
| Auth | Bearer token only, never cookies. A 401 from the platform ends the session and keeps drafts and place |
| Auth | A redirect or refusal from in front of the platform (no contract JSON error) reads "Can't reach the school service. Try again later.", never as a wrong password; the session is kept and no sign-in attempt is used up |
| Auth | Two-step codes support paste and OS autofill; password managers are not blocked |
| Auth | Two-step challenge expiry (5 minutes) and attempts (5) tracked in the app |
| Auth | Step 1.7 in the app: the set-up challenge (15 minutes, 5 codes) and the change ticket (10 minutes) are kept in memory only and dropped when the step ends; the authenticator key and the recovery codes are shown once in secure windows (FLAG_SECURE), as is the new-password screen, as text only (no QR code, no copy button, no hand-off to another app), and never stored, logged or put in saved screen state; `toString()` of every answer carrying them is redacted (D-073). Settings > Account (password change, new recovery codes, step-up prompt) is a secure window throughout; the typed password and code are held in memory only while a step-up is open and dropped when it is answered, closed, or on sign-out; the new session after a password change is saved only through the existing secure storage (D-074) |
| Auth | A 403 `step_up_required` is its own error; the app confirms with a code and repeats the refused request exactly once, never in a loop |
| Network | TLS only; cleartext disabled in the network security config; system trust store |
| Network | Fixed hosts only: app.starucation.com in release builds, the Dev host in Dev builds only. No host is ever taken from the person, a link, an invitation, a QR code or an API answer; no school name or list is shown before sign-in |
| Network | No redirects followed; no cookie store; no HTTP cache; timeouts on every request; only contract routes callable |
| Network | Retries only for idempotent requests; 429 honours Retry-After |
| Platform | Optional app lock (BiometricPrompt or device credential) after 5 minutes away, also after the process is killed |
| Platform | Permissions limited to an allow-list checked on the merged manifest. `USE_FINGERPRINT`, added by androidx.biometric, is limited to Android 8.0 and 8.1 (`maxSdkVersion` 27) and CI checks the limit |
| Privacy | No analytics, ads or tracking SDKs; the privacy gate enforces it |
| Privacy | No analytics or crash reporting in the app. The one push library is `firebase-messaging`, for the silent config push only (D-102, D-103); every other Firebase product, the Google services plugin and any other directly declared Play services library stay blocked by the privacy gate. firebase-messaging brings its own dependencies (Firebase Installations, Play services cloud messaging, tasks and basement, and the data transport libraries); none is used directly |
| Push | Config push only (D-103): topic `config-<environment>`, no account, school or person in the topic or message. The app acts only on exactly `{ kind: "config", v: "1" }` with no notification block, then runs the ordinary signed update 0 to 10 minutes later; nothing in the message is stored or logged. No notification is ever shown: the service handles the delivered message itself (the library's display path never runs), the library's own messaging service is removed, Play services notification delegation is off, auto-init (no token until the app subscribes), analytics collection and delivery metrics are off, and Firebase starts only from build-time values (its start-up provider is removed). The privacy gate checks those manifest settings. Hosts the library uses: Firebase Installations (firebaseinstallations.googleapis.com, from the app) and FCM registration and topics through Google Play services; only in builds with the push values; the subscription at each launch creates the installation ID and token at first launch and contacts those services at each launch (no account or person is sent). The app's own calls stay on its fixed hosts. A data-only topic message needs no POST_NOTIFICATIONS on Android 13+, and the app does not ask for it for this |
| Privacy | No logging in the app's own code (the privacy gate fails the build on any log call), so no pupil name or record can reach a log; stored files are named by hashes, never by a person or a document |
| Privacy | Photos for upload are re-encoded in memory and stripped of all metadata (EXIF with GPS location, XMP, IPTC, ICC, comments, thumbnails, trailing bytes), then checked before sending; never saved to the gallery or the cache, never in saved state; the camera's private file is deleted after reading, on cancel, when the screen closes and at the next start; no camera or storage permission. Expense receipts and inbox attachments (D-091, D-112) come from the system document picker only, are checked by their first bytes, size and count before upload, and are held in memory only. Every image goes through the same re-encode (JPEG, PNG and WebP as themselves, HEIC and HEIF to JPEG), and a PNG or WebP is checked free of EXIF, XMP and text chunks before sending. A PDF is sent as it is, and the person is told first that a scan may carry details |
| Platform | Screenshots, screen recording and the recent-apps thumbnail are blocked (FLAG_SECURE) on screens that show photos |
| Privacy | Crash reporting off; a redactor is ready for an approved vendor |
| Privacy | Logs and `toString()` of requests, responses and sessions never show tokens, bodies or query strings |
| Resilience | User-written text in notifications shown as plain text, bidi controls stripped, automatic direction |
| Code | Name, secret (gitleaks), palette, strings, no-AI, privacy, CI and demo gates on every ready PR |
| Code | R8 minification for release builds |
| Code | The Dev host is never committed: it is given per Dev APK run (or by an optional secret), checked, masked in the run log, and the APK artifact is kept 1 day; PR builds never receive it |
| Code | Fonts come from the public google/fonts repository, pinned to one commit, each file checked against its SHA-256 and kept unmodified; the font workflow uses no secrets, runs only the repository's own code, and runs the name gate before keeping any file. No workflow may approve a pull request |
| Code | Dev APK artifacts are kept 1 day |

An independent reviewer reads every security-sensitive change before it is merged.
