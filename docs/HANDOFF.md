# Handoff

Updated 2026-12-03 (second session). Start every session here (docs/PROMPT.md 22). Under 80 lines.

## Current work

- PR #1, branch `feat/m0-m1-foundations`: M0 foundations, M1 Android shell, demo mode.
- No direct commits to `main` (D-036). Fixes go on the PR branch.

## Changed in this session (the earlier assumptions, now replaced by the platform's real files)

| Area | Before | Now, from the platform repository (read-only) |
|---|---|---|
| Hosts | Per-school address, discovery screens, invitation link, address check | Fixed hosts only: app.starucation.com (release), Dev host from build config in Dev builds (D-033). Discovery removed |
| Notification fields | Assumed `title, body, read` | `{id, type, body, link, readAt, createdAt}` (API-CONTRACT.md, openapi.yaml) |
| Second step | Any 401 meant wrong code | 401 `restart: true` ends the challenge; other 401 is a wrong code |
| `/me` | `expiresAt` required | `expiresAt` may be null; six roles, no STUDENT |
| Mark read | No answer used | `{ok, marked, unread}`; the unread count is used |
| Device PUT | No answer used | `{ok, expiresAt}` |
| App version | Not sent | `X-App-Version` on every request; 426 shows the update screen (MOBILE-API-2 decision 3) |
| Capabilities | Invented shape | MOBILE-API-2 decision 4 shape; feature keys still to confirm (APIS-NEEDED #2) |
| Nightly update | Four signed bundles, own envelope | One signed app config per MOBILE-API-2 decision 16 (D-034) |
| Demo data | Own stand-in, GBP/JOD | Platform `buildDemoDataset` (CAD, EUR, QAR; Vancouver, Paris, Qatar) plus app-only records (D-035) |
| Wording | Own English and Arabic drafts | Platform catalogue wording where it exists; Arabic checked against GLOSSARY-ar.md (D-038) |
| More order | Placeholder | Family order checked against lib/navigation/navigation.ts; others still to align |
| Fonts | System font | Still system font: the platform's WOFF2 files need `brotli` to convert, not installable in the session. `scripts/fonts/import_fonts.py` does it in one command |

## Checks

| Check | Result |
|---|---|
| Shared core tests (66) via `scripts/local-core/run-core-tests.sh` | Executed, all pass |
| Gates: name, palette, strings, no-AI, privacy, CI | Executed, all pass |
| Independent security review, second round | Executed: 9 findings, all fixed (D-040) |
| Gradle build, detekt, Android lint, Compose UI tests | See the PR's CI run |
| Device runs, accessibility pass, Arabic and 200% text | Not executed |

## Waiting on others

- Platform: feature key list, `sig` encoding, `brand` shape, `env` names and demo path (APIS-NEEDED #2, #15).
- Platform PR #769 (demo dataset) and #770 (MOBILE-API-2) are not merged; the app follows their heads of 2026-12-03.
- Owner: `STARUCATION_DEV_HOST`, `STARUCATION_DEV_CONFIG_KEYS`, `STARUCATION_CONFIG_KEYS` as build configuration; Q0 (native sign-in beyond Dev), Q4 (students), Q6 (renewal).

## Next items, in order

1. Keep CI green; add a contract test comparing `ContractV1.routes` with the platform's openapi.yaml.
2. Run `scripts/fonts/import_fonts.py` where brotli is available and switch `StarFonts`.
3. Step 1.1 screens as the platform ships it: capabilities, step-up, notification routes.
4. Demo screens for the section 14 journeys on `DemoSource`.
5. Offline cache (section 18), rooted-device warning, FLAG_SECURE helper.
