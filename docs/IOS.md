# iOS (M8): design note and plan

D-302, session I1, 29 Dec 2026. Docs only. This note decides nothing that is the owner's: every build-file change, new
library, permission, network call and the Apple Developer account are in section 9 as questions. The macOS build
route was answered by the owner during I1 and is recorded as D-303.

Route of record: D-003 (Kotlin Multiplatform shared core, SwiftUI on iOS), D-004 (Ktor with the Darwin engine on
iOS), iOS 16 minimum (PROMPT.md section 10). Sources: this repository at main 1ef6850 only. No platform repository or
web page was read. A statement about Apple or Kotlin/Native behaviour that this repository cannot show is marked
**Unverified** (from general knowledge, to be confirmed on a Mac with Xcode before the step that relies on it).

## 1. The shared core's iOS readiness

### 1.1 What is already portable
- `shared/src/commonMain` (115 files) has **no `expect`/`actual`** and **no `java.*`, `javax.*` or `android.*`
  import**. Platform work goes through plain interfaces that the app passes in, so iOS supplies its own objects; no
  `iosMain` file is strictly needed for the interfaces themselves.
- Dates are zone-free arithmetic (`format/Dates.kt:6`, `:16`); month names and the date pattern come from the wording
  catalogue (`format/Dates.kt:39`). Money (`format/Money.kt:47`), amounts (`:67`) and scores (`format/Numbers.kt:10`)
  are formatted by hand; no locale formatter is used. The core takes `NumberSymbols` and `Digits`
  (`format/Money.kt:6`, `:18`) from the platform layer; Android passes the Latin defaults (D-050), and iOS must pass
  the same, so both format identically.
- JSON is kotlinx-serialization's element tree (D-004), no compiler plugin. Ktor is used through `KtorTransport`
  (`net/ktor/KtorTransport.kt:36`), which takes the engine as a parameter.
- The iOS answers already exist in the core: `DevicePlatform.IOS` (`api/MobileApi.kt:81`) and
  `AppConfig.minAppVersionIos` (`update/AppConfig.kt:84`, read at `:137`).
- `shared/build.gradle.kts:10-11` has the iOS targets commented out (`iosArm64()`, `iosSimulatorArm64()`).

### 1.2 The seams iOS must fill (interfaces in commonMain, with the Android implementation today)

| Seam (commonMain) | Android today | iOS needs |
|---|---|---|
| `HttpTransport` (`net/Http.kt:13`) via `KtorTransport(engine)` | `KtorTransport(OkHttp)` (`androidApp/.../AppGraph.kt:80`) | `KtorTransport(Darwin)`: `ktor-client-darwin` is approved (D-004, `config/approved-dependencies.txt`) and already in the catalogue (`gradle/libs.versions.toml:41`), but no source set uses it; `shared/build.gradle.kts` needs an `iosMain` dependency on `libs.ktor.client.darwin` and the lockfiles a refresh (D-303, step I2). Darwin uses URLSession, so the system trust store and ATS apply (section 4; **Unverified**). |
| `SignatureVerifier` (`update/ConfigUpdater.kt:6`) | `TinkSignatureVerifier`, Tink Ed25519 (`shared/src/androidMain/.../TinkSignatureVerifier.kt:7`); the only androidMain file | CryptoKit `Curve25519.Signing.PublicKey.isValidSignature`, written in Swift and passed in. CryptoKit has no Objective-C headers, so Kotlin/Native cannot call it directly (**Unverified**). Must pass the same test vectors as Tink, including the weak keys `PinnedKeys.isWeakKey` refuses (`update/ConfigUpdater.kt:43`), because the two libraries may differ on edge cases (**Unverified**). |
| `ConfigStore` (`update/ConfigUpdater.kt:111`), `ConfigFetcher` (`:139`) | `FileConfigStore` (`update/AndroidUpdate.kt:35`); fetcher at `AppGraph.kt:121` | A file store in Application Support. The bundle holds no personal data; it must be readable by a background refresh while the phone is locked, so protection class "until first unlock" (**Unverified** choice, review in I6). |
| `OfflineStore` (`offline/OfflineSource.kt:34`), `StoreThread` (`:44`) | object at `AppGraph.kt:418` (sealed by the lock layer), `IoStoreThread` (`ui/AppViewModel.kt:1207`) | Encrypted entries keyed by school and person and sealed under the app lock, as on Android (D-142, D-154), on a background dispatcher. |
| `CheckoutMemory` (`fees/CheckoutMemory.kt:19`) | object at `AppGraph.kt:456` | Same, in the encrypted store. |
| `DemoProgressStore` (`demo/DemoSource.kt:58`) | `EncryptedDemoProgressStore` (`platform/SecureStore.kt:245`) | Same, in the encrypted store. |
| `ScratchFiles` (`photo/PhotoScratch.kt:4`) | `AndroidScratchFiles` (`platform/Photos.kt:34`) | Files in the app's own temporary folder, names from a fixed pattern (child-safety rule 3), protection class complete. |

### 1.3 App-layer logic that is Android-module code today
The Android app (`androidApp/src/main/java/com/starucation/app`) holds logic iOS also needs. Most of it is plain
Kotlin; moving it into `shared` is the main code work of M8, and it must be a pure move with its tests (one PR per
area, Android behaviour unchanged).

| Code | Platform-only parts (file:line) | iOS route |
|---|---|---|
| Screen state holders: `ui/screens/*Model.kt` (17 files: Shell, Chat, Compose, Events, Expenses, Family, FeeReviews, Forms, Grades, Inbox, Leave, Notices, Pay, Signing, StaffNotices, TeacherWork, Teaching) | `ChatModel.kt:367` (`java.time.Instant.parse`, replaced by the core's parser in I3c, D-308); `ShellModel.kt:105` (`java.util.Calendar`), `:109` (`java.time.Clock`), `:183` (`Instant`), `:191-192` (`ZoneId`, `LocalDate`: a second school-zone "today"); `PayModel.kt:178` (`SecureRandom`), `:183` (`java.util.Base64`), `:195` (`java.net.URI` in `isSafeCheckout`, a deliberate second, independent reading of the checkout address) | Move to `shared` (commonMain). ISO instants with the core's own parser (as `update/AppConfig.kt:153` does); both "today"s and the hour behind `SchoolClock`; random bytes through a `RandomBytes` interface (Android `SecureRandom`, iOS `SecRandomCopyBytes`); Base64 with `kotlin.io.encoding.Base64` (already opted in, `shared/build.gradle.kts:15`). `isSafeCheckout` keeps a second, independent parser on each platform (iOS `URLComponents`; section 4). Moved so far: Compose, FeeReviews, Leave, Signing and StaffNotices in I3b (D-307); Chat (with `ChatComposer`), Events, Expenses, Family, Forms, Grades, Inbox, Notices, TeacherWork and Teaching in I3e (D-310). Pay in I3f (D-311); Shell in I3g (D-312). All moved. |
| `ui/AppViewModel.kt` (1,283 lines): the start, sign-in, lock and 401 paths | `AndroidViewModel` and `viewModelScope` (imports at the top); `java.time` at `:1183-1197` (`nowTime`, `today`, `schoolInstant`, which read the school's zone), `Instant.parse` at `:579`, `Instant.now` at `:1145`, `System.currentTimeMillis` at `:271` and `:307`; `@Synchronized` at `:131-132`, `@Volatile` at `:145`, `:151`, `:401`; `Dispatchers.IO` at `:115` and `:1208` | Split the platform-free state machine into `shared`; keep a thin Android `ViewModel` and a Swift `ObservableObject` around it. The zone functions go behind a `SchoolClock` interface, and plain "now" (epoch milliseconds) behind a `Now` seam, since Kotlin 2.0.21 has no common clock (**Unverified**): Android keeps `java.time`, iOS uses `TimeZone`/`Calendar` from Swift or `platform.Foundation` from an `iosMain` file (no new library). `kotlinx-datetime` would also do it but is a new library (Q3). |
| `platform/LockLayer.kt:56` (the data key sealed under the lock key, D-142) | `SecureRandom`, `java.util.Base64`, `javax.crypto` AES-GCM (`:84`, `:136`, `:179`, `:193`) | Keep the rules (what is sealed, when it opens, wipes) in `shared` behind interfaces; AES-GCM on iOS is CryptoKit `AES.GCM` in Swift. |
| `platform/SessionSeal.kt`, `SessionSaves.kt`, `ExposedTokens.kt`, `StaleAccountData.kt`, `AppServices.kt`, `ui/AccountModel.kt`, `ui/UnlockWaits.kt`, `ui/Refusals.kt` | `MessageDigest` SHA-256 at `SessionSaves.kt:83` (with `"%02x".format`, JVM-only) and `ui/Refusals.kt:69`; `ConcurrentHashMap` (`SessionSaves.kt:26`); `@Volatile` (`SessionSaves.kt:45`, `ExposedTokens.kt:89`); `@Synchronized` (`ExposedTokens.kt:45`, seven functions in `ui/Refusals.kt:23-58`); `ReentrantLock` (`ExposedTokens.kt:86`, `SessionSaves.kt`, `AppLockStores.kt`) | Move to `shared`; SHA-256 with hex output behind one interface (iOS CryptoKit `SHA256`); locks and maps as coroutine `Mutex`, atomics or a single-thread confinement, each change tested on Android first. |
| `ui/screens/ShellNav.kt` (the back stack, D-105) | none | Moved to `shared` with `Tab` in I3a (D-306). |
| `AccountKeys.kt`, `AppLockStores.kt` | `SharedPreferences`, `Context` | Stay per platform; iOS writes the same entries to the Keychain. |

### 1.4 What `iosMain` and the Swift app must supply
- **Keychain storage** (replaces `platform/SecureStore.kt:35`, Tink with an Android Keystore master key, D-007, D-139):
  small entries (session, lock choice, checkout refs) as Keychain items with
  `kSecAttrAccessibleWhenUnlockedThisDeviceOnly`; larger encrypted files (offline copy) as AES-GCM under a key held in
  the Keychain, plus file protection complete. No iCloud Keychain (`kSecAttrSynchronizable` false) and no backup of
  personal files (`isExcludedFromBackup`). Mirrors Android's `allowBackup="false"` (`androidApp/src/main/AndroidManifest.xml:26`).
- **The Darwin Ktor engine** (D-004), with the same timeouts `KtorTransport` sets (`KtorTransport.kt:40`) and no
  logging plugin.
- **The nightly update scheduler** (replaces WorkManager, `update/AndroidUpdate.kt:131` and `:163`, D-008): iOS has no
  guaranteed nightly job. `BGTaskScheduler` with a `BGAppRefreshTask` asks for a run; the system decides when
  (**Unverified** timing). It needs the `fetch` background mode and a permitted task identifier in `Info.plist` (Q5; **Unverified**).
  The launch-and-foreground rule already on Android ("over 24 hours old", `AndroidUpdate.kt:170`) is the dependable
  path on iOS and comes first; the background task is a bonus.
- **Photo compression** (replaces `PhotoPrep`, `platform/Photos.kt:75`, D-112): ImageIO (`CGImageSource` thumbnail at
  most 2,048 px with the orientation applied, `CGImageDestination` without metadata), then the core's
  `JpegMetadata.strip` and `ImageMetadata.isCleanPng` check the bytes as on Android. HEIC becomes JPEG as on Android.
  **Differs:** Android keeps WebP as WebP (`Photos.kt:142`); ImageIO reads WebP but cannot write it (**Unverified**),
  so iOS sends a WebP as JPEG (or PNG when it has transparency). Owner question Q8.
- **Date and money formatting:** nothing new; the core's functions are used as they are. Only "now" in the school's
  zone needs the `SchoolClock` seam (1.3). iOS passes the same `NumberSymbols` and `Digits.LATIN` defaults Android passes (D-050).
- **PDF pages for signing** (replaces `PdfRenderer`, `platform/SignView.kt:59`): PDFKit, a system framework.
- **Wording:** Android's `res/values*/strings.xml` (EN, AR, FR, DE) stays the one source. A script turns it into an
  iOS String Catalog (or `.strings` and `.stringsdict`, Arabic's six plural forms kept); the strings gate then checks
  the generated files match (section 6). No hand-kept second copy.
- **Fonts:** the three OFL fonts the `fonts.yml` workflow imports, bundled in the app. Tokens from
  `design/tokens/star-tokens.json` generated into one Swift file, as the palette gate expects (D-202, D-213).
- **App icon:** already present, `design/icon/ios/AppIcon.appiconset`.

### 1.5 Kotlin/Native risks to test on iOS (all **Unverified** until a simulator run)
- Regex: the core uses lookahead (`nav/NotificationTargets.kt:60`) and many anchored patterns; Kotlin/Native has its
  own regex engine. Run the whole `commonTest` suite on `iosSimulatorArm64` before any screen work.
- `ApiResult<out T>` (`api/ApiResult.kt:4`) is a generic sealed interface; generics on interfaces are not kept in the
  Objective-C header Swift sees, so Swift would get untyped values. A thin Swift-facing layer of concrete classes
  is planned (section 2.3).
- Coroutines: `Dispatchers.Main` and `Dispatchers.IO` exist on Kotlin/Native with coroutines 1.9.0 (D-004 version in
  `gradle/libs.versions.toml`); confirm on a device.
- Binary size and start time of the framework: measure in I3.
- Macro names: every public name of the shared core is written into the framework's Objective-C header, where a C, POSIX or Apple SDK macro of the same name breaks the module (I3e: `NAME_MAX`, D-310). Exported shared constants avoid those names (so `MAIL_PAGE_SIZE`, not `PAGE_SIZE`, D-311); the macOS job is the check, and it fails closed (no gate, D-300).

## 2. The SwiftUI app's structure

### 2.1 Layout
- `iosApp/` at the repository root, no Gradle module. The gates already treat `iosApp/` as shipped code
  (`scripts/gates/common.py:237`, `:270`; `palette_gate.py:30`; `privacy_gate.py:1124`; `strings_gate.py:225`).
- One Swift module per area of PROMPT.md section 4, matching the Android screens: `Onboarding` (sign-in, two-step,
  set-up, refusals, update), `Shell` (Today, More, Notifications, Settings, Language, Appearance), `Family` (child page,
  announcements, notices), `Calendar` (calendar, events, timetable), `Learning` (homework, grades), `Teaching`
  (classes, attendance, assignments, grading queue), `Messages` (inbox, chat), `Forms` (forms, slips), `Fees`
  (fees, checkout return, fee reviews), `Staff` (approvals, expenses, leave, office notices), `Signing`, `Safeguarding`
  (raise a concern), `Demo`, plus `DesignSystem` (tokens, fonts, components) and `Platform` (Keychain, lock, photos,
  PDF, browser, background refresh).
- Modules as local Swift packages or Xcode targets inside one project: a build-file choice (Q1).

### 2.2 State holders
- The state holders moved into `shared` (1.3) stay the one source of truth per screen, as on Android (unidirectional,
  PROMPT.md section 10). Each SwiftUI screen owns a small `@MainActor` `ObservableObject` that holds one shared model,
  watches its `StateFlow` and publishes the latest state; user actions call the model's functions.
- Navigation: `NavigationStack` per tab, driven by the same `Tab` and `Screen` values Android uses once they are in
  `shared` (`ui/screens/Shell.kt:140`, `ui/AppViewModel.kt:64`), so Back follows the same rules (D-105).

### 2.3 How Swift calls the core
- Plain Kotlin/Native interop: `shared` builds a static Apple framework, `StarCore` (I2b, D-305); Swift imports it.
- `suspend` functions arrive in Swift as completion-handler methods that Swift can `await` (**Unverified** on Kotlin
  2.0.21; confirm in I2). `StateFlow` has no Swift form (**Unverified**), so a small `iosMain` helper (`watch(flow, onEach)`, returning a `Watch` to cancel)
  bridges it; cancelling the screen cancels the watch (PROMPT.md section 10, "cancels when the screen closes").
- Sealed types arrive as class trees; Swift checks them with `as?`, with no compiler check that every case is handled
  (**Unverified**).
  Each Swift-facing state therefore gets a Kotlin `when` that maps it to a small enum-like value, tested in Kotlin.
- Helper libraries that generate nicer Swift (async sequences, exhaustive enums) are new libraries and not planned
  unless the owner approves one (Q3).

## 3. Screen parity map

Android sources: top-level screens dispatched in `androidApp/.../MainActivity.kt:427-442`, the shell's tabs in
`ui/screens/Shell.kt:355-400`, bottom bar per role in `shared/.../nav/Navigation.kt:18-26`. SwiftUI names are working
names.

### 3.1 Before the shell (`Screen`, `ui/AppViewModel.kt:64`)

| Android route and screen | File | SwiftUI screen | Differs on iOS |
|---|---|---|---|
| `Starting` (blank) | `MainActivity.kt:427` | `StartingView` | Also covers the window until the lock decision (4). |
| `Welcome` / `WelcomeScreen` | `Onboarding.kt` | `WelcomeView` | None. |
| `SignIn` / `SignInScreen` | `Onboarding.kt` | `SignInView` | Password fields: `textContentType`, no autocorrection; Android's no-copy toolbar (`components/PrivateTextInput.kt:206`) has no direct SwiftUI form (4). |
| `TwoStep` / `TwoStepScreen` | `Onboarding.kt` | `TwoStepView` | `.oneTimeCode` content type. |
| `ChallengeEnded` | `Onboarding.kt` | `ChallengeEndedView` | None. |
| `SetUpTwoStep` / `SetUpTwoStepScreen` (secure window) | `AccountSetup.kt` | `SetUpTwoStepView` | Hidden while captured and in the app switcher; a screenshot cannot be refused (4). |
| `RecoveryCodes` / `RecoveryCodesScreen` (secure window) | `AccountSetup.kt` | `RecoveryCodesView` | As above. |
| `NewPassword` / `NewPasswordScreen` | `AccountSetup.kt` | `NewPasswordView` | `.newPassword` content type. |
| `Refused` / `RefusalScreen` | `Onboarding.kt` | `RefusalView` | None. |
| `UpdateRequired` / `UpdateRequiredScreen` | `Onboarding.kt` | `UpdateRequiredView` | Reads `minAppVersion.ios`; the capability answer reads only `android` today (`capability/Capabilities.kt:136`), a core change in I3. Opens the App Store page (store link: Q10). |
| `DemoPicker` / `DemoPickerScreen` | `Demo.kt` | `DemoPickerView` | None. |
| `Demo` / `DemoShell` | `MainActivity.kt:439` | `DemoShellView` | None. |
| `Locked`: nothing of the session; an unlock button that asks again, and "sign in again" for a sealed session that will not open (D-142) | `MainActivity.kt:405-423`, `:442` | `LockedView` | LocalAuthentication prompt (4); keeps both buttons, so a lock is never a dead end. |
| `Signed` / `SignedShell` | `MainActivity.kt:438` | `ShellView` | `TabView` at the bottom; on iPad or landscape a sidebar replaces Android's rail (D-164). |

### 3.2 The shell (`Tab`, `ui/screens/Shell.kt:140`; routes at `:355-400`)

| Module or tab | Android screen (file) | SwiftUI screen | Differs on iOS |
|---|---|---|---|
| TODAY | `HomeScreen` (`Home.kt`) | `TodayView` | None. |
| NOTIFICATIONS | `NotificationsScreen` (`Shell.kt`) | `NotificationsView` | None; the OS notification switch link opens the app's page in Settings (Android: `Settings.kt:119`). |
| More | `MoreScreen` (`Shell.kt`) | `MoreView` | None. |
| Settings | `SettingsScreen`, `RecoveryHintDialog` (`Settings.kt`); `AccountContent` (`Account.kt`, secure window) | `SettingsView`, `AccountView` | App lock wording names Face ID or Touch ID. |
| Language | `LanguageScreen` (`LanguageScreen.kt`) | `StarLanguageView` (D-351) | A Back button, as iOS has no system back. The choice is kept in the Keychain's choices store, never UserDefaults (D-351). iOS also offers a per-app language in the system Settings; the app's own choice must win and stay in step (**Unverified**, I4); the app never writes AppleLanguages. |
| Appearance sheet | `AppearanceSheet` (`Appearance.kt`) | `StarAppearanceView` (D-353) | A `.sheet` with medium and large detents from the demo shell's top bar. The display size is Dynamic Type steps from the phone's own size, not Android's density, so spacing does not grow (**Unverified** until the pictures are viewed); the theme chips fall back from one row to two or one column, as SwiftUI has no flow row; no vibration switch until the first iOS module that confirms with one (then haptics through `UIFeedbackGenerator`); hyphenation is not available to SwiftUI Text without AttributedString (**Unverified** against the SDK). The choices are kept in the Keychain's choices store, the display sizes at most 16 (D-353). |
| ANNOUNCEMENTS | `AnnouncementsScreen` (`Family.kt`) | `AnnouncementsView` | None. |
| child page | `ChildPageScreen` (`Family.kt`) | `ChildPageView` | None. |
| family notices | `Notices.kt`, `NoticeForm.kt` | `NoticesView`, `NoticeFormView` | Date choice with the app's own calendar wording, Western digits (PROMPT.md 12). |
| CALENDAR (guardian) | `CalendarScreen` (`Calendar.kt`) | `CalendarView` | None. |
| EVENTS (guardian) | `EventsScreen` (`Events.kt`) | `EventsView` | None. |
| TIMETABLE | `TimetableScreen` (`Timetable.kt`) | `TimetableView` | Screenshots allowed (PROMPT.md 11). |
| HOMEWORK (pupil, guardian) | `HomeworkScreen` (`Homework.kt`, secure window) | `HomeworkView` | Secure cover (4). |
| GRADES (student) | `GradesScreen` (`Grades.kt`, secure window) | `GradesView` | Secure cover. |
| CLASSES, ATTENDANCE (teaching roles) | `ClassesScreen` (`Classes.kt`), `AttendanceScreen`, `DiscardDialog` (`Attendance.kt`); both secure windows | `ClassesView`, `AttendanceView` | Secure cover. |
| HOMEWORK, GRADES (teaching roles) | `AssignmentsScreen`, `GradingQueueScreen` (`TeacherWork.kt`, secure window) | `AssignmentsView`, `GradingQueueView` | Secure cover. |
| MESSAGES | `InboxScreen` (`Inbox.kt`), `NewMessagePage` (`InboxCompose.kt`) | `InboxView`, `NewMessageView` | None. |
| CHAT (guardian, real mode) | `ChatScreen` (`Chat.kt`, secure window), `ChatComposePage`, `ChatPickerPage` (`ChatCompose.kt`) | `ChatView`, `ChatComposeView` | Secure cover. |
| FORMS (guardian) | `FormsScreen` (`Forms.kt`), questions (`SlipQuestions.kt`) | `FormsView` | None. |
| FEES | `FeesScreen` (`Fees.kt`) | `FeesView` | Checkout in `SFSafariViewController` (4). |
| APPROVALS | `ApprovalsScreen` (`Approvals.kt`); fee reviews and office notices (`FeeReviews.kt`, `OfficeNotices.kt`, secure windows) | `ApprovalsView`, `FeeReviewView`, `OfficeNoticeView` | Secure cover. |
| EXPENSES | `ExpensesScreen` (`Expenses.kt`, secure window), `ClaimPage` (`ExpenseClaimPage.kt`), receipts (`ExpenseReceipts.kt`, `PhotoPicker.kt`) | `ExpensesView`, `ClaimView` | Camera needs a usage text (Q6); photo library through the system picker, no permission (**Unverified**). WebP receipts (1.4, Q8). |
| LEAVE (real mode) | `LeaveScreen` (`Leave.kt`, secure window), `LeavePage` (`LeavePage.kt`) | `LeaveView` | Secure cover. |
| SIGNATURES | `SigningScreen` (`Signing.kt`, secure window; `SigningDocument.kt`, `SigningFill.kt`) in real mode, `SignaturesScreen` (`Signatures.kt`) in the demo | `SigningView`, `SignaturesView` | PDFKit pages; the drawn signature as a SwiftUI canvas. |
| SAFEGUARDING_RAISE | `RaiseConcernScreen` (`Concern.kt`, secure window; `ConcernDraft.kt`) | `RaiseConcernView` | Secure cover. **Differs:** Android clears the draft when the screen turns off (`ConcernDraft.kt:103-118`) and marks it left on stop (`Concern.kt:110`); iOS has no screen-off broadcast, so the draft is cleared on protected data becoming unavailable or the scene going to the background (**Unverified**), with a test. |
| any other module | `ModulePendingScreen` (`Shell.kt`) | `ModulePendingView` | None. |
| load problems, kept work | `LoadProblem.kt`, `KeptWork.kt` | shared components | None. |

## 4. OWASP MASVS L2 on iOS

Android's self-assessment is `docs/MASVS.md` and `docs/SECURITY.md`. The iOS rows below are the design; each is
built and tested in its step (section 8) and then added to those two files.

| Area (MASVS v2) | Android today | iOS design |
|---|---|---|
| STORAGE-1, -2 | Tink with a Keystore-wrapped key, a key in the clear refused (`platform/SecureStore.kt:35`, D-139); no backup (`AndroidManifest.xml:26-27`) | Keychain items with `kSecAttrAccessibleWhenUnlockedThisDeviceOnly`, never synchronised; encrypted files with protection complete and excluded from backup. No token in `UserDefaults`, never in a URL, log or file name. |
| AUTH (app lock) | key needing user authentication (`platform/AndroidLockKeys.kt:53`), `BiometricPrompt` (`platform/AppLockPrompt.kt:17`), five minutes away (PROMPT.md 11) | Android seals without a prompt: the lock key is an RSA pair whose public half is not limited by the Keystore (`platform/AndroidLockKeys.kt:63-66`), so saving while locked or in the background works. iOS keeps that property with an asymmetric key: a Secure Enclave key, `kSecAttrAccessibleWhenPasscodeSetThisDeviceOnly` with a `.userPresence` access control, whose public half encrypts the data key with no prompt and whose private half decrypts only after the system prompt (Face ID or Touch ID, then the passcode) (**Unverified**). A symmetric `.userPresence` item would need a prompt for every save, so it is not used. Removing the passcode deletes the key, so the person signs in again, as Android does (**Unverified**). `.userPresence` keeps working after a new face or finger is added, as Android 11+ does (**Unverified**). `NSFaceIDUsageDescription` text needed (Q6). Default on for staff, off for guardians and students, as on Android. |
| PLATFORM (screens and app switcher) | `FLAG_SECURE` and no Recents screenshot on sensitive screens (`components/SecureWindow.kt:38`, `:42`, D-138) | A cover view over the whole window whenever the scene is not active, and a cover window above the alert level over anything presented (D-327), so the app-switcher snapshot shows no data. **Differs:** iOS cannot refuse a screenshot (**Unverified**); the app can only hide sensitive screens while the screen is captured or mirrored (`UIScreen.isCaptured`, **Unverified** on iOS 16) and know a screenshot was taken after it happened. The owner should know this (Q12). |
| PLATFORM (inputs) | no copy of secret fields, no keyboard learning (`components/PrivateTextInput.kt`, D-140) | Secret fields as `SecureField` or with autocorrection off and a private content type; recovery codes and keys not copyable. Exact copy blocking on a SwiftUI text field is limited (**Unverified**); the gap, if any, goes in `docs/MASVS.md`. |
| NETWORK-1, -2 | TLS only, system trust store, no pinning (`res/xml/network_security_config.xml`, D-141) | App Transport Security as the default: no `NSAllowsArbitraryLoads`, no exception domains, system trust only, no pinning (PROMPT.md 10). The manifest gate's iOS twin checks `Info.plist` (section 6). |
| PLATFORM (links) | App Links are the owner's item (HANDOFF owner items) | Universal Links on `starucation.com` through the Associated Domains entitlement (needs the Apple account, Q11, and the site's `apple-app-site-association`, already an owner item). **No custom URL scheme** for anything that carries data (PROMPT.md 10). |
| PLATFORM (web) | Custom Tabs, never a WebView with the session (`Onboarding.kt:220`, `:223`, D-141); the checkout address read three times, the last by the platform's own parser (`java.net.URI` on Android, `NSURLComponents` on iOS; `core/state/PayModel.kt`, `core/platform/CheckoutReading.kt`, D-311) | Proposed (the liaison reviews; PROMPT.md 10 allows either): `SFSafariViewController` for the hosted checkout and every web-only step: it shares no session with the app (**Unverified**) and the app sees no card data. `ASWebAuthenticationSession` with an `https` callback exists only from iOS 17.4 (**Unverified**), and on iOS 16 it would need a custom URL scheme, which the rule forbids; so not used while the minimum is 16. The return is the held checkout (`CheckoutMemory`) read on return, as on Android (`PayOnReturn`, `Fees.kt:130`), plus the Universal Link once the site serves it. `isSafeCheckout`'s second reading uses `URLComponents` on iOS. |
| PRIVACY / child safety | no logging at all (privacy gate), fixed notification text, fixed file names (child-safety gate) | No `print`, `NSLog`, `os_log` or `Logger` in app code; notification text only from the fixed catalogue (PROMPT.md 15); file names from fixed patterns; no pupil name in a notification, a log, a file name or a URL. The gates must learn Swift for this (section 6). |
| RESILIENCE | warn on a rooted device: not built on Android | None on iOS either, for parity; the PROMPT.md 11 rule (warn, never block, record nothing) applies if it is ever built. |
| PRIVACY (manifest) | permissions on an allow-list (`config/allowed-permissions.txt`) | Apple's privacy manifest (`PrivacyInfo.xcprivacy`) with no tracking and only the required-reason APIs actually used (**Unverified** list); every `Info.plist` usage text on an allow-list like Android's. |

## 5. Push on iOS (PROMPT.md 15)

- **Approved today:** D-102 approves FCM `firebase-messaging` for Android only, for the data-only configuration push
  (`{kind:"config", v:"1"}`, D-103; `update/ConfigPushService.kt:21`). No iOS push library, entitlement or key is
  approved. Android does not yet register the device for the notifications push: `registerDevice`
  (`api/MobileApi.kt:221`) has no caller in the app; only `unregisterDevice` is wired (`AppGraph.kt:516`).
- **The core is ready:** `parsePush` accepts exactly `notifications` and `config` (`push/Push.kt:16`);
  `DevicePlatform.IOS` exists.
- **What would need the owner (Q7):**
  1. The route. PROMPT.md 10 says "FCM to APNs on iOS", which means the Firebase iOS SDK (a new library) in the app,
     or the platform sending through APNs directly (a platform change, outside this repository). The config push uses
     an FCM topic (`config-<env>`); APNs has no topics (**Unverified**), so the Firebase SDK or a per-device send is needed for it.
  2. The Apple Developer account (Q11), an APNs key held by the platform (never in this repository), and the
     `aps-environment` entitlement.
  3. The notification permission prompt (iOS asks the person; Android 13+ also does through `POST_NOTIFICATIONS`).
  4. Silent pushes for config: iOS limits and may delay or drop them (**Unverified**), so the launch-time update stays
     the main path, as on Android.
- Until then the iOS app works without push, as PROMPT.md 15 already allows ("Devices still register, and the app
  still works" applies once registration is approved).

## 6. The gates and Swift (I4a is D-316, I4b is D-318, I4c starts with D-319)

Already ready for `iosApp/`: the scope reader (`common.py:237`, `:270`) and the palette gate's Swift reading (D-202,
D-213). Each item below is its own later PR, before or with the first Swift file it would read.

| Gate | What it must learn |
|---|---|
| `name_gate.py` | Already reads every tracked text file; add Xcode file kinds it may treat as binary or skip (`.pbxproj`, `.xcstrings`, `.xcprivacy`, `.entitlements`, `.xcconfig`) and confirm none is skipped. |
| `palette_gate.py` | Done for `.swift` (D-213). Add asset catalogue colour sets (`Contents.json` under `*.colorset`) and generated token files. |
| `strings_gate.py` | Hard-coded text in SwiftUI (`Text("...")`, `Label`, `.accessibilityLabel("...")`, `Button("...")`); the generated iOS catalogue matches the Android XML key for key, Arabic six plurals, glossary rules on the iOS files too. |
| `privacy_gate.py` | In I4a (D-316): no logging in the app's Swift (all of `iosApp/` but `iosApp/StarAppTests/`), a closed Swift import list, Kotlin/Native's `NSLog`, `os_log` and `platform.posix` streams, a closed list of the platform names the app's Kotlin may use, and Objective-C, C, C++, Metal, JavaScript and Swift outside `iosApp/` failing as code no gate reads; `.a` and frameworks are library files. I4b (D-318): the app's Swift does no file I/O, storage by key, look-up by name or networking of its own until I5's decision; a denylist for now (the liaison's G8). I4c's first commit (D-319), before any real screen code, switches the app's Swift to an allowlist: a closed list of the names it may use, pinned to what it uses, with `Text` taking only a literal, `verbatim:` or a String value; `canOpenURL`, `registerForRemoteNotifications` and a bundle's `load` stay out. Later: Swift package and Xcode dependencies against `config/approved-dependencies.txt`; `Info.plist` usage keys against an allow-list; the privacy manifest; `GoogleService-Info.plist` is already a refused secret file. |
| `no_ai_gate.py` | Reads `Package.swift`, `Package.resolved`, `Podfile` and Swift imports already; `project.pbxproj`, `Cartfile` and `Cartfile.resolved` are dependency files too (I4a, D-316). |
| `manifest_gate.py` | An iOS twin: `Info.plist` with ATS defaults and no exceptions, no custom URL scheme (`CFBundleURLTypes`) carrying data, entitlements limited to Associated Domains (and push once approved), no `UIFileSharingEnabled` or document browser, the cover view called by the app's scene. I4b (D-318): the Xcode project, its scheme and test plan pinned by closed lists, target membership by folder, every build setting pinned, and `iosApp/`'s closed list of files. |
| `child_safety_gate.py` | Reads Kotlin only (its header); reads Kotlin/Native's log calls and their imports, in all of the app's Kotlin (I4a, D-316). Rule 5 in the app's Swift (I4c, D-319): `fatalError`, `precondition`, `assert`, their kin and `NSException`/`NSError` messages, names and domains take fixed text only; `try!` fails. Swift forms of its rules 1 to 6: logging, notification content (`UNMutableNotificationContent` title and body), file names (`URL(fileURLWithPath:)`, `appendingPathComponent`), URL builders (`URLComponents`, `URLQueryItem`), error messages, and `CustomStringConvertible` on types holding a name. |
| `demo_gate.py` | Titled names in iOS screenshot tests (its D-178 rule) once they exist. |
| `ci_gate.py` | Refuses a macOS runner today (`:98`, D-037). In I2 it allows exactly the one manual-only macOS job D-303 approves, with D-303's conditions checked, and still refuses any other. |
| `osv_gate.py` | Scans the device framework's `iosArm64CompileKlibraries` and `iosArm64ReleaseFrameworkExport` too, so `ktor-client-darwin` and the Native artifacts are scanned, and fails when a shipped configuration is not locked (I4a, D-316). Later: Swift package versions, if any library is approved. |

## 7. Build and test route

| Work | Linux (this container) | Needs macOS and Xcode |
|---|---|---|
| `commonTest` on the JVM (`androidUnitTest`) | Yes, as today (CI or a session with Google Maven; HANDOFF "Session GitHub access"). Not run for this PR. | |
| `commonTest` on Kotlin/Native | Possible only with an extra Linux native target in `shared` (a build-file change, Q4); it would catch Native-only behaviour (regex, numbers) without a Mac (**Unverified**). | `iosSimulatorArm64Test`. |
| Kotlin/Native iOS framework (`iosArm64`, `iosSimulatorArm64`) | Compiling or linking Apple targets on Linux is not supported (**Unverified**). | Yes. |
| SwiftUI app, previews | No. | Yes. |
| Simulator tests and screenshots (light, dark, EN, AR) | No. | Yes (Xcode UI tests or a snapshot approach; a snapshot library would be new, Q3). |
| Gates over Swift text | Yes: the gates are Python and read text. | |
| Signing, device builds, TestFlight | No. | Yes, with the Apple Developer account (Q11). Keys never in this public repository. |

Nothing in this table was run in I1. Every Mac row is **Unverified**. The Mac rows run on the manual-only
GitHub-hosted macOS job the owner approved (D-303), started by the liaison, from I2 on.

## 8. Steps (one PR per step, squash-merged by the liaison)

Each step from I3 on carries before and after screenshots, light and dark, EN and AR, once a simulator is available;
until then a step that changes a screen waits. Each states its tier and its checks as Executed, Not executed (why) or
Failed (HANDOFF "Report for each PR").

- **I1** (this PR, D-302): this note.
- **I2** The first build step (T3, a CI guardrail: an independent review, its fixes re-verified), only after D-302
  merges, under D-303: the `iosArm64` and `iosSimulatorArm64` targets and the `iosMain` code they need in
  `shared/build.gradle.kts`, an `iosMain` dependency on `libs.ktor.client.darwin` (D-004, already in the catalogue) and the lockfiles, the iOS app project in
  `iosApp/` with a minimal SwiftUI shell on the shared core, the manual-only macOS workflow, and the `ci_gate.py`
  change that allows exactly that one job. No new library, permission or network call.
  Split in two so nothing uncompiled reaches main: **I2a** (D-304) the workflow `.github/workflows/ios.yml` and the
  `ci_gate.py` rules for it, merged first because GitHub dispatches only a workflow on the default branch; **I2b** the
  iOS targets, `iosMain`, the Darwin dependency, the lockfiles and `iosApp/` with `iosApp/ci.sh`, merged only after
  the liaison's run of the job on its branch is green.
  `ios.yml` is held to its exact text, and every text file under `iosApp/`, Swift included, is read on its whole
  text, comments too (D-304): none may name a forbidden word (a secret, signing, an archive, a store upload, a
  download tool), and one that names xcodebuild names `CODE_SIGNING_ALLOWED=NO`; **Owner, 2026-12-31: approve local signing (ad-hoc,
  simulator test builds only)**: `iosApp/ci.sh`'s two xcodebuild calls alone name `CODE_SIGNING_ALLOWED=YES CODE_SIGN_IDENTITY=-` on
  the iPhone simulator, with no certificate, team, profile, entitlements file, account, secret, archive, export or upload
  (D-324; D-303's text stands). What a script does beyond that is
  for review; D-304 lists the limits.
- **I3** (in parts; I3a is D-306: `Tab` and `ShellNav`, `minAppVersion.ios`, and `ci.sh`'s review notices; I3b is D-307: `Load`, `keepsScreen` and the five state holders with no platform call; I3c is D-308: the platform seams for secure random bytes, SHA-256 and ISO instants; I3d is D-309: the school clock seam; I3e is D-310: the ten state holders with no platform call; I3f is D-311: `PayModel`, with iOS's own second reading of the checkout URL and one shared table of addresses, reviewed on its own (T3); I3g is D-312: `ShellModel`; I3h is D-313: the session contracts (T3); I3i is D-314: `AppViewModel`'s state machine as the shared `AppModel` (T3); I3j is D-315: a two-step step only on its own screen (T3); I3k is D-317: "codes kept" only on the recovery codes screen (T3)) Core moves without behaviour change (Android tests unchanged): screen state holders, `ShellNav`, the start
  and lock state machine, `SchoolClock`, `Now`, `RandomBytes`, the SHA-256 seam, `minAppVersion.ios`; `commonTest` green on iOS.
- **I4** Gates learn Swift (section 6), before the first screen: I4a is D-316 (Swift logging and imports, Kotlin/Native logging, unread code kinds, the device framework's lock); I4b is D-318 (the Xcode project, scheme, test plan and `iosApp/`'s files pinned by closed lists); I4c comes with the first screen.
- **I5** Platform layer, one PR per part (the liaison's order): I5a the cover view (D-321); I5b the CryptoKit verifier
  with Tink's vectors (D-322); I5c the Darwin transport, its session keeping nothing (D-323); after the owner's answers, I5d the Keychain store, I5e encrypted
  files (D-330: the offline copy only, AES-GCM under a Keychain key; sealing each copy under the app lock, D-142, is
  I5f's) and I5f the app lock with LocalAuthentication (Q6), in three parts: I5f1 the Secure Enclave key (D-332), I5f2
  the lock's logic (I5f2a, D-333: the away rule shared, the data-key layer, the lock key in the launch wipe; I5f2b after
  I8b's session store: the SessionLock proper, D-333's conditions, in two parts: I5f2b1 is D-400, Kotlin, conditions 1 to 5 and 7, held off by LockChoice.Held until I5f3; I5f2b2 is D-401, Swift, condition 8 and supported()), I5f3 the prompt, the one usage text and the switch. D-335 holds the seam's turnOn and openKey to their declaration until I5f2b pins their call sites (R3's L4 on #283, moved from I5f2b's list).
  Conditions on I5f2 (D-332): makeKey is called only under the graph's accountLock, off the main thread, at one call site a
  gate rule pins, with a test; no caller waits on the main thread for makeKey or unwrap (no semaphore, DispatchGroup.wait
  or the like), only a callback or async (R3's L2); the launch wipe after a reinstall deletes the lock key too, with a
  test; if DEVICE-ROUND 7.6 finds wrap returns nil while the phone is locked, I5f2 keeps the public key itself, with a
  record and a test (R3's M2). Before the first
  TestFlight build (I18): read SecKey.h's comments on both ECIES variants, until then **Unverified** (section 9, item 16).
- **I6** Nightly and launch-time update (`BGTaskScheduler` only if Q5 is yes). I6 is D-325: the store, the verifier through `SignatureVerifier` and the launch and foreground update, not wired yet (the step that first builds `IosAppGraph` from Swift wires them); no background run while Q5 is open. I6b is D-334: the process's one run (`IosConfig`, unpinned: no keys, so no request) asked by StarApp at the process start and at each return to the foreground, and the graph's update-required read and demo from the verified config alone.
- **I7** Design system: tokens, fonts, components, wording catalogue generated from the Android XML. I7a is D-340 (tokens, the type scale and the fonts); I7b is D-341 (the components); I7c is D-342 (the wording catalogue, generated from the Android XML).
- **I8** Onboarding: welcome, sign-in, two-step, set-up, refusals, update required, demo picker. In parts (I2's chain since G8): I8a is D-345 (the app model and its iOS graph for the demo path); I8s1 is D-337 (the neutral session code moved into the shared core; the lock's core is ported on iOS, not moved, and I5f2b's parity scenarios name the three behaviors that stayed in androidApp: the seal's pass-through of a seal failure, the store-unavailable refusal on a read, and a sealed lock read as no session); I8b1 is D-338 (I1, after I8s1) the one process-wide session store, its one text seam, lock-info and session-key as Android writes them, the ordered sign-out wipe, the start path, and the sign-in request held behind one graph switch, off until the owner's yes; I8b1a is D-339 (no request leaves an iOS build until the owner says yes: one compile-time switch, off, at the one transport choke point); I8b2 (I2) the welcome and sign-in screens, after I5d and I5e. I8b also adds the launch screenshots to the macOS job's en/ar pair check (D-331): since I8b2a (D-354) the launch opens on Welcome with its words, and the job fails when its English and Arabic screenshots are the same. I8b2 is two parts, split by what sends (the liaison, D-354): I8b2a (D-354) the pages that send nothing (Welcome without Sign in, a two-step challenge that ended, the six refusals and Update required, text only); I8b2b, after I1's sign-in switch (I8b1a), Sign in on Welcome while the switch is on, and the sign-in, two-step, set-up, recovery codes and new password screens; its first step (D-355) draws Sign in, inert, and "Powered by LDS" in the lockup; its wiring (D-356) sends Sign in and the two-step code to the model behind the hold, with Welcome's Sign in drawn only while the switch is on; set-up (its key hidden while the screen is captured, through StarCapture), recovery codes and the new password are D-357.
  Before the first modal screen holding a pupil's data, the cover (D-321) must reach presentations too: a sheet,
  full-screen cover, popover or alert sits above the root's overlay (#259 review Z3), so cover at the window level or
  in each presented view. Done in Z3 (D-327): a cover window per scene at `UIWindow.Level.alert + 1`, holding
  ShellCover alone, shown on the scene's will-deactivate and hidden on its did-activate; the root's overlay stays as
  the second layer. Z3b (D-328): ShellCover's spoken label comes from the catalogue's brand_wordmark in the app's
  language, ستاريوكيشن in Arabic, with ShellCover's pin changed with it; the cover's device checks are in
  docs/DEVICE-ROUND.md section 7.
- **I9** Shell: Today, More, Notifications, Settings, Language, Appearance; demo shell. In parts: I9a is D-343 (the empty state's picture) and D-344 (the one count helper with Western digits); I9b1 is D-346 (StarWords and the demo picker); I9b2a is D-347 (no value made into text in app Swift; StarCounts in a shown language); I9b2b (D-348) the shell frame with Today, whose amber button the core builds (`amberWords` and `actionLine`) but no screen draws yet; I9b3 (D-349) More and Notifications, and the amber button behind `actionLine` with the first module it opens; I9c Settings, Language and Appearance, in three parts (the liaison, D-351): I9c1 (D-351) More > Language, the chosen language kept in the Keychain's choices store, the language rules in the shared core (LanguagePick.kt); I9c2 the Appearance sheet in two parts (the liaison, D-352): I9c2a (D-352) the kit's chip, segmented choice and family tile, and I9c2b (D-353) the sheet, the kept choices and applying them, with Android's readable floor (D-160; hyphenation recorded as not available to SwiftUI Text); I9c3 Settings after I8 and I5f3, since the demo has no Settings screen (Android: `settings = null`) and no screen is built that nothing can reach; I9d the wide-window rail (D-164) with the iPad layout; planned (the liaison, D-331): a shell render in the app's own language, English against Arabic, so the pair is real language evidence for the shell; the screens on ShellModel follow I8's app model on iOS, and Settings, Language and Appearance follow I5d and I5e.
- **I10** to **I15**, one area each: Family and Calendar; Learning and Teaching; Messages; Forms and Fees (checkout in
  `SFSafariViewController`); Staff (approvals, expenses with photos, leave); Signing and Safeguarding.
  I10 in parts (session I3, the liaison's rulings of 2027-01-01), each after the one before: **I10-0** (D-370, T3)
  `SchoolClock.momentOf`, an instant's school day and clock time on both platforms; **I10-0b** (D-371, T3, before the
  first screen that shows a time) the zone text read in common code on both platforms, so a text that is not an IANA
  region name gives no date and no time on either, never the device's zone (Android changes on malformed input only);
  then I10a (D-372) announcements, in More for every role and opened from a notification's row (its first test: a screen that passes a school zone to `savedAtParts` shows no "saved at" line for the empty list a refused zone gives, R3's L3 on #293), I10b (D-373) timetable (the week from the school's locale by each platform's CLDR data, the bar from barModules()), I10c (D-374) calendar (a guardian's months by the school's zone, the screen still to come for every other role, the calendar in five roles' bars), I10d (D-375) events, I10e (D-376)
  the child page with Today's child card, and I10f (D-377) family notices and the notice form.
- **I16** Universal Links (needs the site file and Q11).
- **I17** Push, only after Q7.
- **I18** MASVS rows added to `docs/MASVS.md` and `docs/SECURITY.md`; device round items added to
  `docs/DEVICE-ROUND.md`; TestFlight build (owner, Q11). In parts: I18a is D-336 (the iOS record for what is built, each
  row citing its decision, held by a gate reading); I18b updates it with each later step and adds the TestFlight build.

## 9. Owner questions (none decided here)

1. **Xcode project or package manifest:** D-303 covers the iOS app project needed to compile and test; the layout
   (an Xcode project in `iosApp/` with local Swift packages per area, or another) is shown in I2 for the liaison's
   review. A later build file beyond what compiling and testing needs is asked first.
2. **iOS targets and the Darwin engine:** covered by D-303 for I2 (the two iOS targets, an `iosMain` dependency on
   `libs.ktor.client.darwin`, already in the catalogue from D-004, and the lockfiles). Still asked: any `gradle.properties` line Kotlin/Native needs that is not strictly for
   compiling and testing.
3. **Libraries:** none is planned. Ask before any of: `kotlinx-datetime`, a Swift-interop helper for Kotlin flows and
   sealed types, a snapshot-test library, the Firebase iOS SDK.
4. **A Linux native test target** in `shared` so `commonTest` runs under Kotlin/Native in CI without a Mac.
5. **Background refresh:** the `fetch` background mode and a `BGTaskScheduler` identifier in `Info.plist`, or launch
   and foreground updates only.
6. **Usage texts (iOS permissions):** Face ID (`NSFaceIDUsageDescription`), camera for receipts
   (`NSCameraUsageDescription`); notifications if Q7 is yes. Photo library through the system picker needs none
   (**Unverified**).
7. **Push route on iOS:** Firebase iOS SDK (FCM to APNs; PROMPT.md 24 lists "APNs through FCM" as a vendor, but the
   library itself is the owner's call) or APNs from the platform; the APNs key; the config topic. The Firebase iOS SDK
   normally expects `GoogleService-Info.plist`, which the privacy gate refuses as a secret file (`privacy_gate.py:59`);
   values would come at build time instead, as on Android (D-103).
8. **WebP receipts on iOS:** send as JPEG or PNG (iOS cannot write WebP), or refuse WebP on iOS.
9. **The macOS build route:** answered (D-303): one manual-only job on a GitHub-hosted macOS runner, started by the
   liaison, free while the repository is public and removed before it goes private. It also produces the simulator
   screenshots.
10. **Bundle identifier, display name and App Store listing** (Android uses `com.starucation.app` and
    `com.starucation.app.debug`).
11. **Apple Developer account** (deferred, paid): needed for device builds, Associated Domains, push, TestFlight and
    the store. Signing keys and profiles never enter this repository.
12. **Screenshots on iOS:** accept that iOS cannot refuse a screenshot (cover in the app switcher, hidden while the
    screen is recorded), unlike Android's `FLAG_SECURE`.
13. **Network calls:** no new call by the app; it calls the same platform routes. The system itself fetches
    `apple-app-site-association` from `starucation.com` for Universal Links (**Unverified**). Any refused host met during the Mac work
    is listed here, not added by a session.
14. **Fonts in the iOS app:** answered without a workflow change (D-340): the Xcode project copies the three OFL
    fonts and their licences from `androidApp/src/main/assets/`, the one copy `fonts.yml` writes, so neither `fonts.yml`
    nor `scripts/fonts/` changes.
15. **Further build files:** `PrivacyInfo.xcprivacy`, the entitlements file, and a Data Protection entitlement if
    file protection complete needs one (**Unverified**).
16. **The lock key's algorithm (D-332), before the first TestFlight build (I18):** read SecKey.h's comments in the SDK for
    `eciesEncryptionCofactorVariableIVX963SHA256AESGCM` and `eciesEncryptionCofactorX963SHA256AESGCM`; until then what the
    pinned one does is **Unverified**. No ci.sh change for this.
17. **Zone data (I18, before go-live; D-350):** the demo school's zone, America/Vancouver, reads UTC-7 in winter
    2026/27 on the iOS 18.5 simulator. The Android JDK's zone data and the platform server's must agree, or a school's
    times differ by an hour between the phone and the web.
