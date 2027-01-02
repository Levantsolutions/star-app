# Device round: the owner's checklist (D-250)

This file lists every check the repository records as possible only on a real phone. Robolectric, the screenshot
tests and source reading cannot settle these checks, so each one waits for the owner's device round. Every check names the
decision that records it. Where a record is unclear, the check quotes it "as recorded" and does not guess.
This file adds no check of its own.

## What the owner needs

- **Phones and Android versions:**
  - one phone on Android 9 or 10 (the app lock with a key, and the Android 8 to 10 paths: D-142, D-150);
  - one phone on Android 14 (the app lock with a key, D-142; accessibility services, D-248);
  - one phone on Android 16 (writing tools, content capture, Android 16 rendering: D-248, HANDOFF);
  - for the autofill value order, one phone on each of Android 8 to 15 that the owner can get (the #211 re-verifier;
    only the Android 16 framework was read);
  - phones from more than one maker where a check says "OEM";
  - optional, a rooted test phone (D-142).
- **A build:** a debug or Dev build, made only when the owner asks for one. Claude does not build or send one
  unasked.
- **Data:** demo data and test accounts only. Never use a real pupil, guardian or staff member. Accounts below are
  placeholders: `<staff test account>`, `<guardian test account>`.
- **Tools:** a computer with `adb` for the content capture and autofill checks; a hardware keyboard (USB or
  Bluetooth) for the key checks; Gboard and one Arabic keyboard layout; TalkBack.
- **How to report a fail:** give the decision id and the step number (for example "D-142, step 4"), the phone, its
  Android version, and what happened instead. A screenshot only from the demo, never from a real session.

## 1. Lock and sign-in

### 1.1 Cold start and the lock (D-129, D-128)
Phone: any. Setup: signed in with `<staff test account>`, app lock on.
1. Force-stop the app with a saved session and open it.
   Expected: a blank moment, then the session; no account data before it.
2. Leave the app for more than five minutes and reopen it. Expected: locked from the first frame.
3. At the lock prompt, swipe the app away (or force-stop it) and reopen it at once. Expected: still locked.
4. Change the app language while it is locked. Expected: still locked.
5. Sign out (or get a 401) while locked, then sign in again. Expected: the next sign-in is not locked at once.

Fail: any account data before the session or the unlock; the app unlocked after any of steps 2 to 4; a lock at once after step 5.

### 1.2 Timing (D-129, as recorded)
Phone: any. Measure cold start to first frame, and opening the demo, compared with dev.10 ("the stores and the
session now open off the main thread; config and demo data are parsed once"). The record sets no figure for a fail. Report the
times measured.

### 1.3 App lock bound to a key (D-142)
Phones: Android 9 or 10, and Android 14. Setup: `<staff test account>`, a screen lock and a fingerprint set.
1. Turn the lock on, leave for over five minutes, return. Expected: one prompt, then the same screen family.
2. Cancel the prompt. Expected: still locked; the button asks again.
3. At the lock, tap "Sign in again instead". Expected: the sign-in screen, the old session gone.
4. Type text on a screen, leave the app in the background for over five minutes without returning, then return.
   Expected: the lock, and the earlier screen's typed text gone.
5. Force-stop and reopen within five minutes. Expected: locked (a sealed session always starts locked).
6. Remove the phone's screen lock, reopen. Expected: asked to sign in again, no crash.
7. Restore the screen lock, sign in, add a new fingerprint, reopen.
   Expected: Android 11 and later still unlocks; Android 9 or 10 asks to sign in again.
8. On Android 9 or 10 with no fingerprint: expected the screen-only lock as before.
9. With no screen lock at all: expected the switch is off and says to set one.
10. Turn the switch off and on. Expected: each asks first.
11. Sign in with `<guardian test account>` (lock off by default). Expected: never asked.
12. Optional, rooted test phone: expected that the sealed `session` and `offline` entries cannot be opened without the
    unlock.

Fail: any step that differs from its expected result; any crash; content shown before an unlock.

### 1.4 The prompt really guards the key; the background timer (D-142, D-185, MASVS-AUTH)
Phones: as in 1.3. As recorded (D-142): "the prompt really guarding the key on each version; the background timer
running while the app is paused". Steps 1, 4 and 5 of 1.3 cover the timer. Report whether the unlock ever
succeeded without the prompt.

### 1.5 Android 8 to 10 paths (D-150)
Phone: Android 8, 9 or 10. As recorded: "The Android 8 to 10 paths stay in the code and need the owner's device round
to cover one such phone". Run 1.3 on that phone.

### 1.6 Two prompts and the screen-only lock (D-231, HANDOFF "Device round, app lock")
Phone: Android 8 to 10 for steps 1 and 2; any for step 3. Setup: lock on, `<staff test account>`.
1. PROMPT-1: on the screen-only lock, open the PIN screen and back out of it.
   As recorded: "on Android 8 to 10 the screen-only lock's PIN screen may be a separate activity, so backing out
   restarts the window and onStart asks again at once". Report whether it asks again at once.
2. Cause a biometric lockout (too many wrong fingers), then tap the unlock button.
   Expected as recorded: "each tap's prompt error[s] at once (fails safe)". Fail: an unlock without the prompt.
3. Open the app in two windows (split screen) so both reach the lock prompt at once. The system cancels one prompt.
   Expected: the cancelled window stays locked, shows no content, and can prompt again; a second prompt shows.
   (androidx.biometric 1.1.0's side is unverified: its sources could not be fetched.)

## 2. Private fields and other services

Private fields: the safeguarding concern, slip answers and signer's name, the absence and pickup note, the inbox
subject, text, reply and recipient search, the chat composer, and every labelled field (D-140, D-248). Ordinary
fields used as controls: sign-in email and password, the two-step code.

### 2.1 Text menu, cut and undo (D-228, D-241)
Phone: any, with Gboard and a hardware keyboard.
1. Long-press a private field's text. Expected: the menu shows only Paste and Select all (no Cut, Copy, Translate or
   other apps, no suggested actions).
2. Select text and press Ctrl+X, then the Cut key. Expected: nothing happens.
3. After a refused cut, press Ctrl+Z. Expected: no deleted text comes back.
4. While the keyboard is composing a word (Gboard, then one Arabic layout), try a cut. Expected: the text is kept.
5. With TalkBack on, try TalkBack's copy and cut. Expected: refused, and TalkBack keeps its place (the keyboard
   opening on the field made again is acceptable).

Fail: Cut or Copy available, any text reaching the clipboard, any text lost.

### 2.2 Keyboard, clipboard bar, magnifier, extract view, drag (D-242, D-244, D-140)
Phone: any; one with a landscape full-screen keyboard if the owner has one.
1. Type in a private field and open Gboard's clipboard bar. Expected: nothing from the private field is offered.
2. Long-press to bring up the magnifier while recording the screen, or take a screenshot.
   Expected: the screenshot or recording shows no private text.
3. Turn the phone to landscape in a private field. Expected: no full-screen (extract) keyboard.
   If a keyboard shows its extract view anyway, record any text action in it (D-244, as recorded).
4. In split screen, try to drag a private field's selected text to the other app. Expected: no drag starts.
5. Open Gboard's edit panel. Expected: it cannot cut or copy from a private field.
6. Check the bottom fields of a screen. Expected: the keyboard does not cover them. As recorded (D-244), a keyboard
   that overrides `onComputeInsets` may differ.
7. RP-8 (D-248, D-244): with a screen recording, check whether the keyboard's own window (its extract view or suggestion
   strip) shows private text. FLAG_SECURE does not cover that window; this check records what the keyboard does.

### 2.3 Masked step-up codes (D-140, D-248 S6)
Phone: any. Open a step-up code (fees, forms, expense claims, leave). Expected: the code shows as dots. Copy and cut
give nothing by menu, keys or the keyboard's Copy and Cut keys.

### 2.4 Autofill with a debug autofill service (D-248 S1, S4)
Phone: Android 16, then any other version available. Setup: a debug autofill service the owner trusts, set as
the phone's autofill service, logging what it receives. Demo or test account only.
1. Focus a private field. Expected (the S4 residual, entered): a session starts for the field, with its id and
   bounds and none of its text.
2. Type in the private field. Expected: the service receives no value for it, and no save is offered.
3. Focus an ordinary field on another screen (sign-in). Expected: its value reaches the service (the control).
4. Open a screen with a private field in a dialog or sheet window if one exists. As recorded, no private field
   opens in a dialog, sheet or popup today; skip and say so if none.

Fail: any private text in a value, a structure or a save offer.

### 2.5 A manual Autofill request and INCLUDE_NOT_IMPORTANT_VIEWS (D-248 round 2, part 2; MASVS)
Phone: a real device (Android 16 first). Setup: as 2.4, with text typed in a private field on the same screen.
1. From an ordinary field in any window of the activity, open its menu and choose "Autofill".
   Expected: the structure the service logs holds none of the private text. The private field's node can be present.
2. The same check on a request that includes unimportant views (INCLUDE_NOT_IMPORTANT_VIEWS), as a real device
   builds it. Expected: no private text.

Fail: any private text in the logged structure.

### 2.6 Autofill value order on Android 8 to 15, and OEM frameworks (the #211 re-verifier)
Phones: Android 8 to 15, and more than one maker. As the #211 re-verifier recorded it, the proof in 2.5 relies on the
structure builder keeping the last value set. Compose writes the text first and then the empty value. Only Android
16's framework was read. Run 2.5 on each phone. Expected: no private text. Fail: private text on any version or maker's
phone; report the version and maker.

### 2.7 The date dialog (D-248 round 2, S1)
Phone: Android 16 and one older version. Open a date field's calendar on a screen with a private field (NoticeForm,
leave, expenses, slip questions).
1. Expected: no pencil toggle by default, and no typed-date field (Material3 1.4.0's toggle default, unverified).
2. Long-press any text in the dialog. Expected: no field there offers an Autofill item (unverified as recorded).

### 2.8 Content capture (D-248 S8)
Phone: Android 10 or later; Android 16 first. Setup: `adb` connected; the app open on a signed-in screen.
1. Run `adb shell dumpsys content_capture`. Expected: the app's session is shown as disabled by the app.
2. Expected: the content capture service receives no events from the app.
3. After onResume (return to the app), check that `ContentCaptureManager.isContentCaptureEnabled()` returns false.
   This needs a debug build that can report it.

Fail: the session enabled, any event with the app's text, or true after onResume.

### 2.9 Other accessibility services (D-248 S7)
Phones: Android 14 or later, and one below 14.
1. On Android 14 or later, with an accessibility service that does not declare itself an accessibility tool, read a
   private field. Expected: the field's node is withheld. TalkBack (a tool) still reads it.
2. The platform's filtering of the text-changed events Compose marks sensitive is unverified as recorded: report what
   such a service receives when the field changes.
3. Below Android 14: as recorded, every service still gets the node. Record what is seen.
4. As recorded, it is unverified per service whether Switch Access, Voice Access and Select to Speak keep the node.

### 2.10 Writing tools (D-248 S9)
Phone: Android 16. Open the keyboard on a private field. Expected: no writing tools are offered. An ordinary field
keeps them (the control). As recorded, a keyboard may ignore the request; report it if one does.

## 3. TalkBack and Arabic

Phone: any, TalkBack on, in English and in Arabic, at 100% and at 200% text, upright and on its side, unless a check
says otherwise.

### 3.1 Pages announced and controls (D-127)
1. Open the child page and Chat's pages. Expected: each is announced when it opens.
2. An open approval request. Expected: one stop.
3. A disabled remove button. Expected: heard as unavailable.
4. Arabic: an English Chat message reads left to right with its full stop in place.

### 3.2 Arabic order and headings (D-169, D-181)
1. Arabic: the top bar, bottom bar and side-by-side tiles are read right to left.
2. "Next heading" lands on the school name and each screen's title.
3. On the guardian's Today, the first swipe after the greeting's top bar does not land on a card hidden below the
   screen's end.

### 3.3 Large text and the rail (D-187, D-164)
At 200% text, and on a phone on its side (the navigation rail), swipe through each role's screens. Expected: the
order is right, as in 3.2. TalkBack works on the rail.

### 3.4 Refresh arrow (D-189)
After a TalkBack scroll back to the top of Today, check that the refresh arrow does not stay half pulled on screen.

### 3.5 Long chat (D-191)
Swipe through a long chat conversation. Expected: TalkBack never stops on an empty spot between two messages.

### 3.6 Signing (D-200)
Swipe through signing's page and fill, English and Arabic, at 200% text and on its side. Expected: it never stops on
words below the screen's end, and reads "You've viewed every page" in order before the consent tick.

### 3.7 Inbox (D-201, as recorded)
As recorded: "Nothing stays open here but the device round" for the inbox's list, a thread and a new message under
the D-192 and D-193 checks. Swipe through them as in 3.6 and report any stop out of order or on hidden words.

### 3.8 Hardware copy and TalkBack copy on the concern (D-065)
On the safeguarding concern: hardware copy and cut keys, and TalkBack copy. Expected: no text reaches the clipboard (as
in 2.1).

## 4. Windows and multi-window

### 4.1 Window titles and sheets (D-182)
TalkBack on. Open Appearance, an approval to review, a sign-out question and a date field's calendar.
1. Expected: TalkBack's first stop is the window's title.
2. In a sheet, the handle is read last, and a double tap on it closes the sheet.
3. TalkBack off: dragging a sheet down by its handle closes it.

### 4.2 Screenshots and Recents (D-138)
Phone: Android 13 or later for Recents.
1. In a real session (`<staff test account>` or `<guardian test account>`, test data), take a screenshot.
   Expected: refused.
2. Open Recents. Expected: the app's card is blank.
3. In the demo, both work (the control).
4. Expected: the sign-in, Welcome and lock screens stay capturable (D-138).

### 4.3 Split screen (D-231, D-244)
See 1.6 step 3 (two lock prompts) and 2.2 step 4 (no drag).

### 4.4 Taps under another app's window (D-262)
Phone: one on Android 8 to 11 and one on Android 12 or later. A screen dimmer or blue-light filter app, and an app
with chat heads (a floating bubble), from the store; test data only.
1. Turn the dimmer on, open a real session and tap a few things (a tab, a list item, Settings). Expected, by design:
   taps that pass through the dimmer's window do nothing in a real session (the trade-off for D-262). Note how it feels
   and whether the person would know why.
2. With the dimmer on, open the demo and Welcome. Expected: taps work (they are not filtered).
3. Turn the dimmer off. Expected: taps in the real session work again at once.
4. With a chat head showing over part of the screen, tap the parts not under it. Expected: they work (a window only
   partly covered is not filtered); tap through the bubble itself: nothing reaches the app.
5. Report: which apps and Android versions blocked taps, and whether a note in the app would be wanted.

## 5. Push and notifications

No device-only check for push or notifications is recorded in the repository today. RUNBOOK step 3 records that the
owner runs "the platform's guardian device test script on real phones"; that script is the platform's, not this
repository's.

## 6. Anything else

### 6.1 Phone lock with the app in the background (D-065)
Lock the phone with the app in the background on the concern screen, then unlock. Report what the concern screen
shows. As recorded (D-065), the words survive a short interruption and nothing longer.

### 6.2 Language in Android Settings (D-068)
Phone: Android 13 or later. Choose a language under More > Language. Expected: the same choice shows in Android
Settings' per-app language.

### 6.3 Edge to edge (D-070)
Phone: Android 15 or later. Open the welcome, sign-in, refusal, demo picker, update and lock screens, and the
shell. Expected: nothing under the status bar, cutout, gesture bar or keyboard.

### 6.4 Android 16 rendering (HANDOFF owner items, as recorded)
Phone: Android 16. As recorded: "Android 16 rendering". Go through each role's main screens in light and dark, English
and Arabic, and report anything drawn wrongly.

### 6.5 Keystore on makers' phones (MASVS, D-142 risks)
As recorded: "Keystore defects on some makers' phones (`UserNotAuthenticatedException`, slow TEE)". Run 1.3 on each
maker's phone. Expected: a failure to open the key never unlocks; it offers to sign in again.

### 6.6 Start-up profiles after the shared state machine (D-314, D-315)
The app's state machine moved from `AppViewModel` to the shared `AppModel` in I3i (D-314), so the baseline and start-up
profiles (`androidApp/src/main/generated/baselineProfiles/baseline-prof.txt` and `startup-prof.txt`) still name the
earlier `AppViewModel` methods and nothing of `core/state/AppModel`. Make them again at the next device round: run the
baselineprofile module's generation and commit the two files it writes. Or, if the owner chooses, a manual `profile.yml`
run (D-124), which only the owner starts, makes them on its emulator and commits them. Expected: the profiles name
`com/starucation/core/state/AppModel` and its start path; a cold start is no slower than before I3i. The profiles also name lifecycle's default `AndroidViewModelFactory` path, which MainActivity no longer takes (D-326); the same run replaces it.

### 6.7 A school zone the oldest Android's zone data lacks (D-371, Unverified)
Phone: the oldest supported Android (8.0, minSdk 26), with its zone data as shipped or as updated, and a newer phone to
compare with. A school whose zone is a name renamed or added since that data, such as `Europe/Kyiv`, `America/Ciudad_Juarez`
or `Pacific/Kanton`, now shows no date and no time on its cards on a phone that does not know the name (D-371: a name the
platform cannot resolve gives none), where it showed the phone's zone before. Sign in to a Dev school set to one of these
zones (Dev only, when Dev access returns), and open the announcements and the calendar. Report, for each zone tried: the
phone's Android version and zone-data version (Settings > About phone, where it is shown), and whether the cards show
dates and times. Expected: on a phone that knows the name, dates and times as on a newer phone; on one that does not,
none, and never a date or time in the phone's own zone. Which names the oldest phones lack is **Unverified**.

### 6.8 A school locale tag with no region on an Android phone (D-373): closed by D-373

Closed, no step left. The school's first weekday is now the app's own CLDR 49 table, the same on every phone (D-373, G13
attempt 2 on #300): phones' ICU week data is no longer used, and neither is Foundation's on iOS. A tag with no region,
no tag and a tag with no language read Monday (CLDR "001") on every phone. The Emirates (AE), where iOS 18.5 and JDK 21
had disagreed, reads Monday from the table on both.

## 7. iPhone and iPad: the app switcher's cover (D-327)

These need an iPhone and an iPad on iOS 16 or later, with a build the owner asks for, and demo data only. The cover is
the wordmark alone (ShellCover, D-321), drawn by ShellRoot's overlay and, above everything presented, by a cover window at
the alert level plus one (D-327).

### 7.1 A focused field's keyboard in the snapshot (D-327; #272 review Z-L1, Unverified)
Phone: an iPhone. Open a screen with a text field, tap the field so the keyboard and its suggestions show, then swipe up
to the app switcher. Expected: the app's card shows the wordmark only. As recorded, the keyboard's window may lie above
the cover, so the keyboard and its suggestions may show; report what the card shows. A fix needs the app's own window,
which the cover's rules refuse today, so this check decides it.

### 7.2 The snapshot against will-deactivate (D-327)
Phone: an iPhone. With a confirmation's alert shown (for example "Sign out?"), go to the app switcher, then to the home
screen and back; also pull down Control Centre and take a call if one can be placed. Expected: in every case the
app's card and the screen while inactive show the wordmark only, never the alert or the screen under it. The tests post
the scene's notifications themselves, so iOS's own timing (that the cover is up before the snapshot) is checked only
here.

### 7.3 A scene disconnect on iPad (D-327)
Phone: an iPad with Split View or Stage Manager. Open two windows of the app, send one to the background, then close it
from the app switcher. Expected: the closed window's card goes; the other window works as before and is covered only
when it is itself inactive. The tests run on an iPhone simulator, so one cover per scene and a real disconnect are
checked only here.

### 7.4 The wordmark spoken in English, French and German (#274 review Z3b-L1, Unverified)
Phone: an iPhone with VoiceOver on, the app's language set in turn to English, French and German. Go to the app switcher
and let VoiceOver read the app's card, or focus the cover while the app is inactive. Expected: VoiceOver says the name
as a word. As recorded, it may spell the all-caps STARUCATION letter by letter; report which it does. If it spells it,
a spoken form on both platforms is a decision for then (D-328). In Arabic it reads ستاريوكيشن.

### 7.5 The offline copy's files are protected (D-330; R3's D-L2 on #278)
Phone: an iPhone with a passcode set. Run the app tests on the phone:
`testEachFileIsProtectedAndTheFolderIsOutOfBackup` must pass. Its device-only half reads each file's class and
expects `FileProtectionType.complete`; this test is the class check. Then, with a demo account's offline copy
written, lock the phone, wait a minute and unlock it.
Expected: the app, opened after the unlock, still shows its copy. As recorded, Xcode's Download Container does not
show a file's class, and a file's being unreadable while the phone is locked cannot be observed without a jailbreak,
so neither is asked here.

The simulator reports no protection class (nil in run 53101320387), so only the write's options are checked there.

### 7.6 The app lock's key opens only after the prompt (D-332)
Phone: an iPhone with a passcode, and Face ID or Touch ID set up. Run the app tests on the phone:
`testTheEnclaveKeyIsTheEnclavesOrSealsNothing` must take its "made" branch. Then, with a demo account signed in and the
lock on, lock the phone itself and let a background save seal the data key (R3's M2 on #282): report whether wrap returns
nil while the phone is locked. The unlock steps below run only after I5f3 adds `NSFaceIDUsageDescription`; until then
unwrap is unreachable on a device build (R3's L3). Then, once I5f2 uses the key, lock the app and unlock it.
Expected:
- the system's prompt appears, and the data key opens only after it;
- cancelling the prompt opens nothing and offers signing in again;
- when the passcode is removed the key goes: unwrap returns nil, and the app asks to sign in; after a passcode is set
  again, the old data key still does not open.
This also settles whether decryption in the Secure Enclave needs `.privateKeyUsage` (Unverified): if the unwrap fails
with the key present, report the error text.

### 7.7 The Keychain is cleared after a reinstall (D-324, Unverified)
Phone: an iPhone. Install the app, open the demo once, delete the app, install it again and open it. Expected: the app
opens on Welcome as a first launch, and nothing from before the reinstall is read. The test
`testAReinstallClearsTheKeychainBeforeAnythingReads` covers the wipe on the simulator; iOS keeping Keychain items
across a reinstall is checked only here.

### 7.8 The config update asks nothing on a device (D-334, Unverified)
Phone: an iPhone with the app built as the owner asks, watched by a network view (for example Xcode's network
instrument, or a proxy the owner chooses). Open the app, send it to the background and bring it back. Expected: the
app makes no request to the config route at either moment, because no build pins keys. The test
`testEachTriggerAsksTheConfigRunOnce` counts the two asks on the simulator; the absence of a request on a real network is
checked only here.

### 7.9 The lock key on a device against the simulator (D-333, Unverified)
Phone: an iPhone with a passcode, and Face ID or Touch ID set up. On the iOS 18.5 simulator the system logs
`SecKeyCreateRandomKey failed ... -25293` and the Enclave provider takes its "not made" branch (runs 53133693135 and
53144729142). Run 7.6's test on the phone and report the branch it takes; a "made" branch here settles D-333's record.

### 7.10 The set-up key and the recovery codes hide during a recording or mirroring (D-357, Unverified)
Phones: an iPhone on iOS 17 or later and one on iOS 16, each with a build in which the owner has turned requests on
(D-339), since the set-up and recovery-code pages are reached only through a real sign-in; a test account the owner
chooses, with two-step sign-in not yet on. On each phone: sign in, open set-up and show the key, then start a screen
recording from Control Centre, and separately mirror to a screen (AirPlay) or share the screen in a call. Expected:
while any of these runs, the key and later the codes are a blank space, with nothing for VoiceOver to read, and they
return when it stops; the recording holds no key and no code. The XCTest `testTheKeyAndCodesHideWhileCaptured` draws
both states on the simulator from a given value; the system's own capture state, on iOS 17's trait and iOS 16's
notification, is checked only here. Use made-up account data; never a pupil's.

### 7.11 Nothing is sent from a device build while requests are held (D-339, Unverified)
Phone: an iPhone with the app built as the owner asks, watched by a network view (Xcode's network instrument, or a
proxy the owner chooses). Open the app, tap through Welcome and the demo, and leave and return to it. Expected: Welcome
offers no Sign in, and the app makes no request at any point, because `IOS_REQUESTS_ALLOWED` is false. The test
`theHeldTransportSendsNothingAndAnswersNoNetwork` holds the transport on the simulator; the absence of a request on a
real network is checked only here.
