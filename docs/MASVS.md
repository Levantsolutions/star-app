# MASVS v2 self-assessment (L2)

- Date: 2026-12-22
- Commit assessed: dc51b28 (main)
- Standard: OWASP MASVS v2, profile MASVS-L2. MASVS-RESILIENCE controls are informational only.
- Scope: the Android app (`androidApp/`) and the shared core (`shared/`) in this repository. The platform, the
  store listing and the privacy notice are out of scope.
- Method: static reading of this repository only. No device, emulator, proxy or dynamic test was run. A claim
  below is made only when the code was read. Anything that could not be checked by reading is marked
  "Unverified:" with what would verify it.
- Review: Independently reviewed on 2026-12-22 by reading the code; corrections applied.
- Updated 2026-12-23 (D-185) against main b06acc8: statuses and texts now take in the fixes since (D-138 to D-158).
  A fixed gap keeps its old text struck through with where it was fixed. Owner items are unchanged.
- Paths are relative to the repository root. `A/` means `androidApp/src/main/java/com/starucation/app/`,
  `C/` means `shared/src/commonMain/kotlin/com/starucation/core/`, `AT/` means
  `androidApp/src/test/java/com/starucation/app/` and `CT/` means `shared/src/commonTest/kotlin/com/starucation/core/`.

Legend:

- **Met**: the control is in place in code, with the evidence named.
- **Gap**: missing or only partly in place. The gap id says what is missing.
- **N/A**: not applicable, with the reason.
- **Gap (info)**: a MASVS-RESILIENCE control that is not in place. Informational only for this profile.

## Summary

| Control | Status | Reason |
|---|---|---|
| MASVS-STORAGE-1 | Met | Tink + Keystore for all personal data; a store whose key the Keystore does not wrap is refused and its key and entries deleted (GAP-5, D-139, `SecureStoreTest`); the wipes are tested on a real context (`AccountWipeTest` D-141, `LockedAccountWipeTest` D-153; GAP-6); Unverified on a device: the Keystore path (Robolectric has no Keystore; the tests use software keys). |
| MASVS-STORAGE-2 | Gap | No logs, no backup; private fields keep text off the clipboard and out of keyboard learning (GAP-3, D-140); nothing personal in saved state and an age limit on what a 401 leaves (GAP-8, GAP-18, D-139). Open: browser history after sign-out (GAP-19, owner); the display-size key stays by the owner's D-056 |
| MASVS-CRYPTO-1 | Met | AES-256-GCM (Tink), Ed25519, SHA-256, SecureRandom; no home-made crypto |
| MASVS-CRYPTO-2 | Met | Data key wrapped by a non-exportable Keystore key per store; a key the Keystore does not wrap is never used (GAP-5, D-139); only public verification keys in the app; Unverified on a device: the Keystore refusal path, and whether the key is hardware-backed. |
| MASVS-AUTH-1 | Met | Bearer token, no cookies, server-side sign-out, expiry, two-step, 401 ends the session |
| MASVS-AUTH-2 | Gap (accepted) | App lock bound to a Keystore key opened only through `BiometricPrompt`'s `CryptoObject` (GAP-7, D-142); off by default for guardians and pupils (owner, D-010); residuals (D-142): Android 8 to 10 without a strong biometric keeps the event-bound lock; a token that cannot be ended lasts to its expiry in three cases; Unverified on a device: the prompt guarding the key on each Android version (HANDOFF device round). |
| MASVS-AUTH-3 | Met | Platform's 403 `step_up_required` drives a code prompt before payments, slips, claims, leave and account changes |
| MASVS-NETWORK-1 | Met | TLS only, cleartext off, system CAs only, no redirects, fixed hosts |
| MASVS-NETWORK-2 | Gap | No certificate pinning (GAP-4) |
| MASVS-PLATFORM-1 | Met | One exported activity (launcher only); service and provider not exported; no deep links, no PendingIntents; with no browser the app says so instead of crashing (GAP-20, D-141); library components on the release merge read (D-177), the CI step for it waits for the owner |
| MASVS-PLATFORM-2 | N/A | No WebView in the app; external pages open in Custom Tabs |
| MASVS-PLATFORM-3 | Met | The signed-in shell holds FLAG_SECURE for every screen of a real session and Recents is blank on Android 13+ (GAP-1, GAP-2, D-138), tested on the real activity (GAP-6, D-158); step-up codes masked (GAP-16, D-140); touches through another app's window dropped in a real session (`filterTouchesWhenObscured`, D-262); Unverified on a device: the overlay trade-off (dimmers, chat heads) and screenshots refused and Recents blank in a real session (HANDOFF device round, D-138). |
| MASVS-CODE-1 | Gap (accepted) | targetSdk 36 is current (D-148); minSdk 26, kept by the owner, allows Android versions without security updates (GAP-9, D-150) |
| MASVS-CODE-2 | Gap | Forced update via signed config works; the platform's 426 cannot fire yet (GAP-10) |
| MASVS-CODE-3 | Met | Versions locked (dependency locking), libraries allow-listed, OSV-Scanner on the 199 shipped dependencies in the gates and CI (GAP-11, D-149) |
| MASVS-CODE-4 | Met | Strict JSON parsing, fixed URL checks, content-free push parsing, bidi and control characters stripped |
| MASVS-RESILIENCE-1 | Gap (info) | No root or emulator detection (GAP-14) |
| MASVS-RESILIENCE-2 | Gap (info) | No runtime tamper check; signed config only (GAP-14) |
| MASVS-RESILIENCE-3 | Gap (info) | R8 shrinking and obfuscation in release; nothing more (GAP-14) |
| MASVS-RESILIENCE-4 | Gap (info) | Release is not debuggable, but the debuggable Dev build goes to testers; no debugger or hook detection (GAP-14, GAP-21) |
| MASVS-PRIVACY-1 | Met | Five permissions in the app's manifest, and the allow-list holds only those (GAP-15, D-141); no camera or storage permission; photo metadata stripped; no advertising ID |
| MASVS-PRIVACY-2 | Met | No analytics, ads or crash reporting; no device or account id sent with the push |
| MASVS-PRIVACY-3 | Gap | Privacy notice is linked; its content and the store data-safety form are not in this repo (GAP-12) |
| MASVS-PRIVACY-4 | Gap | Sign-out wipes the app's data but not the browser's; no in-app route to ask for deletion of the account or its data (GAP-13, GAP-19) |

Counts: Met 12, Gap 5, Gap (accepted) 2, N/A 1, Gap (info) 4. Total 24 (22 Dec: Met 8, Gap 11, N/A 1, Gap (info) 4).

## MASVS-STORAGE

### MASVS-STORAGE-1: The app securely stores sensitive data. **Met** (was Gap; D-139, D-141)

What is in place:

- `A/platform/SecureStore.kt` (22 Dec line numbers dropped; the file has grown). Each value is sealed with Tink AES-256-GCM. The Tink keyset is
  wrapped by an Android Keystore key `star_master_<store>` and kept in the shared preferences file
  `star_keyset_prefs`. Each value is bound to its entry name as associated data. Files
  live in `noBackupFilesDir/secure/`, named `<store>-<hash of entry name>`. Writes go through a
  temp file and a rename. A value that fails to decrypt is deleted.
- Seven sealed stores in `A/AppGraph.kt`: `session` (token, expiry, person id, name, role, school name, school id when sent, D-199), two
  pending slots `pending` and `pending2` (tokens of sign-outs not yet confirmed; a slot whose key is refused hands its
  tokens to the other, D-139), `offline` (offline copy, owner-checked on every read and write), `checkout` (open card
  checkout ref, invoice id and start time), `demo` (demo progress only) and `lock` (the app lock's wrapped data key,
  D-142). With the app lock on, the session and the offline copy are also sealed under the lock's key (D-142).
- Plain shared preferences hold nothing personal: see Child safety 8.
- Config files in `filesDir/config/` are public, signed data (`A/update/AndroidUpdate.kt:30-36`).

What is missing:

- ~~No check that Tink really wrapped the keyset with the Keystore key~~: fixed in D-139 (GAP-5). `SecureStore` checks
  `isUsingKeystore` after `build()` (`A/platform/SecureStore.kt:179`); if it is false the key is never used, that
  store's key and entries are deleted and the store stays unavailable (`SecureStore.Unavailable`, line 53) until the
  next start. Tests: `AT/platform/SecureStoreTest.kt`. The 22 Dec finding, kept for the record: Tink does fall back. In tink-android
  1.15.0, when the Android Keystore fails, `AndroidKeysetManager` logs "cannot use Android Keystore, it'll be
  disabled" and stores the AES keyset in cleartext in `star_keyset_prefs`. Later starts read it as cleartext.
  `A/platform/SecureStore.kt:25-30` does not check for this, so every sealed store can end up with its key
  beside it in plain form. Verified by disassembling the cached tink-android-1.15.0.jar
  (`AndroidKeysetManager$Builder`). See GAP-5.
- ~~No test writes, reads and clears a `SecureStore`, and no test runs `AppGraph.wipeAccount`~~: fixed (GAP-6):
  `AT/platform/SecureStoreTest.kt` (D-139), `AT/AccountWipeTest.kt` (D-141), `AT/LockedAccountWipeTest.kt` (D-153). 22 Dec text: The only
  `SecureStore` test checks that the key is unwrapped lazily (`AT/ColdStartLockTest.kt`,
  `aSecureStoreUnwrapsItsKeyOnlyAtFirstUse`). See GAP-6.

Tests: `CT/offline/OfflineSourceTest.kt` (`wipeLeavesNothingBehind`, `aDamagedCopyIsIgnored`),
`CT/fees/CheckoutMemoryTest.kt`, `CT/session/SessionAndSignOutTest.kt`
(`theStorageKeyIsStablePerPersonAndNamesNoOne`), `CT/push/PushAndPrivacyTest.kt`
(`storageKeysAreOpaqueAndStable`).

### MASVS-STORAGE-2: The app prevents leakage of sensitive data. **Gap**

What is in place:

- Backup and device transfer off: `androidApp/src/main/AndroidManifest.xml:26-28` (`allowBackup="false"`,
  `fullBackupContent="false"`, extraction rules) and `androidApp/src/main/res/xml/data_extraction_rules.xml`
  (every domain excluded for cloud backup and device transfer).
- No logging in app code. The privacy gate fails on any `android.util.Log`, `Log.x(`, `println(`,
  `printStackTrace(` or `Timber.` in `androidApp/src/main/`, `shared/src/commonMain/` and
  `shared/src/androidMain/` (`scripts/gates/privacy_gate.py`, the "logging in app code" check in `main`). A search of those folders found none.
- `toString()` is redacted on sessions, requests and responses (`C/session/Session.kt:22`,
  `C/net/Http.kt:43,67`) and on child pages, people and notifications (tests below).
- The safeguarding concern is held in memory only, kept out of saved state, cleared on screen-off
  (`A/ui/screens/ConcernDraft.kt:17-116`, `A/ui/screens/Concern.kt:84-89`).
- The keyboard is asked not to learn the concern text (`IME_FLAG_NO_PERSONALIZED_LEARNING`,
  `A/ui/components/PrivateTextInput.kt`, the interceptor in `PrivateTextInput`). Since D-140 every private free-text field sets this flag too.
- Autocorrect is off on passwords, step-up codes and the collector name, and since D-140 also on the absence and
  pickup note, inbox and chat text, slip answers and the reason for leave.
- Passwords and two-step codes stay out of saved state (`AT/SignInSavedStateTest.kt`).
- Photos are re-encoded and stripped of metadata before upload; the camera file is deleted after reading
  (`A/platform/Photos.kt:28-60`, `C/photo/`).
- A document to sign is drawn from memory on API 30+, and from a random-named cache file deleted at once on
  API 26-29 (`A/platform/SignView.kt:41-71`).

What is missing:

- ~~Copy and cut open on ordinary sensitive text fields; keyboard learning on free-text fields~~: fixed in
  D-140 (GAP-3). See Child safety 2.
- ~~The saved-state Bundle holds ids~~: fixed in D-139 (GAP-18; `AT/ShellSavedStateTest.kt`, `AT/SignInSavedStateTest.kt`).
  22 Dec text: the system saved-state Bundle holds the sign-in email (`A/ui/screens/Onboarding.kt:87`), the open child id
  (`A/ui/screens/Home.kt:149`) and the navigation and focus ids (`A/ui/screens/Shell.kt:162, 167`). Only the
  concern and passwords are kept out. See GAP-18.
- ~~After a 401 with no later sign-in, the sealed offline copy and checkouts stay on the phone with no time limit~~:
  fixed in D-139 (GAP-8; `StaleAccountData.sweep` at a start with no session). A display-size key hashed from the
  person's id stays after sign-out, by the owner's D-056. See Child safety 9.
- Open (owner): browser history of web paths opened in Custom Tabs stays after sign-out. See GAP-19.
- Screenshot and Recents exposure is assessed under MASVS-PLATFORM-3.

Tests: `CT/privacy/RedactionTest.kt` (all four), `CT/push/PushAndPrivacyTest.kt`
(`redactorRemovesPersonalData`), `AT/KeptWorkTest.kt` (`keptWorkNeverPrintsWhatWasWritten`),
`AT/AppViewModelStartAndSignInAgainTest.kt` (`aSignedScreenNeverPrintsTheToken`), `AT/ConcernScreenTest.kt`
(`nothingIsInSavedState`), `CT/photo/PhotoPrivacyTest.kt`, `CT/photo/ImageMetadataTest.kt`,
`AT/UploadPrepTest.kt`.

## MASVS-CRYPTO

### MASVS-CRYPTO-1: The app employs current strong cryptography and uses it according to industry best practices. **Met**

- Storage: Tink AEAD `AES256_GCM` with associated data (`A/platform/SecureStore.kt:23-32, 43, 51`).
- Signed app config: Ed25519 through Tink, with pinned current and next keys, small-order keys refused
  (`C/update/TinkSignatureVerifier.kt`, `C/update/ConfigUpdater.kt`). Demo file checked by SHA-256
  (`A/AppGraph.kt:97`).
- Randomness: `SecureRandom` for the payment idempotency key (through `platformRandomBytes`, `shared/.../core/state/PayModel.kt`, D-311) and the install
  spread (`A/update/AndroidUpdate.kt:154`). The multipart boundary uses `Random.Default`
  (`C/net/Multipart.kt:59`); it is not a secret, so this is fine.
- `stableHash` is FNV-1a and is documented as "not a security boundary" (`C/session/Session.kt:32-40`). It only
  names files and owner tags inside sealed stores.

Tests: `shared/src/androidUnitTest/kotlin/com/starucation/core/update/ConfigUpdaterTest.kt`
(`refusesEveryBadCase`, `weakKeysCannotBePinned`, `leakedOldKeyCannotFreezeTheApp`,
`demoWithWrongHashIsRefusedAndNothingApplies`).

### MASVS-CRYPTO-2: The app performs key management according to industry best practices. **Met** (was Gap; D-139)

- The data keyset is generated on the phone and meant to be wrapped by a non-exportable Android Keystore key,
  one per store (`A/platform/SecureStore.kt`).
- ~~Gap: a keyset in the clear is used~~: fixed in D-139 (GAP-5, see MASVS-STORAGE-1). 22 Dec text: if the Keystore fails, Tink's `AndroidKeysetManager` (tink-android 1.15.0) logs "cannot use Android
  Keystore, it'll be disabled" and stores the AES keyset in cleartext in the `star_keyset_prefs` shared
  preferences. Later starts read it as cleartext. `SecureStore.kt:25-30` does not check `isUsingKeystore()`, so
  the app keeps sealing data with a key stored in plain form next to it. Verified by disassembling the cached
  tink-android-1.15.0.jar (`AndroidKeysetManager$Builder`). See GAP-5.
- No private key is in the app or the repository. Config keys are public verification keys from build
  configuration, checked at build time (`androidApp/build.gradle.kts`, `preReleaseBuild` check) and parsed by
  `parsePinnedKeys` (`A/platform/SecureStore.kt:74-80`). Key rotation uses the "next" key and its epoch.
- Unverified: whether the Keystore key is hardware-backed on a given phone. A key attestation check on a device
  would verify.

Tests: `ConfigUpdaterTest.kt` (`orderingAcrossEpochs`, `weakKeysCannotBePinned`).

## MASVS-AUTH

### MASVS-AUTH-1: The app uses secure authentication and authorization protocols and follows the relevant best practices. **Met**

- Bearer token in the `Authorization` header, `Cache-Control: no-store` on every call, no cookie store
  (`C/api/MobileApi.kt:308-317`, `C/net/ktor/KtorTransport.kt:36-46`).
- The session has an expiry and is never printed (`C/session/Session.kt:22`).
- A 401 ends the session at once (`C/state/AppModel.kt` `sessionEnded`). Sign-out (`C/state/AppModel.kt` `signOut`) ends the sessions on the platform
  and retries until confirmed (`A/AppGraph.kt:297-344`, decision D-030, D-121).
- Two-step sign-in, recovery codes and password change follow the platform's flow; the set-up key and codes
  are shown once in secure windows and never stored (`C/auth/`, `A/ui/screens/AccountSetup.kt:46-110`).
- Authorization is decided by the platform; the app only hides what the capability answer does not grant
  (`C/capability/`).

Tests: `CT/auth/SignInFlowTest.kt`, `CT/auth/AccountFlowTest.kt`, `CT/api/AccountSecurityTest.kt`,
`CT/api/EdgeRefusalTest.kt`, `CT/session/SessionAndSignOutTest.kt`, `AT/AccountModelTest.kt`,
`AT/PupilRefusalTest.kt`, `AT/AppViewModelStartAndSignInAgainTest.kt`.

### MASVS-AUTH-2: The app performs local authentication securely according to the platform best practices. **Gap (accepted)** (D-142; default off for guardians and pupils by the owner's D-010)

What is in place:

- App lock with `BiometricPrompt` (`A/platform/AppLockPrompt.kt`, since D-142 with a `CryptoObject`), strong
  biometrics or device credential, after 5 minutes away, saved as wall-clock time so it survives process death, and a
  clock set backwards counts as away (D-010, D-029). Nothing of the session is drawn while locked. (22 Dec line
  numbers in `MainActivity.kt` dropped: the prompt has moved.)
- Several windows (D-249): the key closes when the last window that shows the session, or has an unlock or a sign-in's
  save on its way, closes for good, and when a save or an unlock ends with no such window (a window still starting is
  not a holder: it then lands on its lock, fail-safe; since D-263 the key is checked again when a start
  ends, so a key its reseal opened with no window left to hold it closes); a new
  window then opens on the lock (`AT/LockButtonTest.kt`, `AT/AppLockWindowsTest.kt`, `AT/StartResealHolderTest.kt`); a
  window's kept lock survives its remake and another window's unlock; the lock button asks again after a system cancel
  (`AT/LockButtonTest.kt`); a data key replaced in memory is zeroed (`AT/platform/LockLayerTest.kt`); a seal that fails after a new key writes
  nothing, never the session in the clear (`AT/platform/SessionSealTest.kt`). The open card checkouts are sealed in the same hold as a new
  key, so another window's lock just after it never drops them (D-261, `AT/platform/SessionSealTest.kt`). A start's pending lock is decided with the screen as it is
  when its effect runs, so a session read just after the first frame never shows unlocked (a fault found on main, D-249;
  `AT/LockButtonTest.kt`, pinned in `AT/TwoPromptsTest.kt`). The registry of
  windows is in memory only and fails closed: a new process starts with the key closed.

What is missing:

- ~~The unlock is event-bound~~: since D-142 the session and offline copy are sealed under a key only the unlock's
  `CryptoObject` opens, wherever the lock is on and the phone can hold the key. Residuals (D-142, accepted by the
  liaison): (i) Android 8 to 10 without a strong biometric keeps the event-bound lock; (ii) after the screen lock is
  removed, the old token cannot be ended and lasts until its platform expiry (at most 8 or 12 hours); (iii) "Sign in
  again instead" at the lock leaves the token in the same state; (iv) a store whose Tink key is refused cannot hand on
  a sealed session's token to be ended, which also ends at expiry.
- The lock is off by default for guardians and pupils (owner decision D-010, kept in D-142: accepted).
- See GAP-7 (fixed in D-142, with the residuals above).

Tests: `AT/ColdStartLockTest.kt` (lock timing and cold start), `AT/AppLockKeyFlowTest.kt` (the key flow, D-142). The
prompt itself is unverified on a device: to be checked in the owner's device round (HANDOFF).

### MASVS-AUTH-3: The app secures sensitive operations with additional authentication. **Met**

- A 403 `step_up_required` from the platform is its own error. The app asks for a code and repeats the refused
  request once, never in a loop (`C/approvals/StepUpFlow.kt`). Used for card payments
  (`A/ui/screens/Fees.kt:162`), permission slips (`A/ui/screens/Forms.kt:322`), expense claims
  (`A/ui/screens/ExpenseClaimPage.kt:220`), leave decisions (`A/ui/screens/LeavePage.kt:166`) and account
  changes (`A/ui/screens/Account.kt:119`).
- The payment is resent with the same idempotency key after a step-up (`C/fees/CheckoutFlow.kt:204`).

Tests: `CT/approvals/StepUpFlowTest.kt` (`aSecondStepUpAsksToConfirmAgainAndNeverLoops`),
`CT/fees/CheckoutFlowTest.kt`, `AT/PayModelTest.kt`, `CT/expenses/ExpenseFlowsTest.kt`,
`CT/forms/SlipFlowTest.kt`.

## MASVS-NETWORK

### MASVS-NETWORK-1: The app secures all network traffic according to the current best practices. **Met**

- `androidApp/src/main/res/xml/network_security_config.xml`: `cleartextTrafficPermitted="false"`, trust anchors
  `system` only, no `debug-overrides`, so user-added CAs are not trusted in any build.
- `C/net/ktor/KtorTransport.kt:36-49`: requests must be `https://` (line 49), redirects are not followed
  (line 39), timeouts on every request (lines 40-44), no cookie or cache plugin installed, no logging plugin.
- Fixed hosts: release builds always use the production origin; Dev builds take a checked origin from build
  configuration only (`C/host/ApiHost.kt:14-46`, `A/AppGraph.kt:69`, D-033).

Tests: `CT/host/ApiHostTest.kt` (`releaseIsAlwaysProduction`, `devBuildNeverFallsBackToProduction`).
~~Unverified: no test drives `KtorTransport` itself~~: `shared/src/androidUnitTest/.../net/ktor/KtorTransportTest.kt` does, on OkHttp with an
interceptor in place of the server: `http://` refused before sending, redirects not followed, no cookies kept (D-166).

### MASVS-NETWORK-2: The app performs identity pinning for all remote endpoints under the developer's control. **Gap**

- No pinning. The comment in `network_security_config.xml` says "school addresses vary", which no longer
  holds: since D-033 the app talks only to fixed hosts, so pinning is now possible.
- The signed config is pinned to public keys (`ConfigUpdater`), which protects the config but not the API
  traffic.
- See GAP-4.

## MASVS-PLATFORM

### MASVS-PLATFORM-1: The app uses IPC mechanisms securely. **Met**

- `androidApp/src/main/AndroidManifest.xml`: `MainActivity` is exported for the launcher only (lines 37-45);
  no `VIEW` or `BROWSABLE` filter, no app links. `MainActivity` reads no data from its intent (no `intent`
  use in `A/MainActivity.kt`).
- `ConfigPushService` is not exported (lines 72-79); it acts only on the exact config data message
  (`A/update/ConfigPushService.kt:24-41`).
- The photo `FileProvider` is not exported, grants per-URI access only, and shares one folder,
  `files/photos-in-progress/` (lines 82-90, `androidApp/src/main/res/xml/photo_paths.xml`).
- Firebase's own start-up provider and messaging service are removed (lines 59-71).
- The only runtime receiver (screen off) is registered `RECEIVER_NOT_EXPORTED`
  (`A/ui/screens/ConcernDraft.kt:113-115`).
- No `PendingIntent` and no exported receiver in app code (verified by search of `androidApp/src/main/` and
  `shared/src/`).
- ~~`openInBrowser` crashes with no browser installed~~: fixed in D-141 (GAP-20). It catches
  `ActivityNotFoundException` and says no browser is installed (`A/ui/screens/Onboarding.kt:220-227`).
- Components that libraries add, read on the release merge (D-177; the `nonMinifiedRelease` variant, which is the
  release build type without the config keys): every exported one is behind a system or signature permission:
  WorkManager's `SystemJobService` (`BIND_JOB_SERVICE`), Firebase's `FirebaseInstanceIdReceiver` (`c2dm.SEND`, held only
  by Google Play services), and WorkManager's `DiagnosticsReceiver` and the profile installer's `ProfileInstallReceiver`
  (`DUMP`, held only by the shell and the system). Everything else is `exported=false`; no `debuggable`; the manifest
  gate passes on it.

Tests: `AT/update/ConfigPushServiceTest.kt` (`theConfigMessageIsAPush`, `anythingElseIsNot`); the privacy
gate checks the push manifest settings and that the messaging service is not exported
(`scripts/gates/privacy_gate.py`: `push_manifest_problems`, and the push checks in `main`).

### MASVS-PLATFORM-2: The app uses WebViews securely. **N/A**

No `WebView` class is used in `androidApp/src/main/` or `shared/src/`. Web steps open in a Custom Tab, https
only (`A/ui/screens/Onboarding.kt:220-227`). See Child safety 6.

### MASVS-PLATFORM-3: The app uses the user interface securely. **Met** (was Gap; D-138, D-140, D-158)

What is in place:

- `SecureWindow()` sets `FLAG_SECURE` while a screen is shown (`A/ui/components/SecureWindow.kt`).
- Passwords are masked with a show toggle (`A/ui/screens/AccountSetup.kt:124-133`). Recovery codes and the
  set-up key are plain text with no copy button.
- The app lock hides everything while locked.

What is missing:

- ~~Many screens with pupil data do not use `SecureWindow()`, and the Recents thumbnail shows the last screen~~:
  fixed in D-138 (GAP-1, GAP-2). The signed-in shell holds `FLAG_SECURE` for the whole session, and on Android 13+
  turns off the Recents snapshot (`A/ui/components/SecureWindow.kt:38`); the demo stays capturable.
- ~~No test checks `FLAG_SECURE` on any screen (GAP-6)~~: `SecureWindowTest` checks the flag's holders; `ShellSecureWindowTest` runs the real MainActivity and checks the signed-in shell sets it, sign-out releases it, and Welcome and the demo do not (D-158).
- ~~Step-up code fields shown in plain text~~: masked with `PasswordVisualTransformation` on Fees, Forms,
  expense claims, leave (and the staff step-up it shares) and the account pages, fixed in D-140 (GAP-16).
- ~~`docs/SECURITY.md` says FLAG_SECURE is used "on screens that show photos"~~: it now states the D-138 rule.
- ~~Residual, low: no overlay or tapjacking defence~~: since D-262, while a real session's shell holds FLAG_SECURE,
  the window's root has `filterTouchesWhenObscured`, so a touch the system marks as passed through another app's window
  is dropped (`AT/TapjackingTest.kt`); the demo, Welcome, sign-in and the lock screen are not filtered. Left: a window
  only partly covered (FLAG_WINDOW_IS_PARTIALLY_OBSCURED) is not filtered, and `setHideOverlayWindows` (it needs a
  permission) is not used; Android 12 and later also block touches through untrusted overlays themselves. The trade-off
  (a screen dimmer or chat heads make taps in a real session do nothing) is in the device round (DEVICE-ROUND.md 4.4).

## MASVS-CODE

### MASVS-CODE-1: The app requires an up-to-date platform version. **Gap (accepted)** (D-148, D-150)

- `minSdk = 26`, `targetSdk = 36` (D-148). targetSdk is current. minSdk 26 is Android 8.0, which no longer gets
  security updates; the owner kept it (D-150, accepted risk). See GAP-9.

### MASVS-CODE-2: The app has a mechanism for enforcing app updates. **Gap**

- In place: the signed config can set a minimum Android version, which shows the update screen
  (`A/AppGraph.kt:194-197`); a 426 from the platform also shows it (`C/api/MobileApi.kt:292-293`).
- Missing: `X-App-Version` is sent bare (`C/api/MobileApi.kt:315`, `A/AppGraph.kt:106`), so the platform's 426
  cannot fire (audit SEC-9, D-116, owner). See GAP-10.

Tests: `CT/update/AppVersionTest.kt`, `AT/AppViewModelStartAndSignInAgainTest.kt`
(`noSessionIsWelcomeAndAnOldAppIsTheUpdateScreen`).

### MASVS-CODE-3: The app only uses software components without known vulnerabilities. **Met** (was Gap; D-149)

- In place: every version pinned in `gradle/libs.versions.toml`; every library must be on
  `config/approved-dependencies.txt` with a decision record (privacy gate); no AI SDK (no-AI gate); secret scan
  with gitleaks and Android lint in `.github/workflows/ci.yml`.
- ~~Missing: no known-vulnerability scan of dependencies~~: fixed in D-149 (GAP-11). Dependency locking for every
  project, and `scripts/gates/osv_gate.py` runs OSV-Scanner v2.7.1 on the 199 dependencies the release app ships
  (in `run_all.sh` and CI); any known vulnerability in them fails it where the scanner is installed (skipped with a
  note otherwise; `OSV_STRICT=1` makes a missing scanner fail, D-151). In D-149 (22 Dec): none in what ships; 263 in
  build and test tooling only, counted as a note.

### MASVS-CODE-4: The app validates and sanitizes all untrusted inputs. **Met**

- JSON answers are read with strict shape checks; a bad shape is an error, never a crash (`C/json/`,
  `JsonShapeException`).
- The card checkout page must start with one fixed https prefix, with no control, space or backslash
  characters, at most 2048 characters (`C/api/FeesApi.kt:58-77`).
- Notification links must be a plain path on the app's own origin (`C/nav/NotificationTargets.kt:53-63`).
- Push data must be exactly `kind` and `v` (`C/push/Push.kt:16-24`, `C/update/ConfigPush.kt`).
- Platform error text and user text: control and bidi characters removed (`C/api/ErrorText.kt:9-22`,
  `C/format/TextDirection.kt:48-51`).
- Uploads are checked by first bytes, size and count (`C/expenses/Receipts.kt`, `C/photo/PhotoLimits.kt`).

Tests: `CT/api/FeesCheckoutTest.kt` (URL checks), `CT/nav/NotificationTargetsTest.kt`,
`CT/push/PushAndPrivacyTest.kt`, `CT/update/ConfigPushTest.kt`, `CT/photo/ImageMetadataTest.kt`, and the
`*ApiTest.kt` contract tests in `CT/api/`.

## MASVS-RESILIENCE (informational)

| Control | Status | What the code does |
|---|---|---|
| MASVS-RESILIENCE-1: The app validates the integrity of the platform. | Gap (info) | No root, emulator or integrity check. |
| MASVS-RESILIENCE-2: The app implements anti-tampering mechanisms. | Gap (info) | No runtime signature check. Store builds are re-signed by Play App Signing (`androidApp/build.gradle.kts`, release block). Config and demo data are signature- and hash-checked. |
| MASVS-RESILIENCE-3: The app implements anti-static analysis mechanisms. | Gap (info) | Release has `isMinifyEnabled = true` and `isShrinkResources = true` (`androidApp/build.gradle.kts:109-110`); R8 obfuscates by default and `androidApp/proguard-rules.pro` has no `-dontobfuscate`. No string or asset protection. |
| MASVS-RESILIENCE-4: The app implements anti-dynamic analysis techniques. | Gap (info) | Release and benchmark builds are not debuggable (default for release; `isDebuggable = false` at line 122). No debugger, hook or instrumentation detection. The debug build type is the Dev build given to testers (D-067), so it is debuggable and `run-as` can read the app's files on those phones. |

See GAP-14 and GAP-21.

## MASVS-PRIVACY

### MASVS-PRIVACY-1: The app minimizes access to sensitive data and resources. **Met**

- Permissions: `INTERNET`, `ACCESS_NETWORK_STATE`, `POST_NOTIFICATIONS`, `USE_BIOMETRIC`, and
  `USE_FINGERPRINT` limited to API 27 (`androidApp/src/main/AndroidManifest.xml:11-17`), checked against
  `config/allowed-permissions.txt` by the privacy gate. That is five permissions in the app's own manifest.
  The advertising ID permission is removed (line 22).
- The merged manifest also carries permissions that libraries add for their own use: `WAKE_LOCK`,
  `RECEIVE_BOOT_COMPLETED`, `FOREGROUND_SERVICE`, `com.google.android.c2dm.permission.RECEIVE` and the androidx
  `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` signature permission (accepted in
  `scripts/gates/privacy_gate.py`, `LIBRARY_INTERNAL`, D-023).
- ~~`config/allowed-permissions.txt` allows `CAMERA`~~: removed in D-141 (GAP-15). The allow-list now holds the five
  permissions above and no more.
- No camera or storage permission: the camera app writes into a private file, and the system photo picker
  and document picker are used (`A/ui/screens/PhotoPicker.kt:83-106`).
- Photos are stripped of EXIF, GPS, XMP and other metadata before upload (`A/platform/Photos.kt`,
  `C/photo/JpegMetadata.kt`).
- Note: `POST_NOTIFICATIONS` is declared but never requested and no notification is posted (D-061). It is
  harmless; keep or remove it with the notification decision.

Tests: `CT/photo/PhotoPrivacyTest.kt`, `CT/photo/ImageMetadataTest.kt`, `AT/UploadPrepTest.kt`.

### MASVS-PRIVACY-2: The app prevents identification of the user. **Met**

- No analytics, ads, tracking or crash reporting library; the privacy gate denies them.
- The push uses one topic per environment, no account, school or person (`C/update/ConfigPush.kt`); the app
  never reads or sends the push token (`A/update/ConfigPushService.kt:29`). In builds with the push values, the
  library creates an installation ID and token at first launch (`docs/SECURITY.md`, Push row).
- Stored names are hashes; the last child chosen is stored only as a SHA-256 of the id
  (`A/MainActivity.kt:192-197`).
- `Redactor` is ready for an approved crash vendor (`C/privacy/Redaction.kt:9-27`) and is not used today.

Tests: `CT/push/PushAndPrivacyTest.kt`, `AT/update/ConfigPushServiceTest.kt`
(`aBuildWithoutThePushValuesNeverStartsFirebase`).

### MASVS-PRIVACY-3: The app is transparent about data collection and usage. **Gap**

- In place: a "Privacy notice" link on the welcome screen and in Settings opens the school service's privacy
  page in a Custom Tab (`A/ui/screens/Onboarding.kt:197`, `A/ui/screens/Settings.kt:137`).
- Unverified: the notice content and the store data-safety form. They are outside this repository. Reading
  both against what the app sends would verify. See GAP-12.

### MASVS-PRIVACY-4: The app offers user control over their data. **Gap**

- In place: sign-out wipes everything of the account on the phone (Child safety 9); the app lock can be
  turned on or off; "Reset demo" clears demo progress (`C/state/AppModel.kt` `resetDemoProgress`); notification settings
  open the system page (`A/ui/screens/Settings.kt:113-119`).
- Missing: no in-app route to ask for deletion or a copy of the account's data. Accounts are created by
  schools, so this may sit with the platform. See GAP-13.

## iOS (M8): the iOS app's record beside the Android one (D-336)

- Date: 2027-01-01. Main assessed: 233c44a3 (after #288). Updated 2027-01-02 for I8b (D-358): the rows that named I8b
  are read again on main 795fa1aa for D-338, D-339 and D-354 to D-357; nothing else is reassessed, so later steps
  outside I8b (the app lock's D-400, for one) are not in these rows yet.
- Scope: the iOS app (`iosApp/`) and the shared core's Apple code (`shared/src/iosMain/`, `shared/src/appleMain/`). The
  Android rows above are unchanged.
- Method: the code was read, and each row names the test or gate that holds it. The run of record is macOS run
  53173348785 (#286 at 93a86443: the shared core's tests on the iOS simulator, the app's 105 XCTests in English and in
  Arabic, and the Android unit tests, all passing); #288 changed gates only. For I8b's evidence (D-358) the run of record is macOS run 53279152110 (#301 at
  dad705f9: the shared core's 872 tests on the iOS simulator, the app's 146 XCTests in English and in Arabic, and the
  Android unit-test step, all passing). A check only a device can make is
  **Unverified** and names its item in docs/DEVICE-ROUND.md section 7. A control that waits for a later step is
  **Not yet**, with the step. The rows state evidence; they make no claim beyond it.

| Control | iOS status | Evidence |
|---|---|---|
| MASVS-STORAGE-1 | Met, with device items Unverified | The Keychain store: this device only, never synchronised, cleared after a reinstall before anything reads it (D-324; `StarSecureStoreTests`, manifest_gate's store pin). The offline copy: AES-256-GCM files under a Keychain key, names a hash only, `.complete` protection, out of backup (D-330; `StarEncryptedFilesTests`). The config store holds public config only, out of backup (D-325; `IosConfigStoreTest`). The demo's progress is kept in memory only (D-345; `testMarkingReadStaysInMemory`). Unverified: the files' protection class on a device (DEVICE-ROUND 7.5) and the reinstall wipe on a device (7.7). The signed-in session's store (D-338): Android's entries and JSON in the Keychain's session and pending stores, read and written through one text seam; the seam is clear until I5f2b seals it, so a session would be kept unsealed until then, and a sealed, damaged or unanswered one is no session at a start (`IosSessionStoreTest`, manifest_gate's session-store pin). No session can be made yet, as no request leaves an iOS build (D-339). |
| MASVS-STORAGE-2 | Met, with device items Unverified | No log call in the app's Swift or the shared core's Kotlin/Native (privacy and child-safety gates, D-316). The cover over the app switcher's snapshot, above presented views too (D-321, D-327; `StarCoverWindowTests`). Private fields let no text out through the edit menu: copy, cut, share, look up and translate are refused (D-341; `testThePrivateFieldNeverLetsItsTextOut`). Marking read stays in memory (D-349; `testMarkingReadStaysInMemory`). The kept language is one of four tags and every wipe clears it (D-351; `StarLanguageKeepTests`). The password fields (Sign in's and the new password) are the kit's private fields (D-341); the email or sign-in ID and the codes are plain fields, as on Android (D-355, D-356, D-357). The set-up key and the recovery codes are plain text, never selectable, with no copy, share, drag or QR code, drawn only while the screen is not captured; while it is, and before the first reading, a blank with nothing for VoiceOver (D-357; `testTheKeyAndCodesHideWhileCaptured`, manifest_gate's IOS_SECRET_SHOWN, IOS_SECRET_LEAKS and IOS_CAPTURE_USE), and the core's parts print neither (D-357; `setUpShowsTheKeyInFoursAndNeverPrintsIt`, `theCodesShowOnceWithNoBackAndPrintOnlyTheirNumber`). Unverified: the keyboard in the snapshot, iOS's own snapshot timing and an iPad scene's disconnect (7.1 to 7.3), and the key and codes hidden during a real recording or mirroring (7.10). |
| MASVS-CRYPTO-1 | Met, with device items Unverified | CryptoKit only: AES-GCM for the offline files and the lock's values (D-330, D-333; `StarEncryptedFilesTests`), Ed25519 for the signed config against RFC 8032's vectors and Tink's refusals (D-322; `testRfc8032VectorsVerify`, `testASignatureWithSAboveTheOrderFails`), SHA-256 and secure random bytes through the core's seams (D-308), `SecRandomCopyBytes` for the lock's data key (D-333; `testTheRandomKeyIs32Bytes`), ECIES for the lock key's wrap, one pinned algorithm checked before each use (D-332; `testTheAlgorithmIsTheOneTheKeyTakes`, on the test target's software key); what the variant does is Unverified until SecKey.h is read (IOS.md section 9, item 16), and its use in the Enclave is DEVICE-ROUND 7.6 and 7.9. No home-made crypto (privacy gate's closed API lists, D-319). |
| MASVS-CRYPTO-2 | Met, with device items Unverified | The files' key is a Keychain item (D-330). The lock key is asked of the Secure Enclave alone (no software fallback), never exported, usable only with a passcode set and the person present (D-332; `StarLockKeysTests`, manifest_gate's lock pin). The data key is held open in memory only and zeroed on close as best effort (D-333). Only public verification keys are in the app, and none is pinned yet (D-325, D-334). Unverified: a key made on a device, and its prompt (7.6, 7.9). |
| MASVS-AUTH-1 | Not yet | The sign-in, two-step, set-up, recovery-code and new-password screens are drawn and send to the model (D-355, D-356, D-357), but no request leaves an iOS build: `IOS_REQUESTS_ALLOWED` is false, and the one transport sends nothing and answers offline (D-339; `IosRequestHoldTest`, manifest_gate's request hold). Welcome offers Sign in only while the switch is on (D-356). Turning it on is a PR the owner approves. The shared core's session contracts are tested in commonTest (D-313 to D-317). |
| MASVS-AUTH-2 | Not yet | The app lock is I5f2b's and I5f3's. Its key and data-key layer are in place (D-332, D-333, D-335). |
| MASVS-AUTH-3 | Not yet | Step-up comes with the signed-in screens, which no request reaches while requests are held (D-339). |
| MASVS-NETWORK-1 | Met | The Darwin transport keeps no cookies, no cache and no credentials (D-323; `KeepNothingDarwinTest`). App Transport Security is at its default: the generated Info.plist holds no exception (D-318's closed lists). The host is fixed in the shared core. The config update makes no request in a build with no pinned keys (D-334; `IosConfigRunTest`, manifest_gate's config rules). Met by configuration; the iOS app makes no request: every send reaches the held transport while `IOS_REQUESTS_ALLOWED` is false (D-339; `IosRequestHoldTest`), so a live TLS check comes when the owner turns it on, and nothing sent from a device build is DEVICE-ROUND 7.11. |
| MASVS-NETWORK-2 | Gap | No certificate pinning, as on Android (GAP-4). |
| MASVS-PLATFORM-1 | Met | No URL types, no Universal Links (I16), no extensions and no entitlements file (D-318's closed lists of the project's files). |
| MASVS-PLATFORM-2 | N/A | No web view in the app: `WKWebView` and `openURL` are on the privacy gate's refused list (`SWIFT_IO`, D-318), and the app's Swift names only its closed list (D-319). A checkout will open in `SFSafariViewController` (I13). |
| MASVS-PLATFORM-3 | Met, with device items Unverified | The cover as above (D-321, D-327), spoken in the app's language (D-328; `testTheCoverSpeaksTheWordmarkInTheAppsLanguage`). iOS cannot refuse a screenshot (docs/IOS.md section 9, item 12). The set-up key and the recovery codes hide while the screen is recorded, mirrored or shared, read by UIKit alone: the scene's capture state on iOS 17 and later, the window scene's own screen on iOS 16, never UIScreen.main (D-357; StarCapture.swift pinned whole by manifest_gate's IOS_CAPTURE_SOURCE). Unverified: the spoken wordmark in English, French and German (7.4), and the capture paths on a device (7.10). |
| MASVS-CODE-1 | Gap | The deployment target is iOS 16.0 in the project, held by D-318's project pin. It allows iOS versions that receive only some of Apple's security fixes, and whether a given 16.x still receives any by release is Unverified here; raising the target is a build-setting change and the owner's decision (GAP-22, D-318). |
| MASVS-CODE-2 | Gap | The update-required state comes from the verified signed config alone (D-334), but no build pins keys yet, so no update can ask for it (D-325, the owner's build-file step). |
| MASVS-CODE-3 | Met | The shared core's dependencies are locked (`shared/gradle.lockfile`, D-305); the app uses no Swift package (D-318's project pin). |
| MASVS-CODE-4 | Met | JSON is read by the shared core's strict parsers, as on Android. No value is made into text in the app's Swift outside three excused exact texts, each in one file (D-347, privacy gate); D-347 records the limit that a count the core makes into text cannot be told from a word by reading Swift. Every word of the app's own comes from a closed key: a word missing in the shown language falls back to the app's language, and to nothing if that lacks it too, never the key (D-346, D-348; `testAMissFallsBackAndNeverShowsTheKey`); a person's text is passed whole. A notification's body draws literally, bidi controls aside (D-349; `testANotificationBodyDrawsLiterally`). |
| MASVS-RESILIENCE-1 | Gap (info) | No jailbreak or simulator detection. |
| MASVS-RESILIENCE-2 | Gap (info) | No runtime tamper check; the signed config only (D-325). |
| MASVS-RESILIENCE-3 | Gap (info) | No obfuscation beyond the release build's. |
| MASVS-RESILIENCE-4 | Gap (info) | No debugger or hook detection. |
| MASVS-PRIVACY-1 | Met | The generated Info.plist holds no usage description, so the app asks for no permission; `NSFaceIDUsageDescription` waits for I5f3 (D-332). |
| MASVS-PRIVACY-2 | Met | No analytics, advertising, crash reporting or push library (privacy gate, child-safety gate; D-316). |
| MASVS-PRIVACY-3 | Gap | As on Android: the privacy notice's content and the store's privacy labels are not in this repository (GAP-12). |
| MASVS-PRIVACY-4 | Not yet | The sign-out wipe is in place: one ordered wipe of the session store, the lock's keys, the offline files and the account's other files, each step tried when one before it fails, with the token kept pending for the server (D-338; `theWipeRunsEveryStepInOrderWhenOneFails`, `IosSignOutTest`). No one can sign in while requests are held (D-339), so no one can use it yet. The language kept on the phone is cleared by every wipe (D-351). |

Counts: Met 11 (5 with device items Unverified), Gap 4, Gap (info) 4, N/A 1, Not yet 4. Total 24.

## Child safety focus

### 1. Pupil data kept out of screenshots and Recents

**23 Dec update (D-138, of 22 Dec):** the signed-in shell holds `SecureWindow()` for the whole session, so every screen of a
real account is covered, Recents is blank on Android 13+, and the demo stays capturable; `ShellSecureWindowTest` checks it
on the real activity (D-158). The rest of this section is the 22 Dec state, kept for the record.

`SecureWindow()` (`A/ui/components/SecureWindow.kt:15-35`) adds `FLAG_SECURE` while the composable is shown and
clears it when the last holder leaves. This blocks screenshots and screen recording, and blanks the Recents
thumbnail, only while such a screen is on top.

Screens that use it (file:line of the call):

- Raise a concern: `A/ui/screens/Concern.kt:84`
- Homework: `A/ui/screens/Homework.kt:63`
- Grades: `A/ui/screens/Grades.kt:42`
- Attendance register: `A/ui/screens/Attendance.kt:72`
- Classes: `A/ui/screens/Classes.kt:44`
- Assignments and grading queue: `A/ui/screens/TeacherWork.kt:48, 73`
- Chat: `A/ui/screens/Chat.kt:98`
- Signing: `A/ui/screens/Signing.kt:90`
- Leave (list and request page): `A/ui/screens/Leave.kt:103`
- Expenses (list and claim page): `A/ui/screens/Expenses.kt:153`
- Office notices: `A/ui/screens/OfficeNotices.kt:74`
- Real-mode approvals and fee reviews: `A/ui/screens/FeeReviews.kt:72`
- Settings > Account: `A/ui/screens/Account.kt:61`
- Two-step set-up key, recovery codes, new password: `A/ui/screens/AccountSetup.kt:51, 87, 104`

Screens with pupil data that do **not** use it:

- Child page (classes, progress, graded work, attendance, decisions, credentials, fees, the child's notices):
  `ChildPageScreen`, `A/ui/screens/Family.kt:109` with `A/ui/screens/ChildPageParts.kt`. Note that the same
  grades and attendance are secure on their own screens.
- Announcements: `A/ui/screens/Family.kt:200`
- Home / Today (child names, what is due, absences): `A/ui/screens/Home.kt:137`
- Calendar (absences, pickups, homework per child): `A/ui/screens/Calendar.kt:65`
- Timetable: `A/ui/screens/Timetable.kt:53`
- Events (per-child replies and fees): `A/ui/screens/Events.kt:60`
- Fees (invoices per child, step-up password field): `A/ui/screens/Fees.kt:70`
- Forms and permission slips (answers can hold health or contact details, step-up field):
  `A/ui/screens/Forms.kt:76`
- Inbox and new message (message text, recipient list): `A/ui/screens/Inbox.kt:73`,
  `A/ui/screens/InboxCompose.kt:76`
- Notifications list (notification bodies): `A/ui/screens/Shell.kt:452`
- Demo approvals inbox: `A/ui/screens/Approvals.kt:103` (demo data only, low)
- Sign-in (email, and the password when "Show" is on): `A/ui/screens/Onboarding.kt:83`

Recents: the system takes the thumbnail when the app leaves the screen. On any screen above, the thumbnail
shows the pupil data. `Activity.setRecentsScreenshotEnabled(false)` (API 33+) is not used. The app lock only
covers the screen after 5 minutes away, and is off by default for guardians and pupils.

~~Unverified: whether the holder count in `SecureFlag` stays right when the activity is made again (a language
change)~~: verified in D-165 (`ShellSecureWindowTest` remakes the signed-in window: secure at once, one holder, none
left on the old window).

Gaps: GAP-1 and GAP-2 fixed in D-138; GAP-6 tested in D-158 (`ShellSecureWindowTest`).

### 2. Clipboard exposure

- The app never writes to the clipboard itself: no `ClipboardManager.setPrimaryClip`, `setText` or `setClip`
  call outside `PrivateTextInput.kt`, and no `SelectionContainer`. Recovery codes and the set-up key are plain
  text that cannot be selected.
- The concern field is wrapped in `PrivateTextInput` with a `CutGuard` (`A/ui/screens/Concern.kt`, `ConcernContent`):
  - the text menu has no Copy or Cut (`A/ui/components/PrivateTextInput.kt`, `privateMenuKeeps`, `NoCopyToolbar`);
  - the clipboard the field sees accepts nothing, so screen-reader Copy, Ctrl+C and Ctrl+X do nothing;
    paste still works (`PasteOnlyClipboard`);
  - the keyboard's own Copy and Cut are refused at the input connection (`NoCopyConnection`);
  - a refused Cut does not delete the text (`CutGuard`);
  - the keyboard is asked not to learn the words (the interceptor in `PrivateTextInput`).
- Tests: `AT/ConcernScreenTest.kt` (`theScreenReadersCopyReachesNothing`,
  `theScreenReadersCutReachesNothingAndDeletesNothing`, `theKeyboardsOwnCopyAndCutAreRefused`, and
  `anOrdinaryFieldCopiesAndCutsInThisSetup` as the control case).
- Before D-140, other sensitive fields used the default text menu, so a person could copy their text to the
  system clipboard. Since D-140 these all go through `PrivateTextInput` (no Copy or Cut, paste works, no keyboard
  learning; test `AT/PrivateFieldsTest.kt`): slip answers (`A/ui/screens/SlipQuestions.kt:116`), absence and
  pickup notes (`A/ui/screens/NoticeForm.kt:155`), inbox reply and new message
  (`A/ui/screens/Inbox.kt:204`, `A/ui/screens/InboxCompose.kt:179, 188`), the recipient search
  (`A/ui/screens/InboxCompose.kt:133`), chat (`A/ui/screens/ChatCompose.kt:97`), expense claim fields
  (`A/ui/screens/Expenses.kt:342`) and the slip signer's name (`A/ui/screens/Forms.kt:248`).
- The same free-text fields now set `IME_FLAG_NO_PERSONALIZED_LEARNING`, and the absence and pickup note has
  autocorrect off (D-140).
- Since then, each route out of a private field is tested end to end in Robolectric, with an ordinary field as the
  control:
  - every copy and cut route: menu, keys, TalkBack, the keyboard's connection, undo and redo (D-241, D-242,
    `AT/PrivateCutTest.kt`, `AT/PrivateRoutesTest.kt`);
  - the keyboard is asked for no full screen and no extract view; its shortcut keys are refused (D-244,
    `AT/PrivateFieldsTest.kt`, `AT/PrivateRoutesTest.kt`);
  - an ordinary autofill request reads no text: the screen is hidden from autofill while a private field is shown,
    and the field is no text to autofill and shows autofill one empty value that never changes, so focusing and
    typing in it send autofill none of its text (D-248, `AT/PrivateReadersTest.kt` with `RecordingAutofillManager`,
    `AT/PrivateScreenFieldsTest.kt` on every real screen, `AT/PrivateFieldsSourceTest.kt`).
    A request that includes unimportant views (for example a manual "Autofill" request from an ordinary field in any
    window of the activity, PCC detection or compat mode) also holds none of the text, in Robolectric with a recorder modelled on
    Android 16's builder (D-248 round 2; D-250 is the device round, [DEVICE-ROUND.md](DEVICE-ROUND.md)). Residual, pinned by a test: focusing a private field still tells autofill it was entered, so a
    session starts with the field's id and bounds and none of its text (D-248 review S4; Compose enters every text
    field, with no acceptable opt-out);
  - on Android 14 and later the field's node is withheld from services that do not declare themselves
    accessibility tools (the declaration is the service's own; Play reviews it); every service still gets it below
    Android 14; its text-changed events are marked sensitive by Compose, and the platform's filtering of them is
    unverified (device round); on Android 16 the
    keyboard is asked to offer no writing tools (D-248);
  - a masked step-up code copies and cuts nothing by the routes pinned: the shortcut keys and Compose's copy and cut
    keys on the field, the keyboard's menu copy and cut, and its Copy and Cut keys (D-248);
  - the date dialog offers no typed date, so no ordinary text field opens over a private one (D-248, S1).
- Outside the app's control, and on the owner's device round ([DEVICE-ROUND.md](DEVICE-ROUND.md), D-250): a keyboard reads the text through its connection, as
  it must to work, and could copy it itself; content capture is disabled by the app (D-248, the liaison's ruling): no text reaches the service, which still learns that the activity started.
- Android 13 "sensitive" clip flag (`ClipDescription.EXTRA_IS_SENSITIVE`): not used anywhere. It would only
  matter for copies the app makes or lets through.
- Password fields use `PasswordVisualTransformation`. Verified in D-167 (`PrivateFieldsTest`): a masked password
  or step-up code offers no Copy or Cut at all. With "Show" on, the text is plain and can be copied (the control).

Gap: GAP-3 (medium), fixed in D-140.

### 3. Notification content on the lock screen

- The app posts no notifications: no `NotificationManager`, `NotificationCompat` or channel in app code
  (D-061). So nothing reaches the lock screen. `POST_NOTIFICATIONS` is declared but never requested.
- The only push is the silent config push (D-103). `ConfigPushService` handles the delivered intent itself, so
  the library's display path never runs (`A/update/ConfigPushService.kt:21-29`). The library's own service is
  removed and Play services notification delegation is off (`AndroidManifest.xml:59-71`).
- Push data is content-free: exactly `kind` and `v`; extra keys or a notification block are ignored
  (`C/push/Push.kt:16-24`, `C/update/ConfigPush.kt`). Nothing in a message is stored or logged.
- The planned "new notifications" push has a fixed generic text (`C/push/Push.kt:9-10`). When the app starts
  posting notifications, set `VISIBILITY_PRIVATE` with a public version that names no one.
- The in-app notification list shows bodies as plain text, bidi controls stripped; that screen is not
  FLAG_SECURE (item 1).

Tests: `CT/update/ConfigPushTest.kt` (`aMessageWithANotificationBlockIsIgnored`,
`anyOtherKindOrVersionIsIgnored`), `CT/push/PushAndPrivacyTest.kt` (`aPushNeverCarriesContent`),
`AT/update/ConfigPushServiceTest.kt`.

Status: no finding.

### 4. Backup exclusion

- `androidApp/src/main/AndroidManifest.xml:26-28`: `allowBackup="false"`, `fullBackupContent="false"` (Android
  11 and lower), `dataExtractionRules` (Android 12+).
- `androidApp/src/main/res/xml/data_extraction_rules.xml`: `root`, `file`, `database`, `sharedpref` and
  `external` excluded for both cloud backup and device transfer. The app uses no device-protected storage
  (`directBootAware="false"`), so the `device_*` domains hold nothing of it.
- `noBackupFilesDir` holds the sealed stores (`A/platform/SecureStore.kt:20`) and a `downloads` folder that is
  only ever deleted (`A/AppGraph.kt:321`; nothing in app code writes there).
- Where each store writes: see item 8.
- ~~No test or gate checks these manifest flags (GAP-6)~~: `scripts/gates/manifest_gate.py` checks them on every run (D-141).

Status: in place; gated (D-141).

### 5. Exported components

From `androidApp/src/main/AndroidManifest.xml`:

| Component | Exported | Filter | Notes |
|---|---|---|---|
| `.MainActivity` (lines 37-51) | yes | MAIN / LAUNCHER only | No VIEW or BROWSABLE filter. Reads no intent data. |
| `.update.ConfigPushService` (72-79) | no | `com.google.firebase.MESSAGING_EVENT` | Acts on the exact config message only. Gate checks `exported="false"`. |
| `androidx.core.content.FileProvider` (82-90) | no | none | `grantUriPermissions="true"`, one path `photos-in-progress/`. |
| `FirebaseInitProvider` (59-62) | removed | | `tools:node="remove"` |
| `FirebaseMessagingService` (69-71) | removed | | `tools:node="remove"` |
| Screen-off receiver (runtime) | no | `ACTION_SCREEN_OFF` | `RECEIVER_NOT_EXPORTED`, `A/ui/screens/ConcernDraft.kt:113-115` |

The app's own manifest defines no custom permissions. The merged manifest has one from androidx, the
`DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` signature permission (see MASVS-PRIVACY-1). No `PendingIntent` and no
exported receiver in app code. Library components in the release merge: see MASVS-PLATFORM-1 above (D-177); each
exported one needs `BIND_JOB_SERVICE`, `c2dm.SEND` or `DUMP`.

Status: no finding in the app's own manifest.

### 6. WebView and deep links

- No WebView anywhere in app or shared code.
- No app links or deep links: the manifest comment at lines 47-50 records the owner decision of 2026-12-03.
  Verified App Links for the fee checkout return are planned and would need the platform to publish its
  assetlinks file; nothing depends on it today.
- External pages open in a Custom Tab, https only (`A/ui/screens/Onboarding.kt:220-227`). Callers: the
  privacy notice and school site on the app's own origin (`Onboarding.kt:175, 197`, `Settings.kt:137`,
  `TeacherWork.kt:102`), the store page (`Onboarding.kt:188`), notification links checked as plain paths on the
  app's origin (`A/ui/screens/Shell.kt:491`, `C/nav/NotificationTargets.kt:53-63`), and the card checkout page
  checked against one fixed prefix (`A/ui/screens/Fees.kt:78, 108`, `C/api/FeesApi.kt:58-77`). The session
  token is never passed to the browser.
- The Custom Tab runs in the person's browser. Its history keeps the notification web paths
  (`A/ui/screens/Shell.kt:491`) and any web sign-in. Sign-out does not and cannot clear it. GAP-19.
- ~~With no browser installed, `launchUrl` throws `ActivityNotFoundException` and the app crashes~~: fixed in D-141
  (GAP-20); the app says no browser is installed.

Tests: `CT/api/FeesCheckoutTest.kt`, `CT/nav/NotificationTargetsTest.kt`.

Status: one low finding open (GAP-19, owner); GAP-20 fixed in D-141.

### 7. Certificate trust

- `androidApp/src/main/res/xml/network_security_config.xml`: cleartext off, system CAs only, no user CAs, no
  `debug-overrides`, no pinning.
- Client: Ktor with the OkHttp engine (`A/AppGraph.kt:68`, `C/net/ktor/KtorTransport.kt`). Only the timeout
  plugin is installed; redirects are off; https required per request.
- No custom `TrustManager`, `HostnameVerifier` or `SSLSocketFactory` in app code.
- Gap: no pinning (GAP-4). The config comment still gives the old reason ("school addresses vary").

### 8. Secure storage use

| Where | What | Protection |
|---|---|---|
| `noBackupFilesDir/secure/session-*` | token, expiry, person id, name, role, school name, school id when sent (D-199); the token's one-way hash (D-230) | Tink AES-256-GCM, Keystore-wrapped key; with the app lock on, also sealed under the lock's key (D-142) |
| `noBackupFilesDir/secure/pending-*`, `pending2-*` | tokens of unconfirmed sign-outs (at most 10 a slot), two slots (D-139) | same |
| `noBackupFilesDir/secure/offline-*` | offline copy: last Today per child, latest Today, up to 50 notifications, owner tag | same |
| `noBackupFilesDir/secure/checkout-*` | open card checkout: ref, invoice id, start time, owner tag | same |
| `noBackupFilesDir/secure/demo-*` | demo progress (demo data only) | same |
| `noBackupFilesDir/secure/lock-*` | the app lock's data key, wrapped by the Keystore lock key (D-142) | same, and the wrap opens only after the person authenticates |
| `shared_prefs/star_keyset_prefs.xml` | Tink keysets, one per store | wrapped by the Keystore key; a keyset the Keystore does not wrap is refused and removed (GAP-5, fixed in D-139) |
| `shared_prefs/ui.xml` | language, theme, dark mode, haptics, app lock on/off, `backgroundedAt`, `lockedOpen`, display size under a hash of the person, last child as SHA-256 of the id | plain; nothing readable as personal |
| `shared_prefs/update.xml` | install random fraction, last expired-config retry time | plain; nothing personal |
| `files/config/` | signed public config and demo data | signature and hash checked |
| `files/photos-in-progress/` | camera photo until read | deleted after reading, on cancel, on close and at next start (`A/StarApplication.kt:18`) |
| `cache/sign-view/` | document to sign, API 26-29 only | deleted once opened; swept at start, on 401 and sign-out |
| WorkManager database | the nightly config job | library; no personal data in the job |

Sources: `A/AppGraph.kt:71-82`, `A/MainActivity.kt:94-211`, `A/ui/DisplaySizeMemory.kt:16-28`,
`A/update/AndroidUpdate.kt:30-36, 152-156`, `A/platform/Photos.kt:33-49`, `A/platform/SignView.kt:41-71`.
The app does not use DataStore at runtime (a search found no `dataStore` use), though the library is a
dependency. Family pages, announcements, recipients, slip answers, kept work and the concern are memory only.

Gaps: GAP-5 and GAP-6, both fixed (D-139, D-141; D-153 for the locked wipe).

### 9. What is kept after sign-out

**23 Dec update:** what a 401 leaves now has an age limit (D-139, `StaleAccountData.sweep`), sign in again, a lost key or an
empty unlock wipe on the phone what sign-out wipes, without ending the token on the platform and keeping the remembered
child's hash (D-153, `forgetLockedAccount`). The findings
below are updated; line numbers are those of 22 Dec.

| Path | What it removes | What stays |
|---|---|---|
| `signOut` (`C/state/AppModel.kt` `signOut` → `A/AppGraph.kt:297-323`) | In memory: account flow, recovery hint, kept work, concern. On disk: session store, offline copy, checkouts, all of `cacheDir`, `noBackupFilesDir/downloads`, last-child key. Then the platform unregisters the device and ends the sessions. | The token, sealed in `pending`, until the platform confirms (retried at each start). |
| `clearSession` on a 401 (`A/AppGraph.kt:285-288`, `C/state/AppModel.kt` `sessionEnded`) | Session token, `cache/sign-view/`, the concern. | Offline copy and checkouts (sealed; wiped if another account signs in, and removed at a start with no session once too old: 7 days for the offline copy, 24 hours for checkouts, D-139); typed work in memory for the same person for 15 minutes (D-131). |
| `dropRefusedSession` (`A/AppGraph.kt:335`), used for a pupil refusal and a refused password change (`C/state/AppModel.kt` `RefusalMatching` and the account's refusal) | Same wipe as sign-out, with no network call. | Nothing of the account. |
| `wipeAccount` (`A/AppGraph.kt:315-323`) | The shared wipe above, under one lock with offline-copy writes. | |
| Browser (Custom Tabs, `A/ui/screens/Onboarding.kt:215`) | Nothing: the app has no way to clear another app's data. | Browser history of notification web paths (`A/ui/screens/Shell.kt:491`) and the privacy and school pages, and any web sign-in cookie. GAP-19. |

Kept after every sign-out: demo progress (demo data only), `ui` and `update` preferences (no personal values;
the display-size key is a 12-byte hash of `user:` and the account: its school and id once the answer carries `schoolId`, else the id, D-199), Tink keysets, config files, the WorkManager job, and,
in builds with the push values, the push installation and topic. A camera photo left by a crash is removed at
the next start, not at sign-out.

Findings:

- ~~After a 401 with no later sign-in, the sealed offline copy and checkouts stay with no time limit~~: fixed in
  D-139 (GAP-8). At a start with no session `StaleAccountData.sweep` removes the offline copy once too old and
  checkouts past their own 24 hours.
- The display-size key for a person stays after sign-out. It is a hash, but an id that can be guessed can be
  checked against it. Kept by the owner's D-056 (an owner point, not a gap).
- ~~No test runs `wipeAccount` on a real context (GAP-6)~~: `AccountWipeTest` does (D-141); `LockedAccountWipeTest` and `PhotosWipeTest` cover the other wipes (D-153, D-155).

Tests: `CT/session/SessionAndSignOutTest.kt` (`thePhoneIsWipedBeforeAnyNetworkCallAndThePendingSignOutIsKeptFirst`,
`aFailedSaveOfThePendingSignOutStillWipesThePhone`, `aSecondSignOutNeverOverwritesTheFirst`),
`CT/offline/OfflineSourceTest.kt` (`wipeLeavesNothingBehind`), `AT/KeptWorkTest.kt`,
`AT/AppViewModelStartAndSignInAgainTest.kt` (`aRefusalEndsTheSessionForGoodAndKeepsNothing`,
`goingBackToWelcomeOrIntoTheDemoDropsTheKeptWork`), `AT/PupilRefusalTest.kt`.

### Other checks

- **Logging.** No log calls in app code (privacy gate, `scripts/gates/privacy_gate.py`, the "logging in app code" check). The Ktor
  logging plugin is not installed. `Redactor` exists for a future crash vendor and is unused.
- **Release build.** `androidApp/build.gradle.kts:107-112`: minify and resource shrinking on, the default R8
  optimising rules plus `androidApp/proguard-rules.pro` (one `-dontwarn`, no broad `-keep`, no
  `-dontobfuscate`). Release is not debuggable (default); benchmark sets `isDebuggable = false` (line 122).
  Debug builds have their own id suffix `.debug`. Lint aborts on errors. The Dev host is never committed.
  The debug build is the Dev build given to testers (D-067). It is debuggable, so `run-as` can read the app's
  files on testers' phones (informational, GAP-21).
- **WebView.** None (item 6).
- **Root and tamper detection.** None (informational, GAP-14).
- **Screenshots in tests.** 1038 committed PNGs under `androidApp/src/test/screenshots/`. The screenshot tests
  build screens from the bundled demo dataset (`shared/demo/demo-v1.json`, kept byte-exact by the demo gate) or
  from invented placeholder names such as "Child One" and "Teacher One" (`AT/screenshots/*.kt`). Two files do
  not: `AT/screenshots/ExpenseScreenshots.kt` and `AT/screenshots/LeaveScreenshots.kt` use realistic invented
  names (Jordan Lee, Riley Chen, Morgan Avery, Casey Brook, Alex Morgan, Sam Taylor) that are not in the demo
  dataset. D-061 requires demo data only. GAP-17 (fixed in D-141). D-178 found one more, "Ms Laila Hassan" (and its
  Arabic) in the approval review shots, replaced it with the demo school's staff member, and the demo gate now refuses a
  titled name in the screenshot tests that is not in the demo dataset or a placeholder. Unverified: the images themselves
  were not opened one by one.

## Gaps

"Startable" means it can be done within these limits: no new library, permission, host or analytics, and no
change to gradle files or `AndroidManifest.xml`.

| Id | Severity | Control(s) | What to change | Start |
|---|---|---|---|---|
| MASVS-GAP-1 | high | PLATFORM-3, STORAGE-2 | Call `SecureWindow()` on every screen that shows pupil or account data: `ChildPageScreen` and `AnnouncementsScreen` (`Family.kt`), `HomeScreen`, `CalendarScreen`, `TimetableScreen`, `EventsScreen`, `FeesScreen`, `FormsScreen`, `InboxScreen` and `NewMessagePage`, `NotificationsScreen`, and the sign-in screen. Simpler and safer: one `SecureWindow()` in the shell for every signed or demo session. Update the FLAG_SECURE row in `docs/SECURITY.md`. | **fixed in D-138** (C2 group B) |
| MASVS-GAP-2 | medium | PLATFORM-3 | Keep the Recents thumbnail blank while a session is open: on API 33+, call `setRecentsScreenshotEnabled(false)` in `MainActivity` while the screen is `Signed` or `Demo`; below 33, GAP-1's shell-wide `SecureWindow()` covers it. | **fixed in D-138** (C2 group B) |
| MASVS-GAP-3 | medium | STORAGE-2 | Stop copy and cut to the system clipboard on fields with sensitive text: slip answers (`SlipQuestions.kt:113`), the slip signer's name (`Forms.kt:248`), absence and pickup notes (`NoticeForm.kt:155`), inbox and chat text, the recipient search (`InboxCompose.kt:133`) and expense claim fields (`Expenses.kt:342`). Wrap them in `PrivateTextInput`, or a variant that lets Copy through only with `ClipDescription.EXTRA_IS_SENSITIVE` set on API 33+. Also set `IME_FLAG_NO_PERSONALIZED_LEARNING` and turn autocorrect off on free-text fields that may hold health or child details: notice notes, inbox and chat composers, slip text answers. | **fixed in D-140** |
| MASVS-GAP-4 | medium | NETWORK-2 | Pin the API and config hosts: a `pin-set` with the current and a backup public-key hash and an `expiration` date in `androidApp/src/main/res/xml/network_security_config.xml`, and fix its stale comment. Needs the platform's keys and its rotation plan. | owner/platform |
| MASVS-GAP-5 | medium | STORAGE-1, CRYPTO-2 | In `SecureStore` (`SecureStore.kt:25-30`), after `build()`, check `isUsingKeystore()`. If it is false, refuse to use the store (treat it as unavailable), delete the cleartext keyset from `star_keyset_prefs` and the store's files, and never write a new value. Add a write, read, tamper and clear test. | **fixed in D-139** (C2 group A) |
| MASVS-GAP-6 | low | STORAGE-1, PLATFORM-1, PLATFORM-3 | Add tests and gate checks: a Robolectric test that `wipeAccount` and `dropRefusedSession` leave no file in `secure/`, `cache/` or `downloads/` and no child key; a test that each secure screen sets `FLAG_SECURE`; a privacy-gate check that the manifest keeps `allowBackup="false"`, `fullBackupContent="false"` and the extraction rules, that the network config keeps cleartext off with no `debug-overrides`, and (on the merged manifest it already reads) that no unexpected component is exported. That merged manifest is the debug one (`.github/workflows/ci.yml:71`), not the release one, so the check covers the debug build. | **fixed in D-141 and D-158**, except the release build's merged manifest: the gate reads the source manifest and CI the debug merge; checking the release merge needs a CI step (`.github`, owner approval) |
| MASVS-GAP-7 | low | AUTH-2 | Bind the unlock to a key: a Keystore key with user authentication required, used through `BiometricPrompt.CryptoObject`, gating the session store. Whether the lock is on by default for guardians and pupils is the owner's call (D-010). | **fixed in D-142** (default (a) kept; residuals, D-142: Android 8 to 10 without a strong biometric; a token left to expire after the screen lock is removed, after "Sign in again instead" at the lock, or when a store's Tink key is refused) |
| MASVS-GAP-8 | low | STORAGE-2 | After a 401 with no sign-in, wipe the offline copy and checkouts after a time limit (for example at the next start once the 15-minute kept-work window has passed). Remove the person's display-size key at sign-out. | **fixed in D-139** (C2 group A; the display-size key stays after sign-out by the owner's D-056, an owner point) |
| MASVS-GAP-9 | low | CODE-1 | Raise the lowest Android version. Proposed: `androidApp/build.gradle.kts:51`, `minSdk = 26` to `minSdk = 28` or higher, as the owner decides how many older phones to drop. | **decided in D-150**: minSdk 26 kept by the owner (accepted risk) |
| MASVS-GAP-10 | low | CODE-2 | Send `X-App-Version` as `android/x.y.z` (`C/api/MobileApi.kt:315`, `A/AppGraph.kt:106`) once the owner sets the version numbering (audit SEC-9, D-116). | owner/platform |
| MASVS-GAP-11 | low | CODE-3 | Add a known-vulnerability scan. Proposed: in the root `build.gradle.kts`, `dependencyLocking { lockAllConfigurations() }` for all projects, with the generated `gradle.lockfile` files committed; in `.github/workflows/ci.yml`, after the gitleaks step, a step that runs a version-pinned OSV-Scanner container over those lockfiles. CI stays manual (D-124). Also a CI step running `scripts/gates/manifest_gate.py --merged-manifest` on the debug merged manifest (D-141). | **fixed in D-149** (locks, OSV-Scanner locally and in CI; the merged-manifest CI step is not approved, it runs locally) |
| MASVS-GAP-12 | low | PRIVACY-3 | Check the privacy notice and the store data-safety form against what the app sends, including the push installation ID in builds with push. | owner/platform |
| MASVS-GAP-13 | low | PRIVACY-4 | Decide where a person asks for deletion or a copy of their data (school, platform or app), and link it from Settings if the platform offers it. | owner/platform |
| MASVS-GAP-14 | low (info) | RESILIENCE-1 to 4 | Optional for L2: a platform integrity check would need a new library and the owner's approval; a debugger check and a signing-certificate check at start need no new library. | owner/platform |
| MASVS-GAP-15 | low | PRIVACY-1 | Tighten `config/allowed-permissions.txt`: remove `CAMERA`, which the app does not use, so the privacy gate would catch it if it came back. | **fixed in D-141** (C2 group D) |
| MASVS-GAP-16 | low | PLATFORM-3 | Mask the step-up code fields (`Fees.kt:177`, `Forms.kt:337`, `ExpenseClaimPage.kt:235`, `LeavePage.kt:180`) with `PasswordVisualTransformation`, or rely on GAP-1's `FLAG_SECURE`. | **fixed in D-140** |
| MASVS-GAP-17 | low | D-061 (test data) | In `ExpenseScreenshots.kt` and `LeaveScreenshots.kt`, replace the realistic invented names with names from the demo dataset or placeholders like "Teacher One", and re-record the images. Tests only. | **fixed in D-141** (C2 group D) |
| MASVS-GAP-18 | low | STORAGE-2 | Keep the sign-in email (`Onboarding.kt:87`) and the open child id (`Home.kt:149`) out of the saved-state Bundle: plain `remember` where loss on process death is acceptable. For the navigation and focus ids (`Shell.kt:162, 167`), use plain `remember` too, or write down why they are kept. | **fixed in D-139** (C2 group A) |
| MASVS-GAP-19 | low | STORAGE-2, PRIVACY-4 | Browser state after sign-out: Custom Tabs (`Onboarding.kt:215`) leave browser history of notification web paths (`Shell.kt:491`) and any web sign-in. Decide whether to avoid web paths that name a pupil, or tell people at sign-out. Now listed in the sign-out table (Child safety 9). | owner/platform |
| MASVS-GAP-20 | low | PLATFORM-1 | In `openInBrowser` (`Onboarding.kt:213-216`), catch `ActivityNotFoundException` from `launchUrl` and tell the person no browser is installed. | **fixed in D-141** (C2 group D) |
| MASVS-GAP-21 | low (info) | RESILIENCE-4 | The Dev build given to testers (D-067) is the debuggable debug build, so `run-as` can read the app's files there. Decide whether testers get a non-debuggable build. Changing the build type is a gradle change. | owner/platform |
| MASVS-GAP-22 | low | CODE-1 (iOS) | Raise the iOS app's lowest version. The deployment target 16.0 (`IPHONEOS_DEPLOYMENT_TARGET`, held by D-318's project pin) allows iOS versions that receive only some of Apple's security fixes, and whether a given 16.x still receives any by release is Unverified here. No value is proposed as decided (D-336). | owner: a build-setting change |

### MASVS-GAP-7 proposal: bind the app lock to a Keystore key (built in D-142; the liaison said go on 22 Dec with default (a))

**Problem.** The app lock is event-bound: `onAuthenticationSucceeded` clears a flag (`A/MainActivity.kt:252-262`).
The session and the offline copy are readable without the unlock, so on a rooted or hooked phone the prompt can be
skipped and the data read.

**Design.**
1. A second Keystore key, `star_lock_key` (AES-256-GCM), made only while the lock is on:
   `setUserAuthenticationRequired(true)`; on API 30+ `setUserAuthenticationParameters(0, AUTH_BIOMETRIC_STRONG or
   AUTH_DEVICE_CREDENTIAL)` (one use per authentication); `setInvalidatedByBiometricEnrollment(false)` on API 30+
   (see point 5). No StrongBox requirement (many phones have none); TEE is enough for L2.
2. A lock layer inside the existing `SecureStore`: when the lock is on, the session entry and the offline copy are
   sealed twice, first with `star_lock_key`, then by the existing Tink key as today. Tokens never leave the existing
   secure storage; the layer only adds an inner seal. What stays outside the layer: the role (so the lock screen keeps
   the person's theme, D-134), the lock time and the yes/no "locked" flag. Nothing personal.
3. Unlock: `Cipher.init(DECRYPT, star_lock_key, iv)` and `BiometricPrompt.authenticate(info, CryptoObject(cipher))`.
   Only the cipher returned in `onAuthenticationSucceeded` can open the session; a skipped or faked callback gets
   nothing to decrypt. The session is then held in memory as today.
4. Lock: when the 5-minute rule fires, the in-memory session, the open screens' data and any decrypted offline copy
   are dropped, not only hidden. Work that needs the token while locked (sign-out, device registration, mark as read)
   waits for the unlock; the silent config push needs no token and is unchanged.
5. **When biometrics change.** API 30+: the key allows the device credential, and enrolling a new fingerprint or face
   needs that credential, so invalidating on enrolment would add no protection and would force a sign-in. The key is
   therefore kept on enrolment changes. Removing the screen lock deletes every auth-bound key (Android behaviour): the
   next unlock gets `KeyPermanentlyInvalidatedException`. The app then wipes the local session and data (as a 401
   does), says the screen lock changed, and asks to sign in again. The token cannot be ended on the platform in that
   case (it was sealed under the lost key); it ends at its platform expiry. API 26 to 29: BiometricPrompt cannot use
   a CryptoObject with the device credential, so the key is biometric-only with
   `setInvalidatedByBiometricEnrollment(true)` (a new fingerprint wipes and asks to sign in); a phone with no strong
   biometric keeps today's event-bound lock, recorded as a residual gap (closes if GAP-9 raises minSdk to 30).
6. Turning the lock on or off asks for an authentication first, then re-seals the session with or without the layer.
   A phone with no screen lock cannot hold the key: the switch is off and says to set a screen lock (one new string in
   four languages).
7. No new library (androidx.biometric is in use), permission (USE_BIOMETRIC is declared), host, gradle or manifest
   change.

**Default (the owner's call, D-010).** Today the lock is on for staff and off for guardians and pupils. Options:
(a) keep that, with the key binding wherever the lock is on; (b) on for everyone with a screen lock. Recommendation:
(a) now. Guardians' and pupils' phones are often shared or have no screen lock, and a forced lock there risks lost
sessions and support load; revisit after the owner's device round.

**Risks.**
- Forced sign-in after a screen-lock removal (and, on API 26 to 29, a new fingerprint), with the old token left to
  expire on the platform rather than ended.
- Keystore defects on some makers' phones (`UserNotAuthenticatedException`, slow TEE). Mitigation: a failure to open
  the key never unlocks; it offers to sign in again.
- Robolectric has no Keystore: the layer goes behind an interface with a fake for unit tests; the real key path is
  covered only by the owner's device round (lock on, off, timeout, screen lock removed, new fingerprint, API 28 and 34).
- Larger change to the start path (D-129, D-133): the session is not readable at a locked cold start, so the start
  must wait for the unlock before it can open the session. T3: independent review.

## End-to-end review of 22 Dec (E2)

Three cold helpers read merged main for defects between today's PRs (#98, #107, #108, #109, #111, #112): cold start,
lock and unlock, background and return, process death, sign-out and the exposed-token path, a 401, the screen lock
removed, and the off-main save. No must-fix; six should-fix fixed in D-144 (a second window's FLAG_SECURE, the data key
left open after a background destroy or a 401, a lock dropping a session that was never written, a lock during a
password change's save). With the lock on, the offline copy left by a 401 now goes at the next sign-in instead of waiting 7 days (D-144 (3), a choice for the liaison). Open, for the liaison: the start-time retry of a pending sign-out can end a newer session of
the same account (a platform single-session end would close it; APIS-NEEDED).
