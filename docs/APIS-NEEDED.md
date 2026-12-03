# APIs needed from the platform

The platform team's build queue for the app, ordered by user value (docs/PROMPT.md 7.3). The
owner passes this to the platform team. When a route appears in the platform's mobile contract,
the app's capability check switches the matching screens on without an app release.

Items marked "Proposed shape" describe what the app is built against today. The platform decides
the final shape; the app follows it.

| # | Need | Why | Priority | Status / proposed shape |
|---|---|---|---|---|
| 1 | Open the everyday feature APIs (prompt section 6) to the app token, per role, one contract version at a time | The whole app | P0 | Suggested order: notifications deep links (#11), calendar, child view and family week, homework, timetable, messages, forms and slips, e-signature, fees and checkout, approvals, expenses, leave, safeguarding raise |
| 2 | Capability endpoint: per user, the modules and actions the app may show, plus school language, zone and theme | No permission guessing in the app | P0 | Proposed shape: `{contractVersion, modules:{allowed[], school[], app[]}, actions[], school:{language, timeZone, theme}}`. Module keys as in `shared/.../capability/Capabilities.kt` |
| 3 | Students on the app (lift `student_web_only`) with an age-appropriate, safeguarding-reviewed policy | The owner requires students on the app | P0, owner decision | App shows the "Students use the web for now" screen today |
| 4 | Native sign-in enabled on QA, UAT and Production | Going live | P0, owner decision | Native routes answer 404 outside local, CI and Dev |
| 5 | School discovery that does not leak which schools or accounts exist: invitation link or QR with the school address, and lookup by school short code | A parent must not need to know a URL | P0, security | Today the app can only check that an address answers like a STARUCATION school, which any server can imitate; it shows the host and a warning instead. Proposed link: `https://starucation.com/app/join?school=<https address>`. Short code: returns only the shared sign-in address. The site must host `assetlinks.json` and `apple-app-site-association` |
| 6 | In-app two-step set-up and password change (native, with step-up) | Parents onboard on the phone only | P1 | App opens the school website in the system browser today |
| 7 | Session renewal or refresh token, with device binding and revocation | Fewer sign-ins | P1 | |
| 8 | App-safe step-up for consequential actions (approvals, signing, payments) | Platform rules require step-up | P1 | |
| 9 | Hosted checkout that returns to the app through a verified app link | Paying fees from the app | P1 | |
| 10 | Upload from the app (receipts, homework, form attachments) with size and type limits | Expenses, homework | P1 | |
| 11 | Notification deep links into app screens, not web paths | Today `link` is a web path | P1 | Proposed: add `{module, id}` to each notification item |
| 12 | Guardians in chat where the school allows | Parent-teacher contact | P2, product decision | |
| 13 | Devices list: see and revoke my signed-in devices | Account safety | P2 | |
| 14 | Payslips, report cards, transport, library, cafeteria | Breadth versus the benchmark | P2 and later | Report cards first, then transport |
| 15 | App-config endpoint for the nightly update: signed, versioned bundles for minimum app version, contract version, wording, brand tokens, demo dataset, notices and kill switches. Public parts carry no school or personal data | The app updates itself without a store release or any AI service | P0 | Proposed route: `GET /api/v1/mobile/app-config/{app-config, strings, brand, demo}` on the platform's public address. Envelope: `{kind, schema, version, keyId, payload, signature}`, Ed25519 over the payload bytes (D-012). Payload shapes in `shared/.../update/Payloads.kt` |
| 16 | Content-free "config changed" silent push when a new bundle is published | Urgent updates before the next midnight | P1 | Proposed data: `{kind:"config", v:"1"}` |
| 17 | Read access for the mobile build to `docs/mobile/openapi.yaml`, the wording catalogues, brand files and fonts | Contract tests and catalogue alignment | P0 | The build session could not read the platform repository (docs/HANDOFF.md) |
