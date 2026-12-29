#!/usr/bin/env bash
# iOS build, tests and screenshots for the manual macOS job (.github/workflows/ios.yml; D-303, D-304, step I2b).
# Run from the repository root: bash iosApp/ci.sh <output folder>. Every report and image goes into that folder.
# The shared core's framework is linked for the simulator first; the app links it as a static framework.
# Builds run on the simulator without code signing; nothing here leaves the runner but the job's own artifact.
set -euo pipefail

out="$1"
mkdir -p "$out"
derived="$out/derived"
project="iosApp/StarApp.xcodeproj"
app_id="com.starucation.ios.preview"

./gradlew --no-daemon :shared:linkDebugFrameworkIosSimulatorArm64

# The newest iOS runtime's first iPhone on this runner.
udid=$(xcrun simctl list devices available -j | python3 -c '
import json, sys
devices = json.load(sys.stdin)["devices"]
runtimes = sorted((k for k in devices if ".iOS-" in k), key=lambda k: [int(p) for p in k.rsplit(".iOS-", 1)[1].split("-")])
print(next(d["udid"] for k in reversed(runtimes) for d in devices[k] if d["name"].startswith("iPhone")))
')
echo "Simulator: $udid"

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
    xcrun simctl launch "$udid" "$app_id" -AppleLanguages "($lang)" -AppleLocale "$lang"
    sleep 4
    xcrun simctl io "$udid" screenshot "$out/shell_${look}_${lang}.png"
  done
done
xcrun simctl shutdown "$udid" || true
