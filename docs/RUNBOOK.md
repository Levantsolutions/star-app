# Runbook

For a person operating the app. Nothing here needs Claude or any AI service.

## GitHub settings

All builds run in GitHub Actions. Claude does the GitHub work (PRs, merges, workflow runs, settings); the owner
does nothing in GitHub. Where GitHub refuses an action, Claude reports the exact refusal and stops on that step.

**star-app is public** (owner decision, 2026-12-04). What that means:

- **Actions minutes:** standard GitHub-hosted runners are free for public repositories. The cost rules stay
  (manual only since D-124, cancel-in-progress, caches, short artifact retention, no schedules, no macOS).
- **Run logs and artifacts are public.** Anyone can read run logs, and anyone signed in to GitHub can download
  artifacts while they are kept. So the Dev host is masked in the Dev APK run's log, and the Dev APK is kept 1 day.
- **Docs are public.** This repository names platform features, not platform internals; details of the platform
  and of planned work live in the platform's own repository.

**What the workflows need**

| Setting | Where | Needed by |
|---|---|---|
| Dev host: the repository variable `DEV_BASE_URL` (`https://` plus the host name, lower case, no path, no trailing slash), set once by the owner under Settings, Secrets and variables, Actions, Variables. The run's optional `dev_host` input overrides it for one run | Owner, once | Dev APK. Never committed; masked once read, though GitHub may print it once in the run log, which only people with access to the repository see |
| Workflow token may write contents | Granted per job in the workflow file (`contents: write` on "Import fonts", push of its branch only) | Import fonts |
| "Allow GitHub Actions to create and approve pull requests": **off** | Settings, Actions, General | Nothing: workflows push a branch and the PR is opened by the operator, so no workflow can approve a PR |

The Dev host is inside every Dev APK. PR builds never receive it. Without it, a Dev build reaches no server
(`dev-host-not-set.invalid`), never production.

Dev has login protection at its edge on purpose, so a Dev APK's calls to the Dev host are refused there until
the platform provides an access path for the app (docs/APIS-NEEDED.md #18). The app then shows "Can't reach the
school service. Try again later." Until then, test with "Explore a demo school"; a Dev APK is useful only for
checking install, screens and demo mode.

**Running the workflows**

- **Import fonts** (Actions, Import fonts, Run workflow, branch `main`): downloads the three fonts pinned in
  `scripts/fonts/google-fonts.lock` from the public google/fonts repository, checks each SHA-256 and licence,
  runs the gates and pushes branch `fonts/import-<run>`. Open a PR from that branch; merge when CI is green. To
  move to newer fonts, change the lock file in a PR first (new commit and hashes). No token or secret is needed.
- **Dev APK** (Actions, Dev APK, Run workflow, pick the branch, enter the Dev host): the APK is under Artifacts on the run page for
  1 day. Each run is signed with a new debug key, so uninstall the previous Dev APK first.

## Screenshots

Every screen is drawn on the JVM (Roborazzi on Robolectric, no emulator) at 412 x 915 dp in the light
theme, in English (River School, left to right) and Arabic (the Arabic school, right to left), on a fixed
demo day and time. The reference images live in `androidApp/src/test/screenshots`; CI compares every PR
with them (`verifyRoborazziDebug`) and fails when a screen draws differently.

To record new references for a branch (after an intended change), push its head commit to `record/<branch>`
(`git push origin HEAD:record/<branch>`). The "Screenshots" workflow records the images and commits them to
`<branch>`. CI never starts by itself (manual only, D-124); start it by hand on the branch (Actions, CI, Run
workflow) when a run on GitHub is wanted. The images go into the PR description as
pictures, straight from the branch.

## Build settings

Read by the Gradle build from environment variables (in GitHub Actions) or, for a developer, `local.properties` (never committed).

| Name | Where | Used for |
|---|---|---|
| `STARUCATION_DEV_HOST` | Set by the Dev APK workflow from its `dev_host` input (or the optional secret) | Dev builds only: the Dev host, `https://<host>`. Never committed |
| `STARUCATION_DEV_CONFIG_ENV`, `STARUCATION_DEV_CONFIG_KEYS` | Repository variables, optional (public values) | Dev builds: app-config environment name (default `dev`) and pinned keys |
| `STARUCATION_CONFIG_ENV`, `STARUCATION_CONFIG_KEYS` | Variables of the `release` environment | Release builds: environment name (default `production`) and pinned keys (current and next). A release build fails when the keys are missing or malformed |
| `STARUCATION_DEMO_ENABLED` | Build setting | `false` hides "Explore a demo school" |
| `STARUCATION_VERSION_NAME`, `STARUCATION_VERSION_CODE` | Release workflow | Version, from the tag and run number |
| `UPLOAD_STORE_*`, `UPLOAD_KEY_*` | Secrets of the `release` environment | Upload key for release builds |
| `STARUCATION_FCM_PROJECT_ID`, `STARUCATION_FCM_APP_ID`, `STARUCATION_FCM_API_KEY`, `STARUCATION_FCM_SENDER_ID` | Secrets of the `release` environment, optional | Release builds: the Firebase app for `com.starucation.app`, for the silent config push only (D-103). All four or none; without them the build has no push |
| `STARUCATION_DEV_FCM_PROJECT_ID`, `STARUCATION_DEV_FCM_APP_ID`, `STARUCATION_DEV_FCM_API_KEY`, `STARUCATION_DEV_FCM_SENDER_ID` | Repository secrets, optional | Dev APK builds: the same for `com.starucation.app.debug` (its own app ID) |

**Config keys are public verification keys only.** Both `..._CONFIG_KEYS` settings hold Ed25519 public keys
written `kid:epoch:base64` (32-byte keys), comma-separated. No private key may ever be in the app, this
repository, or GitHub variables or secrets; the platform signs and keeps its private keys. The platform does not
publish these keys yet, so these settings stay empty for now (docs/HANDOFF.md, Blockers).

Release builds always talk to app.starucation.com; no setting changes that.

**Config push values (D-103).** The owner creates them in the Firebase console, never in this repository: one
Firebase project may serve both builds; register two Android apps, `com.starucation.app` and
`com.starucation.app.debug`, and copy each app's project ID, app ID (`1:...:android:...`), Web API key and sender ID
(project number) into the secrets above. Restrict the API key (Google Cloud console) to those two Android packages
and to the Firebase Cloud Messaging and Firebase Installations APIs. Do not download or commit `google-services.json`
(the privacy gate fails on it); no Google services Gradle plugin is used. Nothing else in Firebase is turned on. The API key is not a secret (it ships inside the app), but it stays out of this
public repository and must be restricted as above. `ci.yml` passes the release secrets only to the release job (tags only) and `dev-apk.yml` passes the Dev ones only to
its build step (D-104); PR builds and the record run get none, so their push stays off.
The platform sends `{ kind: "config", v: "1" }` as a data message (no notification block) to the topic
`config-<environment>`, for example `config-dev` or `config-production`.

## Build, test, release (Android)

1. `.github/workflows/ci.yml` (gates, secret scan, detekt, unit and contract tests, Android lint, debug build, merged-manifest permissions) runs only when started by hand (Actions, CI, Run workflow) or by a `v*` release tag; never by itself on a pull request (owner, 2026-12-22, "Approve manual only"; D-124). The same checks are run locally before a PR (docs/HANDOFF.md).
2. UI tests on a device or emulator (`:androidApp:connectedDebugAndroidTest`), once in English and once in Arabic, each at 100% and 200% font size. Not in CI yet.
3. Run the platform's guardian device test script on real phones (owner action).
4. Release: create a `v0.1.0` tag from the GitHub web UI (**Releases**, **Draft a new release**, **Choose a tag**, type `v0.1.0`, **Create new tag**, **Publish release**). CI builds a signed app bundle from the tag.
5. Upload the bundle to Google Play internal testing, then closed testing with a pilot school, then production. Publishing is the owner's decision each time.

## Dependency locks and the vulnerability check (D-149)

- Every resolved dependency is locked in `gradle.lockfile`, `androidApp/gradle.lockfile`, `shared/gradle.lockfile`,
  `baselineprofile/gradle.lockfile` and `settings-gradle.lockfile`. A build that would resolve a different version
  fails. After any version change in `gradle/libs.versions.toml`, rewrite them in the same PR:
  `./gradlew resolveAndLockAll --write-locks --no-configuration-cache`, then review the lockfile diff.
- `scripts/gates/osv_gate.py` (run by `run_all.sh`) scans what the release app ships (the release runtime classpath)
  with OSV-Scanner v2.7.1 in offline mode and fails on any known vulnerability there; build and test tooling is only
  counted. Install the scanner once per session, outside the repository:
  `GOBIN=$HOME/tools go install github.com/google/osv-scanner/v2/cmd/osv-scanner@v2.7.1`. Without it the gate says it
  was skipped. The report is read first, whatever the exit: a vulnerability it lists fails. Otherwise, exit 1 (vulnerabilities
  found) with none readable is a report that cannot be trusted and fails in every mode; at any other exit, exit 0
  included, a report that cannot be read, or any part of it not of the expected shape, is a scan that did not run:
  skipped by default, and a failure only with `OSV_STRICT=1`, as every release or test build runs (D-243, D-247). The database comes from OSV's public bucket (osv-vulnerabilities.storage.googleapis.com); no paid
  service, and nothing is sent.
- CI's gates job runs the same scan in the pinned container (`ghcr.io/google/osv-scanner:v2.7.1@sha256:a70f...`),
  after the secret scan. CI stays manual only (D-124).
- A finding in what ships: upgrade the library (a library version change, which needs approval) or record why it does
  not apply, in a decision, before release.

## Rotating keys

- **App-config keys:** the app pins the platform's `current` and `next` key per environment, each with the epoch it signs; a key can sign only its own epoch. Activating `next` on the platform starts the next epoch, which every app accepts at once, whatever an older key signed. The following app release pins the new pair (`next` becomes current, a new `next` is added). If a key is compromised, activate `next` and publish at once; a stored bundle signed by a key the build no longer pins is ignored.
- **Upload key:** follow Google Play's upload key reset; update the four `UPLOAD_*` secrets.
- **Push:** none in the app (D-061). Notifications and Today refresh when the app opens and on pull to refresh.

## Nightly update

- Runs once a night after local midnight (plus up to 60 minutes), at launch or foreground when the last success is over 24 hours old or the config in use has expired (at most every 30 minutes), on pull to refresh on Today when signed in, 0 to 10 minutes after a "config changed" push (builds with the push values only, D-103), and from Settings, "Check for updates now".
- A config that is unsigned, signed with an unknown key or a key of another epoch, older, expired, rolled back or of an unknown schema is discarded; the last good config stays. A held config past its expiry stays in use, shown as out of date in Settings, and the update retries at a start or a return to the foreground, at most every 30 minutes, until a newer one arrives (D-114).
- If the app fails to start twice after an update, it goes back to the previous config by itself and never reapplies that version.
- Settings, About shows the last update time and the config version in use.

## Feature kill switches

Publish an app config whose `kill` object sets a feature to `false` (for example `"fees": false`). The
feature is hidden at the next update; a switch can only hide, never grant. Publish again without it to restore.

## Incidents

1. **Sign-in broken for everyone:** check native sign-in is enabled on the environment (routes answer 404 when it is not). The app says signing in from the app is not available here yet.
2. **A bad app config went out:** publish a corrected one (higher `seq`). Devices that fail to start twice roll back on their own and never reapply that version.
3. **A feature misbehaves:** add it to the `kill` object of the app config and publish.
4. **Suspected token leak:** ask the platform to revoke sessions for the account; sign-out on any device also ends every session of the account.
5. **Sign-in or loading shows "Can't reach the school service":** something in front of the platform (its edge protection, a proxy or a captive portal) answered instead of the platform. Sessions are kept and no sign-in attempt is used up. Check the environment's edge settings with the platform team, or the person's network.
6. **Push flood or wrong push content:** the app ignores any push that is not exactly the content-free format; disable sending on the platform.

## Making a test build (Dev APK)

Before any test build or release, run `OSV_STRICT=1 scripts/gates/run_all.sh` with OSV-Scanner installed and record
its output: CI is manual only, so this local run is the vulnerability check, and strict mode fails if the scan did not
run (D-151). The gates read text as UTF-8: the name gate fails any tracked text file that is not UTF-8 or holds
a NUL character, and the other gates rely on it for what they do not read themselves (D-243, D-246). They read the
index, not the working tree, so stage an edit before running them; with no argument `run_all.sh` checks the commit
messages of `origin/main..HEAD`, and `scripts/gates/run_tests.py` runs every gate test module, naming each failing or
skipped test (with `OSV_STRICT=1` a skipped test fails) (D-270).

Started by hand only, never on a push or merge (CI minutes). Needs the repository secret `TEST_SIGNING_SEED` (a long random value, set once by the owner): every test build is signed with the same test-only key derived from it, so a new build installs over the last (D-067). The run prints the signing certificate's SHA-256 fingerprint, which is the same on every build. Actions, Dev APK, Run workflow, branch main, leave the Dev host empty (it comes from `DEV_BASE_URL`). The build is numbered 0.1.0-dev.<run number>; the artifact `starucation-0.1.0-dev.<run number>` is kept 1 day. The same number shows on the app's welcome screen, in its Settings and under the phone's Settings, Apps, STARUCATION.
