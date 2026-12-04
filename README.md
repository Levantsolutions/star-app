# STARUCATION mobile app

The STARUCATION school app for Android and iOS, Powered by LDS. One app for every school on the
platform and every role in it: guardians, students, teachers, staff, principals, vice principals
and board members. Android app ID `com.starucation.app`.

The full brief is [docs/PROMPT.md](docs/PROMPT.md). Current state and next steps are in
[docs/HANDOFF.md](docs/HANDOFF.md). Any Kotlin or Swift developer can build, test and release
from this README and [docs/RUNBOOK.md](docs/RUNBOOK.md) alone; nothing here needs an AI tool.

## Layout

| Folder | What it holds |
|---|---|
| `shared/` | Kotlin Multiplatform core: API client for the app contract, sign-in flow, capability engine, nightly update (signature, schema, rollback), formatting, demo data source |
| `shared/demo/` | The bundled made-up demo dataset (three fictional schools) |
| `androidApp/` | Android app: Jetpack Compose, Material 3 themed to STARUCATION tokens |
| `design/tokens/` | The design token file. Colours used anywhere in the app come from here |
| `scripts/gates/` | Repository gates: name, palette, strings, no-AI, privacy |
| `scripts/tokens/` | Generates Kotlin and Android colour code from the token file |
| `scripts/fonts/` | Pins and imports the app's fonts from google/fonts; run only by the "Import fonts" workflow |
| `scripts/local-core/` | Compiles and tests the shared core without Gradle or Maven access |
| `config/` | Approved dependencies, allowed permissions, brand palette, detekt rules |
| `docs/` | Brief, handoff, decisions, API requests, security, runbook, translation plan |

## Build and test

Requirements: JDK 17, Android SDK (compile SDK 35), internet access to Google and Maven Central.

```bash
./gradlew :shared:testDebugUnitTest      # shared core unit and contract tests
./gradlew :androidApp:assembleDebug      # debug app
./gradlew detekt :androidApp:lintDebug   # static checks
scripts/gates/run_all.sh                 # repository gates (Python 3, no packages needed)
```

Without Maven access, the shared core can still be compiled and tested with the Kotlin compiler
that ships inside Gradle:

```bash
scripts/local-core/run-core-tests.sh /path/to/gradle-home
```

The owner needs none of this: CI builds every PR, and the manual "Dev APK" and "Import fonts"
workflows make Dev builds and import the app's fonts in GitHub Actions. The owner's only set-up
is a few GitHub settings ([docs/RUNBOOK.md](docs/RUNBOOK.md), "GitHub settings").

Build configuration (the Dev host, app-config public keys, signing, Firebase) comes from environment
variables (GitHub variables and secrets in Actions) or an untracked `local.properties`. Config keys are
public verification keys only; no private key is ever in the app or this repository. Release builds
always talk to app.starucation.com. See [docs/RUNBOOK.md](docs/RUNBOOK.md).

## Rules that never bend

- The only brand is STARUCATION with "Powered by LDS". The name gate enforces the name rule.
- The platform is the source of truth. The app calls only routes in the app contract and never
  decides permissions itself.
- No personal data leaves the platform: none in logs, analytics, crash reports, URLs or pushes.
  No analytics, advertising or tracking SDKs.
- No secrets in the repository. No AI service in or around the published app.
