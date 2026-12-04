# APIs needed from the platform

The platform team's queue for the app (docs/PROMPT.md 7.3), kept in step with the platform's
design note MOBILE-API-2 (`docs/design/MOBILE-API-2.md`, platform PR #770, read on 2026-12-03).
Each row names the MOBILE-API-2 step that answers it. The app is built against those shapes;
when a step lands in the platform's openapi.yaml, the capability answer switches its screens on.

Status words: **Matches** (the app is built to the design as written), **Differs** (the app needs
something the design does not say, or says otherwise), **Open** (an owner or coordinator decision).

| # | Need | Priority | MOBILE-API-2 | Status |
|---|---|---|---|---|
| 1 | Everyday feature APIs open to the app token, per role, in versioned steps | P0 | Decisions 1 to 3; steps 1.2 to 1.6 | Matches. The app wants the steps in the design's order: 1.2 family, 1.3 staff approvals, expenses, leave and signing, 1.4 teacher, 1.5 payment return, 1.6 uploads |
| 2 | Capability endpoint | P0 | Decision 4; step 1.1 | Matches the shape `{contract{version, steps}, minAppVersion, role, features{key:{read,write}}, stepUp, uploads, school{name, timeZone, locale, currency}}`. **Differs:** the feature key names (`NATIVE_FEATURES`) are not listed yet. The app expects these keys: `today, notifications, messages, chat, announcements, calendar, timetable, homework, attendance, grades, documents, forms, policies, signatures, send_for_signature, fees, expenses, expense_approvals, leave, hr, safeguarding_raise, safeguarding_handle, approvals, reports, classes`. Please confirm or send the real list |
| 3 | Students on the app (lift `student_web_only`) | P0 | Out of scope (Q4) | Open, owner decision |
| 4 | Native sign-in on QA, UAT and Production | P0 | Out of scope (Q0) | Open, owner decision. Until then every native route answers 404 outside Dev, and release builds (app.starucation.com) cannot sign in |
| 5 | School discovery without enumeration | P0 | Decision 5; step 1.8 | **Differs: no longer needed by the app.** Owner decision of 2026-12-03: the app talks only to fixed hosts (app.starucation.com; the Dev host in Dev builds) and never takes a host from a link, invitation, QR code or lookup answer; no school name or list before sign-in. Decision 5a (fixed allowed origins) already matches. The short code, QR and lookup route of step 1.8 can be dropped for the app, unless the platform wants them for the web |
| 6 | Native two-step set-up and password change | P1 | Decisions 6 and 7; step 1.7 | Matches. Until 1.7, the app shows v1's refusal screens and opens the website |
| 7 | Session renewal bound to the device | P1 | Decision 8; step 1.9 | Matches. Waits for the owner's answer to Q6 |
| 8 | App-safe step-up | P1 | Decision 9; step 1.1 | Matches (`POST /api/v1/mobile/step-up`, 403 `step_up_required`, repeat once) |
| 9 | Fee checkout returning to the app | P1 | Decision 10; step 1.5 | Matches. **Differs:** decision 10 returns through a verified app link on starucation.com. The app removed its App Link handling under the owner's fixed-host rule; the return link must carry only an opaque checkout reference that the app then checks against the fixed host (`GET fees/checkout/{ref}`), never a host or amount. App Links come back in step 1.5 for that path only |
| 10 | Upload from the app | P1 | Decision 11; step 1.6 | Matches (4 MB a file, 5 files, PDF/JPEG/PNG/WebP, HEIC to JPEG, 2,048 px, metadata removed in the app) |
| 11 | Notification links as app routes | P1 | Decision 12; step 1.1 | Matches (`route: {screen, id?} | null`) |
| 12 | Guardians in chat | P2 | Not in the steps | Open, product decision |
| 13 | Devices list | P2 | Not in the steps | Open |
| 14 | Payslips, report cards, transport, library, cafeteria | P2+ | Not in the steps | Open |
| 15 | Signed app config for the nightly update | P0 | Decision 16; step 1.1a | Matches, built in the app (docs/DECISIONS.md D-034). **Differs, needs an answer:** (a) the encoding of `sig` (the app reads base64url and plain base64); (b) the exact shape of `brand` (the app accepts a flat object of `--star-*` names to `#RRGGBB`); (c) the `env` values per environment (the app defaults to `dev` in Dev builds and `production` in release builds); (d) the demo file's path and whether it is served with the bundle on the public prefix. The app needs the exported public keys (`current` and `next`) per environment as build configuration |
| 16 | Config changed push | P1 | Decision 17; step 1.1b | Matches (topic `config-<env>`, data `{kind:"config", v:"1"}`, 0 to 10 minute wait) |
| 17 | Demo dataset in API shapes | P1 | DEMO-LIVE-3 follow-up DEMO-MOBILE-DATA | Open. The app copies `buildDemoDataset` output today; `lib/demo/api-shapes.ts` would let demo screens use the same parsers as real ones |
