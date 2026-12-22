# Quality audit (22 Dec 2026)

This audit checks the app at main 88e35ed against a high technical standard. It is step B of the liaison's work plan of 21 Dec. Five read-only reviews ran in parallel: contract and security, accessibility, performance, offline and error states, and tests with the Arabic glossary. Each finding below was read in the code by its reviewer; none came from a running device. Line numbers refer to 88e35ed. The forms files change in #88 (D-120), which this audit does not cover; #88 had its own independent review.

Each finding is marked either **fix now** or **needs approval**:
- **fix now:** a change within the existing libraries, permissions, manifest, hosts and contract routes.
- **needs approval:** a new library, permission, manifest entry, host or route, a GitHub run, or a decision that belongs to the owner or the liaison.

Fixes come in reviewable PRs, one per group (see "Fix plan"). Tier T3 groups, which touch auth, money, children's messaging or signing, get an independent review.

## Summary
| Area | High | Medium | Low | Needs approval |
|---|---|---|---|---|
| Contract and security | 1 | 2 | 6 | 1 (SEC-9) |
| Offline and error states | 3 | 6 | 4 | 2 (STATE-7, STATE-8) |
| Performance | 2 | 6 | 4 | 1 (PERF-12) |
| Accessibility | 0 | 2 | 6 | 0 |
| Tests | 5 | 5 | 4 | 0 |
| Arabic glossary and strings | 0 | 0 | 0 | 0 |

## What already holds
These areas were checked and found sound:
- **Routes:** every route in `ContractV1` matches openapi.yaml for method and path, and the client refuses anything else. Path ids and idempotency keys are pattern-checked, and body fields match the contract.
- **Feature gating:** every read is gated on the feature's `read`, every write on its `write`.
- **Platform rules:** the platform marker rule holds (D-098, D-116). Step-up repeats a request exactly once. 404s, and anything belonging to another school, read as "not available". A 403 never signs out, except `student_web_only`.
- **Token storage:** Tink AES-256-GCM under a Keystore key, in `noBackupFilesDir`. Backup and device transfer are off.
- **Offline copy:** it holds only Today and the first notifications page, and no action is ever answered from it.
- **Logging and screen protection:** FLAG_SECURE is on every screen docs/SECURITY.md lists. There are no log calls, and requests, responses and sessions redact the token, body and query.
- **Network:** fixed hosts only; no redirects, cookies or HTTP cache.
- **Accessibility:** labels on icon-only buttons, merged cards, headings, roles and states, touch targets of 48 dp or more, traversal order, 200% text (WordSafeText, FlowRow, measured tiles), RTL layout and token colours. The D-100 pass holds.
- **Performance:** no `Dispatchers.Unconfined`, `runBlocking` or sleeps in production code, and no refetch on recomposition. Lists are keyed (except PERF-10). Image work for signing and uploads runs off the main thread with downsampling. Strong skipping is on, and the baseline profile is wired in.
- **Tests:** every `*Api.kt` has tests for parsing, errors and gating. The fees, forms, expenses, approvals, auth, update and offline flows are tested, and so are most screen models.
- **Arabic:** العائلة throughout, never الأسرة. There are no Download or Export strings. The product name is ستاريوكيشن. All 11 Arabic plurals have six forms, and no Arabic-Indic digits appear anywhere. EN, AR, FR and DE have the same 838 keys, and the EN, FR and DE plurals are complete.

## Findings

### Contract and security
| ID | Sev | Where | Finding | Fix | Class |
|---|---|---|---|---|---|
| SEC-1 | high | shared/.../update/AppConfig.kt:129 | The signed config's `kill` keys are platform feature keys, but the app reads them as its own area names (`Module.fromKey`). Killing `signing`, `inbox`, `fees.checkout`, `events.fees`, `family`, `notices`, `pupil`, `teacher.*` or `account.*` is silently ignored, so the emergency off switch cannot stop signing, payments or messages. | Map each key through `PlatformFeatures.MODULES`, and remove killed keys from the capability features so that `has`, `canWrite` and `canWriteFeature` obey them. | fix now (T3) |
| SEC-2 | medium | AppViewModel.kt:248, AppGraph.kt:262-273 | Sign-out makes its network calls first (up to about 80 s) and only then wipes the phone. It runs in `viewModelScope`, so if the process is killed in that window, the session survives and comes back at the next start. | Wipe local data and show Welcome first, keeping only the pending sign-out, then make the network calls on `graph.scope`. | fix now (T3) |
| SEC-3 | medium | MainActivity.kt:313, AppViewModel.kt:221,228 | docs/SECURITY.md says a 401 keeps drafts and the person's place. It does not: drafts live in the per-token `ShellModel`, `takeReturnPoint()` is never called, and `sessionEnded` clears `ConcernDraft`. | Hold drafts and the return point per account, in memory, outside `ShellModel`, and restore them when the same person signs in again. | fix now (T3) |
| SEC-4 | low | shared/.../fees/CheckoutFlow.kt:191,228 | After a 403 `step_up_required`, the checkout is repeated with a new `Idempotency-Key`. PLANNED-STEPS says to resend with the same key. | Keep the attempt's key across the step-up. | fix now (T3, money) |
| SEC-5 | low | AppViewModel.kt:274 | When a password change is refused natively, only `clearSession()` runs. The offline copy, checkouts, cache and the child hash stay on the phone. | Call `graph.dropRefusedSession()` and remove the child preference. | fix now |
| SEC-6 | low | AppGraph.kt:225 | Offline-copy writes do not re-check the account, unlike checkouts. An answer arriving late, after sign-out, can write a sealed copy back to disk. | Check the stored owner on every write. | fix now |
| SEC-7 | low | ShellModel.kt:186,224-231 | Failures from `markRead`, `markAllRead` and `children()` skip `handle()`, so a 401 or 426 there neither signs out nor shows the update screen. Same root as STATE-9. | Send these errors through `handle()`. | fix now |
| SEC-8 | low | shared/.../data/Family.kt:55, model/Models.kt:30,40, data/Fees.kt:10 | `ChildPage`, `Me`, `NotificationItem` and `FeeItem` use the default data-class `toString`, which prints names, notes and notification bodies. | Print ids and counts only, as the newer types do. | fix now |
| SEC-9 | low | shared/.../api/MobileApi.kt:315 | `X-App-Version` is sent bare, not as `android/x.y.z`, so the platform's 426 cannot fire. This is the known D-116 deferral. | Send `android/x.y.z` once the owner sets the version numbering. | needs approval (owner) |

### Offline, loading, empty and error states
| ID | Sev | Where | Finding | Fix | Class |
|---|---|---|---|---|---|
| STATE-1 | high | ShellModel.kt:172, Shell.kt:171 | On a cold start with no connection, `me()` fails and `start()` stops. The consequences: Home shows a skeleton forever; the guardian's saved offline copy is never shown (it is looked up as `today:-`); and the role, features and school name stay missing until a restart, so staff see guardian tiles. | Start from the `me` saved in the session, load Today and notifications anyway, and run start again on refresh. | fix now |
| STATE-2 | high | Onboarding.kt:207 | Every list screen turns a 404 into "Signing in from the app is not available here yet." | Use a general "not available here" line for screen loads, and keep the sign-in wording for sign-in only. | fix now |
| STATE-3 | high | Approvals.kt:114 and 30 other load sites | A failed load shows a notice with no way to retry. Only Home has pull to refresh, so the person must leave the screen and come back. | Add one shared problem block with Try again, used by every screen. | fix now |
| STATE-4 | medium | ShellModel.kt:248,279,290 | A failed sign, homework submit or decide replaces the whole list with the error. | Keep the list and show the action's error inline. | fix now |
| STATE-5 | medium | FamilyModel.kt:100 and 12 other models | While offline, screens keep showing their previous data with no sign that it is offline or old. `refreshedAtMillis` is never read. | Show the existing offline note with the time of the data (memory only). | fix now |
| STATE-6 | medium | shared/.../api/Problem.kt:13 | A 403 reads "Something went wrong. Try again.", although retrying can never help. | Show "This is not open for your account" for a 403 on read screens. | fix now |
| STATE-7 | medium | ShellModel.kt:313 and copies | Only Offline keeps what is on screen. A captive portal, a server error or a 429 blanks data already shown, for example Today behind a hotel Wi-Fi login page. | Keep in-memory data for passing failures and show a notice; the offline-copy fallback stays Offline only (D-059). | needs approval (behaviour) |
| STATE-8 | medium | Concern.kt:168 | When sending a safeguarding concern fails, a 401 or 426 never reaches the shell, so the person loops. A server error may already have delivered the concern, yet the screen invites a second send. | Route the error through the shell, and word an uncertain outcome like `inbox_new_unsure`. | needs approval (safeguarding wording) |
| STATE-9 | medium | ShellModel.kt:224-231 | Mark read and mark all read fail silently. | Show a notice (with SEC-7). | fix now |
| STATE-10 | low | Onboarding.kt:204 | Every 429 reads like a sign-in lockout, and Retry-After is ignored on most screens. | Word it for the screen and honour Retry-After. | fix now |
| STATE-11 | low | ShellModel.kt:213 | When loading more notifications fails, nothing is shown. | Add a problem line under the list. | fix now |
| STATE-12 | low | Notices.kt:47-51 | On Home, the guardian's notices section shows nothing while loading or after a failure. | Show the error line there too. | fix now |
| STATE-13 | low | ShellModel.kt:198-200 | One saved-at time is shared across children, so Home can show another child's "last updated". | Return the saved-at time with each result. | fix now |

### Performance
| ID | Sev | Where | Finding | Fix | Class |
|---|---|---|---|---|---|
| PERF-1 | high | AppGraph.kt:65-69, platform/SecureStore.kt:23-31 | `AppGraph` is built on the main thread in `Application.onCreate`. That builds five keystore-backed stores (keyset unwrap through Keystore) before the first frame. | Make the stores lazy, and do their first use off the main thread. | fix now |
| PERF-2 | high | AppViewModel.kt:96-103 | The ViewModel's `init` runs on the main thread and reads config files, decrypts the session, and reads and decrypts the offline and checkout stores. | Show a loading screen and resolve the session on IO. | fix now |
| PERF-3 | med-high | MainActivity.kt:266, AppGraph.kt:179-183 | The 93 KB demo dataset is parsed on the main thread at every screen change, even when the screen does not use it. | Parse it only for the demo screens, and cache it until a new config is committed. | fix now |
| PERF-4 | medium | Demo.kt:59, MainActivity.kt:218,382, AppViewModel.kt:292,306 | `demoDataset()` is parsed again on every recomposition and call. | Use the cache from PERF-3. | fix now |
| PERF-5 | medium | AppGraph.kt:116-119 | The kill switches read and parse the config twice on the main thread. | Keep the parsed config in memory, refreshed on commit. | fix now |
| PERF-6 | medium | shared/.../offline/OfflineSource.kt:72,77 | The offline copy is encrypted, written, read and decrypted on the main thread. | Move the store's work to IO. | fix now |
| PERF-7 | medium | PhotoPicker.kt:67,78 | A photo of up to 2048 px is decoded on the main thread at full size, only to show a 320 dp preview. | Decode off the main thread with `inSampleSize`. | fix now |
| PERF-8 | medium | Settings.kt:94,146 | The config version is read from about 100 KB of files inside a list item's composition. | Load it once on IO with `produceState`. | fix now |
| PERF-9 | low | StarApplication.kt:16-24, AppGraph.kt:291, MainActivity.kt:110,248 | Folder sweeps, the pending sign-out decrypt, WorkManager set-up and the config start check all run on the main thread at start. | Run them in one ordered IO job at start. | fix now |
| PERF-10 | low | Home.kt:318, Family.kt:142 | Two lists have no item keys. | Key them by id. | fix now |
| PERF-11 | low | Shell.kt:151,202,213 | The shell collects the whole state at its root and builds the bottom bar twice on each pass. | Read narrower values and remember the bar. | fix now |
| PERF-12 | low | baseline-prof.txt | The baseline profile was last made on 13 Dec, 41 app commits ago, and covers only the demo path. | Regenerate it through the `profile/<branch>` workflow. | needs approval (a GitHub run) |

### Accessibility
| ID | Sev | Where | Finding | Fix | Class |
|---|---|---|---|---|---|
| A11Y-1 | medium | Home.kt:276,339 | An amount at the start of a line ("AED 120.00 ...") turns the whole Arabic line left to right. | Use `leftToRight(formatMoney(...))`, as Fees does. | fix now |
| A11Y-2 | medium | Home.kt:148, Chat.kt:102 | When a page replaces another inside a tab (child page, chat conversation, pickers, compose), TalkBack is not told and loses focus. | Give each swapped page a `paneTitle`, or move focus to its heading. | fix now |
| A11Y-3 | low | Approvals.kt:146 | The open request card is clickable with no role, and its inner Review button repeats the action, so TalkBack stops twice. | Use `cardClick` and hide the inner button from TalkBack. | fix now |
| A11Y-4 | low | Chat.kt:273, Inbox.kt:176,182 | A message, subject or preview standing alone is wrapped in `isolate()`, so it takes the app's direction instead of its own. | Strip bidi controls from standalone text, and keep `isolate()` for text inside sentences. | fix now |
| A11Y-5 | low | Homework.kt:117, Home.kt:320 | A child's name, a room and a teacher are joined into a line without `isolate()`. | Isolate each one. | fix now |
| A11Y-6 | low | Expenses.kt:434, ExpenseClaimPage.kt:117,139, Approvals.kt:168 | Amounts are shown without `leftToRight()`. | Wrap them. | fix now |
| A11Y-7 | low | ExpenseReceipts.kt:177 | While sending, the remove button ignores taps but TalkBack still announces it as active. | Give `QuietButton` an `enabled` state. | fix now |
| A11Y-8 | low | Demo.kt:143 | The demo role chip opens a menu but has no role. | Add a role. | fix now |

### Tests
| ID | Sev | Where | Finding | Fix | Class |
|---|---|---|---|---|---|
| TEST-1 | high | shared/.../session/Session.kt:10, AppGraph.kt:262 | Nothing tests the session (expiry, storage key, redaction) or sign-out (the pupil skip, the pending sign-out, each wipe). `SIGN_OUT_STEPS` is unused. | Add SessionTest and a sign-out test with fakes. | fix now |
| TEST-2 | high | LeaveModel.kt:103 | No unit test: a 403 hiding the team tab, role gating, step-up settle and re-read. | Add LeaveModelTest. | fix now |
| TEST-3 | high | FeeReviewsModel.kt:66 | No unit test. | Add FeeReviewsModelTest. | fix now |
| TEST-4 | high | StaffNoticesModel.kt:67 | No unit test. | Add StaffNoticesModelTest. | fix now |
| TEST-5 | high | ExpensesModel.kt:172 | No unit test for the model's wiring; the flows themselves are tested. | Add ExpensesModelTest. | fix now |
| TEST-6 | medium | ChatModel.kt:151,208 | Handling of a 403 or 404 is untested. | Add the cases. | fix now |
| TEST-7 | low | NoticesApiTest.kt:71 | Read refusals are untested. | Add them. | fix now |
| TEST-8 | low | PushAndPrivacyTest.kt:12 | The push tests are thin. | Add an empty map, a missing `v` and an unknown kind. | fix now |
| TEST-9 | medium | ScreenScreenshots.kt | The class is at 599 of detekt's 600-line limit, so one more shot fails detekt. | Split the sign-in, refusal and account shots into a sibling class. | fix now |
| TEST-10 | medium | ScreenScreenshots.kt:296-301 | The six refusal screens have no dark or 200% shot. | Add them. | fix now |
| TEST-11 | medium | ScreenScreenshots.kt:269-272,302 | The sign-in errors, two-step and update-required screens have no dark or 200% shot. | Add them. | fix now |
| TEST-12 | medium | ScreenScreenshots.kt:397,403,642,666,671,713 | Signatures, principal approvals, pupil homework, teacher expenses, new claim and concern have no 200% shot. | Add them. | fix now |
| TEST-13 | low | ScreenScreenshots.kt:400,404 | Teacher and staff Today have no dark shot. | Add them. | fix now |
| TEST-14 | low | ScreenScreenshots.kt:308,617,837 | Settings, Today offline and approval review have no 200% shot. | Add them. | fix now |

## Status
- **B2 (security):** SEC-1, SEC-2, SEC-5, SEC-6, SEC-7, SEC-8, STATE-9 and TEST-1 fixed (D-121). SEC-8: `FeeItem` already redacted; the other three now do.
- **Liaison decisions (22 Dec, D-121):** STATE-7 and STATE-8 approved (built in B4, STATE-8 as T3); PERF-12 deferred until Dev returns or a local route exists; SEC-9 stays with the owner.

## Fix plan (one PR each, branched from main)
1. **B1** (this PR): this audit.
2. **B2, security (T3):** SEC-1, SEC-2, SEC-5, SEC-6, SEC-7 with STATE-9, and SEC-8, with TEST-1.
3. **B3, checkout key (T3, money):** SEC-4.
4. **B4, states:** STATE-1 to STATE-6 and STATE-9 to STATE-13.
5. **B5, accessibility:** A11Y-1 to A11Y-8.
6. **B6, performance:** PERF-1 to PERF-11.
7. **B7, tests:** TEST-2 to TEST-8, and the screenshot split and new shots (TEST-9 to TEST-14).
8. **B8, drafts kept on a 401 (T3):** SEC-3.

## Needs approval (sent to the liaison in one message)
- **STATE-7:** keep on-screen data after a passing failure such as a captive portal, a server error or a 429. This is a behaviour change; D-059 stays as it is for the offline copy.
- **STATE-8:** new wording for a safeguarding concern whose send outcome is uncertain, and routing its errors through the shell.
- **PERF-12:** a `profile/<branch>` workflow run to regenerate the baseline profile. It is a GitHub run, and runs are on hold under the 20 Dec decision.
- **SEC-9:** the `X-App-Version` form `android/x.y.z` and the first store build's numbering (D-116, the owner's).
- Carried from the handover:
  - The payment return (`/app/pay/done|cancelled`) needs a Manifest intent filter, plus the owner publishing assetlinks and apple-app-site-association.
  - Chat attachments and the 1.7b email wait on the platform.
  - 1.9 session renewal is parked.
  - iOS is deferred.
  - Real-mode checks against Dev wait until 2 Jan.
