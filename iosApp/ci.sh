#!/usr/bin/env bash
# iOS build, tests and screenshots for the manual macOS job (.github/workflows/ios.yml; D-303, D-304, step I2b).
# Run from the repository root: bash iosApp/ci.sh <output folder>. Every report and image goes into that folder.
# The shared core's framework is linked for the simulator first; the app links it as a static framework.
# Builds run on the simulator without code signing; nothing here leaves the runner but the job's own artifact.
set -euo pipefail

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

xcodebuild build-for-testing -project "$project" -scheme StarApp -destination "id=$udid" \
  -derivedDataPath "$derived" CODE_SIGNING_ALLOWED=NO | tee "$out/build.log"
xcodebuild test-without-building -project "$project" -scheme StarApp -destination "id=$udid" \
  -derivedDataPath "$derived" -resultBundlePath "$out/tests.xcresult" CODE_SIGNING_ALLOWED=NO | tee "$out/test.log"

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
