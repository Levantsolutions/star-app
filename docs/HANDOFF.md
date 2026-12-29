# Handoff (current state, 2026-12-25)


## Handover to the owner, star-app (written 23 Dec 2026, refreshed 24 Dec, for the 27 Dec handover)

What the app does now, by area. Everything below is merged on main since 15 Dec (PRs #70 to #210; main d005595 on 24 Dec).

- **Owner device findings (dev.10):**
  - System Back (#70)
  - sign-in errors in plain words (#71)
  - demo in its school's language (#72, #79)
  - Today tile (#73)
  - lighter tiles (#74)
- **Real-mode features:**
  - notification routes (#77)
  - upload re-encoding (#78)
  - payment return across process death (#80)
  - stale config marked, pull to refresh (#81)
  - recovery-code hints (#82, #84)
  - contract gaps (#83)
  - two-step set-up text (#85)
  - new inbox message (#86)
  - permission slips with questions (#88)
- **Quality audit and its fixes:**
  - audit (#89)
  - security, checkout key, load problems, kept work, concern sends (#90 to #92, #94, #95)
  - accessibility (#96, #104)
  - performance and a start off the main thread (#97, #98, #105)
  - tests and the ViewModel seam (#99, #101 to #103)
  - a 401 keeps place and words (#100)
- **Security (OWASP MASVS v2 L2):**
  - self-assessment (#106, #134, #158)
  - secure window and Recents (#107, #129, #138)
  - storage (#108, #157)
  - inputs and clipboard (#109, #140)
  - manifest and backup checks (#110)
  - app lock bound to a Keystore key (#111)
  - TLS-only transport, tested (#139)
  - hostile-answer parsers (#117)
  - platform adapters closed without their feature (#149)
- **Sessions and wipes:**
  - saves never land after a wipe (#123)
  - lock wipes (#124, #125)
  - photos (#126)
  - replaced tokens (#127, #193), and each account action checked by the token it was sent with (#132)
  - lock choice per account (#128), and an "on" choice kept through a server rollback (#182)
  - keys by school and id (#172), and a sealed session learning its school at the unlock (#180)
  - last child (#177)
  - refusal wipes off the main thread, matched by token, surviving a process end (#179, #181, #192, #194)
  - unlock races (#187, #189, #190)
- **App lock across windows (23 and 24 Dec):**
  - waiting unlocks counted; another window's lock never makes an unlock wipe (#195)
  - a refusal while locked or during an unlock matched to the locked account, by all its keys and its own token (#196 to #198)
  - a lock in one window locks every window showing the sealed session (#199), also one still opening (#201)
  - two windows asking for the key at once: tested, no fix needed (#210)
  - every close of the key and every end of a session tells the other windows; a 401 clears only its token's session; a lock's wipe never takes a newer session (#205)
- **Private fields on Compose 1.11 (BOM 2026.06.01, the owner's approval):**
  - the private text menu and cut guard (#200)
  - the menu and every route that can copy or cut, tested end to end (#203, #204)
  - no full-screen keyboard view, shortcut keys refused, no drag source (#208)
- **Child safety:**
  - regression gate (#118), its readings (#156, #176, #184, #188) and data flow (#144)
  - demo-only names in screenshots (#151)
  - TalkBack carries no child's name or amount (#170, #171)
  - the end-to-end wipe audit (#191)
  - the child-safety gate reads code by its reader alone (#202), and every gate was audited for the same reading gaps, nine closed (#209); a file the gates cannot read as UTF-8 fails them (#207)
- **Accessibility and TalkBack:** names and 48 dp (#141), Arabic right to left and headings (#143), the sweeps and orders (#153 to #155, #160 to #162, #164 to #168), signing and inbox under the TalkBack checks (#173, #174).
- **Layout:** tablets (#130, #135), 200% text (#131), the navigation rail (#136), windows follow the display size (#163, #169).
- **Offline and forms:**
  - offline sweep (#146)
  - nothing typed reaches saved state (#148, #152)
  - demo data validated (#159)
- **Build and supply chain:**
  - API 36 (#115, #119)
  - dependency locking and OSV-Scanner (#120, #121)
  - CI manual only (#93)
  - permissions recorded (#116, #150)
- **Design and strings gates:** contrast (#145), strings and glossary (#147), the palette gate (#175, #178, #183, #185, #186).
- **Docs:** release readiness for the store step (#114), audits and handovers (#75, #76, #87, #122, #137).

Open or blocked, and why:

- **Merged 24 Dec: #211 (D-248, session B2):** other services that can read a private field's text (autofill, accessibility, writing tools, content capture, windows). The INCLUDE_NOT_IMPORTANT_VIEWS residual is closed in Robolectric; the new focus residual (`notifyViewEntered` with an id and bounds only) is pinned.
- **Merged 24 Dec: #213 (D-247, session D):** the child-safety and privacy gates' items left by D-240 and D-243 (scripts/gates only). **#214 (D-251):** every text field in the app is classified. **#215 (D-250):** the owner's device round in one checklist, docs/DEVICE-ROUND.md (docs only).
- **Merged 24 Dec: #216 (D-270):** #209's Part B, the gates' reach (scripts/gates, docs; FormatTest writes two bidi controls as escapes), after a cold review and ten re-verifier rounds. **Merged 24 Dec: #218 (D-249) and #219 (D-260), session C:** the app-lock follow-ups (main 7c7b1fc). **Merged 24 Dec: #220 (D-271, session D4):** the gates' items left by D-247 and D-270 (scripts/gates and docs only): the replay lows L1 to L3, the D-247 Known gaps, the gaps D-270 recorded and #216's merged-manifest traceback, after a cold review and three re-verifier rounds; what was left went to D-272. **Merged 24 Dec: #222 (D-263):** a start ends with a key check, so a key its reseal opened closes when no window holds it, with the guarded clear of the offline copy (main 71c9dc4). **Merged 25 Dec: #224 (D-272, sessions D5 and D6):** the gates' items left by D-271 and the liaison's replay of #220's last fix (scripts/gates and docs only), after a cold review and eight re-verifier rounds; what was left went to D-273 (main aaf6ae5). **Merged 25 Dec: #225 (D-273, sessions D7 and D8):** the gates' items left by D-272 (scripts/gates and docs only): Groovy strings read by the file's language and slashy strings a finding, `apply` by a computed name, the SecureWindow null-cast and cast-check cases, URL keys by their spelling, the unclosed `${` cost, and URL text read over lines until the call holding it closes (main 2332890). **Merged 25 Dec: #226 (D-274, session D9):** rule (g)'s follow-ups (scripts/gates and docs only): URL text after a call's close starts its own chain, a value joined on after that call is still URL text, `check_source` linear on a long line of findings, the timing tests the best of several tries (main 44a7aff). **Merged 25 Dec: #227 (D-275, session D9):** rule (g)'s lows (scripts/gates and docs only): a later URL piece keeps main's line, a `format(` call cut over lines read whole, a `query =` value holding a person's word judged (main 4133aba). **Merged 25 Dec: #228 (D-276, session D9):** `query =` read once a line (linear), format calls cut in more places read, a cut format call too long or unclosed with a slot a finding (main 7779bdf). **Merged 25 Dec: #229 (D-277, session D10):** the gates' items left by D-276: a `%` written `\u0025` or `${"%"}` is a format slot, a too-long or unclosed cut format call read for URL text to its close, `query = c` then `.name` judged, four quadratic shapes linear, `format<T>(` read and `fun format(` not (main 11ecb05). **Merged 25 Dec: #230 (D-278, session D11):** the gates' items left by D-277: a named `format =` first in `String.format(` judged, the timing shapes D-277 slowed back to their earlier times or better, keys joined over literals with an escaped separator linear, `format<T>(` leading a line read and a nested call's finding kept at its line, a template separator in a cut format call a slot, a `query =` in string text no argument (its templates still judged) (main de02e55). **Merged 26 Dec: #231 (D-279, session D12):** the gates' items left by D-278: a URL value whose next lines go on with `?:`, `?.` or `.let` judged (a person's word in what they bring), a string open over a line break read joined to its close, `?.format(`, a nested type argument and a one-line template slot read, `APPENDED` and nested calls on one line linear (main 361f114). **Merged 26 Dec: #232:** the HANDOFF after #231 (main 1fb3f8c). **Merged 26 Dec: #233 (D-280, session D13):** the gates' fail-open items left by D-279: a lambda body or index key on the line after its opener read, a `query =` argument read over the lines it goes on over, an alternative judged as on one line, `appended_match` in the pattern's order, later-line raw templates pinned (main 73e7e09). **Merged 26 Dec: #234 (D-281, sessions D14, D15 and D16):** the gates' items left by D-280 (scripts/gates and docs only): a lambda body read on the next line judged as on one line, a `query =` call opened on its line, `,` and a leading `(` in the join, typed and destructured openers, messages naming the value, after a cold review and the liaison's re-verifier (main 23fa1e6). **Merged 27 Dec: #235 (D-282, session D17):** the gates' items left by D-281 (scripts/gates and docs only): `c.teacher`, `c.author` and `c.sender` judged by their word in a `query =` value and an alternative after URL text; a `copy(`'s `query =` decided a field, not reported, as on main; the cut statement families taken back to main's reading after two review fixes (the convergence rule); the timing bounds and lows recorded. Four review rounds, the last (5e4a24c and the whole diff) with no high or medium; what is left is in the D-282 row's "Left for D-288" (squash 339ffbd0, main 339ffbd). **Merged 27 Dec: #236 (D-288, session D18):** the gates' items left by D-282 (scripts/gates and docs only): a run of lines read where a `${` is still open at a line's end, with a per-file budget that reports past it; `feedback`, `requestedBy`, `decidedBy`, `child` and `from` judged as person words at the query and alternative readers; a format slot cut over lines read, and a one-line `String.format(locale, ...)` no longer reports `locale`. Two review rounds; round 2 (9fb6c67 and the whole diff) found no high or medium. What is left is in the D-288 row's "Left for D-294" (squash 33a68b03, main 33a68b0). **Merged 27 Dec: #237 (D-294, session D19):** the gates' items left by D-288 (scripts/gates and docs only): a template run with no URL mark in its string text and no `query` is not read (one on a line the reader faults on is read as on main); a locale is dropped only from its own `String.format(` call; D-288's four surviving mutants killed and two test comments corrected. L3 and L4 were taken back to main's code. Four review rounds; round 4 (90326b2, the last fix commit, and the whole diff) found no high or medium. What is left is in the D-294 row's "Left for D-300" (squash 0e8f6ed8, main 0e8f6ed).
- **Merged 28 Dec: #238 (D-300, session D20; squash 3d3c4545):** the gate chain closed (scripts/gates and docs only): URL builders read (Uri's and OkHttp's `appendQueryParameter(`, `appendPath(`, `appendEncodedPath(`, `encodedQuery(`, `encodedPath(`, `encodedFragment(`, `fragment(`, `query(`, `path(`, `fromParts(`, `withAppendedPath(`, `add`/`set`(`Encoded`)`QueryParameter(`, `add`(`Encoded`)`PathSegment(s)(`, `setPathSegment(`; Ktor's `parameter(`, `appendPathSegments(`, `appendEncodedPathSegments(` and `parameters.append(` (also `parameters?.` and `encodedParameters.`); exactly these, and `buildString {` then `append("https://x/p?n=")` then `append(c.name)`). L3, L4 and chained `.format(` were tried and taken back to main's code under the convergence rule (round 7); they and everything else are recorded in the D-300 row as "Known limits (accepted, D-300)". **Next: D-301**, a short row after #238 merges: read the liaison's M1 (OkHttp's `setEncodedPathSegment(`, `username(`, `password(` and their encoded forms; Uri's `opaquePart(`, `encodedOpaquePart(`, `authority(`) and M2 (Ktor's `append(` on parameters through `with(parameters) {`, `parameters.apply {` or `!!.`), known limits (13) and (14) in the D-300 row; same process (T3 review, GEN against main, the liaison's re-verifier). **From D-300 on, a new gate row starts only for a fail-open finding on compiling Kotlin, or when the app's code grows a form the gate cannot read;** any other gate finding is a known limit, not a new row.
- **Merged 28 Dec: #239 (D-301, session D21; squash 955bed02):** D-300's known limits (13), (14) and the Ktor part of (15) read (scripts/gates and docs only): OkHttp's and Uri's other setters and Ktor's `URLBuilder(`; Ktor's `append(`, `appendAll(` and `set(` after `parameters.` (`!!`, comments) or in a file with a scope block on parameters; Ktor's `parameters[..] =`, `encodedPath =`, `fragment =` and the other assignments, fail closed; in a pass of its own after main's readers, only adding findings. Four review rounds, then the liaison's re-verifier (a timing high and medium, fixed in 6c3cf9d), round 5 at 6c3cf9d: no high or medium; then the liaison's re-verifier (a timing medium, fixed in b44d1dd), then round 6 at b44d1dd (the last fix commit) and the whole diff: no high or medium. What is left is in the D-301 row's "Known limits (accepted, D-301)". From D-300 on, a new gate row starts only for a fail-open finding on compiling Kotlin, or when the app's code grows a form the gate cannot read. Recorded low (no new row; the gate chain is closed): `D279Test.test_appended_and_nested_calls_linear`, its nested `File(` input at 230 KB, fails its 1.5 s bound on this host's python3.12 on main's own code, 3 of 3 runs (1.54 to 2.02 s; the head 1 of 3). It is linear (main 1.17 s at 230 KB, 2.31 s at 460 KB), most of the time in `_calls_by_reader` and `cut_call_problems`: host speed, not a regression. A later fix makes the gate faster, never a lower bound or a smaller input. D-301's `test_timing_round_6` passed at 0.63 to 0.72 s on a quiet host and failed once in a slow spell (1.17 s).
- **Started 24 Dec; sessions B2 and C report merges and session A records them here:**
  - session C, D-249 (one PR): the app-lock follow-ups (M1, CLAIM-1, MEM-1 and the click, system cancel, click test in the follow-ups line below), four lows from #205's last re-verifier, and four lows from the #210 replay (TwoPromptsTest's exact MainActivity path, reflection and respelled forms, shared's androidInstrumentedTest skip, KDoc reflow);
  - D-250: the device round only (the focus residual on a real device; its Robolectric part closed by #211), with, from #211's independent re-verifier: the last-wins order of the autofill value on Android 8 to 15 (only the Android 16 jar was checked); OEM frameworks; a real manual Autofill request with a debug autofill service.
- Still the owner's: AGP 9, Gradle 9.6, Kotlin, compileSdk 37 and later BOMs (2026.08.00 and later need AGP 9.1).
- **High fixed by #205 (D-230), merged 24 Dec:** a wipe or an end of a session in one window told no other window, so a window still showing the account kept it, and for guardians and pupils (lock off by default) it came back with no lock; a late 401 for an older token could delete a newer session. #205: every whole-store wipe (sign-out, a refusal, "Sign in again instead", the key gone, an expired sealed start, an unlock that opened nothing) tells a store-wide end, and every window whose shown token it ended leaves (its own liveness check); a 401, an expiry, a sign-out, a refusal and a save of another token's session also tell their token (and, for a sign-out or refusal, the account); a window on its lock goes there at its unlock with no sign-out wipe; "Sign in again instead" never wipes a newer session saved since; a 401 clears only its token's session; a read is shown, and claims owners, only while its token is live.
  - Left by #205: a told window loses work typed and not yet handed over, while the window that got the 401 keeps its own failed send (D-131; accepted, D-173; on the owner's handover list); a told window also clears a concern being written by the same person in a window that continues (one concern per process; accepted, fail-safe); an unlock that goes where a told end went closes the key its prompt opened, which also locks another window showing a sealed session (fail-safe over-lock); a session saved before #205 has no token key until its first read, which writes the key and keeps it in memory: until then a window on its lock knows no key of it, and its "Sign in again instead" leaves a keyed (newer) store as it is (fail-safe); a start can still land on its lock when a whole-store wipe runs after its last look and before its screen is set (a window still starting hears no ends): its unlock then reads nothing and signs in again (fail-safe); the main thread takes the account lock briefly when a session opens (its offline copy's and checkouts' claim; accepted, CC-8).
- **Recorded lows, each failing safe or unreachable today** (D-219 low 2, D-223's two lows: fixed by D-224, D-227 and D-225):
  - accepted fail-safe: after 17+ refusals in one run, the next start may wipe an account never refused (D-221). Not fixed on purpose: clearing the "every account" entry early cannot be made fail-safe, as nothing knows that no displaced refused account still waits.
  - accepted fail-safe: a refusal's mark now holds an account's id-only key, so another school's account with the same id, saved without its school, is wiped whole at the next start (D-226).
  - accepted fail-safe: with two windows open, one left in the background for 5 minutes locks the other one in use too, as the key is every window's (D-227).
  - the screen-only lock (no key on the phone, or a session not sealed) covers its own window only (D-227).
  - two windows can ask for the key at once; one prompt cancels the other, which stays on its lock with its button (D-227). No fix needed (D-231). Pinned on the raw source: the two prompts line for line (the success needs the key's cipher and an open key; no guard before authenticate), the inside of the lock box and its ask (no guard there), and, in the main sources of androidApp and shared's Android sets (tests aside), no prompt error or failure handler and no `BiometricPrompt`, `android.hardware.biometrics`, `FingerprintManager` or `createConfirmDeviceCredentialIntent` outside AppLockPrompt.kt, which only MainActivity names. The pins hold code in the file's usual spelling: a respelled declaration or marker beside a commented copy of the old text is not caught. Not pinned: what encloses the box, unlockCipher's and LockLayer.open's bodies, onStart's ask, Root()'s two start asks, the Settings prompt, and PrimaryButton itself taking every click (each guard there fails safe). That a system cancel runs none of the app's handlers (only the inherited no-op error callback; the library's side is in the device round below) was checked by reading. A change to a pinned region is checked with `--rerun-tasks`. Nothing of the session is in the cancelled window but its role and one-way keys (the process holds the other window's open key and session). On the screen-only lock (no key on the phone, or a session not sealed) the prompt is confirm(), success-only too, and the window keeps its session in memory behind its own lock, as before (D-142, D-227).
  - Follow-ups for one app-lock PR after #205 (from the D-231 review): (M1) the data key stays open when the unlocked window closes other than by a configuration change while a locked window lives, so a new window within the grace shows the session with no prompt; fix by counting the windows that show the session and closing the key when none does. (CLAIM-1) LOCKED_KEY is one preference for the whole app, so one window's screen-only unlock lifts another window's kept lock, and that window opens if it is recreated first (a locale change: locale is not in configChanges). (MEM-1) LockLayer.open replaces the data key array without zeroing one already held. Also a click, system cancel, click behavioural test of the lock button (D-231).
  - one window's stale unlock (locked again before its read) can close a key another window's prompt just opened; that window's read is dropped, or the window locks if it already shows the session (D-230), and its button asks again (D-217; fails safe).
  - two windows on the lock, one unlocks and its reseal turns the lock off (a lock choice reset), or the person turns the app lock off in Settings there: the other window's next ask then finds the key gone and signs in again, wiping what sign-in again wipes; with #205, keyGone also ends the session in the other windows, so the unlocked window goes to sign-in too (fails safe; as on main for two windows locked apart, now more likely as one lock locks both; D-227).

Device round, app lock (D-231 review): PROMPT-1 (Unverified: on Android 8 to 10 the screen-only lock's PIN screen may be a separate activity, so backing out restarts the window and onStart asks again at once); a biometric lockout on Android 8 to 10 makes each tap's prompt error at once (fails safe); androidx.biometric 1.1.0 must dismiss and clear its prompt state on a system cancel so a second authenticate() shows a prompt, and authenticate() returns silently when the FragmentManager's state is saved (Unverified here: its sources could not be fetched).

Steps for every Compose upgrade (with D-228's private-field checks; from session B's D-244, #208):
- PrivateFieldsTest pins IME_FLAG_NO_FULLSCREEN and IME_FLAG_NO_EXTRACT_UI on private fields: both must still pass.
- No text field may start a drag of its selected text. No test pins this: recheck it in the new foundation sources (search them for `startDragAndDrop` and `dragAndDropSource`), as D-244 did for 1.11.4.
- No private field may use `TextFieldState` (the drop target); PrivateCutTest's source test pins this.

Owner items (only the owner can do these):

- Answer the rest of the upgrade question: AGP 9, Gradle 9.6, Kotlin, compileSdk 37 and later BOMs. Compose 2026.06.01 is done (#200, D-228), which unblocked #173 and #174.
- Run the device test round in HANDOFF's known issues (app lock on Android 9/10 and 14, TalkBack, Android 16 rendering), on a Dev build when you ask for one.
  - D-228 (Compose 1.11), Unverified until the device round:
    - a private field's text menu shows only Paste and Select all (no Cut, Copy, Translate or other apps, no suggested actions);
    - Ctrl+X and the Cut key on a hardware keyboard do nothing in a private field;
    - Ctrl+Z after a refused cut does not bring back a deleted text;
    - a refused cut while the keyboard is composing a word (Gboard, and one Arabic layout) keeps the text.
    - with TalkBack, a refused cut keeps TalkBack's place, and the keyboard opening on the field made again is acceptable.
  - D-242 and D-244 (private fields), Unverified until the device round: Gboard's clipboard bar offers nothing from a private field; the long-press menu's magnifier shows no private text in a screenshot or recording; no full-screen (extract) keyboard on a private field in landscape; no drag of a private field's selected text in split screen; Gboard's edit panel cannot cut or copy from a private field; the keyboard does not cover the bottom fields.
- Add the Firebase secrets `STARUCATION_FCM_*` and `STARUCATION_DEV_FCM_*`. Provide the app-config signing keys and a Dev address the app can reach.
- On the Control Plane, set the native sign-in and pupil switches.
- Publish assetlinks and apple-app-site-association on the app's own website.
- Get the native language review of Arabic, French and German.
- Get counsel on a typed name as consent for permission slips (D-081).
- Decide GAP-4 (pinning), GAP-10 (X-App-Version and version numbering), GAP-12, GAP-13 and GAP-14.
- Approve the release merged-manifest CI step and the D-145 manifest removals (after the first release).
- Approve the tablet welcome copy.
- Make the repo private before any release key exists. Then create the release key, and do store publishing and every Play Console form.
- Delete the stray refs `record/inbox-new-message`, `claude/tile-diag-old` and `claude/test-names-proof`.

Cautions:

- The repo is public: no secrets, keys, hosts or the platform's earlier name in any file.
- CI is manual only (#93); never start it for a PR by habit.
- Merge only the head that was tested, squash-pinned.
- Child safety comes first: demo data only, and nothing personal in logs, notifications, file names or URLs.

## Where things stand
- **main:** d005595 (#205 merged, 24 Dec; the handover section above is current). Older: 1a97418 (#136). Earlier: 6153e3f (#86, step 10b, D-119). Test build: **0.1.0-dev.10** (Dev APK run 49303929653, from main fda6130, started by the liaison on the owner's request, D-102); the earlier one was dev.8 from b0196c9. No Dev APK until the liaison says the owner asked for one.
- **Owner device test of dev.10:** findings 2 to 6 fixed and merged. System Back (finding 4, #70, D-105); sign-in errors in plain words (finding 6, #71, D-106); demo opens in its school's language (finding 2, #72, D-107, with D-109 on the demo data source); Today tile jump (finding 3, #73, D-108); lighter tiles with hues spread apart (finding 5, #74, D-110: nine tile solids added as an app extension of Brand Book v2.1, reversible by the owner). The before/after tile images in #74 link to the proof branch `claude/tile-diag-old` (not for merge): keep it until the liaison says the owner has seen them.
- **iOS (M8):** design note and plan in docs/IOS.md (D-302). I2a merged (#242, D-304: the manual-only macOS job `ios.yml` and its gate rules). I2b (D-305): the iOS targets, `iosMain`, the Darwin engine, the shared lockfile and `iosApp/` (a minimal SwiftUI shell, one test, `ci.sh`); it merges only after the liaison's run of `ios.yml` on its branch is green. Later steps and the owner questions: docs/IOS.md sections 8 and 9.
- **Open work:** none startable; the remaining gaps wait for the owner (D-081 slip answers, D-116 version numbering). A stray ref `record/inbox-new-message` (pushed by mistake during #86, unused; deleting it was refused) is listed by the liaison for the owner to delete. Waiting on the owner: the Firebase values and the Dev sign-in switch. Push works only once the owner adds the `STARUCATION_FCM_*` / `STARUCATION_DEV_FCM_*` secrets (docs/RUNBOOK.md, Build settings) and the platform sends to `config-<environment>`. iOS push is deferred (D-102). The next Dev APK also runs setup-python and the new pins in dev-apk.yml for the first time. Merged: 9c with the push values (#68, D-104), 1.1b (#67, D-103), 10a (#66, D-101), 9e (#65, D-100), the demo grades' class fix (#64), 9d (#63, D-099), 9b (#62), 9a (#61, D-098), 8c-2 (#60, D-097), 8c-1 (#59, D-096), 8b (#57, D-095) and its follow-up (#58), 8a (#56, D-094), 7c (#55, D-093), 7b (#54), 7a (#53), 6b (#52), 6a (#51), 5 (#50), 4b (#49), 4a (#48), 3d-4b (#47). Still open: the owner's language review of the calendar, event, form, notices, inbox (with the 10a attachment strings), fee and signing strings (including Arabic "تجاهل" for Discard). Decided: a 422 or 409 on a notice shows the app's own text, never the server's (D-098).
- **Windows** (owner, 2026-12-10): every dialog, sheet, picker and menu opens through `ui/components/Windows.kt` (`StarAlertDialog`, `StarBottomSheet`, `StarDatePickerDialog`, `StarDropdownMenu`). A window takes the phone's density again; these pass the app's density, display size included, into it. `WindowsFollowDisplaySizeTest` fails if a screen opens a window any other way, and checks each wrapper grows like the screen behind it. For a new dialog, use the kit, or add a wrapper to Windows.kt.
- **200% text in all four languages:** if a word is still too wide at the smallest label size (60%), `WordSafeText` hyphenates it between syllables ("Hausauf-gaben") on up to two lines (`Hyphenation.kt`). It never goes smaller. With `minScale = 1f` it never shrinks at all, only wraps and hyphenates: the Needs-you lines and `PrimaryButton` use this ("Unter-schreiben"). `SegmentedChoice` puts one segment per row when a label would not fit even at 60% (Appearance's four sizes at Extra large with 200% text, attendance marks at Extra large with 200% text); otherwise segments stay side by side as before. NoClippedLabelsTest checks every role's home, the bottom bar and Appearance at 200% in EN, AR, FR and DE.

## Session handover (22 Dec, late night): items 4 to 6 and the follow-ups merged
main is 1a97418 (#136). Merged this session, all squash-merged by the liaison: #129 (D-158, the signed-in shell is
secure at runtime; the full-suite stall found and fixed), #130 (D-159, tablets centred at 640 dp), #131 (D-160, labels
never below standard size at large text), #132 (D-161, an account action reports the token it was sent with), #133
(D-162, `StarTestRunner` settles Compose state after every Robolectric test; use `@RunWith(StarTestRunner::class)`,
`RunnerSourceTest` enforces it), #134 (MASVS GAP-6 marked fixed), #135 (D-163, tablet at 200% and a phone on its side),
#136 (D-164, a navigation rail when the window is wider than tall; one `NavEntry` list feeds the bar and the rail).
Owner items added by the liaison: the tablet welcome copy ("on your phone"), GAP-14 debugger and signing checks, the
release merged-manifest CI step, TalkBack on the rail (device round).
Next items (no owner approval needed), sent to the liaison:
1. **SecureFlag across a recreated window (security, tests).** MASVS PLATFORM-3 leaves unverified whether the holder
   count stays right when the activity is made again (a language change on a secure screen). Test it on the real
   MainActivity (`ShellTestApp`); fix if the flag is lost or left behind.
2. **Transport (security, tests).** MASVS NETWORK-1: no test drives `KtorTransport` itself (TLS only, redirects off).
3. **Masked fields (privacy, tests).** MASVS: unverified that Compose blocks Copy and Cut on a masked password field.
Later the same night: #138 (D-165), #139 (D-166) and #140 (D-167) did the three items above. Next, in the liaison's
order (one PR each, a decision number and mutation checks where they apply; skip one that exists and say so):
1. **Accessibility sweep:** done in D-168 (`A11ySweepTest`: names and 48 dp); still to do here: heading roles on
   screen titles, no unlabelled icon-only button, focus order.
2. **Child-safety data flow:** no log call or exception message carries fields of `Me`, `ChildPage`,
   `NotificationItem` (or other personal models).
3. **Colour contrast AA:** a JVM test that every text and background token pair, each theme, light and dark, meets
   4.5:1 (body) and 3:1 (large text, icons); fix tokens with screenshots if one fails. Check `ContrastTest` first.
4. **Error and offline sweep:** each main screen shows a clear message and a retry, and no stale personal data after
   sign-out.
5. **Process death on forms in progress** (absence notice, claim, message draft): survive or not, decided for
   privacy (never a password), recorded as a decision.
6. **String completeness:** every key in EN, AR, FR and DE, no untranslated placeholder, six Arabic plural forms.
7. **Shared-module test gaps.**
Owner items: pinning (GAP-4), GAP-14, the release merged-manifest CI step, AGP 9, the tablet welcome copy,
X-App-Version (GAP-10), GAP-12 and 13, TalkBack and Android 16 rendering on a device.
State (session of 22 to 23 Dec, handover): merged #140 to #150 (D-167 to D-177): TalkBack order and headings (D-169,
Arabic read right to left), child-safety data flow with gate rules 5 and 6 (D-170, T3, five review rounds), contrast and
Material roles (D-171), offline sweep (D-172), forms in progress (D-173, D-175 offline-start fallback kept), strings gate
(D-174), platform adapters' gates (D-176), the release merge read on nonMinifiedRelease (D-177). Also merged: #151 (D-178, screenshot names;
the proof branch `claude/test-names-proof` is left for the owner to delete), #152 (D-179, notice forms in the typing sweep).
Open: #153 (D-180, a11y sweep pages every list; empty names no longer count; this HANDOFF). PRs append to DECISIONS, so a
later merge has a DECISIONS-only conflict: keep numeric order.
Next startable items (no approval needed), suggested: (1) TalkBack: the item Compose lays out past a list's end is sorted
first (D-169 known issue) - look for an app-side fix; (2) a test that each dialog and sheet title is a heading and the
focus starts on it; (3) the gate nit from the liaison: replace the 64-character window before `{` in
`inside_wire_let` with a bounded whitespace scan; (4) shared fuzz for the newer parsers if any were added after D-146.
Work order of 23 Dec: (1) D-181 (#154), (2) D-182 (#155), (3) D-183 (#156) merged; (4) closed: no parser was added after
D-146 (the shared changes since were `AccountFlow` and the models' `toString`), so the fuzz moved to the app's own stored
data (D-184): held checkouts now read through the depth guard, pending sign-outs capped at the newest 10.
Then (23 Dec, next-items list, no approval needed): D-185 MASVS.md brought up to date (#158), D-186 demo data refused
or left out where the timetable or claims could not read it (#159), D-187 TalkBack order at 200% text and beside the rail,
the register's save bar made a Surface (#160), D-188 the accessibility sweep at 200% and beside the rail (#161), D-189 TalkBack order while paging back up, the top bar a
surface and the refresh indicator silent unless refreshing (#162).
Work order (23 Dec, later): (1) D-190, `WindowsFollowDisplaySizeTest` at 200% text and beside the rail, EN and AR (tests
only; windows now also must keep the screen's text size); (2) D-191, the chat's composer and neutral line are the only
plain coloured bars by a list; `ChatTalkBackOrderTest` pages a conversation down and back up in the same six setups (no
fault; tests only). Device round addition (D-191): with TalkBack, swipe through a long chat conversation and check it
never stops on an empty spot between messages (Compose 1.8.1 can link a list item put aside for reuse).
Next-items list (sent with #164): (1) D-192, TalkBack order on nine real-mode screens the demo never draws, six setups
(no fault; tests only); (2) the A11ySweep checks on the same screens; (3) an app-side way to keep reused list items off
TalkBack's path (D-191); (4) WindowTitleFocusTest onto the shared reader; (5) windows over the real Shell with the rail
drawn. Signing's screens can join D-192's test later. Done: (2) D-193, the sweep on the same nine screens (no fault). Follow-up (no approval needed): add signing's list, page and fill to `RealScreens.kt`, so both D-192 and D-193 check them. Done: (3) D-194, reused list items are off TalkBack's tree; no app fix without the upgrade (guard added). Done: (4) D-195, WindowTitleFocusTest on the shared reader. Done: (5) D-196, windows over the real Shell with the rail drawn. The 23 Dec next-items list is complete.
Next list (sent with #169): (1) D-197, no child's name or amount in live regions or pane titles (no fault); (2) the D-192
money-and-names check over the demo screens; (3) signing in RealScreens; (4) inbox in RealScreens; (5) palette gate skips comments.
**Update (23 Dec, later):** work order item 1 (tier T3, on-phone keys by school and id) is done as D-199 on branch
`claude/school-scoped-keys` (draft PR); next are signing in `RealScreens.kt`, inbox in `RealScreens.kt`, and the
palette gate skipping comments, as listed below. The display size kept before an answer carried `schoolId` is reset
once (D-199); the owner may want to know.
**Update (23 Dec, morning):** #172 (D-199) merged. Open: #173 (D-200) and #174 (D-201) **Blocked**, for the owner under
the Compose and AGP 9 upgrade question (D-194): TalkBack's links name a list item put aside past the viewport's end, with
its words; checks unchanged, no allowance. #175 (D-202) and #176 (D-203, on #175) ready. This branch: D-205 (last child
never written after a wipe). Done locally on `claude/palette-gate-float-colours`, not yet a PR: D-204 (on #176). Next, in
the liaison's order: D-204's PR, then a sealed-session test for D-199's learn path, the D-199 "on" carry-back, and a
Swift-aware palette reading; D-203's line checks that count quotes, and D-204's not-caught forms, are on the list.
**Owner's upgrade question, local experiment (23 Dec, nothing committed):** Compose BOM 2026.06.01 (UI 1.11.4, the newest
that runs on AGP 8.13.2, compileSdk 36 and Kotlin 2.0.21) fixes the four cases of #173 and #174; it breaks the
private-field Cut guard (`ConcernScreenTest.theScreenReadersCutReachesNothingAndDeletesNothing`,
`PrivateFieldsTest.theNoticeNoteNeverReachesTheClipboard`, `PrivateFieldsTest.aLabelledFieldNeverReachesTheClipboard`:
nothing reaches the clipboard, but a refused Cut deletes the text); it moves 506 screenshots; 2026.08.00 and later
(newest stable 2026.12.00) need AGP 9.1+ and compileSdk 37. No upgrade work until the owner answers.
**Update (23 Dec, later):** #176 (D-203), #177 (D-205) and #178 (D-204) merged. Item 5 list, in order: (1) D-206 (this
branch), the refused-session wipe off the main thread; (2) a sealed-session test for D-199's learn path; (3) the D-199
"on" lock carry-back after a server rollback; (4) D-203's quote-counting line checks; (5) D-204's not-caught forms;
(6) a named flatten-white token for `Photos.kt` (the liaison's note); (7) a Swift-aware palette reading.
**Update (23 Dec, later):** #179 (D-206) merged. The liaison put two older refusal paths first (both T3): a refusal on a
screen other than the signed one still wipes that person's last child; a late refusal meant for an earlier account never
wipes the next one. (2) is done as D-207 (`claude/sealed-learn-path`, tests only, no fault).
Both refusal paths are done as D-208 (`claude/refusal-by-token`, T3): a refusal is matched to its token's account.
(3) is done as D-209 (#182). (4) is done as D-210 (`claude/gate-line-checks-backticks`). Next, in order:
(5) D-204's not-caught forms; (6) a named flatten-white token for `Photos.kt`; (7) a Swift-aware palette reading.
For the list (from D-208's reviews, low): a session saved before D-199 and replaced by one with its school has another
account key, so a late refusal for the old token ends nothing; "Sign in again instead" racing an unlock (`keyGone` does
not wait for the saves' lock).
**Update (23 Dec, D-217):** item (11)'s top five, accepted in the order 1, 3, 2, 5, 4: (1) the lock overrun is D-217 (`claude/unlock-generation`, T3). Lows left from before it, for the list: `NewSessions.unlockWaiting` is one flag, not a count, so with two unlocks queued a password change's save could close the second's key (no realistic order found); each window has its own ViewModel but they share one `LockLayer`, so one window's lock can close the key under another window's unlock.
Also on the list (the liaison, T3): carry each character's code or text state from the reader into the child-safety gate's
`calls()` instead of counting quotes (D-210 (b)).
Also from the liaison (low): `unmatchedRefusals` is read only by tests (it is asserted in two); the token hash in
`Refusals` builds a String per byte (use one loop or `HexFormat`).
**Session handover (23 Dec, early morning):** this session stopped near its context limit after D-198. Merged this session:
#163 to #169 (D-190 to D-196). Open: #170 (D-197, announcements) and the D-198 PR (this text). Next, in order, all accepted
by the liaison and needing no owner approval: **first, inserted by the liaison (23 Dec), tier T3, child safety and tenancy:** move every on-phone key onto (schoolId, id) per the platform contract's final User shape (train 61, MOBILE-USER-ID-SCOPE; contract `User = { id, name, role, schoolName, schoolId }`). `schoolId` is opaque: compare for equality only, never parse, show, log or send it to scope a request. User ids are unique only within a school. This covers the held checkouts, the offline copy, the pending sign-outs, the display-size key and anything else keyed by user id. Keep the earlier key while a server's answer has no `schoolId`. Tests: two accounts with the same id in different schools never see each other's data; an answer without `schoolId` keeps the earlier key. Needs an independent review and a re-verifier. No new library or permission. Then (3) signing's list, page and fill in `RealScreens.kt` (then D-192 and D-193
check them); (4) inbox (list, thread, compose) in `RealScreens.kt` from the inbox screenshot fakes; (5) the palette gate
skips comments, **T3** (the liaison): reuse `code_only` from `child_safety_gate.py` (D-183), self-tests for a colour in a
comment (skipped) and in a string, a raw string and after a nested comment (all caught), a cold review and a re-verifier.
Test notes: all TalkBack tests read the order through `TalkBackPath.kt` (settle 500 ms, links followed through nodes
outside the tree, the D-194 guard); real-mode screens come from `RealScreens.kt` under a stand-in top bar; child names
from `childNamePattern` (`ChildNames.kt`); amounts from `RealScreensTalkBackOrderTest.AMOUNT`. The palette gate skips Kotlin comments
(D-202), so "#165" in a comment is fine.
Session note (23 Dec): this session stopped near its context limit after #162; the next session starts from main.
Device round additions: TalkBack at 200% text and on a phone on its side (D-187); a sheet closes by dragging its handle (D-182).
Device round (D-200, the liaison): swipe through signing's page and fill with TalkBack, English and Arabic, at 200% text
and on a phone on its side; it must never stop on words below the screen's end, and must read "You've viewed every page"
in order before the consent tick.
Also: the pupil rows just above Attendance's save bar still toggle by touch (D-187, the bar is now a surface and takes
touches on its padding); after a TalkBack scroll back to the top of Today the refresh arrow does not stay half pulled
(D-189); the top bar's buttons answer as before (D-189).
Owner items unchanged (see below), plus: the real release build's merged manifest where the config keys are (D-177).
Setup on a fresh machine: SDK command-line tools into `$HOME/android-sdk` (platforms 35 and 36, build-tools 35),
`local.properties` with `sdk.dir`, the Maven mirror init script in `~/.gradle/init.d/` (see Quality audit notes), and
OSV-Scanner v2.7.1 into `$HOME/tools`. Run Gradle one build at a time (two at once ran the machine out of memory).
Setup notes: the SDK needs `platforms;android-36`; OSV-Scanner v2.7.1 in `$HOME/tools`; Maven Central may answer 429 on
a fresh machine (retry with `--max-workers=1`); compare `--rerun` test runs, as Gradle skips an unchanged test task.

## Session handover (22 Dec, night): work order items 1 to 4 done; next 5 and 6
**Update (later the same night):** #129 merged; items 5 and 6 are open as #130 (D-159) and #131 (D-160); D-161 (AccountFlow) follows. The item list below is kept as written.
This session stopped near its context limit during item 4. Merged since the last handover: #123 (D-152, a save never
lands after its wipe), #124 (D-153, "Sign in again instead" and a lost key wipe what sign-out wipes), #125 (D-154,
checkouts sealed under the app lock, with the checkout-wipe race), #126 (D-155, photos in progress wiped on every wipe),
#127 (D-156, a late 401 for a replaced token ends nothing), #128 (D-157, the lock choice goes with the account). Open:
**#129 (D-158, item 4, tests only)**: a runtime test that the signed-in shell is secure and Welcome and the demo are
not, through the real MainActivity (`ShellTestApp`); it also fixes `ConcernDraft.watchScreenOff` registering once per
process (now once per application). **The full-suite flake is fixed (D-158):** a test that writes Compose state
outside a composition (`ConcernDraft.clear()` in an `@After`) and ends without running the main looper leaves
Compose's process-wide snapshot notifier marked "sent" (Robolectric drops the queued delivery), so no later window
redraws for such a write. Rule for every Robolectric test: after writing Compose state outside a composition at the
end of a test: `StarTestRunner` does it after every Robolectric test (D-162); use `@RunWith(StarTestRunner::class)`. Next, in order (no owner approval needed):
5. **Tablet screenshots (sw600dp).** Record locally with `:androidApp:recordRoborazziDebug --tests '*<Class>*'` (never
   push a `record/` branch: that starts a workflow). Reuse `WindowScreenshots`' `app()` helper in a new small class at
   `qualifiers = "<lang>-sw600dp-w800dp-h1280dp-240dpi"`: home, a list and a form, EN and AR, light and dark; fix any
   broken layout; before/after sheet if any existing image changes.
6. **German bottom-bar label at 200% text** (D-148): make sure WordSafeText never shrinks a label below the readable
   minimum.
Later, from the reviews (no approval needed): the photo screen's wording must not promise more than the app controls
(the liaison, D-155: some camera apps keep their own gallery copy); `AccountFlow` could report the token it used (D-156
nit). Test notes for whoever runs the real app in Robolectric (D-158): give the test application a WorkManager
configuration; let the clock move (`idleFor`) for Compose frames; check a screen is drawn (its semantics) before a
"not secure" check; keep the flow in one test method. Process notes from the liaison this session: have a re-verifier
read a round's fixes before reporting, so the last round on record is clean; merge the newest main before reporting;
never run Gradle while a reviewer or another Gradle run is using the tree.

## Session handover (22 Dec, evening 2): all approved work merged; next startable items
This session stopped near its context limit after #121. main is 6af21e1. Everything the owner approved on 22 Dec is
merged (#119 API 36, #120 locks and OSV-Scanner, #121 Android 8 kept and OSV strict mode). Items that need no owner
approval (no build-file, Manifest, toml or .github change, no new library, permission, network call or personal data,
no platform change), ordered by value; the next session starts at 1, one PR each:
1. **A session saved after sign-out (security, T3).** The lock switch's save (MainActivity, on IO, D-142) can land
   just after a sign-out's wipe and write the session back (its token is ended; the name and school stay on disk until
   the next start's 401; D-144 nit). Fix: saves and the wipe under one lock with a signed-out generation, so a save
   for an account already wiped writes nothing; test it.
2. **Leftovers after "Sign in again instead" or a key gone (child safety, T3).** `forgetLockedSession` leaves
   checkouts, the cache (a document to sign on Android 8 to 10) and downloads (D-142, D-144). Wipe them as sign-out
   does, keeping pending sign-outs; test with AccountWipeTest's pattern.
3. **Checkouts under the app lock (privacy, T3).** With the lock on, the session and offline copy are sealed under the
   lock's key but checkouts are not (D-142). Seal them the same way (SessionSeal), with tests.
4. **A test that the signed-in shell sets FLAG_SECURE and the demo does not (MASVS-GAP-6 rest, tests only).** Today a
   source check covers it (D-141); a Robolectric test of the shell itself would catch a runtime regression.
5. **Tablet screenshots: done (D-159).** `TabletScreenshots` (EN, AR, light, dark); the shell and `FormScreen` centre
   content at `ReadableWidth` (640 dp) on wide screens; phones unchanged. Photo-screen wording checked: nothing to change.
   Follow-up D-163: tablet at 200% text and a phone on its side shot; proposal for the liaison: a navigation rail when
   the window is wider than tall (a phone on its side leaves about 150 dp for the screen).
6. **German bottom-bar label at 200%: done (D-160).** Labels never drawn below standard size once the phone's text is
   larger (`readableFloor`); they hyphenate instead. 22 bottom-bar images at 200% change.

Next items sent to the liaison (no approval needed): (1) **done (D-161)**, AccountFlow reports the token each action used;
(2) one shared rule runs `settleComposeState()` after every Robolectric test, and ShellTestApp skips the FCM start;
(3) MASVS GAP-6 status after #129; (4) tablet shots at 200% text and phone landscape. Owner items: the welcome title
"on your phone" on tablets (copy, native review); GAP-14 debugger and signing checks (behaviour decision).

Navigation rail (D-164): a window wider than tall shows the bottom bar's items as a rail at the start edge; one
`NavEntry` list feeds both. The rail scrolls on a phone on its side in Arabic (five items do not fit).

Before any release or test build: `OSV_STRICT=1 scripts/gates/run_all.sh` with OSV-Scanner installed, output recorded
(D-151). Building here: the Android SDK needs `platforms;android-36` now (D-148).

## Session handover (22 Dec, late): MASVS done; E1 to E3
- **MASVS v2 L2 (D-137):** C2 groups B (#107, D-138), A (#108, D-139), C (#109, D-140), D (#110, D-141) and GAP-7 (#111,
  D-142, the app lock bound to a Keystore key, default (a)) are merged. No gap is startable without approval.
- **E1 (#112, D-143):** a new session is saved off the main thread; merged.
- **E2 (#113, D-144):** end-to-end cold review of today's flows and its six fixes; merged. Settled by the liaison: (a)
  with the lock on, the offline copy left by a 401 goes at the next sign-in (the protective side, accepted); (b) the
  start-time retry of a pending sign-out can end a newer session of the same account, accepted until the platform's
  single-session route (APIS-NEEDED 20).
- **E3 (#114, merged; API 36 notes #115, merged):** docs/RELEASE-READINESS.md, the store-step draft for the owner. It found a blocker: Play requires API
  36 for new apps and updates since 31 Aug 2026 (extensions ended 1 Nov 2026); the app targets 35. The change
  (`targetSdk` and `compileSdk` 36) is a gradle change waiting for approval, with an Android 16 test round after it.
- **F1 (#116, D-145):** the three permissions the libraries add, recorded with their source and what removing each would take.
- **F2 (#117, D-146):** fuzz tests for all 69 contract parsers; deep nesting refused (it overflowed the stack). Merged.
- **G1 (D-147):** a child-safety gate in scripts/gates/run_all.sh (logs, notification text, file names, URL values and
  browser targets), with config/child-safety-allow.txt (each entry has a reason) and tests of the gate itself.
- **Stopped here** until the liaison relays the owner's answers: API 36 (plus the optional AGP and Robolectric upgrade),
  GAP-9, GAP-11, and the manifest lines of D-145 if the owner wants them.
- **Owner answers of 22 Dec (D-148):** API 36 done (#119, D-148); GAP-11 locks and OSV-Scanner (D-149); GAP-9 keeps
  Android 8 (D-150). Not approved: the merged-manifest CI step (it runs locally) and the D-145 manifest removals (after
  the first release). Later owner question: the Android Gradle plugin 9 with Gradle 9.6 and a Kotlin upgrade (with it, re-check
  D-194: a list item Compose UI 1.8.1 puts aside for reuse can still be named in TalkBack's order links).
- **Everything approved is done** once #121 merges: API 36 (#119), locks and OSV-Scanner (#120, D-149, strict mode
  D-151), Android 8 kept (#121, D-150). Before any release or test build: `OSV_STRICT=1 scripts/gates/run_all.sh` with
  OSV-Scanner installed, output recorded (RELEASE-READINESS.md owner action 11). Then stop until the liaison relays new
  work.
- **Earlier list (now answered):** API 36 (above), GAP-9 (minSdk), GAP-11 (dependency locking, OSV-Scanner,
  the manifest gate's CI step); the owner and platform gaps GAP-4, 10, 12, 13, 14, 19, 21; option (b) of D-142 (lock on
  for everyone with a screen lock); the owner points of D-139.
- **Owner only, never Claude:** store publishing and every Play Console form (RELEASE-READINESS.md section 6 lists them
  in order), release keys, making the repository private, native-language review (including the strings of D-141 and
  D-142), counsel (D-081), and the device round under Known issues (D-138, D-140, D-142 checks).

## Quality audit (22 Dec)
- docs/QUALITY-AUDIT.md lists every finding of the five-part audit of main 88e35ed, each marked fix now or needs approval, with the fix plan B2 to B8 (one PR each). The needs-approval items went to the liaison in one message.
- **Audit fixes (22 Dec):** all merged: B2 security (#90, D-121), B3 checkout key (#91, D-122), B4a load problems and offline start (#92, D-123), CI manual only (#93, D-124), B4b kept data (#94, D-125), B4c concern send (#95, D-126), B5 accessibility (#96, D-127), B6a performance (#97, D-128), B6b start off the main thread and the lock (#98, D-129), B7a tests (#99, D-130), B8 a 401 keeps place and words (#100, D-131). **B7b, the screenshot split and new shots (D-132), is the last audit step** (this PR). PERF-12 stays deferred (D-121); SEC-9 is the owner's.
- **Building in a cloud session (the `star-app` environment):** no Android SDK is installed. Install the command-line tools from dl.google.com into a folder outside the repo, then `sdkmanager "platforms;android-35" "build-tools;35.0.0" "platform-tools"`, and export `ANDROID_HOME` for each Gradle call. Maven Central redirects large jars to a mirror host the sandbox blocks, so a Gradle init script in `~/.gradle/init.d/` (never in the repo) rewrites `repo.maven.apache.org` to Google's official Central mirror (`maven-central.storage-download.googleapis.com/maven2/`) for plugin and dependency repositories, and sets the test system property `robolectric.dependency.repo.url` to the same mirror. Screenshots are recorded locally with `:androidApp:recordRoborazziDebug --tests '*Screenshots*.<test>*'`; unchanged references re-render pixel-identical, so local recording matches the reference set. `ScreenScreenshots` is at 599 of detekt's 600-line limit: put new shots in a sibling class (TEST-9).

## Done
- **Four languages** (D-068): English, Arabic, French and German.
  - The app follows the phone's language; More > Language changes it and the choice is kept.
  - Arabic, French and German are drafts that need native review before any store release (docs/i18n).
- **Colour** (D-069): one token file, design/tokens/star-tokens.json v3.
  - The main action is blue #2563EB. Orange (#B45309) is used only on the welcome screen's Sign in button. The STARUCATION mark is unchanged: emerald, blue and white.
  - Family and student tiles are bright solid colours with white text; dark mode uses deep navy.
  - Staff screens are calm: white tiles with a tinted icon.
  - ContrastTest enforces WCAG AA in light and dark for all four themes.
- **Layout** (D-070, D-071):
  - Equal tiles on one grid. Safe-area insets on every full screen, for edge to edge.
  - One entry per task: expense approvals sit inside Approvals, and "Documents to sign" is the documents entry.
  - Each area has its own icon. No tile uses the action blue.
  - Staff tiles are shorter, so the principal sees at least 8 tiles above the fold at Default size (tested).
- **Colour rule** (tested on every role's home, Default and Extra large, left to right and right to left):
  - related tiles may share a colour family: documents to sign, forms and policies; timetable and calendar; fees and expenses; approvals and leave; attendance and classes;
  - unrelated tiles never share one;
  - tiles that touch never share one.
- **Earlier work:** demo journeys (D-065: signing, fees, approvals, attendance, homework photo, expense claim, raise a concern); test signing (D-067); the build number in the app.
- **Badges:** one shape. White with the tile's colour on bright tiles; blue with a white number on staff tiles and the header (3:1 shape, 4.5:1 number, tested).
- **Approvals:** expense claims appear only with the expense-approval permission. The list, the decision and the waiting count follow one rule (demo, tested).

## Platform contract
- The app targets **mobile API contract version 1**: the platform repository's `docs/mobile/API-CONTRACT.md`, `openapi.yaml` (`info.version: "1"`) and `PLANNED-STEPS.md`, read at platform main **4cc57969** (2026-12-15, the last change to docs/mobile: line 8 now fixes the base URL in the app at build time, matching D-033; two-step set-up is offered to every role but pupils; a sign-in `email` over 254 characters is a 400; see D-118). Earlier reads: fb1fbc6c, 21e0ab03, d01bba0, c6d4e99.
- The contract now serves steps 1.1, 1.1a, 1.2, pupil, 1.3 (parts 1, 2 and 2b), chat, 1.4, 1.5, 1.6 and 1.7. Planned only: 1.1b (config push), 1.7b (an email; the liaison reports it is now in the platform's train 17, not yet in contract v1), 1.9 (session renewal, owner decision).
- `ContractV1` (shared/.../api/Contract.kt) holds the routes the app calls. Today, real mode calls only:
  - native sign-in, second step and sign-out;
  - `/api/v1/mobile/me`;
  - notifications list and mark-as-read;
  - device put and delete;
  - account security (capabilities, step-up, two-step set-up, password change, recovery codes);
  - family overview, `family/children/{id}` and announcements (step 3a);
  - a teacher's classes, rosters and registers (step 6a);
  - a teacher's assignments and grading queue, read only (step 6b).
- Every other contract route joins `ContractV1` in the PR that wires its screen (plan below). Real mode shows "not available" for any feature the capability answer does not list, and for anything the contract does not serve.
- Native sign-in exists only on local, CI and Dev. On Dev, sign-in shows "Can't reach the school service" (503) until the owner's app-config key exists; do not work around it.
- docs/APIS-NEEDED.md gives each request as Built (with routes), Partial or Open.

## Real-mode wiring (done through step 10a; one PR per step, squash-merged by the liaison)
Each PR added its routes to `ContractV1`, lists every new route call in the PR body, keeps demo mode working, adds unit tests for parsing, errors and permission gating, and shows a feature only when the capability answer lists it.

1. **Docs** (this PR): handoff, APIs-needed reconciled, this plan.
2. **Account security:** `GET capabilities` drives which tiles show (never client guesses); `POST step-up` and the retry-once rule for 403 `step_up_required`; two-step enrol and confirm, native password (temporary password), account password change and new recovery codes. Independent review before ready.
3. **Family:** overview, children/{id}, week, notices (list, create, cancel), calendar, timetable, announcements, events and reply, forms and slip (with step-up `consent.sign`), inbox (list and send; attachments on a reply came in step 10a). Split in four:
   - **3a** (merged, #37): overview, children/{id}, announcements. Credentials show as text only, with no verify link (the school's public address is not in the contract).
   - **3b** (merged, #38): the child page's progress, graded work, attendance (counts and marks; the register calendar is not read), decisions and portfolio, with the fields listed at 21e0ab03 only. Screenshots: `child_page_parts` (light, dark, 200% text) and `child_page_attendance`, EN and AR.
   - **3c**, split in three: **3c-1** (merged, #39) timetable: one day at a time, one child at a time (chips), periods in order with breaks, class, room and teacher; "no timetable published" and "no lessons" states. Screenshots: `timetable` (light, dark, 200% text), EN and AR. **3c-2** (merged, #40) calendar (`GET calendar?month=`, `CalendarItem`): a month as a list of days, prev/next within 12 months of the school's current month, all children or one; screenshots `calendar` (light, dark, 200% text), EN and AR. **3c-3** (merged, #41) week (`GET family/week`, `WeekHomework`): a guardian's Today in real mode lists the chosen child's open homework and what is left to pay; no layout change.
   - **3d**, split in four: **3d-1** (merged, #42) events and reply (`GET events`, `GET events/{id}`, `POST events/{id}/reply`): a new Events module, list and page, one reply per child; screenshots `events` and `event` (light, dark, 200% text), EN and AR, recorded in runs 86 and 87 and reviewed (day and times kept apart in RTL). **3d-2** (merged, #43) forms and slip (`GET forms`, `GET forms/{id}`, `POST forms/{id}/slip`, step-up `consent.sign`, typed name only, independent review); screenshots `forms` and `slip` (light, dark, 200% text), EN and AR. **3d-3**, split in two: **3d-3a** (merged, #44) list and cancel (`GET family/notices`, `PATCH family/notices/{id}`) on home and the child page; screenshots of home and the child page change, new `notice_cancel` (light, dark, 200% text), EN and AR. **3d-3b** (merged, #45) create an absence or a pickup notice (`POST family/notices`) on the child page; screenshots `notice_absence` (light, dark, 200% text) and `notice_pickup_missing`, EN and AR. **3d-4** inbox (JSON only, no attachments), split in two: **3d-4a** (merged, #46) read the folders (`GET inbox`); screenshots `inbox` (light, dark, 200% text), `inbox_sent` and `inbox_archived_empty`, EN and AR. **3d-4b** (merged, #47) reply (`POST inbox` with `parentId` = the listed `mailId`), the safeguarding `notice` shown verbatim; screenshots `inbox_reply` and `inbox_reply_flagged` (light, dark, 200% text), EN and AR; independent review.
4. **Fees**, split in two: **4a** (merged, #48) the list (`GET fees`, read only, every status); screenshots `fees_platform` (light, dark, 200% text), EN and AR; independent review. **4b** (merged, #49) checkout (`POST fees/checkout`, Stripe only, `Idempotency-Key`, step-up once, browser tab outside the app) and the result by ref (`GET fees/checkout/{ref}`); only `paid` says paid. Screenshots `fees_checkout` (light, dark) and `fees_step_up`, EN and AR. Money is integer minor units plus currency. Independent review before ready.
5. **Pupil** (merged, #50, D-088): overview (Today's work due soon), work (read only, attempt from timestamps), progress (new Grades screen), timetable, for a STUDENT token only (test switch on local, CI and Dev). Sign-out skips the device route for a pupil. Screenshots `grades` (light, dark, Extra large, 200% text), EN and AR. Independently reviewed.
6. **Teacher**, split in two: **6a** (merged, #51, D-089) classes, roster and the register (`GET teacher/classes`, `GET teacher/roster`, `GET` and `PUT teacher/attendance`): four marks, only changed rows sent with their loaded note, today and earlier days, no risk label or progress; screenshots `classes`, `roster` and `attendance` (light, dark, 200% text), EN and AR; independent review. **6b** (merged, #52, D-090): assignments and grading queue, read only (`GET teacher/assignments`, `GET teacher/grading-queue`), with "Open the web to mark" through the Custom Tab helper on the school's own platform host (its root: the contract names no marking page); the teacher inbox reuses the guardian inbox unchanged. Screenshots `assignments` and `grading_queue` (light, dark, 200% text), EN and AR; independent review.
7. **Staff**, split in two: **7a** (merged, #53, D-091) expenses: my claims and the approval queue, claim page, new claim with receipts (document picker only; JPEG through PhotoPrep; PNG/WebP as picked), replace receipts, submit, decide with step-up `expenses.decide`; no Idempotency-Key (none offered), re-read instead of resend. Screenshots `real_expenses_*` (sent back, queue, decide, step-up; light, dark, 200% text), EN and AR, and the demo receipt shots. **7b** (merged, #54, D-092) leave (mine, team for TEACHER, STAFF, VICE_PRINCIPAL and PRINCIPAL with a 403 hiding the tab, calendar, new request, approve, reject or cancel with step-up `approval.decide`) and the office's family notices on the approvals screen (feature `approvals`; rows show pupil, kind, status and days only; acknowledge or cancel with step-up); no Idempotency-Key (none offered), re-read instead of resend. Screenshots `real_leave_*` (mine, team, calendar, new, decide, step-up) and `real_notices_list` and `real_notice_page` (light, dark, 200% text), EN and AR; independent review. **7c** (merged, #55, D-093) event fee reviews on the approvals screen for PRINCIPAL and VICE_PRINCIPAL with `events.fees`: list, page, approve (optional note) or reject (note of 2 to 300 characters, asks first) with step-up `event.fee_approve`; no Idempotency-Key, re-read instead of resend; a 403 hides the section. Screenshots `real_fee_reviews_list`, `real_fee_review_page`, `real_fee_review_reject` and `real_fee_review_step_up` (light, dark, 200% text), EN and AR; independent review.
8. **Chat and signing:** **8a** (merged, #56, D-094) chat list, thread, block and unblock for a guardian; screenshots `real_chat_*` (list, thread, blocked, closed; light, dark, 200% text), EN and AR. **8b** (merged, #57, D-095, follow-up #58) chat send and contacts. **8c-1** (merged, #59, D-096) the signing core: routes, PDF bytes, rules, tests; **8c-2** (merged, #60, D-097) the signing screens; screenshots `real_signing_*` (list, page, fill, step-up; light, dark, 200% text), EN and AR. Each independently reviewed.
9. **Hardening and follow-ups:** **9a** (merged #61, D-098) the platform marker check and the sign-in fields in memory only. **9b** (merged #62) days that cannot be picked drawn muted in every date calendar, and the demo titles made to fit the names. **9d** (merged #63) the demo script level with the demo file, and the demo gate (D-099); the grades' class fix followed (#64). **9e** (merged #65, fda6130) the accessibility pass over every real-mode screen (D-100). **9c** (merged #68, D-104) the workflow actions moved to Node 24, pinned by full SHA. **10a** (merged #66) attachments on an inbox reply (D-101): up to 3 PDFs or photos, 4 MB together, document picker only. Screenshots: new `inbox_reply_files` (light, dark, 200% text), EN and AR; `inbox_reply*` change (the form now offers Attach a file). **1.1b** (merged #67, D-103) the silent config push over FCM (D-102: `firebase-messaging` only, values from CI secrets, data-only, T3). Parked: 1.9 session renewal (off, the liaison's decision 220), iOS (deferred by the owner, D-102), and a Dev APK (only when the liaison asks). Waiting on the platform: 1.7b email, chat attachments.

## CI, screenshots, test builds
- **CI** (`ci.yml`): manual only (Actions, Run workflow) and `v*` release tags; never by itself on pull requests or pushes (owner, 2026-12-22, "Approve manual only"; D-124). It runs the gates, then lint, detekt, the unit and screenshot-verify tests and a debug build. No macOS or iOS jobs.
- **iOS job** (`ios.yml`, D-303, D-304): manual only, started by the liaison on a branch that has `iosApp/ci.sh` (from I2b); one macOS job, contents read, no secrets, no signing or upload, artifacts 1 day. Remove it before the repository goes private.
- **Screenshots** (`screenshots.yml`): force-push the head to `record/<branch>`; the bot commits PNGs to `<branch>`.
  - Check that the bot commit holds only PNGs in androidApp/src/test/screenshots, and give the count.
  - CI is manual only (D-124); it does not run on the head by itself. Never approve or start workflow runs yourself.
- **Before/after sheets:** made with `scripts/tools/contact_sheet.py`. Main is "before", the branch is "after".
- **Test builds** (`dev-apk.yml`, "Dev APK"): started by hand only (workflow_dispatch, on main), and only when the owner asks.
  - Version 0.1.0-dev.<run number>; artifact `starucation-0.1.0-dev.<n>`, holding one APK, kept 1 day.
  - The run prints the test certificate's SHA-256 (5d9d6224…3dbb35) and the Dev host's fingerprint (2f72f251d882).
  - Report the run link, the artifact name and that it holds a single APK.
- **Installing on Android:**
  1. Download the artifact zip from the run page (requires a GitHub sign-in) and extract `androidApp-debug.apk`.
  2. Open the APK on the phone; allow "Install unknown apps" for Files or the browser.
  3. It installs over the earlier test build (same signature), so there is no need to uninstall.
- **Secrets and variables, by name only:**
  - Secret `TEST_SIGNING_SEED`: held only by the owner. The key is derived in the run and deleted at its end.
  - Secrets `UPLOAD_KEYSTORE_B64`, `UPLOAD_KEY_ALIAS`, `UPLOAD_KEY_PASSWORD`, `UPLOAD_STORE_PASSWORD`: named in ci.yml's tag-only release job. Whether they are set is unknown, because the Actions secrets API refuses this tool.
  - Variables `DEV_BASE_URL` (the Dev host, never written in the repo), `STARUCATION_CONFIG_ENV`, `STARUCATION_CONFIG_KEYS`, `STARUCATION_DEV_CONFIG_ENV` and `STARUCATION_DEV_CONFIG_KEYS` (public keys only).
- **Local checks:** `bash scripts/gates/run_all.sh` and `bash scripts/local-core/run-core-tests.sh`. After a change to a source-pinned region (a comment-only edit included), run the Gradle tests with `--rerun-tasks`: the test task declares no source inputs, so it can be reported up to date.

## Known issues
- **Account security (wiring steps 2a, PR #35, and 2b):** Settings > Account offers "Change password" and "New recovery codes" only when the capability answer gives write access (`account.password`, `account.recovery`). A 403 `step_up_required` opens the step-up prompt (authenticator or recovery code); after it the same request is sent once more, never in a loop. New codes are shown once in a secure window. A password change stores the new session at once through the existing secure storage (D-074).
- **Maven Central rate limits** (HTTP 429) sometimes fail CI or screenshot runs on a download. Re-run the failed job (`gh run rerun <id> --failed`).
- **Hyphenation is a simple rule**, not a dictionary. It breaks between syllables, so a German compound can split in a less natural place ("Hau-saufgaben" is possible when only that part fits). Native reviewers should look at the 200% screenshots (`home200_*_de.png`, `home200_*_fr.png`).
- **detekt TooManyFunctions** (threshold 25): DemoSource and ShellModel are at the limit. Use properties or move code out.
- **Session GitHub access:** pull requests and merges work through the REST API. GraphQL, artifact downloads and the Actions secrets and variables APIs are refused. Local Android builds: the default cloud environment blocks Google Maven, so Gradle cannot build the app; use CI, or the personal environment `star-app` (allows dl.google.com) for new sessions.
- **CI actions:** pinned by full SHA (D-104). Updating any of them is a workflow edit and needs the owner's approval first.
- **Device checks not run here:**
  - The owner's whole device round is gathered in docs/DEVICE-ROUND.md (D-250): each check with its decision id, phone and Android version, steps, expected result and fail.
  - D-065: hardware copy and cut keys, TalkBack copy, and phone lock with the app in the background;
  - the language switch also showing in Android Settings;
  - edge to edge on Android 15;
  - **for the owner's next test round (D-129, D-128, D-127):**
    - start: a cold start with a saved session shows a blank moment, then the session; no account data before it;
    - lock and unlock: with the app lock on (staff), leave for more than five minutes, reopen: locked from the first frame. Then, at the lock prompt, swipe the app away (or force-stop it) and reopen at once: still locked. Change the app language while locked: still locked. After a sign-out or a 401 while locked, the next sign-in is not locked at once;
    - timing: cold start to first frame, and opening the demo, compared with dev.10 (the stores and the session now open off the main thread; config and demo data are parsed once);
    - TalkBack: the child page and Chat's pages are announced when they open; an open approval request is one stop; a disabled remove button is heard as unavailable (D-127);
    - Arabic: an English Chat message reads left to right with its full stop in place (D-127).
    - app lock, two prompts and the screen-only lock: the D-231 items under "Device round, app lock" above.
    - app lock bound to a key (D-142), on Android 9 or 10 and on 14: lock on as staff, leave over five minutes, return: one prompt, then the same screen family; cancel the prompt: still locked, the button asks again; "Sign in again instead" at the lock: the sign-in screen, the old session gone; leave the app in the background over five minutes without returning, then return: the lock, and the earlier screen's typed text gone; force-stop and reopen within five minutes: locked (a sealed session always starts locked); remove the phone's screen lock, reopen: asked to sign in again, no crash; add a new fingerprint: Android 11+ still unlocks, Android 9 or 10 asks to sign in again; Android 9 or 10 with no fingerprint: the screen-only lock as before; no screen lock at all: the switch is off and says to set one; turn the switch off and on: each asks first; a guardian (lock off by default) is never asked. With a rooted test phone, if the owner has one: the sealed `session` and `offline` entries cannot be opened without the unlock;
    - Screenshots and Recents (D-138): in a real session, a screenshot is refused and the Recents card is blank; in the demo both work.
    - TalkBack in Arabic (D-169): the top bar, bottom bar and side-by-side tiles are read right to left; "next heading" lands on the school name and each screen's title; on the guardian's Today, the first swipe after the greeting's top bar does not land on a card hidden below the screen's end (D-181: on real graphics Compose leaves it off the path; the device round confirms).
    - Windows (D-182): opening Appearance, an approval to review, a sign-out question or a date field's calendar, TalkBack's first stop is the window's title; in a sheet the handle is read last and a double tap on it closes the sheet. Without TalkBack, dragging a sheet down by its handle still closes it (the test covers only TalkBack's close action).

## Next steps
1. **Claude:** the gaps from the audit of 2026-12-15 (app at a0756a5 against the platform contract), one PR per step, in the liaison's order:
   1. notification routes: parse `route { screen, id? }`, open that screen, and offer the web for `link` when the route is null or unknown (D-111);
   2. upload preparation: re-encode every image before upload (HEIC to JPEG; PNG and WebP as themselves), at most 2,048 px, no metadata; a PDF goes as it is, after a notice (D-112);
   3. payment return, the in-scope part: keep the open checkout's ref across process death in the app's protected storage, with its invoice id (the status route checks the answer against it) and start time, cleared when the return settles, at sign-out or after 24 hours (D-113). Catching `/app/pay/done|cancelled?r=` (manifest intent filter and assetlinks) stays with the owner;
   4. app-config: keep an expired bundle in use marked stale, and sync on pull to refresh (D-114);
   5. suggest new recovery codes after a step-up by recovery code, and when sign-in reports few left (D-115, PR #82; screenshots `recovery_hint_prompt` and `settings_recovery_hint`);
   6. minor (D-116): a 404 without the platform marker is "cannot reach the server"; the capability answer's `minAppVersion` shows the update screen; optional filters are not sent, on purpose; a new inbox message waited for a platform route that lists recipients (now done, item 9).
   7. after the six: a recovery code used at the sign-in challenge, and before a temporary-password change, now gives the D-115 hint (D-117);
   8. the set-up screen says the app needs two-step sign-in, not the school, since the platform now offers set-up to every role but pupils (D-118);
   - A permission slip with required questions: the app now answers `TEXT`, `PARAGRAPH`, `NUMBER`, `DATE`, `CHOICE`, `DROPDOWN` and `CHECKBOX` questions, starting from the guardian's earlier answers and sending the whole set (D-120, PR #88); a required `FILE` or `SIGNATURE` question keeps the slip on the web.
   9. a new inbox message for guardians and staff, with the recipients route (NATIVE-INBOX-RECIPIENTS-1, platform main 210a9604), the list held in memory only (D-119, merged #86; screenshots `inbox_new*`).
   - The `X-App-Version` form and the version numbering: wait for the owner (D-116).
2. **What remains on the app (22 Dec, after B7b):**
   - Startable now (Claude):
     - ~~own direction for all school-written text standing alone, beyond Chat and Inbox (A11Y-4 rest, D-127)~~: done in D-135;
     - ~~narrow what the shell collects~~: done in D-136 (this PR);
     - ~~ViewModel-level tests of the start, the lock and the 401 paths~~: done in D-133 (#102);
     - ~~the three nits~~: recorded in D-134 (theme and font already follow the person while locked; a quick password change drops kept work, the safer side; the holder's thread note);
   - Blocked:
     - PERF-12, a fresh baseline profile: needs a GitHub workflow run, on hold since the owner's 20 Dec decision;
     - SEC-9 (D-116): the owner's decision;
     - a school id in `Me`, or a contract promise that person ids are unique across the platform (APIS-NEEDED 19, D-132): the platform;
     - a real safeguarding-concern route, config-changed push and demo data in API shapes (APIS-NEEDED 16, 17): the platform;
     - testing against Dev and Dev access (APIS-NEEDED 18): Dev returns on 2 Jan;
     - the `X-App-Version` form and the version numbering (D-116): the owner;
     - the owner's device test round of the 22 Dec work (listed under Known issues), and every owner item below.
3. **Owner items (not Claude's):**
   - test the next Dev build on a phone when they ask for one (dev.10 findings 2 to 6 are fixed, #70 to #74);
     on Dev, the app now offers two-step set-up to a demo account with none; setting it up also turns it on for the web for everyone using that shared account (D-118);
   - the app-config signing keys (public keys to pin) and a Dev address the app can reach;
   - turning on native sign-in and the pupil test switch per environment on the Control Plane;
   - publishing `/.well-known/assetlinks.json` and `apple-app-site-association` on starucation.com, so fee payments return to the app;
   - native language review of Arabic, French and German;
   - counsel on whether a typed name is a sufficient consent signature for permission slips in each jurisdiction (D-081), before slip signing is used for real;
   - making star-app private before any release key is created; the release key itself;
   - before star-app goes private, remove the manual-only macOS job (D-303);
   - store publishing.

## Standing rules (owner)
- **Repositories:** change only star-app; the platform repository is read-only. Its earlier internal name, and the Dev host, never appear in files, branches, commits or PR text.
- **Pull requests:**
  - No direct commits to main. One PR per step, with before/after screenshots (light and dark, EN and AR).
  - Merge nothing without the owner's yes, squash-merged pinned to the head that was approved.
- **Additions:** no new library, permission, network call or personal data without asking.
- **Child safety:** no analytics, crash reporting, push service or Firebase until approved; the one approval so far is FCM `firebase-messaging` for the data-only configuration push (D-102). No pupil names in logs, notifications or file names. Demo data only.
- **The repo is public:** never commit secrets, keystores or tokens. Stop and ask before any release signing key.
- **Arabic:** follow the platform glossary: العائلة, تحميل, تصدير, ستاريوكيشن, all six plural forms, Western digits.
- **CI cost:** CI and timing are manual only (D-124); use concurrency, keep artifacts 3 days or less.
- **Report for each PR:**
  - the screen changes;
  - any library, permission, network call or personal data;
  - checks as Executed, Not executed (why) or Failed.
