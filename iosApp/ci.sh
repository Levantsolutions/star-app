#!/usr/bin/env bash
# iOS build, tests and screenshots for the manual macOS job (.github/workflows/ios.yml; D-303, D-304, step I2b).
# Run from the repository root: bash iosApp/ci.sh <output folder>. Every report and image goes into that folder.
# The shared core's framework is linked for the simulator first; the app links it as a static framework.
# Builds run on the simulator, signed ad hoc (owner, 2026-12-31; D-324): no certificate, team or entitlements file.
# Nothing here leaves the runner but the job's own artifact.
set -euo pipefail
# Review reads this run through the API, which serves annotations but not logs or artifacts here (the liaison,
# 29 Dec 2026), so what review needs is printed as `::notice::` lines too: test counts, versions, screenshot sizes and SHA-256s.
notice() { echo "::notice title=$1::$2"; }

out="$1"
mkdir -p "$out"
# Derived data stays out of the uploaded folder (hundreds of MB; the test results are kept in tests.xcresult).
derived="${RUNNER_TEMP:-$(mktemp -d)}/ios-derived"
project="iosApp/StarApp.xcodeproj"
app_id="com.starucation.ios.preview"

set +e
./gradlew --no-daemon :shared:linkDebugFrameworkIosSimulatorArm64 2>&1 | tee "$out/gradle-link.log"
link_status=${PIPESTATUS[0]}
set -e
# Kotlin/Native 2.0.21 is built against one Xcode version; a warning about the one in use goes to review, also when
# the link failed (it may be why).
grep -iE "^w:.*xcode|warning:.*xcode" "$out/gradle-link.log" | head -3 | while IFS= read -r line; do
  echo "::warning title=Kotlin/Native and Xcode::$line"
done || true
[ "$link_status" -eq 0 ] || exit "$link_status"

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
notice "Toolchain" "$(xcodebuild -version | tr '\n' ' ')macOS $(sw_vers -productVersion), simulator SDK $sdk, device $(xcrun simctl list devices -j | UDID="$udid" python3 -c '
import json, os, sys
for runtime, devices in json.load(sys.stdin)["devices"].items():
    for d in devices:
        if d["udid"] == os.environ["UDID"]:
            name = runtime.rsplit(".", 1)[1].replace("-", " ", 1).replace("-", ".")
            print(d["name"] + " on " + name)
')"
# The shared core's tests, which ios.yml ran on the simulator before this script.
notice "Shared core tests" "$(python3 -c '
import glob, xml.etree.ElementTree as ET
tests = failures = skipped = 0
for f in glob.glob("shared/build/test-results/iosSimulatorArm64Test/*.xml"):
    r = ET.parse(f).getroot()
    tests += int(r.get("tests", 0)); failures += int(r.get("failures", 0)) + int(r.get("errors", 0)); skipped += int(r.get("skipped", 0))
print(f"{tests} tests, {failures} failed, {skipped} skipped" if tests else "no test results found")
')"

xcodebuild build-for-testing -project "$project" -scheme StarApp -destination "id=$udid" \
  -derivedDataPath "$derived" CODE_SIGNING_ALLOWED=YES CODE_SIGN_IDENTITY=- | tee "$out/build.log"
# The tests run in English and Arabic (the test plan); their counts go to review even when they fail.
set +e
xcodebuild test-without-building -project "$project" -scheme StarApp -destination "id=$udid" \
  -derivedDataPath "$derived" -resultBundlePath "$out/tests.xcresult" CODE_SIGNING_ALLOWED=YES CODE_SIGN_IDENTITY=- | tee "$out/test.log"
tests_status=${PIPESTATUS[0]}
set -e
notice "App tests" "$(xcrun xcresulttool get test-results summary --path "$out/tests.xcresult" --compact 2>/dev/null | python3 -c '
import json, sys
s = json.load(sys.stdin)
total, failed, skipped, result = (s.get(k) for k in ("totalTestCount", "failedTests", "skippedTests", "result"))
runs = []
for c in s.get("devicesAndConfigurations", []):
    if isinstance(c, dict):
        name = (c.get("testPlanConfiguration") or {}).get("configurationName", "?")
        passed, failing = c.get("passedTests"), c.get("failedTests")
        runs.append(f"{name}: {passed} passed, {failing} failed")
print(f"{total} tests, {failed} failed, {skipped} skipped, result {result}" + ("; " + "; ".join(runs) if runs else ""))
' 2>/dev/null || grep -E "Executed [0-9]+ tests?" "$out/test.log" | tail -1)"
[ "$tests_status" -eq 0 ] || exit "$tests_status"

# D-331: the render tests' images (the test plan's English and Arabic runs) are the AR/EN evidence, with the launch's
# Welcome since D-354 (below). They are exported from tests.xcresult and their names read from the manifest written beside them.
# Every image named <name>_en or <name>_ar needs its twin, and the two must differ; the exact lists below, each with its
# reason, hold the pairs that must be the same, those the wall clock draws and those that must be there and differ; a
# listed pair must be exported whole, an image with no language fails unless listed, and at least one pair is compared.
render="$out/render"
mkdir -p "$render"
notice "xcresulttool" "$(xcrun xcresulttool version 2>&1 | head -1)"
xcrun xcresulttool export attachments --path "$out/tests.xcresult" --output-path "$render"
python3 -c '
import hashlib, json, os, re, sys
same_by_design = {
    # a school role step draws in that school language and direction, whatever the app language (D-346); it reads
    # no clock, so the two images must be the same: a difference means the app language leaked into the demo
    "demo_picker_river_light", "demo_picker_river_dark", "demo_picker_lycee_light", "demo_picker_lycee_dark",
    "demo_picker_arabic_light", "demo_picker_arabic_dark",
    # the demo shell draws in its school language (D-348) on the fixed clock and hour of the render tests (D-350), so its
    # two images must be the same too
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
    "calendar_arabic-guardian_dark", "calendar_pending_river-tch-3_light", "calendar_pending_river-tch-3_dark",
}
clock_dependent = {
    # images the wall clock draws, only noted: none since the demo shell runs on a fixed clock (D-350); the `*()` keeps
    # it a set while it is empty, as `{}` would be a dict
    *(),
}
no_language = {
    # images drawn in no language, allowed without an _en or _ar twin: none today
}
compared = {
    # drawn in the run language and direction, so each pair must be exported and must differ (R2 L1 on #279)
    "tokens_light", "tokens_dark", "kit_light", "kit_dark", "demo_picker_schools_light", "demo_picker_schools_dark",
    # D-351: More > Language, drawn in the run language (its note and Same as phone are translated)
    "language_light", "language_dark",
    # D-352: the kit choices and the family tile, in the run language
    "kit_choices_light", "kit_choices_dark",
    # D-353: the Appearance sheet, at the standard size and Extra large, and the shell at Extra large, in the run language
    "appearance_light", "appearance_dark", "appearance_xl_light", "appearance_xl_dark",
    "demo_shell_xl_light", "demo_shell_xl_dark",
    # D-354: the onboarding pages that send nothing (Welcome, a challenge that ended, two refusals, Update required)
    "onboarding_welcome_light", "onboarding_welcome_dark", "onboarding_challenge_ended_light",
    "onboarding_challenge_ended_dark", "onboarding_refused_two_step_light", "onboarding_refused_two_step_dark",
    "onboarding_refused_platform_light", "onboarding_refused_platform_dark", "onboarding_update_required_light",
    "onboarding_update_required_dark",
    # D-355: Sign in, plain, after a session ended, and with its errors, in the run language
    "onboarding_sign_in_light", "onboarding_sign_in_dark", "onboarding_sign_in_again_light",
    "onboarding_sign_in_again_dark", "onboarding_sign_in_wrong_light", "onboarding_sign_in_wrong_dark",
    # D-356: Welcome with Sign in (drawn through the frame input) and the two-step page, in the run language
    "onboarding_welcome_sign_in_light", "onboarding_welcome_sign_in_dark", "onboarding_two_step_light",
    "onboarding_two_step_dark", "onboarding_two_step_wrong_light", "onboarding_two_step_wrong_dark",
    # D-357: set-up before and with the key and while captured, the codes and while captured, and the new password
    "onboarding_set_up_light", "onboarding_set_up_dark", "onboarding_set_up_key_light", "onboarding_set_up_key_dark",
    "onboarding_set_up_captured_light", "onboarding_set_up_captured_dark", "onboarding_codes_light", "onboarding_codes_dark",
    "onboarding_codes_captured_light", "onboarding_codes_captured_dark", "onboarding_new_password_rejected_light",
    "onboarding_new_password_rejected_dark",
}
folder = sys.argv[1]
manifest = os.path.join(folder, "manifest.json")
if not os.path.isfile(manifest):
    sys.exit("::error title=Screenshot pairs::no manifest.json was written")
images, problems, fields = {}, [], set()
for test in json.load(open(manifest)):
    for item in test.get("attachments", []):
        fields.update(item)
        shown, kept = item.get("suggestedHumanReadableName", ""), item.get("exportedFileName", "")
        m = re.match(r"(.+)_(en|ar)(?=$|[_.])", shown)
        if not m:
            if re.sub(r"(_\d+_[0-9A-Fa-f-]+)?\.\w+$", "", shown) not in no_language:
                problems.append(shown + ": an image with no _en or _ar name, and not on the no-language list")
            continue
        path = os.path.join(folder, kept)
        if not kept or not os.path.isfile(path):
            problems.append(shown + ": the manifest names no exported file")
        elif m.group(2) in images.setdefault(m.group(1), {}):
            problems.append(shown + ": a second image for " + m.group(1) + "_" + m.group(2))
        else:
            images[m.group(1)][m.group(2)] = hashlib.sha256(open(path, "rb").read()).hexdigest()
pairs = 0
for stem, twins in sorted(images.items()):
    if set(twins) != {"en", "ar"}:
        problems.append(stem + ": no " + ("ar" if "en" in twins else "en") + " twin")
    elif stem in same_by_design and twins["en"] != twins["ar"]:
        problems.append(stem + ": drawn in its demo school language, yet en and ar differ; en sha256 " + twins["en"] + ", ar sha256 " + twins["ar"])
    elif stem in same_by_design:
        print("::notice title=Screenshot pair::" + stem + ": the same by design, sha256 " + twins["en"])
    elif stem in clock_dependent:
        print("::notice title=Screenshot pair::" + stem + ": not compared, the wall clock draws it; en sha256 " + twins["en"] + ", ar sha256 " + twins["ar"])
    elif twins["en"] == twins["ar"]:
        problems.append(stem + ": en and ar are the same image, sha256 " + twins["en"])
    else:
        pairs += 1
        print("::notice title=Screenshot pair::" + stem + ": en sha256 " + twins["en"] + ", ar sha256 " + twins["ar"])
for stem in sorted((same_by_design | clock_dependent | compared) - set(images)):
    problems.append(stem + ": listed but not exported")
if pairs < 1:
    problems.append("no en and ar pair compared; the manifest gave the fields " + ", ".join(sorted(fields)))
for problem in problems:
    print("::error title=Screenshot pairs::" + problem)
sys.exit(1 if problems else 0)
' "$render"

# Screenshots of the launch, which opens on Welcome with its words since D-354: light and dark, English and Arabic
# (HANDOFF "Pull requests"). The status bar's clock is fixed, so the two languages differ by the page alone.
app="$derived/Build/Products/Debug-iphonesimulator/StarApp.app"
xcrun simctl boot "$udid" 2>/dev/null || true
xcrun simctl bootstatus "$udid" -b
xcrun simctl status_bar "$udid" override --time "09:41"
xcrun simctl install "$udid" "$app"
for look in light dark; do
  xcrun simctl ui "$udid" appearance "$look"
  for lang in en ar; do
    xcrun simctl terminate "$udid" "$app_id" 2>/dev/null || true
    # The app ships en.lproj and ar.lproj, so the language alone sets the direction (no forcing; D-306).
    if [ "$lang" = ar ]; then locale=ar_QA; else locale=en_GB; fi
    xcrun simctl launch "$udid" "$app_id" -AppleLanguages "($lang)" -AppleLocale "$locale"
    sleep 4
    xcrun simctl io "$udid" screenshot "$out/shell_${look}_${lang}.png"
  done
done
xcrun simctl shutdown "$udid" || true
for look in light dark; do
  for lang in en ar; do
    shot="$out/shell_${look}_${lang}.png"
    notice "Launch screenshot" "$(basename "$shot") (Welcome), $(stat -f%z "$shot") bytes, sha256 $(shasum -a 256 "$shot" | cut -d' ' -f1)"
  done
  # D-354: Welcome has its words, so the English and Arabic launches must differ
  if [ "$(shasum -a 256 "$out/shell_${look}_en.png" | cut -d' ' -f1)" = "$(shasum -a 256 "$out/shell_${look}_ar.png" | cut -d' ' -f1)" ]; then
    echo "::error title=Launch screenshots::shell_${look}: Welcome drew the same in English and Arabic"
    exit 1
  fi
done
