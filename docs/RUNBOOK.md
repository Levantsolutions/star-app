# Runbook

For a person operating the app. Nothing here needs Claude or any AI service.

## GitHub settings (the owner's only set-up; nothing runs on a computer)

All builds run in GitHub Actions. The "Import fonts" and "Dev APK" workflows appear under the
Actions tab once PR #1 is merged into `main`. Each step below is done in a web browser on github.com.

**star-app is private** (owner decision, 2026-12-04). What that changes:

- **Actions minutes count.** Public repositories run free; private ones use the organisation plan's included
  minutes, then paid minutes. Linux only, at 1 minute per minute; no macOS job (10 times the rate) until the owner
  approves one. Measured on PR #1 (GitHub rounds each job up to a whole minute): CI about 5 billed minutes per
  run (gates 1, build 4), and only for non-draft PRs. Dev APK about 5 minutes and Import fonts about 3 minutes,
  only when started by hand. Nothing runs on a schedule. Each push to a ready PR starts a run, and a newer push
  cancels the older run.
- **Storage counts.** Artifacts count towards the plan's storage; every artifact here is kept 1 to 3 days. The
  Gradle and pip caches are GitHub's free 10 GB cache per repository.
- **Artifacts are private.** Only people with read access to star-app can see run logs or download artifacts,
  the Dev APK included. Anyone you send a Dev APK to needs read access to star-app, or you download it and
  pass it on yourself.
- **Logs are private.** Run logs are visible only to people with access to star-app. Variables still print in
  logs and secrets are still masked.
- **Branch protection.** On GitHub's Free plan, rules that protect `main` in a private repository need a paid
  plan (Team or above). "No direct commits to `main`" (D-036) is then a working rule, not a setting GitHub enforces.

**1. Dev host (repository variable `STARUCATION_DEV_HOST`)**

1. Open https://github.com/Levantsolutions/star-app and click **Settings** (top bar).
2. In the left menu, under **Security**, click **Secrets and variables**, then **Actions**.
3. Click the **Variables** tab, then **New repository variable**.
4. Name: `STARUCATION_DEV_HOST`. Value: the Dev host as `https://` plus the host name, lower case, with no path and no trailing slash.
5. Click **Add variable**.

GitHub prints a variable's value in the Dev APK run log, which only people with access to star-app can
read. If you prefer it masked there too, create it as a **secret** with the same name instead (step 3,
**Secrets** tab, **New repository secret**); the workflow reads the secret first, then the variable. Either
way the host is inside the Dev APK. PR builds never receive the host. Without it, a Dev build reaches no
server (`dev-host-not-set.invalid`), never production.

Dev is behind Netlify team login protection on purpose, so a Dev APK's calls to the Dev host are refused at
the edge until the platform provides an access path for the app (docs/APIS-NEEDED.md #18). Until then, test
with "Explore a demo school"; a Dev APK is useful only for checking install, screens and demo mode.

**2. Platform font source (two repository secrets, for "Import fonts")**

1. Create the token. It must be a **fine-grained** token (never a classic token), for **the platform repository
   only**, with **Contents: Read-only** and an expiry of **90 days or less**. The platform repository is the one
   whose `owner/name` goes into the `PLATFORM_REPOSITORY` secret in step 3; its name is not written in this
   repository because of the name rule. Steps: your avatar, **Settings**, **Developer settings**, **Personal
   access tokens**, **Fine-grained tokens**, **Generate new token**. Token name: `star-app font import`.
   Resource owner: Levantsolutions. Expiration: 90 days or less (a custom date is fine). Repository access:
   **Only select repositories**, then the platform repository and nothing else. Repository permissions:
   **Contents: Read-only**; GitHub adds **Metadata: Read-only** by itself; leave everything else at
   **No access**. Click **Generate token** and copy it (GitHub shows it once). If the organisation requires
   approval of fine-grained tokens, approve it under the organisation's settings.
2. Back in star-app: **Settings**, **Secrets and variables**, **Actions**, **Secrets** tab, **New repository secret**.
   Name `PLATFORM_READ_TOKEN`, value the token. **Add secret**.
3. **New repository secret** again: name `PLATFORM_REPOSITORY`, value the platform repository as `owner/name`. **Add secret**.
   It is a secret, not a variable, so GitHub masks it in run logs.

**When the token expires.** GitHub emails the token's owner a few days before. An expired token affects
nothing but "Import fonts": its first job stops at "Read the platform's font folder" and the run's last
step says the token is the likely cause. To renew: your avatar, **Settings**, **Developer settings**,
**Personal access tokens**, **Fine-grained tokens**, open `star-app font import`, **Regenerate token**,
pick a new expiry of 90 days or less, **Regenerate token**, copy it. Then in star-app: **Settings**,
**Secrets and variables**, **Actions**, **Secrets** tab, the pencil beside `PLATFORM_READ_TOKEN`, paste,
**Update secret**. If the token is lost or may have leaked, delete it on the same page and create a new
one as in step 1. A token is needed only when the platform changes its fonts, so it can also stay expired
until then.

**3. Let workflows open draft PRs**

**Settings**, **Actions**, **General**, section **Workflow permissions**: tick **Allow GitHub Actions to create
and approve pull requests**, then **Save**. If it is greyed out, the organisation's **Settings**, **Actions**,
**General** must allow it first. Without it, "Import fonts" still pushes its branch and says so in the run.

**4. Run them**

- Fonts: **Actions**, **Import fonts**, **Run workflow**, branch `main`, **Run workflow**. It converts the platform's
  fonts, runs the gates, keeps the files as a 3-day artifact and opens a draft PR. Open that PR and click
  **Ready for review**: that starts CI. Merge when green. Run it again only when the platform changes its fonts.
- Dev APK: **Actions**, **Dev APK**, **Run workflow**, pick the branch. The APK is under **Artifacts** on the run
  page for 3 days. Each run is signed with a new debug key, so uninstall the previous Dev APK first.

## Build settings

Read by the Gradle build from environment variables (in GitHub Actions) or, for a developer, `local.properties` (never committed).

| Name | Where | Used for |
|---|---|---|
| `STARUCATION_DEV_HOST` | Repository variable, or a secret of the same name (also masked in logs) | Dev builds only: the Dev host, `https://<host>`. Never committed (its name holds the platform's earlier name) |
| `STARUCATION_DEV_CONFIG_ENV`, `STARUCATION_DEV_CONFIG_KEYS` | Repository variables, optional | Dev builds: app-config environment name (default `dev`) and pinned keys |
| `STARUCATION_CONFIG_ENV`, `STARUCATION_CONFIG_KEYS` | Variables of the `release` environment | Release builds: environment name (default `production`) and pinned keys (current and next). A release build fails when the keys are missing or malformed |
| `STARUCATION_DEMO_ENABLED` | Build setting | `false` hides "Explore a demo school" |
| `STARUCATION_VERSION_NAME`, `STARUCATION_VERSION_CODE` | Release workflow | Version, from the tag and run number |
| `UPLOAD_STORE_*`, `UPLOAD_KEY_*`, `GOOGLE_SERVICES_JSON_B64` | Secrets of the `release` environment | Upload key and Firebase config for release builds. Without Firebase config the app builds and runs, with push off |

**Config keys are public verification keys only.** Both `..._CONFIG_KEYS` settings hold Ed25519 public keys
written `kid:epoch:base64` (32-byte keys), comma-separated. No private key may ever be in the app, this
repository, or GitHub variables or secrets; the platform signs and keeps its private keys. The platform's key
export does not exist yet (MOBILE-API-2, platform PR #770, not merged), so these stay empty for now (docs/HANDOFF.md, Blockers).

Release builds always talk to app.starucation.com; no setting changes that.

## Build, test, release (Android)

1. Every non-draft PR runs `.github/workflows/ci.yml`: gates, secret scan, detekt, unit and contract tests, Android lint, debug build, merged-manifest permissions.
2. UI tests on a device or emulator (`:androidApp:connectedDebugAndroidTest`), once in English and once in Arabic, each at 100% and 200% font size. Not in CI yet.
3. Run the platform's guardian device test script on real phones (owner action).
4. Release: create a `v0.1.0` tag from the GitHub web UI (**Releases**, **Draft a new release**, **Choose a tag**, type `v0.1.0`, **Create new tag**, **Publish release**). CI builds a signed app bundle from the tag.
5. Upload the bundle to Google Play internal testing, then closed testing with a pilot school, then production. Publishing is the owner's decision each time.

## Rotating keys

- **App-config keys:** the app pins the platform's `current` and `next` key per environment, each with the epoch it signs; a key can sign only its own epoch. Activating `next` on the platform starts the next epoch, which every app accepts at once, whatever an older key signed. The following app release pins the new pair (`next` becomes current, a new `next` is added). If a key is compromised, activate `next` and publish at once; a stored bundle signed by a key the build no longer pins is ignored.
- **Upload key:** follow Google Play's upload key reset; update the four `UPLOAD_*` secrets.
- **Push:** rotate the Firebase server credentials on the platform; the app needs no change. Device tokens re-register on every app start.

## Nightly update

- Runs once a night after local midnight (plus up to 60 minutes), at launch or foreground when the last success is over 24 hours old, on a "config changed" push, and from Settings, "Check for updates now".
- A config that is unsigned, signed with an unknown key or a key of another epoch, older, expired, rolled back or of an unknown schema is discarded; the last good config stays.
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
5. **Push flood or wrong push content:** the app ignores any push that is not exactly the content-free format; disable sending on the platform.
