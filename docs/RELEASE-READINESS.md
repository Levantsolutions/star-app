# Release readiness: Google Play (draft for the owner)

Prepared from the code on main at d32761b (22 Dec 2026). It is a draft for the owner, who fills in and submits the Play Console
forms; Claude never submits. Each answer says what in the repo proves it. Where the code cannot prove an answer, the
line starts with "Unverified:". Android only; iOS is deferred (D-102).

## 1. Blocker found: target API level

- The app targets API 35 (`androidApp/build.gradle.kts:52`, `targetSdk = 35`; `compileSdk = 35`, `minSdk = 26`).
- Google's page "Meet Google Play's target API level requirement"
  (developer.android.com/google/play/requirements/target-sdk, read 22 Dec 2026) says: "Starting August 31 2026: New
  apps and app updates must target Android 16 (API level 36) or higher to be submitted to Google Play", for phone and
  tablet apps, with an extension available to November 1, 2026. Both dates have passed.
- So a first submission today needs `targetSdk = 36` (and `compileSdk = 36`). That is a gradle change, which needs the
  owner's approval (rules). It also needs a test round: Android 16 behaviour changes for apps that target it.
- Unverified: the Play Console Help article (support.google.com, answer 11926878) could not be read from this session,
  so whether a later requirement applies after November 2026 is not confirmed. The owner checks it in Play Console
  before submitting.

## 1a. Ready for API 36 when approved (prepared 22 Dec)

Source: "Behavior changes: Apps targeting Android 16 or higher" (developer.android.com/about/versions/16/behavior-changes-16,
read 22 Dec 2026). Each change, what it touches here, and the test or check that will cover it:

| Change | In this app | Covered by |
|---|---|---|
| Edge-to-edge opt-out (`windowOptOutEdgeToEdgeEnforcement`) disabled | No effect: the app already draws edge to edge (`enableEdgeToEdge()`, `MainActivity.kt`) with safe-area insets on every full screen (D-070), and uses no opt-out attribute (none in `res/` or the manifest). | Existing screenshot tests; device check of edge to edge on Android 16 (owner round). |
| Predictive back on by default: `onBackPressed` not called, `KEYCODE_BACK` not dispatched | No effect on behaviour: the app overrides neither; every back step goes through Compose `BackHandler` (10 uses, e.g. `Shell.kt`, `Components.kt`), which androidx.activity 1.9.3 routes through the platform callback. New: the system's back-to-home animation shows when nothing handles back. | `ShellBackTest` (D-105); device check of back at the root and inside each screen on Android 16. |
| `elegantTextHeight` ignored; UI fonts for Arabic and other scripts discontinued | The app sets no `elegantTextHeight`. Arabic uses the app's own bundled font when present, else the system sans serif (`StarTheme.kt`). Unverified: whether the fallback's Arabic line height changes on Android 16. | Arabic screenshot tests (the fallback is not what they draw); device check of Arabic screens at 200% text on Android 16. |
| Orientation, resizability and aspect-ratio limits ignored on screens 600 dp and wider | No effect: the manifest sets no `screenOrientation`, `resizableActivity` or aspect ratio, so the app already resizes. | Existing layout tests at phone widths; Unverified: tablet layout, no tablet screenshot exists (device check). |
| Fixed-rate scheduling runs at most one missed run | Not used: no `scheduleAtFixedRate` or `ScheduledExecutor`; periodic work is WorkManager (`AndroidUpdate.kt`). | None needed. |
| Health permissions, Bluetooth intents, MediaStore version, GPU syscall filter | Not used by the app (no body sensors, Bluetooth, MediaStore or direct GPU calls). | None needed. |
| Safer intents (opt-in `intentMatchingFlags`) | Not opted in. The app sends implicit intents only to system screens and the browser (Settings, Custom Tabs, the camera app). | None needed now. |
| Local network permission (planned) | Not used: the app calls only its fixed internet host. | None needed. |
| App-owned photos preselected in the photo picker | No effect: the app saves no photos to the gallery (`Photos.kt`). | None needed. |

Unverified: the "behavior changes for all apps" page (changes that apply whatever the target) was not read for this list.

**Done in D-148 (22 Dec, owner-approved):** API 36 with the Android Gradle plugin 8.13.2 and Robolectric 4.18.1; the tests run at API 36, the screenshot reference stays at API 34 (D-148 lists the API 36 rendering differences). The trial before it, kept for the record: **Tools, verified by a local trial on 22 Dec (nothing committed):** with `compileSdk` and `targetSdk` set to 36 and the
API 36 platform installed, `assembleDebug`, `lintDebug`, every unit test (2,313, 0 failed) and `verifyRoborazziDebug`
pass on main, with no image change. The Android Gradle plugin in use (8.7.3) warns that it recommends a newer plugin for
`compileSdk` 36 (and suggests `android.suppressUnsupportedCompileSdk=36`). The installed Robolectric (4.14.1,
`gradle/libs.versions.toml`) cannot emulate API 36: a test pinned to `sdk = [36]` fails with "API level 36 is not
available"; API 35 works. Every test today runs at `sdk = [34]`, so the suite is unaffected, but testing on API 36 itself
needs a newer Robolectric (a library version change, which needs approval). Unverified: which Robolectric release first
supports API 36 (its release notes mention SDK 36 from 4.17-beta-1). So the approved change is two lines in
`androidApp/build.gradle.kts` (`shared/build.gradle.kts` also sets `compileSdk = 35`; raising it is optional), and an
optional second request: AGP and Robolectric upgrades to remove the warning and to run tests on API 36.

## 2. Data safety form (draft)

The app collects data only to run the school service for the signed-in person. It sends it only to the school's own
platform (one fixed host per build: `app.starucation.com` in release, D-033), plus Firebase for the silent config push
(below). The privacy gate enforces no analytics, ads or crash reporting (docs/SECURITY.md).

### Collected and sent to the platform (the developer's own service)

The platform holds these records; the app sends what the person types or picks, on their action.

| Play data type | What, in this app | Purpose | Optional? | Proof |
|---|---|---|---|---|
| Personal info: Email address | the sign-in email | Account management | Required to sign in | sign-in route, `ContractV1` (`shared/.../api/Contract.kt`) |
| Personal info: Name | a typed name as a slip signature; a collector's name on a pickup notice | App functionality | Optional (that feature) | `Forms.kt`, `NoticeForm.kt` |
| Personal info: User IDs | the platform's account id, in the session | Account management | Required | `Session.kt` |
| Messages: Other in-app messages | inbox and chat messages, notes on absences and pickups, notes on staff decisions (expenses, leave, fee reviews) | App functionality | Optional | inbox, chat, notices, expenses, leave and fee-review routes |
| Photos and videos: Photos | expense receipts and inbox attachments (re-encoded, metadata stripped). Homework photos are not sent in real mode (`PlatformSource.kt:176`, not open to the app yet) | App functionality | Optional | `Photos.kt`, `PhotoPrep` |
| Files and docs | PDF receipts and attachments; signed documents | App functionality | Optional | document picker, signing routes |
| Health and fitness: Health info | may appear in free text the person types (a slip answer, an absence reason or note, a message) | App functionality | Optional | `SlipQuestions.kt`, `NoticeForm.kt` |
| Financial info: Purchase history | the person's school fee invoices are read; card payment happens on Stripe's page in the browser, not in the app | App functionality | Optional | `Fees.kt`, `CheckoutFlow.kt` |

- Unverified: whether Play counts a person's own platform records read back into the app (grades, attendance,
  timetable) as "collected". The app does not create them; the platform does. The owner decides with the platform's
  own Data safety answers.
- Not collected by the app: location (no location permission or API), contacts, calendar, audio, web history,
  advertising ID (`AD_ID` permission removed, `AndroidManifest.xml:22`), installed apps, crash logs, diagnostics or
  analytics (none in the code).

### Sent to a third party: Firebase Cloud Messaging (config push only)

- Builds with all four push values only (D-102, D-103). Firebase Installations creates an installation ID and an FCM
  token at the first launch; the app subscribes to the topic `config-<environment>` at every start
  (`ConfigPushService.kt`). No account, school, person or device
  registration is sent with it: the app never calls the platform's device-registration route (only the sign-out's
  unregister call, `AppGraph.kt`).
- Draft answer: Device or other IDs, collected by Firebase, purpose App functionality, not shared for ads.
- Unverified: whether Play counts this as "shared" (a service provider acting for the developer is usually not
  "sharing" under Play's definitions). The owner confirms against Google's guidance for Firebase.

### Security practices

- Encrypted in transit: yes. TLS only, cleartext off (`network_security_config.xml`; the manifest gate checks it).
- Encrypted on the phone: the session, offline copy and checkouts are sealed with Tink AES-256-GCM under a Keystore key
  (`SecureStore.kt`; a key the Keystore does not wrap is refused, D-139); with the app lock on, the session and the
  offline copy are also sealed under the lock's key (D-142; checkouts are not).
- Data deletion: the app has no in-app route to ask for deletion of the account or its data (MASVS-GAP-13). Sign-out
  wipes what the app keeps on the phone. Unverified: the platform's deletion process and the web link Play asks for.
  The owner must provide a deletion URL before submitting; Play requires one for apps with accounts.
- Independent security review: none (the MASVS self-assessment, docs/MASVS.md, is not an independent review).

## 3. Permissions: one line each

Declared by the app, from `AndroidManifest.xml` and `config/allowed-permissions.txt` (the privacy gate checks the
manifest; CI checks the debug merged manifest, not the release one, D-141):

| Permission | Why |
|---|---|
| `INTERNET` | Every call to the school's platform and the signed config. |
| `ACCESS_NETWORK_STATE` | To check whether the network is metered before a config download (`isMeteredNetwork`, `AppGraph.kt`). |
| `POST_NOTIFICATIONS` | Declared for future notifications. The app posts none today and never requests it (no request or notification call in the code; D-061, MASVS.md). Consider removing it before submission so the declaration matches use. |
| `USE_BIOMETRIC` | The app lock (D-023; the lock itself D-010, D-142). |
| `USE_FINGERPRINT` (`maxSdkVersion` 27) | The app lock on Android 8.0 and 8.1, added by androidx.biometric (D-023). |

Added by libraries to the merged manifest, for their own use, and shown by Play (accepted by the privacy gate's list,
`scripts/gates/privacy_gate.py`, citing D-023; D-103 covers `WAKE_LOCK` and c2dm `RECEIVE`; the other three are recorded in
D-145, with their source and what removing each would take): `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED`, `FOREGROUND_SERVICE` and
`com.google.android.c2dm.permission.RECEIVE` (firebase-messaging and androidx), and the app's own
`DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` (androidx). Checked on the release merge (D-177): the `nonMinifiedRelease`
merged manifest (the release build type, its dependencies, no config keys needed) holds exactly these, plus the app's own
`INTERNET`, `ACCESS_NETWORK_STATE`, `POST_NOTIFICATIONS`, `USE_BIOMETRIC` and androidx.biometric's `USE_FINGERPRINT`.

Removed on purpose: `AD_ID` (no advertising ID), `CAMERA` (photos come from the camera app by intent, D-141). No
location, contacts, storage, microphone or phone permissions.

## 4. Content rating questionnaire (draft)

- Category: reference, news or educational; Unverified: the category Play shows for a school communications app.
- Violence, sexual content, profanity, drugs, gambling: none in the app's own content. School-written text and messages
  appear as the school and families write them.
- Users can interact or exchange content: yes (inbox and chat between guardians and staff; D-094, D-101).
- Shares the user's location with other users: no.
- Digital purchases: no in-app digital goods. School fees are paid on Stripe's web page in the browser (D-087), which is
  a payment for a real-world service.
- Unverified: whether the questionnaire's "unrestricted internet" answer applies; the app opens only its own platform's
  pages and Stripe's checkout in the browser.

## 5. Families policy questions (pupils use the app)

Pupils sign in (contract step "pupil", D-088), so the target audience includes children. The owner chooses the
audience in the Target audience and content section; if it includes children under 13, the Families policy applies.

What the code shows for each Families requirement:

- Ads: none, and no ad SDK (privacy gate).
- Identifiers: `AD_ID` removed. The app collects no Android ID, IMEI, MAC, SSID, BSSID or SIM serial (none in the code).
  Unverified: whether the Firebase installation ID, created by firebase-messaging, is acceptable in an app whose
  audience includes children. The owner checks the Families policy's SDK requirements for Firebase.
- SDKs: only firebase-messaging and its dependencies beyond androidx, Kotlin, Ktor, OkHttp and Tink (privacy gate).
  Unverified: each SDK's Families self-certification status.
- Location: none collected.
- Account and data deletion for children: see the Data safety deletion line; the deletion URL is the owner's.
- Teacher-approved or "Designed for Families" programme: optional. Unverified: eligibility.
- Content for children: the app shows the school's own content and messages. Child safety controls in the app:
  FLAG_SECURE on every real-session screen (D-138); no pupil names in logs, files or push (docs/SECURITY.md); private
  text kept off the clipboard (D-140). The safeguarding concern is not sent in real mode yet (no platform route, `PlatformSource.kt:179`).
- Privacy policy: Play requires one. The app links to the school's privacy notice (`/privacy` on the platform host). The
  platform's notice must name FCM and the push token (docs/PROMPT.md section 11). Unverified: its current content
  (MASVS-GAP-12).

## 6. Owner actions, in order

1. ~~Approve `targetSdk` and `compileSdk` 36~~: approved by the owner on 22 Dec 2026 and made in D-148 (API 36, AGP 8.13.2,
   Robolectric 4.18.1). Left for the owner: the Android 16 device check in item 10.
2. ~~Decide GAP-9 and GAP-11~~: approved on 22 Dec (D-148; GAP-11 in D-149, GAP-9 kept at Android 8, D-150).
   Later owner question, not started: the Android Gradle plugin 9 (9.5.3 is the newest stable), which needs Gradle 9.6,
   a Kotlin upgrade from 2.0.21 and the new Android plugin for the multiplatform module (D-148). Not needed for the first
   submission: plugin 8.13.2 builds API 36 without a warning.
3. Make the repository private before any release key exists (HANDOFF).
4. Create the release (upload) key and enrol in Play App Signing; set the upload secrets named in `ci.yml`.
5. Confirm the privacy notice's content (GAP-12) and publish the account and data deletion URL (GAP-13).
6. Publish `/.well-known/assetlinks.json` on the platform host, so payments return to the app (D-113).
7. Choose the target audience and answer the Families questions (section 5); decide whether to remove
   `POST_NOTIFICATIONS` (section 3).
8. Fill the Data safety form from section 2, the content rating questionnaire from section 4, and the store listing.
9. Native-language review of Arabic, French and German (docs/i18n), and counsel on typed-name consent (D-081).
10. The device test round (docs/HANDOFF.md, Known issues), and the Android 16 device check (D-148): on a phone with
    Android 16, install the build and check edge to edge on every main screen (nothing under the status or navigation
    bar), system back at the root of the app (the back-to-home animation, no crash) and inside each screen (one step
    back, kept text kept), Arabic screens at 200% text (line height and clipping, with and without the bundled font),
    the app lock prompt (D-142), and, if a tablet is at hand, the app on a screen 600 dp or wider (it now always fills
    the screen).
11. Before any release or test build: a strict vulnerability check that really ran, with its output recorded.
    With OSV-Scanner v2.7.1 installed (docs/RUNBOOK.md), run `OSV_STRICT=1 scripts/gates/run_all.sh` on the commit
    to be built; it must end with "Summary: all gates passed" and the OSV line must read "OSV gate (N shipped
    dependencies): passed", never SKIPPED (strict mode fails a skip). Paste that output into the release or test-build
    record (the PR or the run notes) (D-151).
12. Build the signed release bundle (`bundleRelease`, tag-only job in `ci.yml`), start with internal testing, then
    submit. Claude never submits.
