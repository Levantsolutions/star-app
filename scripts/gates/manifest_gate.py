#!/usr/bin/env python3
"""Manifest gate (MASVS-GAP-6, D-141): the app's manifest, backup rules, network config and secure window stay as they
are now, and a change that weakens one fails here.

androidApp/src/main/AndroidManifest.xml must keep:
- android:allowBackup="false" and android:fullBackupContent="false",
- android:dataExtractionRules pointing at res/xml/<file> whose cloud-backup and device-transfer sections each exclude
  every domain (root, file, database, sharedpref, external) and include none,
- no android:debuggable, android:usesCleartextTraffic not "true",
- android:networkSecurityConfig pointing at res/xml/<file> with cleartextTrafficPermitted="false" in its base-config,
  no domain-config allowing cleartext, no user certificates trusted and no <debug-overrides>,
- an explicit android:exported on every component, and only the launcher activity exported.
MainActivity's SignedShell must call SecureWindow() (FLAG_SECURE for a real session, D-138); a source check, since the
screen tests run the demo shell.

With --merged-manifest (run by hand after `assembleDebug`; a CI step for it awaits the owner's approval, D-141), the manifest the build produced is checked too: the backup and
cleartext attributes (not debuggable, which the debug build sets), and that every exported component is the launcher activity, is protected by a system-only
permission, or is one of the two activities the debug build adds for Compose previews and tests. It reads the debug
merged manifest, not the release one, as docs/MASVS.md says: those two activities are
debug-only (debugImplementation) and the release manifest is not checked here.

The gate checks its own rules on every run against changed copies of the files (self-test), so a check that stops
catching its regression fails too. Standard library only.
"""
import argparse
import re
import xml.etree.ElementTree as ET

from child_safety_gate import code_only, strings_blanked
from common import ROOT, finish, read_text

MAIN = ROOT / "androidApp/src/main/AndroidManifest.xml"
XML_DIR = ROOT / "androidApp/src/main/res/xml"
MAIN_ACTIVITY = ROOT / "androidApp/src/main/java/com/starucation/app/MainActivity.kt"
A = "{http://schemas.android.com/apk/res/android}"
TOOLS = "{http://schemas.android.com/tools}"
DOMAINS = {"root", "file", "database", "sharedpref", "external"}
COMPONENTS = ("activity", "activity-alias", "service", "receiver", "provider")
LAUNCHER = "com.starucation.app.MainActivity"
# Exported library components that only the system can reach (each needs a permission an app cannot hold).
SYSTEM_PERMISSIONS = {"android.permission.DUMP", "android.permission.BIND_JOB_SERVICE",
                      "com.google.android.c2dm.permission.SEND"}
# Added to the debug build only, by ui-tooling and ui-test-manifest (debugImplementation): not in a release build.
DEBUG_ONLY = {"androidx.compose.ui.tooling.PreviewActivity", "androidx.activity.ComponentActivity"}


def full_name(name: str) -> str:
    return "com.starucation.app" + name if name.startswith(".") else name


def is_launcher(el) -> bool:
    for f in el.findall("intent-filter"):
        actions = {a.get(A + "name") for a in f.findall("action")}
        cats = {c.get(A + "name") for c in f.findall("category")}
        if "android.intent.action.MAIN" in actions and "android.intent.category.LAUNCHER" in cats:
            return True
    return False


def application_problems(app, label: str, merged: bool = False) -> list:
    out = []
    if app.get(A + "allowBackup") != "false":
        out.append(f'{label}: android:allowBackup must be "false"')
    if app.get(A + "fullBackupContent") != "false":
        out.append(f'{label}: android:fullBackupContent must be "false"')
    # The debug build adds debuggable="true" to its merged manifest; the source must never set it.
    if not merged and app.get(A + "debuggable") is not None:
        out.append(f"{label}: android:debuggable must not be set (the build type decides)")
    if app.get(A + "usesCleartextTraffic") == "true":
        out.append(f"{label}: android:usesCleartextTraffic must not be true")
    return out


def extraction_problems(text: str, label: str) -> list:
    root = ET.fromstring(text)
    out = []
    for section in ("cloud-backup", "device-transfer"):
        el = root.find(section)
        if el is None:
            out.append(f"{label}: no <{section}> section (it must exclude every domain)")
            continue
        if el.findall("include"):
            out.append(f"{label}: <{section}> must include nothing")
        missing = DOMAINS - {e.get("domain") for e in el.findall("exclude")}
        if missing:
            out.append(f"{label}: <{section}> must exclude " + ", ".join(sorted(missing)))
    return out


def network_problems(text: str, label: str) -> list:
    root = ET.fromstring(text)
    out = []
    base = root.find("base-config")
    if base is None or base.get("cleartextTrafficPermitted") != "false":
        out.append(f'{label}: base-config must set cleartextTrafficPermitted="false"')
    for dc in root.iter("domain-config"):
        if dc.get("cleartextTrafficPermitted") == "true":
            out.append(f"{label}: a domain-config allows cleartext")
    if root.find("debug-overrides") is not None:
        out.append(f"{label}: no <debug-overrides>")
    for cert in root.iter("certificates"):
        if cert.get("src") != "system":
            out.append(f'{label}: only system certificates are trusted, found src="{cert.get("src")}"')
    return out


def components_problems(app, label: str, merged: bool) -> list:
    out = []
    for tag in COMPONENTS:
        for el in app.findall(tag):
            if el.get(TOOLS + "node") == "remove":
                continue
            name = full_name(el.get(A + "name") or "?")
            exported = el.get(A + "exported")
            if exported is None and not merged:
                out.append(f"{label}: {tag} {name} must set android:exported")
            if exported != "true":
                continue
            if tag == "activity" and name == LAUNCHER and is_launcher(el):
                continue
            if merged and (el.get(A + "permission") in SYSTEM_PERMISSIONS or (tag == "activity" and name in DEBUG_ONLY)):
                continue
            out.append(f"{label}: {tag} {name} is exported (only the launcher activity may be)")
    return out


def xml_ref(app, attr: str, label: str, problems: list) -> str | None:
    ref = app.get(A + attr) or ""
    m = re.fullmatch(r"@xml/(\w+)", ref)
    if not m:
        problems.append(f"{label}: android:{attr} must point at a file in res/xml")
        return None
    path = XML_DIR / (m.group(1) + ".xml")
    if not path.exists():
        problems.append(f"{label}: android:{attr} points at a missing file: {path.name}")
        return None
    return read_text(path)


def manifest_problems(manifest: str, read_xml, label: str) -> list:
    """The main manifest's rules; read_xml(app, attr, problems) gives the res/xml file an attribute points at."""
    app = ET.fromstring(manifest).find("application")
    if app is None:
        return [f"{label}: no application element"]
    out = application_problems(app, label) + components_problems(app, label, merged=False)
    rules = read_xml(app, "dataExtractionRules", out)
    if rules is not None:
        out += extraction_problems(rules, "data extraction rules")
    net = read_xml(app, "networkSecurityConfig", out)
    if net is not None:
        out += network_problems(net, "network security config")
    return out


def merged_problems(manifest: str) -> list:
    app = ET.fromstring(manifest).find("application")
    if app is None:
        return ["merged manifest: no application element"]
    out = application_problems(app, "merged manifest", merged=True) + components_problems(app, "merged manifest", merged=True)
    if not app.get(A + "networkSecurityConfig"):
        out.append("merged manifest: android:networkSecurityConfig must be set")
    return out


def signed_shell_problems(source: str) -> list:
    """SignedShell must call SecureWindow() in its code (D-243: a comment or a string naming it is not a call), read with
    the shared reader: comments blanked, then string text blanked."""
    source = strings_blanked(code_only(source))
    m = re.search(r"fun SignedShell\([^)]*\)[^{]*\{(.*?)\n    \}\n", source, re.S)
    if not m:
        return ["MainActivity.kt: SignedShell not found"]
    if not re.search(r"(?<![\w.])SecureWindow\(\s*\)", m.group(1)):
        return ["MainActivity.kt: SignedShell must call SecureWindow() (FLAG_SECURE for a real session, D-138)"]
    return []


def self_test(manifest: str, read_xml, source: str) -> list:
    """Each regression, made on a copy of today's files, must be caught."""
    def caught(text=manifest, reader=read_xml) -> bool:
        return bool(manifest_problems(text, reader, "copy"))

    def swap_xml(attr, old, new):
        def reader(app, a, problems):
            text = read_xml(app, a, problems)
            return text.replace(old, new) if a == attr and text is not None else text
        return reader

    cases = {
        "allowBackup true": caught(manifest.replace('android:allowBackup="false"', 'android:allowBackup="true"')),
        "fullBackupContent removed": caught(manifest.replace('android:fullBackupContent="false"', "")),
        "debuggable set": caught(manifest.replace("<application", '<application android:debuggable="true"', 1)),
        "cleartext allowed": caught(manifest.replace("<application", '<application android:usesCleartextTraffic="true"', 1)),
        "service exported": caught(manifest.replace('android:exported="false"', 'android:exported="true"', 1)),
        "extraction rule dropped": caught(reader=swap_xml("dataExtractionRules", '<exclude domain="sharedpref" />', "")),
        "network config cleartext": caught(reader=swap_xml("networkSecurityConfig", 'cleartextTrafficPermitted="false"',
                                                           'cleartextTrafficPermitted="true"')),
        "user certificates": caught(reader=swap_xml("networkSecurityConfig", '<certificates src="system" />',
                                                    '<certificates src="system" /><certificates src="user" />')),
        "debug overrides": caught(reader=swap_xml("networkSecurityConfig", "</network-security-config>",
                                                  "<debug-overrides /></network-security-config>")),
        "SecureWindow removed": bool(signed_shell_problems(re.sub(r"\n\s*SecureWindow\(\)", "", source))),
        "SecureWindow only in a comment": bool(signed_shell_problems(re.sub(r"\n(\s*)SecureWindow\(\)", r"\n\1// SecureWindow()", source))),
        "SecureWindow only in a string": bool(signed_shell_problems(re.sub(r"\n(\s*)SecureWindow\(\)", r'\n\1val s = "SecureWindow()"', source))),
    }
    return [f"self-test: the gate no longer catches: {name}" for name, ok in cases.items() if not ok]


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--merged-manifest", action="append", default=[])
    args = ap.parse_args()
    manifest = read_text(MAIN) or ""  # the index's copies (D-270)
    source = read_text(MAIN_ACTIVITY) or ""
    problems = manifest_problems(manifest, lambda app, attr, out: xml_ref(app, attr, "AndroidManifest.xml", out),
                                 "AndroidManifest.xml")
    problems += signed_shell_problems(source)
    if not problems:
        problems += self_test(manifest, lambda app, attr, out: xml_ref(app, attr, "AndroidManifest.xml", out), source)
    for merged in args.merged_manifest:
        with open(merged, encoding="utf-8") as f:
            problems += merged_problems(f.read())
    finish("Manifest gate", problems)


if __name__ == "__main__":
    main()
