# Handoff (current state, 2026-12-09)

## Where things stand
- **main:** b0196c9, Step B2 (#28). Latest test build: **0.1.0-dev.8**, made from b0196c9 in Dev APK run 48431394441 (artifact `starucation-0.1.0-dev.8`, kept 1 day).
- **Open PRs:** none. Merged on 9 Dec: #25 four languages, #26 colour, #27 layout, #28 Step B2, and this handoff PR.
- **Not started:** Step D, the artwork. Nothing from it is on any branch.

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
- **Badges:** one shape. White with the tile's colour on bright tiles; blue with a white number on staff tiles and the header (3:1 shape, 4.5:1 number, tested).
- **Approvals:** expense claims appear only with the expense-approval permission. The list, the decision and the waiting count follow one rule (demo, tested).
- **Earlier work:**
  - Demo journeys: signing, fees, approvals, attendance, homework photo, expense claim, raise a concern (D-065).
  - Test signing for test builds (D-067). The build number is shown in the app.

## Platform contract
- The app targets **mobile API contract version 1**: the platform repository's `docs/mobile/API-CONTRACT.md` and `openapi.yaml` (`info.version: "1"`), read at platform commit c6d4e99. `ContractV1` (shared/.../api/Contract.kt) holds its routes:
  - native sign-in, second step and sign-out;
  - `/api/v1/mobile/me`;
  - notifications list and mark-as-read;
  - device put and delete.
- Native sign-in exists only on local, CI and Dev. On Dev, sign-in shows "Can't reach the school service" (503) until the owner's app-config key exists; do not work around it.
- The features the app still needs are listed by name in docs/APIS-NEEDED.md.
- Real mode shows "not available" until each route exists.

## CI, screenshots, test builds
- **CI** (`ci.yml`): runs on pull requests (not drafts) and `v*` tags, never on pushes to main (owner, 9 Dec). It runs the gates, then lint, detekt, the unit and screenshot-verify tests and a debug build. No macOS or iOS jobs.
- **Screenshots** (`screenshots.yml`): force-push the head to `record/<branch>`; the bot commits PNGs to `<branch>`.
  - Check that the bot commit holds only PNGs in androidApp/src/test/screenshots, and give the count.
  - Then add a commit on top so CI runs on the head. Never approve workflow runs yourself.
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
- **Local checks:** `bash scripts/gates/run_all.sh` and `bash scripts/local-core/run-core-tests.sh`.

## Known issues
- **Maven Central rate limits** (HTTP 429) sometimes fail CI or screenshot runs on a download. Re-run the failed job (`gh run rerun <id> --failed`).
- **detekt TooManyFunctions** (threshold 25): DemoSource and ShellModel are at the limit. Use properties or move code out.
- **Session GitHub access:** pull requests and merges work through the REST API. GraphQL, artifact downloads and the Actions secrets and variables APIs are refused.
- **Device checks not run here:**
  - D-065: hardware copy and cut keys, TalkBack copy, and phone lock with the app in the background;
  - the language switch also showing in Android Settings;
  - edge to edge on Android 15.

## Next steps
1. **Owner:** check dev.8 on an Android 15 phone. Top and bottom bars in English and Arabic, light and dark, on the welcome, sign-in, guardian home and principal home screens.
2. **Step D (owner's spec):**
   - Welcome picture: the same school drawing, with the STARUCATION mark merged in (on the flag or above the door), as a vector in the v3 palette.
   - App icon redesign: adaptive icon with separate foreground and background layers; the star and folio inside the 66 dp safe zone, with no tile inside the tile; a monochrome layer; an opaque iOS set at every size.
   - Show the icon on light and dark home screens in the PR.
   - One PR, with before/after sheets.
3. **Store publishing only after the owner's approval.** First the native language reviews, and making star-app private before any release key is created.

## Standing rules (owner)
- **Repositories:** change only star-app; the platform repository is read-only. Its earlier internal name, and the Dev host, never appear in files, branches, commits or PR text.
- **Pull requests:**
  - No direct commits to main. One PR per step, with before/after screenshots (light and dark, EN and AR).
  - Merge nothing without the owner's yes, squash-merged pinned to the head that was approved.
- **Additions:** no new library, permission, network call or personal data without asking.
- **Child safety:** no analytics, crash reporting, push service or Firebase until approved. No pupil names in logs, notifications or file names. Demo data only.
- **The repo is public:** never commit secrets, keystores or tokens. Stop and ask before any release signing key.
- **Arabic:** follow the platform glossary: العائلة, تحميل, تصدير, ستاريوكيشن, all six plural forms, Western digits.
- **CI cost:** skip drafts, use concurrency, keep artifacts 3 days or less, the timing job only weekly or on request.
- **Report for each PR:**
  - the screen changes;
  - any library, permission, network call or personal data;
  - checks as Executed, Not executed (why) or Failed.
