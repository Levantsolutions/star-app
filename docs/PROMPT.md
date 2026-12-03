# STARUCATION Mobile App: Build Prompt

Version 2, 2026-12-03. It replaces any earlier mobile brief.
Owner: Yousef A. Salam (LDS, Levant Solutions).
Product: STARUCATION, "Powered by LDS". Android app ID `com.starucation.app`.

---

## 0. How to use this prompt

This one document drives three kinds of work:

| Part | Tool | What it produces |
|---|---|---|
| A. Design brief (sections 3, 4, 12, 13, 14) | Claude Design | Screens, flows, components and a design system for the app |
| B. Build instructions (all sections) | Claude Code, in the mobile app repository | The app, its tests, CI and store builds |
| C. Nightly update (section 9) | Built into the app itself | Every night at midnight, and on demand, the app updates its feature switches, school settings, wording, brand and demo data from the STARUCATION platform, with no person and no AI involved |

Claude Design and Claude Code are development tools only. Once the app is published, nothing in it, around it or in its operation depends on Claude or any other AI service (section 2.7).

Paste the whole document as the first message of each new Claude Code session in the mobile repository. Also commit it there as `docs/PROMPT.md`. Every later session starts from `docs/HANDOFF.md` (section 22).

"App" in this document always means the native mobile app on Android and iOS. It never means the web portals.

### 0.1 Build for production now; demo mode is a feature (owner decision of 2026-12-03)

Build the entire app now, production-ready, for every role and every journey in this prompt, against the real platform. Do not build a throwaway prototype.

Showing the app to prospective customers "as a prototype" before the first customer goes live is a business decision. It is not a technical shortcut, and it changes nothing in the engineering standard.

1. **Production-ready from the first commit.** These apply in full to every screen and every release candidate:
   - real sign-in;
   - the real API client;
   - security (section 11);
   - accessibility (section 12);
   - tests, gates and review (sections 19 and 22).
2. **Two data sources behind one interface.**
   - `PlatformSource` calls the real API. It is the default, and the production path.
   - `DemoSource` reads a bundled, made-up dataset for sales demonstrations.

   Every screen is built once and works with both. There is no separate demo app and no demo-only screen code.
3. **Demo mode is a sales feature, not a mode of development.**
   - It is reached only from a clearly marked "Explore a demo school" entry on the welcome screen, and can be switched off by a build setting.
   - It uses the three fictional schools of the platform's browser demo:
     - Starucation River School (English);
     - Starucation Lycée (French data, English labels until the French catalogue exists);
     - مدرسة ستاريوكيشن العربية (Arabic, right to left).
   - **The demo session:**
     - It makes no network calls and has no platform sign-in.
     - There is no email, password, profile or account screen inside the demo (owner decision 185).
     - "Switch role" and "End demo" are shown in the amber CTA colour.
     - Payment is a simulated screen marked "Demo: no payment is taken".
     - Changes persist on the device until "Reset demo".
     - Nothing leaves the device, and demo data never mixes with a real session.
   - **The demo dataset:**
     - Its source is the platform's browser demo dataset, read-only. It is bundled with each release and refreshed by the app's nightly update (section 9).
     - Add made-up records in the same style where the app shows more (expense claims, leave, documents to sign, approvals).
     - Every name is invented, and the name gate covers the dataset.
4. **Where the platform has not yet opened an API to the app token** (section 7):
   - The screen is still built completely and tested: against the contract fixtures, and in demo mode.
   - It switches on in real mode the day the platform adds the route. The app's nightly update detects this through the capability endpoint, with no app release.
   - Section 7's list is the platform team's build queue, so keep it accurate and prioritised.
5. **Distribution before go-live.**
   - **Android:** Google Play internal or closed testing on the owner's existing account.
   - **iOS:** the simulator and device builds; TestFlight and the App Store need the paid Apple Developer Program.
   - Public store release, Apple enrolment and any fee are the owner's business decisions, taken when the owner chooses.

---

## 1. Mission

Build the simplest, most reliable school app on the market for STARUCATION schools.

- One app serves every school on the platform and every role in it: guardians (parents), students, teachers, staff, principals, vice principals and board members.
- A person can do their whole day-to-day school life on the phone: see, read, reply, submit, approve, sign, pay and report.
- The app must be easy for a tired parent at 7 a.m. and for a 10-year-old student. It must also stay complete enough that a principal never needs the laptop for routine work.

Benchmark: iServ, the school platform and app widely used in Germany, is the reference for breadth and ease of use. It is not a limit, and not a design to copy. Copy none of its names, screens, icons, wording or flows. Aim to beat it on simplicity, speed, accessibility, Arabic and right-to-left support, and parent experience.

---

## 2. Non-negotiables

Read these first. They override anything later in this document that seems to conflict with them.

### 2.1 Name rule

- The app, its repository, its code, comments, commits, branch names, PRs, docs, tests, store listings, logs and crash reports never contain the platform's earlier internal name.
- The only brand is STARUCATION, with the endorsement "Powered by LDS".
- The platform repository is attached to the session by the owner. Refer to it in writing only as "the platform repository". Never write its name in the mobile repository.
- When anything you read from the platform contains the earlier name, never copy it. This covers addresses, sign-in ID domains, comments, file names and test accounts. Use a neutral placeholder or an environment setting instead.
- A CI gate (section 19.3) fails the build if the earlier name appears anywhere in the mobile repository. The gate stores the word only in base64 (`YWxlZmJhc2U=`) and decodes it at run time, so the gate itself stays clean.

### 2.2 Read-only access to the platform

- The platform repository is attached read-only. You may read, search and diff it. You never push, branch, comment, open issues or open PRs there, even if the tools would allow it.
- The platform is the source of truth for APIs, roles, permissions, copy, brand tokens and rules. The app follows the platform; it never redefines them.
- When the app needs something the platform does not offer, write it in `docs/APIS-NEEDED.md` (section 7.3). The owner passes it to the platform team. Never work around a missing API by:
  - scraping web pages;
  - reusing the web cookie session;
  - storing passwords;
  - calling undocumented routes.

### 2.3 Children's safety, privacy and tenancy

- The school always comes from the verified session and the school's own address, never from anything the user can edit.
- No personal data goes anywhere outside the platform: no names, emails, pupil details, grades, messages or IDs in logs, analytics, crash reports, URLs, push payloads, cache keys, file names or screenshots in bug reports.
- There are no third-party analytics, advertising or tracking SDKs, and no fingerprinting. Crash reporting is allowed only if it is personal-data-free, as section 11 sets out, and the owner approves the vendor.
- Profiling and behavioural telemetry of students are off. The app never ranks, scores or gamifies children.

### 2.4 Secrets

- Never commit any of these:
  - keystores or upload keys;
  - `google-services.json` or `GoogleService-Info.plist`;
  - `local.properties`, `.env` files or API keys;
  - Firebase service-account files or signing certificates.
- Never print secret values in chat, logs or PRs. Never ask the owner to paste a secret into chat.
- The owner alone sets signing keys, Firebase and APNs credentials, and store credentials, in the build service's secret store or on their machine.

### 2.5 Owner decisions are the owner's

- Decide reversible engineering matters yourself, and record each decision in `docs/DECISIONS.md`.
- Ask the owner, in one short batched question, only about:
  - money, paid services or new vendors;
  - store publishing steps;
  - legal text;
  - data residency;
  - anything irreversible.
- Never pay for, sign up to or publish anything on the owner's behalf.

### 2.6 Truth

- Never invent an API, field, file, flag or result. Read before you describe.
- Report every check as Executed, Not executed (with the reason) or Failed.
- Never claim a test run, a store review or a certification that did not happen.

---

### 2.7 No Claude or AI dependency after go-live

- Claude Design and Claude Code are used only to design and build. The published app runs entirely without them.
- The app makes no call to Anthropic, Claude or any other AI service, and ships no AI SDK, key or prompt.
- Everything the running app needs lives in the app or on the platform: sign-in, the nightly update (section 9), push, payments, signing and demo mode.
- Builds and store uploads run from a scripted pipeline (Gradle and fastlane, started by a version tag on CI or run by a person from the README), with no AI step.
- `docs/RUNBOOK.md`, written for a person, covers:
  - building, signing and releasing;
  - rotating push and signing keys;
  - the nightly update and its signing keys;
  - feature kill switches;
  - incident steps.
- The No-AI gate (section 19.3) enforces this.

---

## 3. Product principles

1. **Zero-thought home screen.** Each role opens on a "Today" screen that answers "what needs me now?" in one glance:
   - due items;
   - unread messages;
   - things to sign or pay;
   - approvals waiting;
   - today's timetable.
2. **One tap to act.** Every item on Today opens the screen where it is acted on. Target, from the platform's family usability standard:
   - 0 taps from the first screen to see what matters;
   - at most 2 taps on a phone to reach any everyday task.
3. **Plain words.** Short sentences, no jargon and no internal codes, in the user's language. Wording follows the platform's catalogues (section 12).
4. **Serious, calm and data-dense where it helps.** No gamification, emoji, confetti, streaks, gradients or cartoon mascots. Warmth comes from typography, spacing and the friendly face used for family and student screens.
5. **Parents and students first.**
   - Big touch targets (at least 44 x 44 pt).
   - One-handed reach for primary actions.
   - Child switcher always visible for guardians with more than one child.
   - Nothing destructive without a confirmation.
6. **Every list** has search, filters and a clear empty state. **Every action** gives clear feedback: success, failure and what to do next.
7. **Fast and light.** Cold start under 2 s on a mid-range Android phone. No screen waits on more than one blocking request. Skeletons, not spinners, for content.
8. **Respect attention.** One push style only: content-free, per platform rules (section 15). No marketing pushes. Quiet hours follow the device.
9. **Accessible by default:** WCAG 2.2 AA, as section 12 sets out.
10. **Right to left is first class.** Arabic is not a translation afterthought: every screen is designed and tested in right to left.

---

## 4. Users, roles and what they do in the app

The platform's school roles are PRINCIPAL, VICEPRINCIPAL, BOARD, STAFF, TEACHER, GUARDIAN and STUDENT. Platform staff accounts (the platform owner's own staff) do not use this app. Respect that: a platform account gets a clear "This app is for schools" message.

The app shows a module only when all three hold:
- the platform says this role may use it;
- the school has the module switched on;
- the API is open to the app.

It never decides permissions itself; it reads them from the platform.

### 4.1 In scope: everyday work, all roles

| Area | Guardian | Student | Teacher | Staff | Principal / VP | Board |
|---|---|---|---|---|---|---|
| Today (home) | yes | yes | yes | yes | yes | yes |
| Notifications | yes | yes | yes | yes | yes | yes |
| Messages / inbox (read, reply, compose within rules) | yes | yes | yes | yes | yes | yes |
| Chat (where the platform allows the role) | per platform | yes | yes | yes | yes | yes |
| Announcements (read; post with permission) | read | read | read/post | read/post | read/post | read |
| Calendar and events (view, reply, RSVP) | yes | yes | yes | yes | yes | yes |
| Timetable | per child | own | own | as allowed | school | as allowed |
| Homework and assignments | per child | view, submit | set, review | | oversight | |
| Attendance (view; take for teachers with the duty) | per child | own | take | as allowed | oversight | |
| Grades and progress | per child | own | enter, review | | oversight | |
| Documents and files (view, download, upload where allowed) | yes | yes | yes | yes | yes | yes |
| Forms and permission slips (fill, submit) | yes | yes | yes | yes | yes | yes |
| Policy acknowledgements | yes | yes | yes | yes | yes | yes |
| E-signature (sign documents and contracts sent to the user) | yes | per platform | yes | yes | yes | yes |
| Send for signature (create from existing templates) | | | | yes | yes | |
| Fees: view invoices, pay through the school's gateway, receipts | yes | no (platform rule) | | as allowed | as allowed | |
| Expense claims (create, attach receipt photo, submit, track) | | | yes | yes | yes | yes |
| Expense approvals (approve, reject, comment) | | | | per permission | yes | yes |
| Leave requests (request, track; approve where the role allows) | | | yes | yes | yes | yes |
| HR self-service (my profile at work, credentials, reviews, directory) | | | yes | yes | yes | yes |
| Safeguarding: raise a concern (any role) | yes | yes | yes | yes | yes | yes |
| Safeguarding: handle concerns (only those with the duty) | | | | duty only | duty only | |
| Approvals inbox (one list of everything waiting for my decision) | | | yes | yes | yes | yes |
| Reports (read-only dashboards the role already has on the web) | | | own classes | as allowed | yes | yes |

"As allowed" and "per platform" mean the app follows the platform's permission answer for that person; it never guesses.

### 4.2 Out of scope: configuration that stays on the web

The app never offers these. It shows a short line, "This is set up on the web by your school's administrator", only where a user would otherwise look for it.

- Anything that needs an API key, client secret, password of another system, webhook or connector set-up: payment gateways, integrations, connectors, mail and SSO set-up, AI provider.
- Subscription, licence, plan, pricing and contract negotiation with the platform; platform invoices.
- School set-up: roles and permission design, terms and semesters, subject and class structure, timetable building, fee structures, ledger and chart of accounts, retention rules, audit exports, privacy and data exports, member-ID issuing, bulk imports.
- User administration: inviting, suspending or deleting accounts; role changes; two-step resets for others.
- Website and public-site editing.

The app does allow these:
- signing contracts and agreements sent to the user;
- filling forms;
- submitting expense claims with receipts;
- approving what the user is entitled to approve.

Signing is an everyday action, not configuration.

### 4.3 The user's own account in the app

- **Allowed:** sign in, sign out, switch language, choose theme (section 13), manage notification preferences, see the devices signed in (when the API exists), sign out of all devices.
- **Two-step sign-in:** the app supports entering codes and recovery codes. Two-step set-up and password change happen in the app only when the platform exposes safe APIs for them (section 7.3). Until then, the app opens the school's web page for that step in the system browser.

---

## 5. Platform facts you build against (verified 2026-12-03)

Read these files in the platform repository before writing code. They are the contract; this section only summarises them.

- `docs/mobile/API-CONTRACT.md`: the contract in words.
- `docs/mobile/openapi.yaml`: the machine contract. Generate the API client from it.
- `docs/mobile/PUSH.md`: push rules.
- `docs/design/MOBILE-SERVER.md`: server decisions and open questions.
- `docs/design/F-GuardianMobile.md` and `docs/design/FAM-4.md`: the family usability standard and tap targets.
- `lib/site/brand.ts`, `app/globals.css` and `app/fonts/`: brand tokens, themes and fonts.
- `messages/en.json` and `messages/ar.json`: wording catalogues.
- `docs/i18n/GLOSSARY-ar.md` and `docs/design/B-I18N-2.md`: Arabic rules.
- `lib/access/rbac.ts`: roles and permissions. Read it; never copy logic you do not need.
- `lib/navigation/navigation.ts`: the modules each portal has, and their order.

### 5.1 Addresses

- The API base URL is the school's own web address. An account signs in only at its own school's address.
- Never hard-code any address in source. Addresses come from:
  - school discovery at run time (section 8);
  - build-time environment configuration kept outside the repository.
- The Dev address is supplied by the owner as configuration. It contains the earlier name, so it never enters the repository.

### 5.2 Sign-in (v1)

1. `POST /api/auth/native/sign-in` with `{email, password}`, where `email` may also be a sign-in ID.
   - A correct password returns `401 {error, mfaRequired: true, challenge}`. The challenge lasts 5 minutes and allows 5 attempts.
   - A `403` carries a code. Handle each one with a clear, friendly screen:

     | Code | Screen |
     |---|---|
     | `platform_account` | "This app is for schools" |
     | `student_web_only` | "Students use the web for now"; see section 7 |
     | `school_closed` | The school's account is not active |
     | `two_step_setup_required` | Open the school's web page to set up two-step sign-in, then come back |
     | `password_change_required` | Open the school's web page to change the password |

2. `POST /api/auth/native/second-step` with `{challenge, code}`. The code is an authenticator code or a recovery code.
   - Returns `200 {token, expiresAt, user, recoveryCodesLeft?}`.
   - Warn the user kindly when few recovery codes are left.
3. The token is opaque, sent only as `Authorization: Bearer`. Never send cookies with it.
   - Store it in Android Keystore-backed encrypted storage or the iOS Keychain. Never log it.
4. Lifetime is 8 h for administrators and 12 h for others, counted from sign-in. There is no refresh token in v1.
   - Any `401` means "sign in again". Keep the user's place: after re-sign-in, return them to the screen they were on, with any draft restored.
5. `POST /api/auth/native/sign-out` ends every session of the account and removes this device. Then call FCM `deleteToken()`.
6. Passkeys are not offered in v1.

### 5.3 Routes open to the app token today

| Method | Path | Use |
|---|---|---|
| GET | `/api/v1/mobile/me` | `{user:{id,name,role,schoolName}, expiresAt}` |
| GET | `/api/v1/mobile/notifications` | `before`, `limit` (1-50, default 20), `unread=1`; returns `{items, unread, next}` |
| POST | `/api/v1/mobile/notifications/read` | `{ids:[...]}` (1-100) or `{all:true}` |
| PUT | `/api/v1/mobile/device` | `{platform:"android"\|"ios", token, appVersion?}`; after every sign-in, on each app start and on `onNewToken` |
| DELETE | `/api/v1/mobile/device` | Unregister this device |

- **Errors:** `{error, code?}` with status 400, 401, 403, 404, 409, 422 or 429. A 429 carries `Retry-After`; honour it with back-off. Every answer is `no-store`; keep no HTTP cache of responses.
- **Where it runs:** native sign-in is enabled today only on local, CI and Dev. On other environments the native routes return 404. Production enablement is an owner decision on the platform side; see section 7.
- **Important:** the app token opens only these routes today. Every other platform API listed in section 4 accepts only the web session for now. Section 7 is the plan for that gap.

---

## 6. Feature APIs that exist on the platform (web session only today)

The platform's feature APIs already exist, but today they accept only the web session. Treat this table as the map for section 7's requests, not as routes you may call now.

| Feature | Platform routes (read the code for shapes) |
|---|---|
| E-signature | `/api/signvault`, `/api/signvault/[id]`, `.../document`, `.../certificate`; sign roles: all school roles |
| Contracts | `/api/contracts` (templates, clauses, execute, workflow) |
| Forms and slips | `/api/forms`, `/api/forms/[id]/responses`, `/api/forms/[id]/slip` |
| Policy acknowledgement | `/api/legal` |
| Expense claims | `/api/expenses`, `[id]/submit`, `[id]/decide` (step-up on the web), `[id]/settle`, categories |
| Leave | `/api/hcm/leave`, `/api/hcm/leave/calendar` |
| HR self-service | `/api/hcm/profile`, `credentials`, `reviews`, `directory` |
| Fees and payment | `/api/family/fees`; `/api/billing/fee-checkout` creates a hosted checkout (card through the school's gateway) |
| Inbox mail | `/api/mail` (drafts, search, directory, attachments) |
| Chat | `/api/v1/messenger` (guardians not included today) |
| Announcements | `/api/announcements` |
| Calendar | `/api/v1/calendar` (student, guardian) |
| Events | `/api/v1/events` (reply, fee, cancel) |
| Homework | `/api/teacher/assignments`, `/api/student/submissions`, `/api/family/week` |
| Attendance | `/api/teacher/attendance`, `/api/school/attendance`, `/api/family/child/[id]` |
| Grades | `/api/teacher/grade`, `/api/student/progress`, `/api/student/record`, `/api/family/child/[id]` |
| Timetable | `/api/v1/timetable/view` |
| Documents and files | `/api/documents`, `/api/files/[...key]`, `/api/upload` |
| Safeguarding | raise: `/api/v1/safeguarding/escalations`; handle: `/api/school/safeguarding*` |

Not on the platform yet:
- payslips and payroll;
- report cards as a document;
- transport, library and cafeteria;
- an applicant admissions flow.

The app shows none of these until the platform builds them. List the ones you want in `docs/APIS-NEEDED.md` with a priority.

---

## 7. The API gap and how to close it

### 7.1 The situation

The app token opens 5 data routes plus sign-in and sign-out. The full app in section 4 needs most of section 6 opened to the app token. Under the platform's rules, a route joins the app contract only through one platform change that updates:
- its server decisions;
- `docs/mobile/*`;
- the server's allowed prefix list;
- a contract test.

### 7.2 What you do

1. Build the app shell, sign-in, Today, notifications, push, settings and the design system first. These work on today's contract.
2. Build each feature behind a capability check:
   - The feature appears only when the platform's contract (openapi) lists its route under the app prefix.
   - Until then it is compiled in, hidden, and tested against a recorded contract fixture.
   - Never hit an unlisted route.
3. Keep `docs/APIS-NEEDED.md` current, ordered by user value. The owner passes it to the platform team; the platform adds routes; the app's nightly update (section 9) picks them up through the capability endpoint and switches the features on.

### 7.3 Initial `APIS-NEEDED.md`: seed it with these, then refine

| # | Need | Why | Priority |
|---|---|---|---|
| 1 | Open the everyday feature APIs (section 6) to the app token, per role, one contract version at a time | The whole app | P0 |
| 2 | A capability endpoint: per user, the modules and actions the app may show (role, permissions, school modules, school language and zone, school brand theme) | No permission guessing in the app | P0 |
| 3 | Students on the app (lift `student_web_only`): an age-appropriate, safeguarding-reviewed policy | The owner requires students on the app | P0, owner decision on the platform |
| 4 | Native sign-in enabled on QA, UAT and Production | Going live | P0, owner decision on the platform |
| 5 | School discovery that does not leak which schools or accounts exist: an invitation link or QR code carrying the school address, plus lookup by a school short code | A parent must not need to know a URL | P0 |
| 6 | In-app two-step set-up and password change (native, with step-up) | Parents onboard on the phone only | P1 |
| 7 | Session renewal or a refresh token, with device binding and revocation | Fewer sign-ins | P1 |
| 8 | App-safe step-up for consequential actions (approvals, signing, payments) | Platform rules require step-up for some actions | P1 |
| 9 | Hosted checkout that returns to the app (verified app link) | Paying fees from the app | P1 |
| 10 | Upload from the app (receipts, homework, form attachments), with size and type limits | Expense claims, homework | P1 |
| 11 | Notification deep links into app screens, not web paths | Today the `link` field is a web path | P1 |
| 12 | Guardians in chat (where the school allows) | Parent-teacher contact | P2, a platform product decision |
| 13 | Devices list: see and revoke my signed-in devices | Account safety | P2 |
| 14 | Payslips, report cards, transport, library, cafeteria | Breadth versus the benchmark | P2 and later |
| 15 | An app-config endpoint for the nightly update (section 9): signed, versioned bundles for minimum app version, contract version, wording, brand tokens, the demo dataset, notices and feature kill switches. Public parts carry no school or personal data | The app updates itself without a store release or any AI service | P0 |
| 16 | A content-free "config changed" silent push the platform can send when it publishes a new bundle | Updates arrive before the next midnight when urgent | P1 |

---

## 8. Live with provisioning: a new school works at once

There is one app binary for every school. There are no per-school builds, flavours, white-label copies or hard-coded school lists.

- **When the platform owner provisions a school and opens it**, its users can sign in from the app straight away. This assumes they have accepted their invitation and the school is open (trialing, active or past due), with no app update and no store release.
  - School name, theme, language, time zone and enabled modules come from the platform at sign-in and on every app start or resume.
- **School discovery order:**
  1. The invitation link or QR code from the school's email or letter. A verified app link on the `starucation.com` domain carries the school address.
  2. The sign-in ID's domain part, when it identifies the school.
  3. A school short code typed by the user (when the API in 7.3 #5 exists).
  4. Last resort: "Enter your school's web address".

  Always confirm the address with the platform before showing the password field. No school is ever named to someone who has not signed in (owner decision 183): a short-code lookup returns only the shared sign-in address, and the app shows the school's name and theme straight after sign-in. Before sign-in, reassure the user with the invitation or code they used, never with the school's name, unless the owner approves an exception.
- **Suspended or closed schools** get a clear, kind screen and nothing else.
- **Multiple schools or children:** a guardian with children in two STARUCATION schools can add both. The app keeps separate sessions per school and never mixes data between them on one screen.
- **Live data, not stale copies:**
  - Every screen fetches fresh data on open and on pull-to-refresh, and refreshes on push.
  - What is kept locally is limited to section 18.

---

## 9. Nightly update and on-demand update, built into the app (Part C)

The app keeps itself in step with the platform on its own. Every night at midnight, and whenever the user asks, it fetches what has changed on the platform and applies it. Nothing that is data rather than code needs a person, an AI task or a store release.

### 9.1 What the update covers

| Item | Source on the platform | Effect in the app |
|---|---|---|
| Feature switches | The capability endpoint (7.3 #2): modules and actions open for this user and school | Screens built for planned APIs switch on; withdrawn ones switch off |
| School settings | The signed-in profile and the public tenant description | Name, theme, language, time zone and enabled modules apply at once |
| Wording | A versioned strings bundle (7.3 #15), English and Arabic, with the glossary | Replaces the bundled strings; the bundled copy remains the fallback |
| Brand | A versioned token bundle (7.3 #15) | Colours and themes apply at once, within the token schema the app knows |
| Demo dataset | A versioned demo bundle (7.3 #15) | Replaces the bundled demo data. Demo progress on the device resets only when the bundle's schema changes, with a notice |
| Versions | App-config (7.3 #15): minimum app version and contract version | Below the minimum: a kind "Please update" screen with the store link. Unknown optional fields are ignored safely |
| Notices | App-config (7.3 #15): maintenance windows and feature kill switches | A banner; the affected feature is paused |

### 9.2 When it runs

- **Nightly:** once a night after local midnight on the device. Each device adds a random delay of 0 to 60 minutes, so phones do not all reach the platform at the same moment.
  - Android: WorkManager periodic work every 24 hours with a network constraint, aligned to the next midnight.
  - iOS: a `BGAppRefreshTask` requested for after midnight.
  - Neither system promises the exact minute. So the app also runs the update at launch and on return to the foreground, whenever the last successful update is more than 24 hours old.
- **Pushed:** the platform can trigger an update sooner with a content-free "config changed" silent push (7.3 #16), under the push rules in section 15.
- **On demand:** Settings, "Check for updates now" runs the same update at once and says plainly what changed or "Up to date". Pull-to-refresh on Today also refreshes the feature switches.
- **Signed out and demo mode:** the update still fetches the public bundles (wording, brand, demo dataset, versions). The demo session itself stays offline (section 0.1): the bundle is fetched outside it, and no personal data is involved.

### 9.3 Safety rules

- **Data only, never code:** the update never downloads or runs executable code, scripts or web content that changes the app's behaviour. Google Play and Apple App Store rules forbid that (Apple guideline 2.5.2). New native features arrive through a normal store release. Because screens for planned APIs are already built (section 0.1, item 4), most new platform features switch on without one.
- **Signed and checked:** every bundle is versioned and signed by the platform. The app checks the signature against a public key pinned in the app (plus a second key for rotation) and checks the schema before applying. A bad, unsigned or unknown-schema bundle is discarded, and the last good one stays.
- **Safe to apply:** updates apply all at once or not at all. The app keeps the last good version and rolls back automatically if it fails to start twice after an update.
- **No data exposure:** requests go only to the school's address or the platform's public address, under the app's certificate rules (section 11). The public bundles need no sign-in and carry no school or personal data (owner decision 183).
- **Bounded:** size limits, timeouts and backoff apply. On a metered network only the small items (feature switches, wording, versions) download, unless the user allows more.
- **Visible:** Settings, About shows the last update time and the versions in use, for support.
- **Contained:** the update never changes the platform and never publishes to a store.

### 9.4 Keeping the code in step

Some platform changes need new app code, such as a new kind of screen or a breaking contract change. These go through the normal release pipeline, with no AI step:

- The platform records app-affecting changes for each contract version in its mobile changelog (`docs/mobile/CHANGELOG.md` on the platform).
- The mobile team reads it before each release and records the contract versions the app supports in `docs/PLATFORM_CHANGES.md`.
- When the platform moves to a contract version the app does not support, the app pauses only the affected features. It asks for an update when the platform raises the minimum app version.
- During development, Claude Code sessions may read the platform repository read-only (section 2.2) to build features. That is a build aid; the published app never depends on it.

---

## 10. Architecture and stack

- **Decision of record:** native Android in Kotlin first, then iOS. The installable web app (PWA) is dropped.

  Recommended way to honour that and still ship iOS without writing everything twice:
  - **Shared core (Kotlin Multiplatform):** networking (Ktor) with the client generated from `openapi.yaml`, models, the nightly update (scheduling, signature and schema checks, rollback), validation, date and money formatting, the capability engine, and storage interfaces.
  - **Android UI:** Jetpack Compose with Material 3, themed to STARUCATION tokens, not stock Material colours.
  - **iOS UI:** SwiftUI, consuming the shared core.

  Record the choice in `docs/DECISIONS.md` at the start. If the owner prefers another route, follow the owner.
- **Minimum versions:** Android 8.0 (API 26) and iOS 16, unless the owner says otherwise.
- **Architecture:**
  - Unidirectional data flow (MVI or MVVM with state holders), one source of truth per screen, dependency injection, and a modular feature structure: one module per area in section 4.
- **Networking:**
  - TLS only, and the system trust store only. No certificate pinning, because school addresses vary.
  - Strict JSON parsing; unknown fields are ignored.
  - Retry only idempotent requests, with back-off.
  - Every request has a timeout, and cancels when the screen closes.
- **Storage:**
  - Encrypted at rest: EncryptedSharedPreferences or DataStore with Tink, the Keychain, and a SQLCipher or OS-encrypted database for the limited offline cache.
- **Push:** Firebase Cloud Messaging on Android; FCM to APNs on iOS (section 15).
- **Links:** verified Android App Links and iOS Universal Links on `starucation.com`.
  - The site must host `assetlinks.json` and `apple-app-site-association`. Request this from the owner; the website is managed separately.
  - No custom URL scheme for anything that carries data.
- **Payments:** the school's hosted checkout in an in-app secure browser (Custom Tabs on Android, ASWebAuthenticationSession or SFSafariViewController on iOS).
  - School fees are payment for real-world services, so no in-app purchase is used.
  - The app never sees card data.
- **Files:** downloads go to app-private storage, and the system share sheet exports them. Uploads come from camera, photos or files, compressed for receipts, checked for size and type before upload.
- **Feature flags:** only from the platform's capability answer. No remote config vendor.

---

## 11. Security and privacy

- Follow OWASP MASVS Level 2 as the target, and record the self-assessment in `docs/SECURITY.md`.
- **Session and token handling:**
  - Tokens live only in secure storage, never in logs, URLs or crash reports.
  - On any 401: clear the token, keep the drafts, and ask the user to sign in again.
  - "Sign out" always calls the platform sign-out, unregisters the device, deletes the FCM token and wipes cached data for that school.
- **App lock (optional, user choice):** device biometrics or PIN to reopen the app after 5 minutes in the background. Default on for administrators and staff; default off for guardians and students.
- **Screenshots:**
  - Block screenshots and the recents thumbnail on screens with grades, safeguarding, payroll or health data (FLAG_SECURE on Android; the iOS privacy overlay in the app switcher).
  - Allow them elsewhere: parents often need to share a timetable.
- **Clipboard:** never copy tokens; sensitive text fields opt out of keyboard learning.
- **Rooted or jailbroken devices:** warn, do not block, and record no data about the device.
- **Crash reporting:**
  - Off until the owner approves a vendor.
  - When on, it carries no personal data: scrub user text, IDs and URLs with query strings, and send only stack traces, app version, OS version and screen name.
- **Analytics:** none. Store consoles' aggregate statistics only.
- **Privacy notice:** the platform's notice must name FCM and APNs and the 30-day device-token retention. The app links to the school's privacy notice from Settings and the sign-in screen.
- **Children:**
  - Student mode hides contact directories beyond what the platform allows.
  - Students never see other students' data.
  - Student mode has no external links except the school's own.

---

## 12. Accessibility, languages and right to left

### Accessibility

- Target WCAG 2.2 AA, plus the platform's own floor:
  - text contrast at least 4.5:1;
  - large text and controls at least 3:1;
  - body text aims for 7:1 where the tokens allow.
- Touch targets at least 44 x 44 pt (Apple) and 48 x 48 dp (Android).
- Support Dynamic Type and Android font scaling up to 200% without clipping. Layouts reflow; nothing is truncated without a way to read it all.
- Screen readers:
  - Every control has a name in the user's language.
  - Lists announce their counts.
  - Results and errors are announced as live regions.
  - Focus order follows reading order in both directions.
- Colour is never the only signal; add an icon or text.
- One-time-code fields support paste and OS autofill (WCAG 3.3.8). Never block password managers.
- Respect "reduce motion". No animation is needed to understand anything.

### Languages

- English and Arabic at launch, matching the platform's catalogues.
- French: the platform has French only on its public website today. The app is built for more languages from day one; French joins when the platform's catalogue does.
- **Untranslated strings** stay in English. Never machine-translate silently. List them in `docs/TRANSLATION-PLAN.md`.
- **Language choice:** the default is the school's language, then the device language. The user can switch in Settings at once, without restarting.

### Arabic

- Use the platform glossary and its rules:
  - العائلة (never الأسرة) for family;
  - تحميل for Download;
  - تصدير for Export;
  - plural or neutral forms when addressing one person of unknown gender.
- Arabic text uses Noto Sans Arabic. Numbers follow the school's locale setting.
- Mirror layouts with logical start and end, never left and right. Do not mirror icons that are not directional, such as play or clock; mirror the ones that are, such as back or forward.
- User-written text displays with automatic direction (first strong character) and as plain text, never as HTML.

### Religious content

- The app never generates Quran or hadith text.
- It displays such text only when the school published it on the platform, and exactly as published.

### Dates, times and money

- **Dates and times:**
  - Always show dates in the school's time zone and locale, with the month as a word (for example "2 Sep 2026").
  - Never format with a fixed locale.
  - A calendar date (a due date or holiday) never shifts a day across time zones.
- **Money:**
  - The platform sends integer minor units plus a currency.
  - Format with the currency's own decimals and the school's locale.
  - Never use floating point for money.

---

## 13. Design brief for Claude Design (Part A)

Design a complete mobile design system and the key screens for STARUCATION. Deliver:
- light theme first, in four themes;
- phone sizes from 360 pt wide;
- tablets adaptively;
- every screen also in Arabic, right to left.

### 13.1 Brand

- Product name "STARUCATION", in Arabic ستاريوكيشن (never ستاريكيشن), endorsement "Powered by LDS". The logo and wordmark come from the platform's brand files; do not redraw them.
- Colours only from the platform's `--star-*` tokens (`lib/site/brand.ts`, `app/globals.css`). For example:

  | Token | Value | Use |
  |---|---|---|
  | canvas | #F8F9FA | background |
  | ink | #0F172A | text |
  | brand blue | #1E3A8A | brand |
  | emerald | #065F46 | |
  | amber CTA | #B45309 | primary action |
  | warning | #713F12 | |
  | error | #991B1B | |
  | coral | #962A10 | |
  | sun | #FACC15 | surfaces only, never text |

  Plus the eight tag colour pairs. Read the exact values from the files; do not invent new colours.
- **Themes:** classic (default), ocean, plum and graphite. They repaint only the accent family.
  - The theme picker is a dropdown menu in the top bar, next to messages and notifications. Choosing a theme applies it at once (owner decision of 2026-12-03).
  - Dark mode waits for the platform's dark tokens. Leave room for it in the token structure.
- **Fonts:**
  - Plus Jakarta Sans: the interface.
  - Nunito: the friendly face for family and student screens.
  - Noto Sans Arabic: leads every Arabic stack.
  - Playfair Display and Cinzel: only where the brand lockup needs them.
  - Fonts are bundled (OFL); none are downloaded at run time.
- **Style:**
  - Calm, serious, modern.
  - Generous spacing for families and students; denser tables and lists for staff and administrators.
  - Rounded corners in moderation.
  - No gradients, emoji, mascots or gamification.

### 13.2 Navigation pattern

- **Bottom bar:** at most 5 items, chosen per role.

  | Role | Items |
  |---|---|
  | Guardian | Today, Calendar, Messages, Fees, More |
  | Student | Today, Timetable, Homework, Messages, More |
  | Teacher | Today, Classes, Attendance, Messages, More |
  | Staff, principal, VP, board | Today, Approvals, Messages, Calendar, More |
- **Top bar:**
  - The school name.
  - The child switcher (guardian with two or more children).
  - Messages, notifications and the theme menu.
  - The profile sheet, holding language, notifications, privacy, about and sign out.
- **"More"** holds the rest of the role's modules in the platform's order, with search.
- A persistent but quiet **"Raise a concern"** entry, for safeguarding, sits in More and on Today for every role. It takes two taps to start.

### 13.3 Screens to design (all with empty, loading, error and offline states)

1. Welcome, school discovery (invitation link or QR, sign-in ID, school code, address), school confirmation, sign-in, two-step code, recovery code, and each refusal screen in section 5.2.
2. Today, per role.
3. Notifications list, read and unread, mark all read.
4. Messages: inbox, thread, compose, attachments; chat where allowed.
5. Calendar (month and agenda), event detail with reply or RSVP.
6. Timetable (day and week).
7. Homework: list, detail, submit with attachments (student); set and review (teacher).
8. Attendance: child view (guardian); take register fast, one tap per pupil with bulk "all present" (teacher).
9. Grades and progress (guardian, student); grade entry (teacher).
10. Documents: list, viewer, download and share.
11. Forms: fill (long forms with steps and saved drafts), review, submit, receipt.
12. E-signature: document review, signing (draw or type, as the platform allows), confirmation, certificate.
13. Fees: invoices, invoice detail, pay (hosted checkout), receipt, history.
14. Expense claims: new claim with receipt photo capture and crop, category, amount, submit, status; approver view with approve, reject and comment.
15. Leave: request, balance where the platform provides it, status; approver view.
16. Approvals inbox: everything waiting for me, grouped, each one tap to decide.
17. Safeguarding: raise a concern (calm, private, clear about who sees it); handler view for those with the duty.
18. Settings: language, theme, notifications, app lock, devices, privacy, about (app version, "Powered by LDS", last update time and versions), "Check for updates now", sign out.
19. Special states: maintenance, school closed, forced update (when the contract requires it), no connection.

### 13.4 Deliverables from Claude Design

- Token file: colours, type scale, spacing, radius and elevation, mapped one to one to the platform's tokens.
- Component library: buttons (one primary per screen, in the amber CTA colour), fields, pickers, lists, cards, tables for phones (rows stack as cards), banners, toasts, dialogs, confirmation sheets, empty states, skeletons, child switcher, top bar, bottom bar.
- Screens above, in English left to right and Arabic right to left, at 360 pt and 430 pt wide, plus one tablet layout per main screen.
- A short accessibility note per component: name, role, states, focus and minimum size.

---

## 14. Per-role journeys to get right first

1. **Guardian:** open the app, see Today for the selected child (due homework, today's timetable, unread messages, forms to sign, fees due), then sign the permission slip in two taps.
2. **Guardian:** a fee is due; pay through the school's checkout; return to the app with the receipt shown.
3. **Student:** see today's lessons and homework; submit homework with a photo.
4. **Teacher:** take attendance for the current lesson in under 20 seconds for a class of 30.
5. **Teacher or staff:** submit an expense claim with a receipt photo in under a minute.
6. **Principal:** clear the approvals inbox (expenses, leave, signatures) from the phone.
7. **Any role:** raise a safeguarding concern in two taps from anywhere.
8. **New parent:** tap the invitation link from the school's email, confirm the school, set a password and two-step sign-in, and reach Today.

---

## 15. Notifications

- Push payloads are always the same content-free message:
  - title "STARUCATION", body "You have new notifications.";
  - data `{kind:"notifications", v:"1"}`;
  - collapse key `notifications`, time to live 1 day.
- On receipt, the app fetches `GET /api/v1/mobile/notifications` and updates badges and Today. It never shows personal data on the lock screen beyond that generic text.
- **Device registration:**
  - after every sign-in, on each app start and on every FCM `onNewToken`;
  - lasts 30 days;
  - at most 10 devices per account and 20 registrations per hour.
- Delivery is best effort, within about 10 minutes. Never promise instant delivery in the interface.
- Users choose notification categories in Settings once the platform supports preferences. Until then the app offers the OS switches only.
- Push is off on the platform until the owner sets the Firebase credentials. Devices still register, and the app still works.

---

## 16. Payments

- **Flow:**
  1. The guardian sees the invoice.
  2. The guardian taps Pay.
  3. The app asks the platform to create a hosted checkout for the school's own gateway.
  4. The checkout opens in a secure in-app browser.
  5. The app returns through a verified app link and shows the platform's updated status and receipt.
- The app never stores or sees card data and never computes amounts; it shows the platform's figures exactly.
- Students never see fees.
- Refunds, disputes and payment-plan negotiation are on the web and with the school.

---

## 17. Documents, e-signature, forms, expense claims and leave

- **E-signature:**
  - Show the full document before the sign action.
  - Signing requires an explicit, separate confirmation.
  - Show the certificate after signing.
  - Follow the platform's signing method and any step-up it requires.
  - Never sign on the user's behalf. Never keep a signature image beyond the signing request.
- **Forms:**
  - Save drafts on the device, encrypted, until submission.
  - Show validation from the platform's answer.
  - Long forms are split into short steps, with a progress indicator.
- **Expense claims:**
  - Capture the receipt photo with auto-crop and compression.
  - Amount in minor units and currency, category from the platform's list, submit, and track status.
  - Approvers see the receipt, amount, category, claimant role and history, then approve or reject with a comment.
  - Settlement status shows; settling itself stays on the web unless the platform opens it.
- **Leave:** request with dates in the school's zone and type from the platform's list; track status; approvers decide in the approvals inbox.
- **Documents:**
  - Open PDFs and images in-app.
  - Other types go to the share sheet.
  - Downloads are wiped on sign-out.

---

## 18. Offline and performance

- The app is online-first. It caches only what makes the app usable on a weak connection:
  - the last Today snapshot;
  - the timetable for this week;
  - the last 50 notifications;
  - message headers;
  - drafts.

  All of it is encrypted and wiped on sign-out and on school change.
- Mark cached content "Last updated <time>" when offline. Never act on cached data for consequential actions: paying, signing, approving and submitting need a live connection.
- Queue only safe offline writes (drafts). Never silently retry a payment, signature or approval.
- **Budgets:**
  - cold start under 2 s;
  - screen data shown under 1 s on 4G;
  - APK download under 30 MB;
  - no main-thread work over 16 ms in lists.

---

## 19. Quality: tests, CI and gates

### 19.1 Tests

- **Unit:** the shared core (nightly update including bad-signature, bad-schema and rollback cases, capability engine, formatting of dates, money and direction, validation). Coverage target 80% for the core.
- **Contract:** the generated client against the platform's `openapi.yaml`. A recorded-fixture test runs for every route the app calls. The build fails if the app calls a route not in the contract.
- **UI:** Compose UI tests and XCUITest for the journeys in section 14, in English and Arabic, at 100% and 200% text size.
- **Accessibility:** automated checks (Android Accessibility Test Framework, XCUITest audits) plus a manual screen-reader pass per release.
- **Device runs:** the platform's guardian device test script (`docs/uat/GUARDIAN-MOBILE-DEVICE-RUN.md`) on real phones before any store release. This is an owner action.

### 19.2 CI

- GitHub Actions minutes are paid and shared across the owner's repositories. To protect them:
  - Open PRs as drafts; CI skips drafts.
  - Use `concurrency` with `cancel-in-progress`.
  - Cache Gradle and dependencies.
  - Keep artifact retention short.
  - Add no scheduled workflows. The nightly update runs inside the app, not on Actions.
- Run the full local checks before marking a PR ready, then mark it ready once.

### 19.3 Gates (all must pass)

- Kotlin lint and detekt (or ktlint); SwiftLint for the iOS UI.
- **Name gate:** fail if the decoded word from `YWxlZmJhc2U=` appears, case-insensitive, in any tracked file, path, branch name or commit message of the PR.
- **Secret scan:** gitleaks or similar, with no allowlist for real keys.
- **Palette gate:** UI colours only from the token file.
- **Strings gate:** no hard-coded user-facing strings; English and Arabic keys equal.
- **No-AI gate:** fail if the app's dependencies include an AI or LLM SDK, or the source or config holds an AI provider endpoint or key.
- **Privacy gate:** none of these may be added without an owner-approved decision record:
  - analytics or ads SDKs;
  - `INTERNET`-using libraries;
  - permissions beyond camera, photos, notifications and biometrics.

---

## 20. Release and stores

- **Google Play first, then the Apple App Store.**
  - Google Play uses the owner's existing developer account.
  - The Apple account and its enrolment are handled by the owner in person.
  - Any fee, enrolment, vendor or publishing step is the owner's decision. Ask; never do it for them.
- **Signing:** Play App Signing; the owner keeps the upload key. iOS signing certificates belong to the owner. Neither is ever committed.
- **Tracks:**
  - internal testing, then closed testing with a pilot school, then production;
  - TestFlight, then App Store.
- **Store listing:**
  - STARUCATION wording, screenshots from the made-up demo schools only. Never real schools, real people or real pupil data.
  - Data-safety and privacy labels completed truthfully from section 11.
- **Versioning:** semantic version plus build number. The app sends `appVersion` at device registration. A minimum supported version comes from the platform when it offers one.
- **No release without:**
  - all gates green;
  - the device run done;
  - the owner's explicit "release" for that version.

---

## 21. Delivery plan (first pass; re-forecast as work merges)

Every milestone is built production-ready against the real contract, with its demo-mode data added in the same PR, so the app can be shown to customers at every stage. Screens whose API is not yet open to the app token are finished and tested against contract fixtures, then switched on in real mode when the platform adds the route.

| Milestone | Content | Depends on |
|---|---|---|
| Demo mode (runs alongside M1 onward) | "Explore a demo school" entry, bundled dataset, every journey in section 14 on `DemoSource`, Reset demo | Claude Design screens; the browser demo dataset |
| M0 Foundations | Repo, `docs/PROMPT.md`, decisions, CI with gates, token file from Claude Design, shared core skeleton, generated client | Claude Design tokens |
| M1 Sign-in and shell | Discovery, sign-in, two-step, refusal screens, top bar with theme menu, bottom bar per role, settings, sign-out, Today shell | Contract v1 (exists) |
| M2 Notifications and push | List, read, badges, FCM registration, push refresh | Contract v1; owner sets Firebase for live push |
| M3 Guardian everyday | Calendar, child view, homework, attendance, grades, documents, forms, slips, fees (view) | APIs needed #1, #2, #5 |
| M4 Staff everyday | Approvals inbox, expense claims, leave, HR self-service, e-signature | APIs needed #1, #8, #10 |
| M5 Teacher everyday | Classes, attendance taking, homework setting and review, grade entry, messages | APIs needed #1 |
| M6 Payments and signing | Hosted checkout return, signing with step-up | APIs needed #8, #9 |
| M7 Students | Student mode | APIs needed #3, an owner decision |
| M8 iOS | SwiftUI on the shared core, TestFlight | M1 to M6 on Android |
| M9 Launch | Store listings, device runs, owner release | Owner; platform production enablement (#4) |

Android work on M1 and M2 can start at once on today's contract. Each later milestone starts the day its APIs appear in the platform contract.

---

## 22. Working rules for every development session in the mobile repository (Claude Code or a person)

- Nothing in the repository may require Claude to build, test, release or run the app. Any Kotlin or Swift developer must be able to take over from `README.md` and `docs/RUNBOOK.md` alone.

- One work item per session. Start from `docs/HANDOFF.md`. The closing session updates it in the same PR: current work, open PRs, owner actions, next items. Keep it under 80 lines.
- Branches: feature branches only. Never push to `main`. Open PRs as drafts, then mark them ready once local checks pass. The owner (or the owner's chosen reviewer) merges.
- Security-sensitive changes get an independent review (a separate reviewer agent or person) before merge, recorded in the PR. These include:
  - sign-in, tokens and storage;
  - payments and signing;
  - push;
  - permissions;
  - the name gate and CI.
- At most 3 fix attempts per failing check, each with a new stated hypothesis. Then mark it Blocked in `docs/HANDOFF.md` and tell the owner.
- Search first, then read only what you need. Keep long command output in files and report summaries.
- Messages to the owner are short and plain, with no icons. Send them only when something is ready for review or a decision is needed. Detail goes in the PR.
- Plain, short writing everywhere. No hype, no emoji.

---

## 23. Definition of done (every PR)

- It does what its item says, against the real contract, with no placeholders, mock data in production code, TODOs or disabled checks.
- Tests added for the change, all green locally:
  - unit tests;
  - contract tests;
  - UI tests in English and Arabic where screens changed.
- Accessibility checked: names, focus, contrast, 200% text.
- The name gate, secret scan, palette, strings and privacy gates pass.
- Decisions recorded in `docs/DECISIONS.md`; `docs/APIS-NEEDED.md` and `docs/TRANSLATION-PLAN.md` updated if affected.
- `docs/HANDOFF.md` current.

---

## 24. Owner decisions this prompt relies on, and open questions

### Relied on

- Native Android in Kotlin first, then iOS. PWA dropped.
- App ID `com.starucation.app`. Play App Signing; the owner keeps the upload key.
- A separate mobile repository; the platform repository is read-only for app work.
- FCM, and APNs through FCM, are approved vendors. The owner alone sets their secrets.
- The earlier platform name never appears in the app or anything around it.
- Theme choice as a top-bar dropdown that applies at once (2026-12-03).
- No school from the platform's database is ever shown publicly, including to an app user before sign-in. Store screenshots and marketing use the made-up demo schools only (2026-12-03).
- iServ is a benchmark, not a limit and not a design to copy.
- Build the entire app now, production-ready. Showing it to customers as a prototype before go-live is a business decision, not a technical one; demo mode is a feature of the production app (2026-12-03).

- No dependency on Claude or any AI service after go-live. The update is built into the app and runs nightly at midnight and on demand (2026-12-03).
- Arabic product name: ستاريوكيشن (2026-12-03).

### Open, for the owner (on the platform side)

1. Students on the app (lifting "students use the web") and its safeguarding policy.
2. Enabling native sign-in on QA, UAT and Production.
3. Store fees and enrolment timing: Google Play account already held; Apple handled by the owner.
4. A crash-reporting vendor (or none).
5. Guardians in chat.

---

End of prompt.
