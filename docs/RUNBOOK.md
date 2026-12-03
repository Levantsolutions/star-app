# Runbook

For a person operating the app. Nothing here needs Claude or any AI service.

## Build configuration

Set these as environment variables, or in `local.properties` at the repository root (never committed).

| Name | Used for | Who sets it |
|---|---|---|
| `STARUCATION_DEV_SCHOOL_ADDRESS` | Prefilled school address in debug builds | Owner |
| `STARUCATION_PLATFORM_PUBLIC_ADDRESS` | Public address for the nightly update bundles | Owner |
| `STARUCATION_BUNDLE_PUBLIC_KEYS` | Pinned Ed25519 public keys, `keyId:base64,keyId:base64` (current, rotation) | Owner, from the platform |
| `STARUCATION_DEMO_ENABLED` | `false` hides "Explore a demo school" | Owner |
| `STARUCATION_VERSION_NAME`, `STARUCATION_VERSION_CODE` | Version | Release pipeline |
| `UPLOAD_STORE_FILE`, `UPLOAD_STORE_PASSWORD`, `UPLOAD_KEY_ALIAS`, `UPLOAD_KEY_PASSWORD` | Upload key for release builds | Owner, in the build service's secret store |

`androidApp/google-services.json` (Firebase) is placed by the owner locally or restored by CI from
the `GOOGLE_SERVICES_JSON_B64` secret. Without it the app builds and runs, with push off.

## Build, test, release (Android)

1. `scripts/gates/run_all.sh` and `./gradlew detekt :shared:testDebugUnitTest :androidApp:lintDebug :androidApp:assembleDebug`.
2. UI tests on a device or emulator: `./gradlew :androidApp:connectedDebugAndroidTest`. Run once in English and once with the device in Arabic, each at 100% and 200% font size.
3. Run the platform's guardian device test script on real phones (owner action).
4. Tag a release: `git tag v0.1.0 && git push origin v0.1.0`. CI builds a signed app bundle from the tag.
5. Upload the bundle to Google Play internal testing, then closed testing with a pilot school, then production. Publishing is the owner's decision each time.

## Rotating keys

- **Bundle signing keys:** the platform publishes bundles signed with the new key while the app pins both old and new (`STARUCATION_BUNDLE_PUBLIC_KEYS` holds two). Release an app with both keys, wait for adoption, then drop the old key in a later release.
- **Upload key:** follow Google Play's upload key reset; update the four `UPLOAD_*` secrets.
- **Push:** rotate the Firebase server credentials on the platform; the app needs no change. Device tokens re-register on every app start.

## Nightly update

- Runs once a night after local midnight (plus up to 60 minutes), at launch or foreground when the last success is over 24 hours old, on a "config changed" push, and from Settings, "Check for updates now".
- A bundle that is unsigned, signed with an unknown key, older, or of an unknown schema is discarded; the last good bundle stays.
- If the app fails to start twice after an update, it rolls back to the previous bundles by itself.
- Settings, About shows the last update time and the bundle versions in use.

## Feature kill switches

Publish an app-config bundle whose `killSwitches` lists module keys (for example `fees`). The
module is hidden at the next update. Remove the key and publish again to restore it.

## Incidents

1. **Sign-in broken for everyone:** check native sign-in is enabled on the environment (routes answer 404 when it is not). The app shows "We could not reach a STARUCATION school".
2. **A bad wording or brand bundle went out:** publish a corrected bundle with a higher version. Devices that crash twice roll back on their own.
3. **A feature misbehaves:** add it to `killSwitches` in app-config and publish.
4. **Suspected token leak:** ask the platform to revoke sessions for the account; sign-out on any device also ends every session of the account.
5. **Push flood or wrong push content:** the app ignores any push that is not exactly the content-free format; disable sending on the platform.
