# Handoff

Updated 2026-12-03. Start every session here (docs/PROMPT.md 22). Keep under 80 lines.

## Current work

- Branch `feat/m0-m1-foundations`, draft PR: M0 foundations and the M1 Android shell, plus the demo mode skeleton.
- Shared core (KMP) done and tested: contract v1 client, sign-in flow, discovery, capability engine,
  role navigation, nightly update (Ed25519, schema, no downgrade, atomic apply, rollback), money,
  dates, text direction, push parsing, redaction, PlatformSource, DemoSource with the demo dataset.
- Android: Compose shell with welcome, discovery, sign-in, two-step, refusal screens, Today,
  notifications, More, settings (language, theme, app lock, check for updates, about, sign-out),
  theme dropdown in the top bar, demo picker and demo bar. Secure storage, WorkManager update, FCM service.

## Checks

| Check | Result |
|---|---|
| Shared core tests (62) via `scripts/local-core/run-core-tests.sh` | Executed, all pass |
| Repository gates (name, palette, strings, no-AI, privacy) | Executed, all pass; each also shown to fail on a planted violation |
| Gradle build, detekt, Android lint, Compose UI tests | Not executed: the build session had no Android SDK and no Maven access. First CI run on the PR is the first real build |
| Secret scan (gitleaks) | Not executed locally; runs in CI |
| Accessibility checks, device runs, Arabic and 200% UI passes | Not executed |
| Independent security review (reviewer agent) | Executed: 12 findings; 11 fixed in this PR, rest listed in docs/SECURITY.md |

## Unverified contract details (check against the platform's `docs/mobile/openapi.yaml`)

- Notification item fields (`id, title, body, createdAt, read, link`) are assumed.
- Second-step failures: any 400/401/422 is treated as a wrong code; expiry is tracked client-side.
- `user` object in the second-step answer assumed to match `/me`'s `user`.
- More list order is a placeholder until `lib/navigation/navigation.ts` is read.

## Blocked or waiting

- Platform repository read access was refused in this session. Needed for: openapi contract test,
  wording catalogues, glossary, brand files, fonts, browser demo dataset (APIs needed #17).
- Fonts: copy Plus Jakarta Sans, Nunito, Noto Sans Arabic (and Cinzel, Playfair Display for the
  lockup) OFL files into `androidApp/src/main/res/font`, then switch `StarFonts` to them.
- `assetlinks.json` and `apple-app-site-association` on starucation.com (owner, website).

## Owner actions

1. Approve or adjust D-001 to D-026 in `docs/DECISIONS.md` where marked or where you disagree.
2. Grant the build session read access to the platform repository.
3. Pass `docs/APIS-NEEDED.md` to the platform team (P0: #1, #2, #5, #15, #17; owner decisions #3, #4).
4. When ready: Firebase project and `google-services.json`; bundle signing keys from the platform.
5. Review and merge the draft PR once CI is green.

## Next items, in order

1. Fix anything the first CI run finds (versions chosen offline, D-018). Add a contract test that
   checks `ContractV1.routes` against the platform's `openapi.yaml`.
2. Fonts and the Claude Design token and component pass (Part A); replace placeholder layouts.
3. M2: notification badges on the launcher, FCM registration end-to-end, push refresh on device.
4. Demo screens for the section 14 journeys (sign slip, pay, submit homework, attendance in 20 s,
   expense claim, approvals, raise a concern) on `DemoSource`, built against contract fixtures.
5. Offline cache (section 18), rooted-device warning, FLAG_SECURE helper for M3 screens.
6. iOS (M8) after M1 to M6 on Android.
