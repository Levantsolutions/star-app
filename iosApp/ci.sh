#!/usr/bin/env bash
# iOS build, tests and screenshots for the manual macOS job (.github/workflows/ios.yml; D-303, D-304, step I2b).
# Run from the repository root: bash iosApp/ci.sh <output folder>. Every report and image goes into that folder.
# The shared core's framework is linked for the simulator first; the app links it as a static framework.
# Builds run on the simulator without code signing; nothing here leaves the runner but the job's own artifact.
set -euo pipefail
# Review reads this run through the API, which serves annotations but not logs or artifacts here (the liaison,
# 29 Dec 2026), so what review needs is printed as `::notice::` lines too: test counts, versions, screenshot sizes.
notice() { echo "::notice title=$1::$2"; }

out="$1"
mkdir -p "$out"
# Derived data stays out of the uploaded folder (hundreds of MB; the test results are kept in tests.xcresult).
derived="${RUNNER_TEMP:-$(mktemp -d)}/ios-derived"
project="iosApp/StarApp.xcodeproj"
app_id="com.starucation.ios.preview"

./gradlew --no-daemon :shared:linkDebugFrameworkIosSimulatorArm64

# The first iPhone of the newest iOS runtime the selected Xcode's simulator SDK supports (the runner may hold
# runtimes of other Xcode versions too).
sdk=$(xcrun --sdk iphonesimulator --show-sdk-version)
udid=$(xcrun simctl list devices available -j | SDK="$sdk" python3 -c '
import json, os, sys
ver = lambda s: [int(p) for p in s.replace("-", ".").split(".")]
sdk = ver(os.environ["SDK"])
devices = json.load(sys.stdin)["devices"]
runtimes = sorted((k for k in devices if ".iOS-" in k and ver(k.rsplit(".iOS-", 1)[1])[:2] <= sdk[:2]),
                  key=lambda k: ver(k.rsplit(".iOS-", 1)[1]))
udid = next((d["udid"] for k in reversed(runtimes) for d in devices[k] if d["name"].startswith("iPhone")), None)
if udid is None:
    sys.exit("no iPhone simulator for the iOS " + os.environ["SDK"] + " SDK on this runner")
print(udid)
')
echo "Simulator: $udid (simulator SDK $sdk)"
notice "Toolchain" "$(xcodebuild -version | tr '\n' ' ')simulator SDK $sdk, device $(xcrun simctl list devices -j | UDID="$udid" python3 -c '
import json, os, sys
for runtime, devices in json.load(sys.stdin)["devices"].items():
    for d in devices:
        if d["udid"] == os.environ["UDID"]:
            print(d["name"] + " on " + runtime.rsplit(".", 1)[1])
')"
# The shared core's tests, which ios.yml ran on the simulator before this script.
notice "Shared core tests" "$(python3 -c '
import glob, xml.etree.ElementTree as ET
tests = failures = skipped = 0
for f in glob.glob("shared/build/test-results/iosSimulatorArm64Test/*.xml"):
    r = ET.parse(f).getroot()
    tests += int(r.get("tests", 0)); failures += int(r.get("failures", 0)) + int(r.get("errors", 0)); skipped += int(r.get("skipped", 0))
print(f"{tests} tests, {failures} failed, {skipped} skipped")
')"

xcodebuild build-for-testing -project "$project" -scheme StarApp -destination "id=$udid" \
  -derivedDataPath "$derived" CODE_SIGNING_ALLOWED=NO | tee "$out/build.log"
xcodebuild test-without-building -project "$project" -scheme StarApp -destination "id=$udid" \
  -derivedDataPath "$derived" -resultBundlePath "$out/tests.xcresult" CODE_SIGNING_ALLOWED=NO | tee "$out/test.log"
notice "App tests" "$(xcrun xcresulttool get test-results summary --path "$out/tests.xcresult" --compact 2>/dev/null | python3 -c '
import json, sys
s = json.load(sys.stdin)
total, failed, skipped, result = (s.get(k) for k in ("totalTestCount", "failedTests", "skippedTests", "result"))
print(f"{total} tests, {failed} failed, {skipped} skipped, result {result}")
' 2>/dev/null || grep -E "Executed [0-9]+ tests?" "$out/test.log" | tail -1)"

# Screenshots of the shell: light and dark, English and Arabic (HANDOFF "Pull requests").
app="$derived/Build/Products/Debug-iphonesimulator/StarApp.app"
xcrun simctl boot "$udid" 2>/dev/null || true
xcrun simctl bootstatus "$udid" -b
xcrun simctl install "$udid" "$app"
for look in light dark; do
  xcrun simctl ui "$udid" appearance "$look"
  for lang in en ar; do
    xcrun simctl terminate "$udid" "$app_id" 2>/dev/null || true
    # Arabic: the app has no ar.lproj yet (strings come in I7), so right to left is forced for the shot.
    if [ "$lang" = ar ]; then
      xcrun simctl launch "$udid" "$app_id" -AppleLanguages "(ar)" -AppleLocale ar_QA \
        -AppleTextDirection YES -NSForceRightToLeftWritingDirection YES
    else
      xcrun simctl launch "$udid" "$app_id" -AppleLanguages "(en)" -AppleLocale en_GB
    fi
    sleep 4
    xcrun simctl io "$udid" screenshot "$out/shell_${look}_${lang}.png"
  done
done
xcrun simctl shutdown "$udid" || true
for shot in "$out"/shell_*.png; do
  notice "Screenshot" "$(basename "$shot"), $(stat -f%z "$shot") bytes"
done
