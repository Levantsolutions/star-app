#!/usr/bin/env python3
"""Privacy gate (docs/PROMPT.md 2.3, 2.4 and 19.3).

- Every library in gradle/libs.versions.toml is on config/approved-dependencies.txt, each line
  naming the decision record that approved it. A new library (and so any new network-using
  library) fails the build until the owner approves it and a decision record is added.
- Analytics, advertising, attribution and tracking SDKs always fail, approved or not.
- Android permissions are limited to config/allowed-permissions.txt.
- Secret files are never tracked: keystores, google-services.json, GoogleService-Info.plist,
  local.properties, .env files, service-account files, signing certificates.
"""
import re

from common import ROOT, finish, read_text, rel, tracked_files

TOML = ROOT / "gradle/libs.versions.toml"
APPROVED = ROOT / "config/approved-dependencies.txt"
PERMISSIONS = ROOT / "config/allowed-permissions.txt"
DENY = ["firebase-analytics", "firebase-crashlytics", "firebase-perf", "firebase-inappmessaging",
        "play-services-ads", "play-services-analytics", "com.facebook", "appsflyer", "adjust", "branch.io",
        "mixpanel", "amplitude", "segment", "braze", "onesignal", "newrelic", "datadog", "bugsnag",
        "sentry", "instabug", "flurry", "appcenter", "smartlook", "fullstory", "hotjar"]
SECRET_NAMES = re.compile(r"(^|/)(google-services\.json|GoogleService-Info\.plist|local\.properties|\.env(\..*)?|"
                          r".*\.(jks|keystore|p12|p8|pem|mobileprovision|cer)|.*service-account.*\.json)$")
MODULE = re.compile(r'module\s*=\s*"([^"]+)"')
PERMISSION = re.compile(r'<uses-permission[^>]*android:name="([^"]+)"([^>]*)>')


def listed(path):
    return {line.split()[0] for line in path.read_text().splitlines() if line.strip() and not line.startswith("#")}


def main() -> None:
    problems = []
    approved = listed(APPROVED)
    approved_lines = [l for l in APPROVED.read_text().splitlines() if l.strip() and not l.startswith("#")]
    for line in approved_lines:
        if "D-" not in line:
            problems.append(f"approved dependency without a decision record: {line.split()[0]}")
    for module in MODULE.findall(TOML.read_text()):
        if module not in approved:
            problems.append(f"library not approved: {module} (add it to config/approved-dependencies.txt with a decision record)")
        if any(d in module.lower() for d in DENY):
            problems.append(f"tracking or analytics library: {module}")

    allowed = listed(PERMISSIONS)
    for path in tracked_files():
        r = rel(path)
        if SECRET_NAMES.search(r):
            problems.append(f"secret file must not be tracked: {r}")
        if path.name == "AndroidManifest.xml":
            for name, rest in PERMISSION.findall(read_text(path) or ""):
                if 'tools:node="remove"' in rest:
                    continue
                if name not in allowed:
                    problems.append(f"{r}: permission not allowed: {name}")
        if path.suffix in (".kts", ".kt", ".toml", ".swift") and r.startswith(("androidApp/", "shared/", "iosApp/", "gradle/")):
            low = (read_text(path) or "").lower()
            for d in DENY:
                if f'"{d}' in low or f":{d}" in low:
                    problems.append(f"{r}: tracking or analytics reference: {d}")
    finish("Privacy gate", problems)


if __name__ == "__main__":
    main()
