#!/usr/bin/env python3
"""CI cost gate (owner rules of 2026-12-03; docs/PROMPT.md 19.2).

GitHub Actions minutes are shared and paid. Every workflow under .github/workflows must:
- start only when someone asks (owner, 2026-12-22, "Approve manual only"; D-124): no `pull_request`,
  `pull_request_target`, `schedule` or `workflow_run` trigger; `workflow_dispatch`, tag pushes and pushes to
  named branches only,
- set `concurrency` with `cancel-in-progress: true`,
- cache what it installs: `gradle/actions/setup-gradle` for Gradle, `cache: npm` on `actions/setup-node`,
- keep uploaded artifacts for at most 3 days (`retention-days` 1 to 3, always set),
- be ASCII with no tab or lone carriage return, and on every line that holds the word `uses` be one plain
  `uses: owner/repo@<full commit SHA>` (D-104): no local action, Docker image or reusable workflow,
- outside `.github/workflows/ios.yml`: on every line that holds `runs-on` be one plain `runs-on: ubuntu-<...>`, and
  name no macOS, `inherit`, YAML tag, hex or Unicode escape, explicit key, anchor or alias (D-303, D-304). The
  rules read words on raw lines, and again with escaped line breaks joined, and parse no YAML (D-304, rounds 4 and 5).
- ios.yml, the one job the owner approved (D-303), is MACOS_TEXT line for line (D-304), and is read again for
  D-303's conditions.
- every tracked text file under iosApp/ names no word that signs, reads a secret, uploads a build or downloads code
  (as written and with quotes and backslashes taken out); iosApp/ci.sh's two pinned xcodebuild commands carry the
  owner's ad-hoc pair (2026-12-31, D-324) and any other file that names xcodebuild names `CODE_SIGNING_ALLOWED=NO`.
  This is a guardrail: what a script does is left to review (D-304).
Plain text checks, standard library only.
"""
import re

from common import ROOT, finish, read_text, rel, text_or_problem, tracked_files
from name_gate import BINARY_SUFFIXES

WORKFLOWS = ROOT / ".github" / "workflows"


def signing_seed_rules(code: str) -> list[str]:
    """
    A workflow that reads TEST_SIGNING_SEED (D-067) may start only by hand or on a push to main: never on a pull
    request (a fork's code must never reach the secret), and it must delete the derived key even when it fails.
    """
    if "TEST_SIGNING_SEED" not in code:
        return []
    out = []
    triggers = re.search(r"^on\s*:(.*?)(?=^\S)", code + "\nend:", re.M | re.S)
    block = triggers.group(1) if triggers else ""
    names = set(re.findall(r"^\s{2}([a-z_]+)\s*:", block, re.M))
    if not names <= {"workflow_dispatch", "push"}:
        out.append("reads TEST_SIGNING_SEED but can start on " + ", ".join(sorted(names - {"workflow_dispatch", "push"})))
    if "push" in names and not re.search(r"^\s{2}push\s*:\s*\n\s{4}branches\s*:\s*\[\s*main\s*\]", block, re.M):
        out.append("reads TEST_SIGNING_SEED on a push to a branch other than main only")
    if not re.search(r"if:\s*always\(\)\s*\n\s+run:\s*\|\s*\n\s+rm -rf \"\$RUNNER_TEMP/test-signing\"", code):
        out.append("reads TEST_SIGNING_SEED but does not always delete $RUNNER_TEMP/test-signing at the end")
    return out


MACOS_WORKFLOW = ".github/workflows/ios.yml"
# The approved workflow's text (D-304), line for line: full-line comments, blank lines and the ` # vX.Y.Z` after a pinned
# action are not compared; `runs-on` may name any `macos-<n>` image. Any other change to ios.yml, a new trigger, job,
# step, action, permission, expression or input, fails here, so it is a change to this gate and is reviewed with it.
MACOS_TEXT = """\
name: iOS build and test
on:
  workflow_dispatch:
concurrency:
  group: ios-${{ github.ref }}
  cancel-in-progress: true
permissions:
  contents: read
jobs:
  ios:
    runs-on: macos-15
    timeout-minutes: 60
    steps:
      - uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1
        with:
          persist-credentials: false
      - name: The iOS build must be on this branch (step I2b)
        run: |
          if [ ! -f iosApp/ci.sh ]; then
            echo "::error::iosApp/ci.sh is missing: run this workflow on a branch that has the iOS build (docs/IOS.md, I2b)."
            exit 1
          fi
      - uses: actions/setup-java@d1374f8ac74474200d16ef8ecee22c7ae7a51880
        with:
          distribution: temurin
          java-version: "17"
      - uses: gradle/actions/setup-gradle@0723195856401067f7a2779048b490ace7a47d7c
        with:
          cache-read-only: false
      - name: Kotlin/Native toolchain cache
        uses: actions/cache@55cc8345863c7cc4c66a329aec7e433d2d1c52a9
        with:
          path: ~/.konan
          key: konan-${{ runner.os }}-${{ hashFiles('gradle/libs.versions.toml', 'shared/gradle.lockfile') }}
      - name: Toolchain versions
        run: |
          xcodebuild -version
          sw_vers
      - name: Shared core tests on the iOS simulator
        run: ./gradlew --no-daemon :shared:iosSimulatorArm64Test
      - name: iOS app build, tests and screenshots
        run: bash iosApp/ci.sh "$RUNNER_TEMP/ios-out"
      - name: Gather the reports
        if: always()
        run: |
          mkdir -p "$RUNNER_TEMP/ios-out/shared"
          cp -R shared/build/reports shared/build/test-results "$RUNNER_TEMP/ios-out/shared/" 2>/dev/null || true
      - uses: actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9
        if: always()
        with:
          name: ios-reports
          path: ${{ runner.temp }}/ios-out/
          if-no-files-found: warn
          retention-days: 1
      - uses: actions/setup-java@d1374f8ac74474200d16ef8ecee22c7ae7a51880
        with:
          distribution: temurin
          java-version: "21"
      - name: Android unit tests (owner, 2026-12-31)
        run: ./gradlew --no-daemon :shared:testDebugUnitTest :androidApp:testDebugUnitTest
"""
# The owner, 2026-12-31, "Approve Android tests" (D-303's amendment): the Android unit tests, as the job's last step, so
# the iOS steps' evidence is always produced first. Gradle runs twice only, these two commands, and the job holds its
# twelve steps, each held by its own rule beside the exact text. Robolectric runs the app's SDK 36 on Java 21 only (run
# 53052907025), so a second setup-java, the same pinned action, gives Java 21 to the Android step alone, immediately
# before it; the iOS steps keep Java 17. The job's only Java versions are those two, in that order.
MACOS_GRADLE = ["./gradlew --no-daemon :shared:iosSimulatorArm64Test",
                "./gradlew --no-daemon :shared:testDebugUnitTest :androidApp:testDebugUnitTest"]
MACOS_ANDROID_STEP = ("      - name: Android unit tests (owner, 2026-12-31)\n"
                      "        run: ./gradlew --no-daemon :shared:testDebugUnitTest :androidApp:testDebugUnitTest")
MACOS_JAVA_21 = ('      - uses: actions/setup-java@d1374f8ac74474200d16ef8ecee22c7ae7a51880\n'
                 '        with:\n          distribution: temurin\n          java-version: "21"\n')
MACOS_JAVA_VERSIONS = ['"17"', '"21"']
MACOS_STEPS = 12
MACOS_RUNS_ON = re.compile(r"    runs-on: macos-\d+")
PIN_NOTE = re.compile(r"^([ \t]*(?:-[ \t]+)?uses: \S+@[0-9a-f]{40}) # v\d+(?:\.\d+)*$")
# Anything that signs, reads a secret or token, uploads a build or downloads code (D-303), without regard to case.
NO_SIGN_OR_UPLOAD = re.compile(
    r"\bsecrets\b|github[ \t]*(?:\.|\[[ \t]*['\"])[ \t]*token|GITHUB_TOKEN|ACTIONS_RUNTIME_TOKEN|ACTIONS_ID_TOKEN|id-token|"
    r"\baltool\b|notarytool|iTMSTransporter|exportArchive|-archivePath|\barchive\b|fastlane|testflight|app[ \t_-]*store|"
    r"appstoreconnect|upload-app|\bpilot\b|security[ \t]+(?:import|create-keychain|unlock-keychain|set-key-partition-list)|"
    r"\.p12\b|\.p8\b|\.mobileprovision|provisioning|CODE_SIGN_IDENTITY|DEVELOPMENT_TEAM|PROVISIONING_PROFILE|"
    # owner 2026-12-31: ad-hoc signing takes no entitlements file, no other signing setting, no build-settings file
    r"CODE_SIGN_\w+|\.entitlements\b|\.xcconfig\b|-xcconfig\b|XCODE_XCCONFIG_FILE|"
    r"CODE_SIGNING_ALLOWED=(?!NO(?![\w=]))|CODE_SIGNING_REQUIRED=(?!NO(?![\w=]))|apple-actions/|\bcodesign\b|\bcurl\b|"
    r"\bwget\b|github-script|cache-disabled|\binherit\b",
    re.I)
# Round 4 of the D-304 review (convergence): the gate does not parse YAML or shell. It holds ios.yml to its exact text, and
# reads every other workflow by words on its raw lines, so no YAML form (a block or quoted scalar spanning lines, a
# flow collection, an anchor, an explicit key) can hide a word from it: a line holding `runs-on` or `uses` must be a
# plain line of the allowed form, and the words that could reach macOS or every secret fail anywhere.
LINUX_RUNS_ON = re.compile(r" +runs-on: ubuntu-(?:latest|\d+(?:\.\d+)?)(?: +#.*)?")
PINNED_USES = re.compile(r" *(?:- +)?uses: [A-Za-z0-9_.-]+/[A-Za-z0-9_./-]+@[0-9a-f]{40}(?: +#.*)?")
WORKFLOW_WORDS = re.compile(r"mac[ \t_-]*os|\binherit\b|!!|\\[xuU][0-9A-Fa-f]", re.I)
# An explicit key (`? key`, also inside a flow collection) and an anchor or alias (`&a`, `*a`) can spell a key that no
# line holds (D-304 round 5); the repository's workflows use neither.
QUOTE_THEN_FLOW = re.compile(r"[\"'][ \t]*[,:}\]]")
EXPLICIT_KEY = re.compile(r"(?:^|[ \t\[{,])\?(?:[ \t]|$)")
ANCHOR_OR_ALIAS = re.compile(r"(?:^|[ \t:\[{,-])[&*][A-Za-z0-9_]")


def code_lines(text: str, words: bool = False) -> list[tuple[int, str]]:
    """[text]'s lines but blank ones and full-line comments, numbered from 1. For the word rules ([words]), a `#` line
    that holds a quote followed by flow punctuation is read too (D-304 round 6): inside a multi-line quoted scalar it is
    content, and after its closing quote a flow collection can carry keys. Any other `#` line is a comment, text in a
    block scalar, or text in a quoted scalar that puts a `#` into it, which no key or value this gate reads can hold."""
    out = []
    for n, line in enumerate(text.splitlines(), 1):
        if not line.strip(" "):
            continue
        if line.lstrip(" ").startswith("#") and not (words and QUOTE_THEN_FLOW.search(line)):
            continue
        out.append((n, line))
    return out


def ascii_rules(text: str) -> list[str]:
    """Every workflow is ASCII with no tab or lone carriage return: YAML and the shell read some other characters as
    text where Python's line handling strips them (D-304 round 2)."""
    if any(ord(c) > 127 or c in "\t\r\f\v" for c in text.replace("\r\n", "\n")):
        return ["a tab, a lone carriage return or a character outside ASCII (D-304)"]
    return []


def pin_rules(text: str) -> list[str]:
    """Every line that holds the word `uses` is one `uses:` naming an action at a full commit SHA (D-104); no local
    action, Docker image or reusable workflow (whose jobs the gate cannot read)."""
    out = []
    for n, line in code_lines(text, words=True):
        if not re.search(r"\buses\b", line, re.I):
            continue
        if not PINNED_USES.fullmatch(line.rstrip(" ")):
            out.append(f"line {n}: a `uses` that is not one plain `uses: owner/repo@<full commit SHA>` line (D-104): '{line.strip()[:80]}'")
        elif "/.github/workflows/" in line:
            out.append(f"line {n}: a reusable workflow runs jobs this gate cannot read (D-303)")
    return out


def runner_rules(text: str) -> list[str]:
    """Outside ios.yml: every line that holds `runs-on` is a plain literal ubuntu line, and no line names macOS, passes
    every secret on, uses a YAML tag, a hex or Unicode escape or an
    explicit key (D-303, D-304)."""
    out = []
    for n, line in code_lines(text, words=True):
        if re.search(r"runs-on", line, re.I) and not LINUX_RUNS_ON.fullmatch(line.rstrip(" ")):
            out.append(f"line {n}: runs-on must be one plain `runs-on: ubuntu-latest` (or ubuntu-<n>) line; a macOS or "
                       f"iOS runner needs the owner's approval, and only {MACOS_WORKFLOW} has it (D-303)")
        for m in WORKFLOW_WORDS.finditer(line):
            out.append(f"line {n}: '{m.group(0)}' is refused in a workflow: it can reach macOS, pass every secret on or "
                       f"hide a word from this gate (D-303, D-304)")
        if EXPLICIT_KEY.search(line):
            out.append(f"line {n}: an explicit YAML key (`? key`) hides a key from this gate (D-304)")
        if ANCHOR_OR_ALIAS.search(line):
            out.append(f"line {n}: a YAML anchor or alias can spell a key no line holds (D-304)")
    return out


def joined(text: str) -> str:
    """[text] with each escaped line break (a `\\` ending a line, which a double-quoted YAML scalar joins to the next line
    without a space) joined, so a word split over lines reads as one (D-304 round 5)."""
    return re.sub(r"\\\r?\n[ \t]*", "", text)


def word_rules(rules, text: str) -> list[str]:
    """[rules] on [text] and on its joined view, each finding once."""
    return list(dict.fromkeys(rules(text) + rules(joined(text))))


def macos_text_rules(text: str) -> list[str]:
    """ios.yml is the approved text, line for line (D-304)."""
    if ascii_rules(text):
        return ["a tab, a lone carriage return or a character outside ASCII: the approved text has none (D-304)"]
    have = [PIN_NOTE.sub(r"\1", line.rstrip(" ")) for _, line in code_lines(text)]
    want = MACOS_TEXT.splitlines()
    for i in range(max(len(have), len(want))):
        h = have[i] if i < len(have) else "(end of file)"
        w = want[i] if i < len(want) else "(end of file)"
        if h != w and not (MACOS_RUNS_ON.fullmatch(w) and MACOS_RUNS_ON.fullmatch(h)):
            return [f"differs from the approved text at its {i + 1}. line: has '{h.strip()}', expects '{w.strip()}' "
                    "(D-304: a change to this workflow is a change to ci_gate.py's MACOS_TEXT, reviewed with it)"]
    return []


def macos_rules(text: str) -> list[str]:
    """The D-303 conditions, read again on ios.yml beside its exact text, so a change to MACOS_TEXT itself is held to
    them too (and the messages say why)."""
    out = []
    flat = "\n".join(PIN_NOTE.sub(r"\1", line.rstrip(" ")) for _, line in code_lines(text))
    if not re.search(r"^on:\n([ \t]+)workflow_dispatch:\n(?![ \t])", flat + "\nend:", re.M):
        out.append("the macOS job must start by workflow_dispatch only, with no inputs and no other trigger (D-303)")
    runs = re.findall(r"^[ \t]*runs-on[ \t]*:[ \t]*(.*)$", flat, re.M)
    if len(runs) != 1 or len(re.findall(r"runs-on", flat)) != 1 or not re.fullmatch(r"macos-\d+", runs[0].strip()) \
            or re.search(r"strategy|matrix", flat):
        out.append("the macOS workflow must hold exactly one job, on a pinned macos-<n> image, with no matrix (D-303)")
    if not re.search(r"^permissions:\n[ \t]+contents: read\n(?=\S)", flat + "\nend:", re.M) or \
            len(re.findall(r"permissions", flat)) != 1 or re.search(r"\bwrite\b|write-all|read-all", flat):
        out.append("the macOS workflow needs top-level permissions: contents: read and no other permission (D-303)")
    if not re.search(r"uses: gradle/actions/setup-gradle@\S+\n[ \t]+with:\n[ \t]+cache-read-only: false$", flat, re.M) or \
            not re.search(r"uses: actions/cache@\S+\n(?:[ \t]+[^ \t\n][^\n]*\n){0,8}?[ \t]+path: ~/\.konan$", flat, re.M):
        out.append("the macOS workflow must cache Gradle (setup-gradle, written on any branch) and Kotlin/Native "
                   "(actions/cache of ~/.konan) (D-303)")
    retentions = re.findall(r"retention-days[ \t]*:[ \t]*(\S+)", flat)
    if len(retentions) != len(re.findall(r"actions/upload-artifact@", flat)) or any(d != "1" for d in retentions):
        out.append("the macOS workflow keeps every artifact for 1 day only (D-303)")
    for m in NO_SIGN_OR_UPLOAD.finditer(text):  # the whole text, comments too
        out.append(f"the macOS workflow may not sign, read a secret or upload a build: '{m.group(0)}' (D-303)")
    gradle = [re.sub(r"^[ \t]*(?:-[ \t]*)?run[ \t]*:[ \t]*", "", line).strip() for line in flat.split("\n") if "gradlew" in line]
    if gradle != MACOS_GRADLE:  # line by line, so a long line cannot make it backtrack
        out.append("the macOS job runs Gradle twice only: the shared core on the iOS simulator, then the Android unit "
                   "tests, as the owner approved (D-303, 2026-12-31)")
    if not flat.rstrip("\n").endswith(MACOS_ANDROID_STEP):
        out.append("the Android unit tests are the macOS job's last step, as approved, so the iOS evidence is always "
                   "produced first (D-303, 2026-12-31)")
    if MACOS_JAVA_21 + MACOS_ANDROID_STEP not in flat or flat.count(MACOS_JAVA_21) != 1:
        out.append("the Java 21 set-up comes immediately before the Android unit tests, once, so the iOS steps keep "
                   "Java 17 (D-303, run 53052907025)")
    if [v.strip() for v in re.findall(r"java-version[ \t]*:[ \t]*(.*)", flat)] != MACOS_JAVA_VERSIONS:
        out.append("the macOS job sets Java 17 for the iOS steps and Java 21 for the Android step, and no other "
                   "version (D-303)")
    if len(re.findall(r"^[ \t]*- (?:name|uses|run)[ \t]*:", flat, re.M)) != MACOS_STEPS:
        out.append(f"the macOS job holds its {MACOS_STEPS} approved steps and no other (D-303)")
    return out


def dequoted(text: str) -> str:
    """[text] with quotes and backslashes taken out, so `c''url` and `xcode\\build` read as the words they make."""
    return re.sub(r"[\"'\\`]", "", text)


# Owner, 2026-12-31: "Approve local signing" (ad-hoc, iPhone simulator test builds only; D-324). In iosApp/ci.sh alone,
# each xcodebuild build or test command names exactly this pair, once, with the destination the script picks from
# simctl's iPhone simulators; nothing else of signing passes anywhere: no other identity, team, profile, entitlements,
# CODE_SIGNING_REQUIRED=YES, codesign, security, archive, export or upload (NO_SIGN_OR_UPLOAD still reads the rest).
IOS_CI_SCRIPT = "iosApp/ci.sh"
APPROVED_SIGNING = "CODE_SIGNING_ALLOWED=YES CODE_SIGN_IDENTITY=-"
SIMULATOR_DESTINATION = "-destination id=$udid"
SIMULATOR_UDID = re.compile(r"(?m)^udid=\$\(xcrun simctl list devices available -j \|")
# The #269 review's G-L1 (R3, the liaison's G8): iosApp/ci.sh is pinned whole, as written, comments included, so no
# command, name or form of signing can be added in any position; any change to ci.sh changes this pin, under review.
IOS_CI_SCRIPT_SOURCE = (
    '#!/usr/bin/env bash\n'
    '# iOS build, tests and screenshots for the manual macOS job (.github/workflows/ios.yml; D-303, D-304, step I2b).\n'
    '# Run from the repository root: bash iosApp/ci.sh <output folder>. Every report and image goes into that folder.\n'
    "# The shared core's framework is linked for the simulator first; the app links it as a static framework.\n"
    '# Builds run on the simulator, signed ad hoc (owner, 2026-12-31; D-324): no certificate, team or entitlements file.\n'
    "# Nothing here leaves the runner but the job's own artifact.\n"
    'set -euo pipefail\n'
    '# Review reads this run through the API, which serves annotations but not logs or artifacts here (the liaison,\n'
    '# 29 Dec 2026), so what review needs is printed as `::notice::` lines too: test counts, versions, screenshot sizes and SHA-256s.\n'
    'notice() { echo "::notice title=$1::$2"; }\n'
    '\n'
    'out="$1"\n'
    'mkdir -p "$out"\n'
    '# Derived data stays out of the uploaded folder (hundreds of MB; the test results are kept in tests.xcresult).\n'
    'derived="${RUNNER_TEMP:-$(mktemp -d)}/ios-derived"\n'
    'project="iosApp/StarApp.xcodeproj"\n'
    'app_id="com.starucation.ios.preview"\n'
    '\n'
    'set +e\n'
    './gradlew --no-daemon :shared:linkDebugFrameworkIosSimulatorArm64 2>&1 | tee "$out/gradle-link.log"\n'
    'link_status=${PIPESTATUS[0]}\n'
    'set -e\n'
    '# Kotlin/Native 2.0.21 is built against one Xcode version; a warning about the one in use goes to review, also when\n'
    '# the link failed (it may be why).\n'
    'grep -iE "^w:.*xcode|warning:.*xcode" "$out/gradle-link.log" | head -3 | while IFS= read -r line; do\n'
    '  echo "::warning title=Kotlin/Native and Xcode::$line"\n'
    'done || true\n'
    '[ "$link_status" -eq 0 ] || exit "$link_status"\n'
    '\n'
    "# The first iPhone of the newest iOS runtime the selected Xcode's simulator SDK supports (the runner may hold\n"
    '# runtimes of other Xcode versions too).\n'
    'sdk=$(xcrun --sdk iphonesimulator --show-sdk-version)\n'
    'udid=$(xcrun simctl list devices available -j | SDK="$sdk" python3 -c \'\n'
    'import json, os, sys\n'
    'ver = lambda s: [int(p) for p in s.replace("-", ".").split(".")]\n'
    'sdk = ver(os.environ["SDK"])\n'
    'devices = json.load(sys.stdin)["devices"]\n'
    'runtimes = sorted((k for k in devices if ".iOS-" in k and ver(k.rsplit(".iOS-", 1)[1])[:2] <= sdk[:2]),\n'
    '                  key=lambda k: ver(k.rsplit(".iOS-", 1)[1]))\n'
    'udid = next((d["udid"] for k in reversed(runtimes) for d in devices[k] if d["name"].startswith("iPhone")), None)\n'
    'if udid is None:\n'
    '    sys.exit("no iPhone simulator for the iOS " + os.environ["SDK"] + " SDK on this runner")\n'
    'print(udid)\n'
    "')\n"
    'echo "Simulator: $udid (simulator SDK $sdk)"\n'
    'notice "Toolchain" "$(xcodebuild -version | tr \'\\n\' \' \')macOS $(sw_vers -productVersion), simulator SDK $sdk, device $(xcrun simctl list devices -j | UDID="$udid" python3 -c \'\n'
    'import json, os, sys\n'
    'for runtime, devices in json.load(sys.stdin)["devices"].items():\n'
    '    for d in devices:\n'
    '        if d["udid"] == os.environ["UDID"]:\n'
    '            name = runtime.rsplit(".", 1)[1].replace("-", " ", 1).replace("-", ".")\n'
    '            print(d["name"] + " on " + name)\n'
    '\')"\n'
    "# The shared core's tests, which ios.yml ran on the simulator before this script.\n"
    'notice "Shared core tests" "$(python3 -c \'\n'
    'import glob, xml.etree.ElementTree as ET\n'
    'tests = failures = skipped = 0\n'
    'for f in glob.glob("shared/build/test-results/iosSimulatorArm64Test/*.xml"):\n'
    '    r = ET.parse(f).getroot()\n'
    '    tests += int(r.get("tests", 0)); failures += int(r.get("failures", 0)) + int(r.get("errors", 0)); skipped += int(r.get("skipped", 0))\n'
    'print(f"{tests} tests, {failures} failed, {skipped} skipped" if tests else "no test results found")\n'
    '\')"\n'
    '\n'
    'xcodebuild build-for-testing -project "$project" -scheme StarApp -destination "id=$udid" \\\n'
    '  -derivedDataPath "$derived" CODE_SIGNING_ALLOWED=YES CODE_SIGN_IDENTITY=- | tee "$out/build.log"\n'
    '# The tests run in English and Arabic (the test plan); their counts go to review even when they fail.\n'
    'set +e\n'
    'xcodebuild test-without-building -project "$project" -scheme StarApp -destination "id=$udid" \\\n'
    '  -derivedDataPath "$derived" -resultBundlePath "$out/tests.xcresult" CODE_SIGNING_ALLOWED=YES CODE_SIGN_IDENTITY=- | tee "$out/test.log"\n'
    'tests_status=${PIPESTATUS[0]}\n'
    'set -e\n'
    'notice "App tests" "$(xcrun xcresulttool get test-results summary --path "$out/tests.xcresult" --compact 2>/dev/null | python3 -c \'\n'
    'import json, sys\n'
    's = json.load(sys.stdin)\n'
    'total, failed, skipped, result = (s.get(k) for k in ("totalTestCount", "failedTests", "skippedTests", "result"))\n'
    'runs = []\n'
    'for c in s.get("devicesAndConfigurations", []):\n'
    '    if isinstance(c, dict):\n'
    '        name = (c.get("testPlanConfiguration") or {}).get("configurationName", "?")\n'
    '        passed, failing = c.get("passedTests"), c.get("failedTests")\n'
    '        runs.append(f"{name}: {passed} passed, {failing} failed")\n'
    'print(f"{total} tests, {failed} failed, {skipped} skipped, result {result}" + ("; " + "; ".join(runs) if runs else ""))\n'
    '\' 2>/dev/null || grep -E "Executed [0-9]+ tests?" "$out/test.log" | tail -1)"\n'
    '[ "$tests_status" -eq 0 ] || exit "$tests_status"\n'
    '\n'
    "# D-331: the render tests' images (the test plan's English and Arabic runs) are the AR/EN evidence, with the launch's\n"
    '# Welcome since D-354 (below). They are exported from tests.xcresult and their names read from the manifest written beside them.\n'
    '# Every image named <name>_en or <name>_ar needs its twin, and the two must differ; the exact lists below, each with its\n'
    '# reason, hold the pairs that must be the same, those the wall clock draws and those that must be there and differ; a\n'
    '# listed pair must be exported whole, an image with no language fails unless listed, and at least one pair is compared.\n'
    'render="$out/render"\n'
    'mkdir -p "$render"\n'
    'notice "xcresulttool" "$(xcrun xcresulttool version 2>&1 | head -1)"\n'
    'xcrun xcresulttool export attachments --path "$out/tests.xcresult" --output-path "$render"\n'
    "python3 -c '\n"
    'import hashlib, json, os, re, sys\n'
    'same_by_design = {\n'
    '    # a school role step draws in that school language and direction, whatever the app language (D-346); it reads\n'
    '    # no clock, so the two images must be the same: a difference means the app language leaked into the demo\n'
    '    "demo_picker_river_light", "demo_picker_river_dark", "demo_picker_lycee_light", "demo_picker_lycee_dark",\n'
    '    "demo_picker_arabic_light", "demo_picker_arabic_dark",\n'
    '    # the demo shell draws in its school language (D-348) on the fixed clock and hour of the render tests (D-350), so its\n'
    '    # two images must be the same too\n'
    '    "demo_shell_river-guardian_light", "demo_shell_river-guardian_dark", "demo_shell_river-tch-3_light",\n'
    '    "demo_shell_river-tch-3_dark", "demo_shell_river-student_light", "demo_shell_river-student_dark",\n'
    '    "demo_shell_arabic-guardian_light", "demo_shell_arabic-guardian_dark",\n'
    '    # D-372: Announcements for a guardian of each of two schools, in the school language on the same fixed clock\n'
    '    "announcements_river-guardian_light", "announcements_river-guardian_dark",\n'
    '    "announcements_arabic-guardian_light", "announcements_arabic-guardian_dark",\n'
    '    # D-373: the timetable for a student and a guardian of the River school and a guardian of the Arabic one, likewise\n'
    '    "timetable_river-student_light", "timetable_river-student_dark", "timetable_river-guardian_light",\n'
    '    "timetable_river-guardian_dark", "timetable_arabic-guardian_light", "timetable_arabic-guardian_dark",\n'
    '    # D-374: the calendar for a guardian of each of two schools and the screen still to come for a teacher, likewise\n'
    '    "calendar_river-guardian_light", "calendar_river-guardian_dark", "calendar_arabic-guardian_light",\n'
    '    "calendar_arabic-guardian_dark", "calendar_pending_river-tch-3_light", "calendar_pending_river-tch-3_dark",\n'
    '}\n'
    'clock_dependent = {\n'
    '    # images the wall clock draws, only noted: none since the demo shell runs on a fixed clock (D-350); the `*()` keeps\n'
    '    # it a set while it is empty, as `{}` would be a dict\n'
    '    *(),\n'
    '}\n'
    'no_language = {\n'
    '    # images drawn in no language, allowed without an _en or _ar twin: none today\n'
    '}\n'
    'compared = {\n'
    '    # drawn in the run language and direction, so each pair must be exported and must differ (R2 L1 on #279)\n'
    '    "tokens_light", "tokens_dark", "kit_light", "kit_dark", "demo_picker_schools_light", "demo_picker_schools_dark",\n'
    '    # D-351: More > Language, drawn in the run language (its note and Same as phone are translated)\n'
    '    "language_light", "language_dark",\n'
    '    # D-352: the kit choices and the family tile, in the run language\n'
    '    "kit_choices_light", "kit_choices_dark",\n'
    '    # D-353: the Appearance sheet, at the standard size and Extra large, and the shell at Extra large, in the run language\n'
    '    "appearance_light", "appearance_dark", "appearance_xl_light", "appearance_xl_dark",\n'
    '    "demo_shell_xl_light", "demo_shell_xl_dark",\n'
    '    # D-354: the onboarding pages that send nothing (Welcome, a challenge that ended, two refusals, Update required)\n'
    '    "onboarding_welcome_light", "onboarding_welcome_dark", "onboarding_challenge_ended_light",\n'
    '    "onboarding_challenge_ended_dark", "onboarding_refused_two_step_light", "onboarding_refused_two_step_dark",\n'
    '    "onboarding_refused_platform_light", "onboarding_refused_platform_dark", "onboarding_update_required_light",\n'
    '    "onboarding_update_required_dark",\n'
    '    # D-355: Sign in, plain, after a session ended, and with its errors, in the run language\n'
    '    "onboarding_sign_in_light", "onboarding_sign_in_dark", "onboarding_sign_in_again_light",\n'
    '    "onboarding_sign_in_again_dark", "onboarding_sign_in_wrong_light", "onboarding_sign_in_wrong_dark",\n'
    "    # D-356: Welcome with Sign in (drawn through the frame input) and the two-step page, in the run language\n"
    '    "onboarding_welcome_sign_in_light", "onboarding_welcome_sign_in_dark", "onboarding_two_step_light",\n'
    '    "onboarding_two_step_dark", "onboarding_two_step_wrong_light", "onboarding_two_step_wrong_dark",\n'
    '    # D-357: set-up before and with the key and while captured, the codes and while captured, and the new password\n'
    '    "onboarding_set_up_light", "onboarding_set_up_dark", "onboarding_set_up_key_light", "onboarding_set_up_key_dark",\n'
    '    "onboarding_set_up_captured_light", "onboarding_set_up_captured_dark", "onboarding_codes_light", "onboarding_codes_dark",\n'
    '    "onboarding_codes_captured_light", "onboarding_codes_captured_dark", "onboarding_new_password_rejected_light",\n'
    '    "onboarding_new_password_rejected_dark",\n'
    '}\n'
    'folder = sys.argv[1]\n'
    'manifest = os.path.join(folder, "manifest.json")\n'
    'if not os.path.isfile(manifest):\n'
    '    sys.exit("::error title=Screenshot pairs::no manifest.json was written")\n'
    'images, problems, fields = {}, [], set()\n'
    'for test in json.load(open(manifest)):\n'
    '    for item in test.get("attachments", []):\n'
    '        fields.update(item)\n'
    '        shown, kept = item.get("suggestedHumanReadableName", ""), item.get("exportedFileName", "")\n'
    '        m = re.match(r"(.+)_(en|ar)(?=$|[_.])", shown)\n'
    '        if not m:\n'
    '            if re.sub(r"(_\\d+_[0-9A-Fa-f-]+)?\\.\\w+$", "", shown) not in no_language:\n'
    '                problems.append(shown + ": an image with no _en or _ar name, and not on the no-language list")\n'
    '            continue\n'
    '        path = os.path.join(folder, kept)\n'
    '        if not kept or not os.path.isfile(path):\n'
    '            problems.append(shown + ": the manifest names no exported file")\n'
    '        elif m.group(2) in images.setdefault(m.group(1), {}):\n'
    '            problems.append(shown + ": a second image for " + m.group(1) + "_" + m.group(2))\n'
    '        else:\n'
    '            images[m.group(1)][m.group(2)] = hashlib.sha256(open(path, "rb").read()).hexdigest()\n'
    'pairs = 0\n'
    'for stem, twins in sorted(images.items()):\n'
    '    if set(twins) != {"en", "ar"}:\n'
    '        problems.append(stem + ": no " + ("ar" if "en" in twins else "en") + " twin")\n'
    '    elif stem in same_by_design and twins["en"] != twins["ar"]:\n'
    '        problems.append(stem + ": drawn in its demo school language, yet en and ar differ; en sha256 " + twins["en"] + ", ar sha256 " + twins["ar"])\n'
    '    elif stem in same_by_design:\n'
    '        print("::notice title=Screenshot pair::" + stem + ": the same by design, sha256 " + twins["en"])\n'
    '    elif stem in clock_dependent:\n'
    '        print("::notice title=Screenshot pair::" + stem + ": not compared, the wall clock draws it; en sha256 " + twins["en"] + ", ar sha256 " + twins["ar"])\n'
    '    elif twins["en"] == twins["ar"]:\n'
    '        problems.append(stem + ": en and ar are the same image, sha256 " + twins["en"])\n'
    '    else:\n'
    '        pairs += 1\n'
    '        print("::notice title=Screenshot pair::" + stem + ": en sha256 " + twins["en"] + ", ar sha256 " + twins["ar"])\n'
    'for stem in sorted((same_by_design | clock_dependent | compared) - set(images)):\n'
    '    problems.append(stem + ": listed but not exported")\n'
    'if pairs < 1:\n'
    '    problems.append("no en and ar pair compared; the manifest gave the fields " + ", ".join(sorted(fields)))\n'
    'for problem in problems:\n'
    '    print("::error title=Screenshot pairs::" + problem)\n'
    'sys.exit(1 if problems else 0)\n'
    '\' "$render"\n'
    '\n'
    '# Screenshots of the launch, which opens on Welcome with its words since D-354: light and dark, English and Arabic\n'
    '# (HANDOFF "Pull requests"). The status bar\'s clock is fixed, so the two languages differ by the page alone.\n'
    'app="$derived/Build/Products/Debug-iphonesimulator/StarApp.app"\n'
    'xcrun simctl boot "$udid" 2>/dev/null || true\n'
    'xcrun simctl bootstatus "$udid" -b\n'
    'xcrun simctl status_bar "$udid" override --time "09:41"\n'
    'xcrun simctl install "$udid" "$app"\n'
    'for look in light dark; do\n'
    '  xcrun simctl ui "$udid" appearance "$look"\n'
    '  for lang in en ar; do\n'
    '    xcrun simctl terminate "$udid" "$app_id" 2>/dev/null || true\n'
    '    # The app ships en.lproj and ar.lproj, so the language alone sets the direction (no forcing; D-306).\n'
    '    if [ "$lang" = ar ]; then locale=ar_QA; else locale=en_GB; fi\n'
    '    xcrun simctl launch "$udid" "$app_id" -AppleLanguages "($lang)" -AppleLocale "$locale"\n'
    '    sleep 4\n'
    '    xcrun simctl io "$udid" screenshot "$out/shell_${look}_${lang}.png"\n'
    '  done\n'
    'done\n'
    'xcrun simctl shutdown "$udid" || true\n'
    'for look in light dark; do\n'
    '  for lang in en ar; do\n'
    '    shot="$out/shell_${look}_${lang}.png"\n'
    '    notice "Launch screenshot" "$(basename "$shot") (Welcome), $(stat -f%z "$shot") bytes, sha256 $(shasum -a 256 "$shot" | cut -d\' \' -f1)"\n'
    '  done\n'
    '  # D-354: Welcome has its words, so the English and Arabic launches must differ\n'
    '  if [ "$(shasum -a 256 "$out/shell_${look}_en.png" | cut -d\' \' -f1)" = "$(shasum -a 256 "$out/shell_${look}_ar.png" | cut -d\' \' -f1)" ]; then\n'
    '    echo "::error title=Launch screenshots::shell_${look}: Welcome drew the same in English and Arabic"\n'
    '    exit 1\n'
    '  fi\n'
    'done\n'
)
# The #269 review's G-L1 (R3): a variable set for child processes, an evaluated or sourced text, a command named by a
# variable (`${XB}build`), and a device read or looped into `udid` all fail in ci.sh.
RUNTIME_NAMES = re.compile(
    r"(?<![\w-])(?:export|declare|typeset|readonly|env|eval|source)(?![\w-])|"
    r"(?m:(?:^|[;&|`]|\$\(|\b(?:then|do|else)\b)\s*\.\s+\S)|"
    r"(?<![\w-])read\b[^\n;|&]*\budid\b|(?<![\w-])for\s+udid\b")
# A command whose name is a variable, read on the text as written: at a command's start (a line, `;`, `&`, `|`, a
# backtick, `$(`, a `(` outside quotes, then/do/else), a `$`, quoted or not; `"($lang)"`, an argument, is no command.
VARIABLE_COMMAND = re.compile(r"(?m)(?:^|[;&|`]|\$\(|(?<![\"'$])\(|\b(?:then|do|else)\b)\s*[\"']?\$")
# D-331 (the liaison's ruling, 2027-01-01): the render tests' images are taken out of tests.xcresult by this one command,
# as written, once; its `export` is the only one ci.sh may name (RUNTIME_NAMES reads the rest), and the pair check that
# follows it fails the job on a missing twin, an identical pair or no pair at all.
IOS_CI_ATTACHMENTS = 'xcrun xcresulttool export attachments --path "$out/tests.xcresult" --output-path "$render"\n'
IOS_CI_PAIR_CHECK = (
    'm = re.match(r"(.+)_(en|ar)(?=$|[_.])", shown)',
    'problems.append(shown + ": an image with no _en or _ar name, and not on the no-language list")',
    'problems.append(stem + ": no " + ("ar" if "en" in twins else "en") + " twin")',
    'elif stem in same_by_design and twins["en"] != twins["ar"]:',
    'elif twins["en"] == twins["ar"]:',
    'for stem in sorted((same_by_design | clock_dependent | compared) - set(images)):',
    'if pairs < 1:',
    'sys.exit(1 if problems else 0)',
    "' \"$render\"\n",
)
# The liaison's rulings on c3406263 and 1469a8c0 (G8): every en/ar pair is compared, fail closed, except on three exact
# lists (and a fourth, compared: R2's L1 on #279). Same by design: a school role step, drawn in its demo school's language whatever the app's and reading no
# clock, so its two images must be byte-identical (D-346). Clock-dependent: an image the wall clock draws, only
# noted; none since the demo shell's tests run on a fixed clock (D-350, which moved its pairs to the same by design). No language: an image allowed
# without a twin, none today.
IOS_CI_PAIR_LISTS = {
    "same_by_design": frozenset({
        "demo_picker_river_light", "demo_picker_river_dark", "demo_picker_lycee_light", "demo_picker_lycee_dark",
        "demo_picker_arabic_light", "demo_picker_arabic_dark",
        # D-350: the demo shell, on the render tests' fixed clock and hour, is the same in both runs too
        "demo_shell_river-guardian_light", "demo_shell_river-guardian_dark", "demo_shell_river-tch-3_light",
        "demo_shell_river-tch-3_dark", "demo_shell_river-student_light", "demo_shell_river-student_dark",
        "demo_shell_arabic-guardian_light", "demo_shell_arabic-guardian_dark",
        # D-372: Announcements for a guardian of each of two schools, in the school language on the same fixed clock
        "announcements_river-guardian_light", "announcements_river-guardian_dark",
        "announcements_arabic-guardian_light", "announcements_arabic-guardian_dark",
        # D-373: the timetable for a student and a guardian of the River school and a guardian of the Arabic one, likewise
        "timetable_river-student_light", "timetable_river-student_dark", "timetable_river-guardian_light",
        "timetable_river-guardian_dark", "timetable_arabic-guardian_light", "timetable_arabic-guardian_dark",
        # D-374: the calendar for a guardian of each of two schools and the screen still to come for a teacher, likewise
        "calendar_river-guardian_light", "calendar_river-guardian_dark", "calendar_arabic-guardian_light",
        "calendar_arabic-guardian_dark", "calendar_pending_river-tch-3_light", "calendar_pending_river-tch-3_dark"}),
    # D-350: none since the demo shell runs on a fixed clock; the rule stays for an image the wall clock draws
    "clock_dependent": frozenset(),
    "no_language": frozenset(),
    # R2's L1 on #279: the pairs that must be exported and must differ, each drawn in the run's language and direction
    "compared": frozenset({"tokens_light", "tokens_dark", "kit_light", "kit_dark", "demo_picker_schools_light",
                           "demo_picker_schools_dark",
                           # D-351: More > Language, in the run language
                           "language_light", "language_dark",
                           # D-352: the kit choices and the family tile, in the run language
                           "kit_choices_light", "kit_choices_dark",
                           # D-353: the Appearance sheet and the shell at Extra large, in the run language
                           "appearance_light", "appearance_dark", "appearance_xl_light", "appearance_xl_dark",
                           "demo_shell_xl_light", "demo_shell_xl_dark",
                           # D-354: the onboarding pages that send nothing, in the run language
                           "onboarding_welcome_light", "onboarding_welcome_dark", "onboarding_challenge_ended_light",
                           "onboarding_challenge_ended_dark", "onboarding_refused_two_step_light",
                           "onboarding_refused_two_step_dark", "onboarding_refused_platform_light",
                           "onboarding_refused_platform_dark", "onboarding_update_required_light",
                           "onboarding_update_required_dark",
                           # D-355: Sign in, in the run language
                           "onboarding_sign_in_light", "onboarding_sign_in_dark", "onboarding_sign_in_again_light",
                           "onboarding_sign_in_again_dark", "onboarding_sign_in_wrong_light", "onboarding_sign_in_wrong_dark",
                           # D-356: Welcome with Sign in and the two-step page, in the run language
                           "onboarding_welcome_sign_in_light", "onboarding_welcome_sign_in_dark", "onboarding_two_step_light",
                           "onboarding_two_step_dark", "onboarding_two_step_wrong_light", "onboarding_two_step_wrong_dark",
                           # D-357: set-up, the codes (each also captured) and the new password, in the run language
                           "onboarding_set_up_light", "onboarding_set_up_dark", "onboarding_set_up_key_light",
                           "onboarding_set_up_key_dark", "onboarding_set_up_captured_light", "onboarding_set_up_captured_dark",
                           "onboarding_codes_light", "onboarding_codes_dark", "onboarding_codes_captured_light",
                           "onboarding_codes_captured_dark", "onboarding_new_password_rejected_light",
                           "onboarding_new_password_rejected_dark"}),
}


def pair_lists(raw: str) -> dict:
    """Each of ci.sh's `<name> = {...}` lists at a line's start: the name to the quoted names of every one so named."""
    found = {}
    for m in re.finditer(r"(?ms)^(\w+) = \{\n(.*?)^\}\n", raw):
        found.setdefault(m.group(1), []).append(set(re.findall(r'"([^"\n]*)"', m.group(2))))
    return found
# The #269 review's escapes (R3): the two commands are pinned as written, whole lines, continuation and spacing included,
# so no flag, SDK, setting file or third call is added and the pair is written only so.
IOS_CI_BUILD_COMMANDS = (
    'xcodebuild build-for-testing -project "$project" -scheme StarApp -destination "id=$udid" \\\n'
    '  -derivedDataPath "$derived" CODE_SIGNING_ALLOWED=YES CODE_SIGN_IDENTITY=- | tee "$out/build.log"\n',
    'xcodebuild test-without-building -project "$project" -scheme StarApp -destination "id=$udid" \\\n'
    '  -derivedDataPath "$derived" -resultBundlePath "$out/tests.xcresult" CODE_SIGNING_ALLOWED=YES CODE_SIGN_IDENTITY=- '
    '| tee "$out/test.log"\n',
)


def _xcodebuild_builds(text: str) -> tuple[list[str], list[str]]:
    """[text]'s logical lines (continuations joined) and those that run an xcodebuild build or test (not `-version`)."""
    lines = re.sub(r"\\\n", " ", text).split("\n")
    builds = [line for line in lines if re.search(r"(?<![\w-])xcodebuild(?![\w-])", line)
              and not re.search(r"xcodebuild\s+-version\b", line)]
    return lines, builds


def ci_signing_problems(r: str, text: str, raw: str = "") -> list[str]:
    """iosApp/ci.sh ([text] dequoted, [raw] as written): exactly the two pinned xcodebuild build or test commands, each
    naming the approved pair once on the one simulator destination; the device is the one simctl picks, assigned once."""
    if r != IOS_CI_SCRIPT:
        return []
    out = []
    if raw != IOS_CI_SCRIPT_SOURCE:
        at = next((k for k, (x, y) in enumerate(zip(raw, IOS_CI_SCRIPT_SOURCE)) if x != y), min(len(raw), len(IOS_CI_SCRIPT_SOURCE)))
        out.append(f"{r}: must be, as pinned, the whole script; it differs at: {raw[max(0, at - 30):at + 40]!r} (D-324)")
    builds = _xcodebuild_builds(text)[1]
    # The #269 review's G-L1: names and commands built at run time. ci.sh sets no variable for its children, evaluates
    # nothing, reads no other script and runs no command whose name is a variable, and its device comes only from simctl.
    if ("\n" + raw).count("\n" + IOS_CI_ATTACHMENTS) != 1 or any(raw.count(c) != 1 for c in IOS_CI_PAIR_CHECK):
        out.append(f"{r}: the render images are exported by the one pinned command and checked in en and ar pairs (D-331)")
    if pair_lists(raw) != {name: [set(names)] for name, names in IOS_CI_PAIR_LISTS.items()}:
        out.append(f"{r}: the pair check's lists are exactly the pinned same-by-design, clock-dependent, no-language "
                   f"and compared names, each listed once (D-331)")
    # the one pinned export is read out of both views first, so RUNTIME_NAMES reads every other `export` (D-331)
    for as_written, view in ((True, raw.replace(IOS_CI_ATTACHMENTS, "", 1)), (False, text.replace(dequoted(IOS_CI_ATTACHMENTS), "", 1))):
        body = view.split("\n", 1)[1] if view.startswith("#!/usr/bin/env bash\n") else view
        found = next(RUNTIME_NAMES.finditer(body), None) or (VARIABLE_COMMAND.search(body) if as_written else None)
        if found:
            out.append(f"{r}: builds a name or command at run time: {found.group(0).strip()!r} (the #269 review, D-324)")
    if len(builds) != len(IOS_CI_BUILD_COMMANDS) or any(("\n" + raw).count("\n" + c) != 1 for c in IOS_CI_BUILD_COMMANDS):
        out.append(f"{r}: the xcodebuild commands are exactly the two pinned ones, as written (owner 2026-12-31, D-324)")
    if len(SIMULATOR_UDID.findall(text)) != 1 or len(re.findall(r"(?m)^\s*(?:export\s+|local\s+|readonly\s+|declare\s+\S*\s*)?udid=", text)) != 1:
        out.append(f"{r}: the device must be the one simctl picks, assigned once (owner 2026-12-31, D-324)")
    for c in _xcodebuild_builds(text)[1]:
        flat = " ".join(c.split())
        if flat.count(APPROVED_SIGNING) != 1 or flat.count(SIMULATOR_DESTINATION) != 1 or len(re.findall(r"-destination\b", c)) != 1:
            out.append(f"{r}: each xcodebuild command names {APPROVED_SIGNING} once, on the simulator destination "
                       f"{SIMULATOR_DESTINATION} alone (owner 2026-12-31, D-324)")
    return out


def without_approved_signing(r: str, text: str) -> str:
    """[text] with the approved pair taken out of ci.sh's xcodebuild build commands only, so NO_SIGN_OR_UPLOAD reads the
    rest: the pair anywhere else, in another form or in another file still fails."""
    if r != IOS_CI_SCRIPT:
        return text
    lines, builds = _xcodebuild_builds(text)
    return "\n".join(" ".join(line.split()).replace(APPROVED_SIGNING, "", 1) if line in builds else line for line in lines)


def ios_file_rules(r: str, text: str) -> list[str]:
    """A tracked text file under iosApp/ (D-303, D-304; a guardrail, not a reading of what a script does): no word that
    signs, reads a secret, uploads a build or downloads code, on its whole text as written and with quotes and
    backslashes taken out; iosApp/ci.sh's xcodebuild commands name the owner's approved ad-hoc pair (2026-12-31) and any
    other file that names xcodebuild names `CODE_SIGNING_ALLOWED=NO`, and no other value of it or of
    `CODE_SIGNING_REQUIRED`; and the Xcode project holds no octal or Unicode escape, which could spell any word."""
    # continuation lines joined before quotes and backslashes are taken out, so a command reads as one line
    plain = dequoted(re.sub(r"\\\n", " ", text))
    out, seen = ci_signing_problems(r, plain, text), set()
    # as written and dequoted; in ci.sh the approved pair is read out of its approved commands first (owner 2026-12-31)
    for view in (without_approved_signing(r, text), without_approved_signing(r, plain)):
        for m in NO_SIGN_OR_UPLOAD.finditer(view):
            if m.group(0).lower() not in seen:
                seen.add(m.group(0).lower())
                out.append(f"{r}: may not sign, read a secret, upload a build or download code: '{m.group(0)}' (D-303)")
    if r != IOS_CI_SCRIPT and re.search(r"xcodebuild", dequoted(text), re.I) and "CODE_SIGNING_ALLOWED=NO" not in dequoted(text):
        out.append(f"{r}: names xcodebuild but never CODE_SIGNING_ALLOWED=NO (D-303)")
    if r.lower().endswith(".entitlements"):
        out.append(f"{r}: an entitlements file; ad-hoc simulator signing takes none (owner 2026-12-31, D-324)")
    if r.endswith("project.pbxproj") and re.search(r"\\(?:[0-7]|U)", text):
        out.append(f"{r}: an octal or Unicode escape in the Xcode project (D-304)")
    return out


ALLOWED_PUSH_LINES = {
    'tags: ["v*"]', "tags: ['v*']", "tags: [v*]",
    'branches: ["timing/**"]', 'branches: ["profile/**"]', 'branches: ["record/**"]',
}


def trigger_rules(code: str) -> list[str]:
    """Manual only (D-124), checked so that anything the gate does not recognise fails: one `on:` key; its events (at
    whatever indentation the file uses) only `workflow_dispatch` (with any inputs) and `push`; every line under `push`
    exactly one allowed `tags` or `branches` line (`v*`, `timing/**`, `profile/**`, `record/**`). Inline, flow or list
    forms, other events, other branches and push filters all fail."""
    heads = re.findall(r"^[\"']?on[\"']?\s*:(.*)$", code, re.M)
    if len(heads) != 1:
        return ["needs exactly one `on:` key (D-124)"]
    if heads[0].strip():
        value = heads[0].strip()
        return [] if value in ("workflow_dispatch", "[workflow_dispatch]") else [f"trigger '{value}' is not allowed; CI is manual only (D-124)"]
    start = re.search(r"^[\"']?on[\"']?\s*:\s*$", code, re.M)
    block = []
    for line in code[start.end():].splitlines()[1:]:
        if line.strip() and not line[0].isspace():
            break
        if line.strip():
            block.append(line)
    if not block:
        return ["empty `on:` block (D-124)"]
    if any("\t" in line[: len(line) - len(line.lstrip())] for line in block):
        return ["tabs in the `on:` block (D-124)"]
    level = min(len(line) - len(line.lstrip()) for line in block)
    out = []
    event = None
    push_lines = 0
    for line in block:
        indent = len(line) - len(line.lstrip())
        text = line.strip()
        if indent == level:
            event = text
            if text not in ("workflow_dispatch:", "push:"):
                out.append(f"trigger '{text.rstrip(':')}' is not allowed; CI is manual only (D-124)")
        elif event == "push:":
            push_lines += 1
            if text not in ALLOWED_PUSH_LINES:
                out.append(f"push line '{text}' is not one of the deliberate triggers (D-124)")
        # Lines under workflow_dispatch are its inputs: they start nothing.
    if any(line.strip() == "push:" for line in block) and push_lines == 0:
        out.append("a push without tags or named branches starts a run on every push (D-124)")
    return out


def main() -> None:
    problems = []
    # The tracked workflows, as the index holds them (D-270), not the folder's files.
    for wf in sorted(p for p in tracked_files() if p.parent == WORKFLOWS and p.suffix in (".yml", ".yaml")):
        r = rel(wf)
        text = text_or_problem(wf, problems)  # not UTF-8: a finding, never read as empty (D-271, L6)
        code = "\n".join(line.split("#", 1)[0] for line in text.splitlines())
        problems.extend(f"{r}: {p}" for p in trigger_rules(code))
        problems.extend(f"{r}: {p}" for p in ascii_rules(text))
        problems.extend(f"{r}: {p}" for p in word_rules(pin_rules, text))
        if r == MACOS_WORKFLOW:
            problems.extend(f"{r}: {p}" for p in macos_text_rules(text))
            problems.extend(f"{r}: {p}" for p in macos_rules(text))
        else:
            problems.extend(f"{r}: {p}" for p in word_rules(runner_rules, text))
        if not re.search(r"^concurrency\s*:", code, re.M) or "cancel-in-progress: true" not in code:
            problems.append(f"{r}: needs top-level concurrency with cancel-in-progress: true")
        if "./gradlew" in code and "gradle/actions/setup-gradle" not in code:
            problems.append(f"{r}: uses Gradle without gradle/actions/setup-gradle caching")
        for m in re.finditer(r"uses:\s*actions/setup-node@\S+((?:\n\s{8,}.*)*)", code):
            if "cache: npm" not in m.group(1):
                problems.append(f"{r}: actions/setup-node without cache: npm")
        problems.extend(f"{r}: {p}" for p in signing_seed_rules(code))
        uploads = len(re.findall(r"uses:\s*actions/upload-artifact@", code))
        retentions = [int(x) for x in re.findall(r"retention-days:\s*(\d+)", code)]
        if len(retentions) < uploads:
            problems.append(f"{r}: an artifact upload has no retention-days")
        if any(d < 1 or d > 3 for d in retentions):
            problems.append(f"{r}: artifact retention over 3 days")
    for path in tracked_files():
        r = rel(path)
        if r.startswith("iosApp/") and path.suffix.lower() not in BINARY_SUFFIXES:
            problems.extend(ios_file_rules(r, text_or_problem(path, problems)))
    finish("CI gate", problems)


if __name__ == "__main__":
    main()
