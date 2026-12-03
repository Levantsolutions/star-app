# Decisions

Reversible engineering decisions, recorded as they are made (docs/PROMPT.md 2.5). Decisions that
need the owner are marked "Owner".

| ID | Date | Decision | Why |
|---|---|---|---|
| D-001 | 2026-12-03 | The repository was empty, so `main` got one bootstrap commit (`.gitignore` and a one-line README). All work after that is on feature branches with draft PRs. | A PR needs a base branch. Nothing else goes to `main` directly. |
| D-002 | 2026-12-03 | The brief is committed as `docs/PROMPT.md`. | Section 0. |
| D-003 | 2026-12-03 | Kotlin Multiplatform shared core; Jetpack Compose with Material 3 on Android; SwiftUI on iOS in M8. | The recommended route in section 10. |
| D-004 | 2026-12-03 | Core libraries: kotlinx-coroutines, kotlinx-serialization-json (element tree only, no compiler plugin), Ktor client (OkHttp on Android, Darwin on iOS). | Small, multiplatform, no reflection. Tree parsing gives strict checks with unknown fields ignored. |
| D-005 | 2026-12-03 | Android UI stack: AndroidX core, activity, lifecycle, navigation, Compose BOM, Material 3, icons; JUnit, AndroidX Test, Accessibility Test Framework for tests. | Section 10 and 19.1. |
| D-006 | 2026-12-03 | No DI framework. Dependencies are wired by hand in `AppGraph`. | Few dependencies; keeps the approved list short. Revisit if wiring grows. |
| D-007 | 2026-12-03 | Secure storage: Tink AES-256-GCM with an Android Keystore master key; each value bound to its name; files in `noBackupFilesDir`; backup and device transfer disabled. | Section 10 storage and section 11. DataStore stays approved for non-secret preferences. |
| D-008 | 2026-12-03 | Nightly update: WorkManager periodic work every 24 h, first run after the next local midnight plus 0 to 60 minutes; also run at launch and on foreground when the last success is over 24 h old. | Section 9.2. |
| D-009 | 2026-12-03 | Custom Tabs for hosted checkout and web-only steps (two-step set-up, password change). Never a WebView carrying the session. | Sections 4.3 and 10. |
| D-010 | 2026-12-03 | App lock with BiometricPrompt (strong biometrics or device credential) after 5 minutes in the background. Default on for administrators and staff, off for guardians and students. | Section 11. |
| D-011 | 2026-12-03 | Firebase Cloud Messaging only (BOM + messaging). Analytics collection and the advertising ID are disabled in the manifest; Firebase auto-init is off. The Google services plugin applies only when `google-services.json` exists locally or in CI. | Sections 2.3, 15 and 24. |
| D-012 | 2026-12-03 | Update bundle envelope (proposal to the platform): `{kind, schema, version, keyId, payload(base64), signature(base64)}`, Ed25519 over the exact payload bytes. Kinds: app-config, strings, brand, demo. Pinned keys come from build configuration (current + one rotation). A build with no keys configured ignores all bundles and keeps the bundled copies. | Section 9.3. Signing raw bytes avoids JSON canonicalisation bugs. |
| D-013 | 2026-12-03 | Until the discovery API exists (APIs needed #5), an address is confirmed by an unauthenticated `GET /api/v1/mobile/me` that must answer 401 with a JSON body. No credentials are sent. | Section 8: confirm the address before showing the password field. Uses only a contract route. |
| D-014 | 2026-12-03 | Until the capability endpoint exists (APIs needed #2), real mode shows only what contract v1 serves: Today (notifications only) and Notifications. The proposed capability shape is in `Capabilities.kt`. | Section 4: no permission guessing. |
| D-015 | 2026-12-03 | The demo dataset is a generated stand-in (`scripts/demo/build_demo_dataset.py`) with three fictional schools, one persona per role, and dates stored as offsets from today. It is replaced by the platform's demo bundle when available. | The platform's browser demo dataset could not be read this session. |
| D-016 | 2026-12-03 | Fonts fall back to the system sans-serif until the OFL font files are added to `res/font`. | The platform's `app/fonts/` could not be read and no fonts may be downloaded at run time. |
| D-017 | 2026-12-03 | `scripts/local-core/` compiles and tests the shared core with the Kotlin compiler bundled in Gradle, with a stand-in for kotlin.test. CI uses Gradle. | The build session had no Maven access. |
| D-018 | 2026-12-03 | Library versions in `gradle/libs.versions.toml` were chosen without network access; the first CI run confirms or corrects them. | As above. |
| D-019 | 2026-12-03 | Compose BOM 2025.05.00 (Compose UI 1.8) for autofill content types, so password managers and one-time-code autofill work. | WCAG 3.3.8, section 12. |
| D-020 | 2026-12-03 | Money shows the ISO code with the amount ("GBP 1,234.50", "12,500 JOD" style per locale), never a bare symbol. | Unambiguous across schools and currencies. |
| D-021 | 2026-12-03 | Calendar dates render as day, month word, year ("2 Sep 2026") with month names from the wording catalogue; digits follow the school's numbering. | Section 12. |
| D-022 | 2026-12-03 | Pushes: only `{kind:"notifications", v:"1"}` and the proposed `{kind:"config", v:"1"}` are acted on; anything with other keys is ignored. | Section 15 and APIs needed #16. |
| D-023 | 2026-12-03 | Android permissions: INTERNET, ACCESS_NETWORK_STATE, POST_NOTIFICATIONS, CAMERA, USE_BIOMETRIC. Photos through the system photo picker (no permission). AD_ID removed. | Section 19.3 privacy gate. The two network permissions are the app's own platform access. |
| D-024 | 2026-12-03 | Proposed invitation link: `https://starucation.com/app/join?school=<https address>`, verified App Link only. | Section 8 discovery; to be agreed with the platform (APIs needed #5). |
| D-025 | 2026-12-03 | The HTTP client never follows redirects and never stores cookies. | A redirect could carry the bearer token to another host. |
| D-026 | 2026-12-03 | Release signing reads the upload key from environment variables set by the build service; Play App Signing re-signs. | Sections 2.4 and 20. |
