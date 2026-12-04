# Runbook

For a person operating the app. Nothing here needs Claude or any AI service.

## Build configuration

Set these as environment variables, or in `local.properties` at the repository root (never committed).

| Name | Used for | Who sets it |
|---|---|---|
| `STARUCATION_DEV_HOST` | Dev builds only: the Dev host as `https://<host>`. Never committed (its name holds the platform's earlier name). Without it a Dev build reaches no server at all (`dev-host-not-set.invalid`), never production | Owner |
| `STARUCATION_DEV_CONFIG_ENV`, `STARUCATION_DEV_CONFIG_KEYS` | Dev builds: the app-config environment name (default `dev`) and its pinned keys `kid:epoch:base64,kid:epoch:base64` | Owner, from the Control Plane key export |
| `STARUCATION_CONFIG_ENV`, `STARUCATION_CONFIG_KEYS` | Release builds: environment name (default `production`) and pinned keys `kid:epoch:base64` (current and next). A release build fails when they are missing or malformed | Owner |
| `STARUCATION_DEMO_ENABLED` | `false` hides "Explore a demo school" | Owner |
| `STARUCATION_VERSION_NAME`, `STARUCATION_VERSION_CODE` | Version | Release pipeline |
| `UPLOAD_STORE_FILE`, `UPLOAD_STORE_PASSWORD`, `UPLOAD_KEY_ALIAS`, `UPLOAD_KEY_PASSWORD` | Upload key for release builds | Owner, in the build service's secret store |

Release builds always talk to app.starucation.com; no setting changes that.

`androidApp/google-services.json` (Firebase) is placed by the owner locally or restored by CI from
the `GOOGLE_SERVICES_JSON_B64` secret. Without it the app builds and runs, with push off.

## Build, test, release (Android)

1. `scripts/gates/run_all.sh` and `./gradlew detekt :shared:testDebugUnitTest :androidApp:lintDebug :androidApp:assembleDebug`.
2. UI tests on a device or emulator: `./gradlew :androidApp:connectedDebugAndroidTest`. Run once in English and once with the device in Arabic, each at 100% and 200% font size.
3. Run the platform's guardian device test script on real phones (owner action).
4. Tag a release: `git tag v0.1.0 && git push origin v0.1.0`. CI builds a signed app bundle from the tag.
5. Upload the bundle to Google Play internal testing, then closed testing with a pilot school, then production. Publishing is the owner's decision each time.

## Rotating keys

- **App-config keys:** the app pins the platform's `current` and `next` key per environment, each with the epoch it signs; a key can sign only its own epoch. Activating `next` on the platform starts the next epoch, which every app accepts at once, whatever an older key signed. The following app release pins the new pair (`next` becomes current, a new `next` is added). If a key is compromised, activate `next` and publish at once; a stored bundle signed by a key the build no longer pins is ignored.
- **Upload key:** follow Google Play's upload key reset; update the four `UPLOAD_*` secrets.
- **Push:** rotate the Firebase server credentials on the platform; the app needs no change. Device tokens re-register on every app start.

## Nightly update

- Runs once a night after local midnight (plus up to 60 minutes), at launch or foreground when the last success is over 24 hours old, on a "config changed" push, and from Settings, "Check for updates now".
- A bundle that is unsigned, signed with an unknown key, older, or of an unknown schema is discarded; the last good bundle stays.
- If the app fails to start twice after an update, it rolls back to the previous bundles by itself.
- Settings, About shows the last update time and the bundle versions in use.

## Feature kill switches

Publish an app config whose `kill` object sets a feature to `false` (for example `"fees": false`). The
feature is hidden at the next update; a switch can only hide, never grant. Publish again without it to restore.

## Incidents

1. **Sign-in broken for everyone:** check native sign-in is enabled on the environment (routes answer 404 when it is not). The app says signing in from the app is not available here yet.
2. **A bad app config went out:** publish a corrected one (higher `seq`). Devices that fail to start twice roll back on their own and never reapply that version.
3. **A feature misbehaves:** add it to `killSwitches` in app-config and publish.
4. **Suspected token leak:** ask the platform to revoke sessions for the account; sign-out on any device also ends every session of the account.
5. **Push flood or wrong push content:** the app ignores any push that is not exactly the content-free format; disable sending on the platform.
