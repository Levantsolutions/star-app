# APIs needed from the platform

What the app needs from the platform, by feature name. The details of each request are kept with
the platform team, which matches this list against its own mobile API design. Numbers stay stable.

Reconciled against mobile API contract v1 at platform main d01bba0 (2026-12-12). Status is
**Built** (the contract serves it; routes named), **Partial** (what is still missing) or **Open**.
Routes are under `/api/v1/mobile/` unless written in full.

| # | Feature | Priority | Status |
|---|---|---|---|
| 1 | Everyday features open to the app, by role | P0 | **Partial.** Guardians (step 1.2): `family/overview`, `family/children/{id}`, `family/week`, `family/notices`, `calendar`, `timetable`, `announcements`, `events`, `events/{id}`, `events/{id}/reply`, `forms`, `forms/{id}`, `forms/{id}/slip`, `fees`, `inbox`. Staff (1.3): `expenses`, `leave`, `leave/calendar`, `school/family-notices`, `events/fee-reviews`, `events/{id}/fee/review`, `signing`, `signing/{id}`, `signing/{id}/document`, `signing/{id}/sign` (core in 8c-1, screens in 8c-2). Teachers (1.4): `teacher/classes`, `teacher/roster`, `teacher/attendance`, `teacher/assignments`, `teacher/grading-queue`, and `inbox`. Missing: calendar, timetable and announcements for staff; marking and authoring (web only); raise a concern; homework photo hand-in |
| 2 | Capability answer (what each person can see and do) | P0 | **Built.** `capabilities` (features by key, step-up window, upload limits, school time zone, locale and currency) |
| 3 | Students on the app | P0 | **Partial.** `pupil/overview`, `pupil/work`, `pupil/progress`, `pupil/timetable`, on local, CI and Dev only behind the platform's pupil test switch. Pupils beyond testing remain an owner decision |
| 4 | Native sign-in beyond Dev, switched per environment | P0 | **Partial.** The per-environment switch exists on the platform, off by default; QA, UAT and Production wait for the owner |
| 5 | School discovery | | Withdrawn: the app uses fixed hosts |
| 6 | Two-step set-up and password change in the app | P1 | **Built.** `/api/auth/native/two-step/enrol`, `/api/auth/native/two-step/confirm`, `/api/auth/native/password` (temporary password), `account/password`, `account/recovery-codes` |
| 7 | Session renewal | P1 | **Open.** Planned as step 1.9; waits for an owner decision |
| 8 | Step-up for sensitive actions | P1 | **Built.** `step-up` (authenticator or recovery code, 5-minute window; a 403 `step_up_required` is repeated once) |
| 9 | Fee checkout that returns to the app | P1 | **Built.** `fees/checkout` (step-up, `Idempotency-Key`) and `fees/checkout/{ref}`. The verified-link files on starucation.com are the owner's to publish; until then the return opens the website |
| 10 | Uploads from the app | P1 | **Partial.** `expenses/receipts` and `PATCH expenses/{id}`, and attachments on the `inbox` send (a reply, and a new message to people and groups from `inbox/recipients`, D-119). Missing: homework photos and concern attachments |
| 11 | Notification links that open app screens | P1 | **Built.** `route` on each notification (step 1.1) |
| 12 | Guardians in chat | P2 | **Built.** `chat`, `chat/{id}`, `chat/{id}/block` (guardians only; staff keep the web) |
| 13 | Devices list | P2 | **Open** |
| 14 | Payslips, report cards, transport, library, cafeteria | P2+ | **Open** |
| 15 | Signed app config for the nightly update, with its public verification keys | P0 | **Built.** `/api/public/app-config`. The signing keys (public keys to pin) are the owner's to create |
| 16 | Config-changed push | P1 | **Open.** Planned as step 1.1b |
| 17 | Demo data in the app's API shapes | P1 | **Open.** The config's `demo` stays null until its step ships |
| 18 | Dev access for the native app | P0 for testing against Dev | **Open.** A Dev address the app can reach waits for the owner |
| 19 | Me.schoolId (or a contract promise that user ids are unique across the platform) | P1 | **Done in the contract (train 61, MOBILE-USER-ID-SCOPE) and on the app (D-199):** every on-phone key is (schoolId, id); the earlier key stays while an answer has no schoolId. Before: the app keyed an account's kept work, offline copy and checkouts by platform, person id and school name (D-131, D-132). User.id is a cuid on platform main, but the contract does not promise uniqueness across schools, and the per-school database work is landing |
| 20 | Single-session sign-out route | P2 | **Open.** The native sign-out ends every session of the account, so ending one exposed token (D-139) also signs out the person's other devices; a route that ends only the given token would narrow this |
