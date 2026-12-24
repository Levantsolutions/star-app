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


_SHELL = re.compile(r"(?<![\w.])fun\s+SignedShell\s*\(")
_SECURE_CALL = re.compile(r"(?<![\w.])SecureWindow\s*\(\s*\)")
# D-270 (dead code; review M2, re-verifier 1): a block counts only when its head is known to run it at once, and that
# head itself starts a statement no condition governs: `try`, `finally`, `run`, `with(...)`, or a template's `$`; any
# other head (an `if`, `else`, a loop, `forEach`, `.apply`, a composable's content, a lambda value, a local function,
# `x ?: run`) fails closed. Read on the last 300 characters before its `{` (bounded, so linear).
_RUN_HEAD = re.compile(r"(?:\btry|\bfinally|(?<![\w.?])run|\bwith\s*\((?:[^()]|\((?:[^()]|\([^()]*\))*\))*\)|\$)\s*\Z")
# A word that may leave the function before what follows it, at any depth (an inline `run`'s `return` leaves the
# function too; also under a condition: `if (x) return`, `y ?: return`); a labelled `return@run` leaves its lambda only.
_LEAVES = re.compile(r"(?<![\w.])(?:return(?!@(?!SignedShell\b))|throw|break|continue)\b")  # `return@SignedShell` leaves
# An exit that leaves only a declaration or a loop: inside a local function's body (`fun f() {`, `fun() {`), or, for
# break and continue, a loop's block (round 2, item 8).
# Read on the block's own statement (rounds 4, 5): a local function's declaration heads it (`fun h(...) {`, with
# modifiers), or an anonymous function is assigned (`val f = fun(): Int {`); a `fun` inside an argument is neither.
_DECLARED_BODY = re.compile(r"\s*(?:(?:private|internal|public|inline|suspend|tailrec|operator|infix)\s+)*fun\b"
                            r"|\s*va[lr]\s+\w+(?:\s*:[^=]*)?\s*=\s*fun\s*\(")
_LOOP_HEAD = re.compile(r"\b(?:for|while)\s*\((?:[^()]|\((?:[^()]|\([^()]*\))*\))*\)\s*\Z|\bdo\s*\Z")
# What governs a statement holding a template: a condition anywhere on it (round 2, item 3).
_GOVERNED = re.compile(r"\b(?:if|when|else|while|for|fun|class)\b|\?:|&&|\|\||\?\.")  # a declaration's default too
# A head that takes only what follows as its body (`if (x)` then the call), or an operator that may skip it.
_BARE_HEAD = re.compile(r"(?:\b(?:if|while|for)\s*\((?:[^()]|\((?:[^()]|\([^()]*\))*\))*\)|\belse|\bdo|->|=|\?:|&&|\|\|)\s*\Z")


def _close(text: str, i: int, opener: str, closer: str) -> int:
    """The index of the [closer] that matches the [opener] at [i] in blanked text, or -1 (one pass, linear)."""
    depth = 0
    for k in range(i, len(text)):
        if text[k] == opener:
            depth += 1
        elif text[k] == closer:
            depth -= 1
            if depth == 0:
                return k
    return -1


def secure_calls(source: str) -> tuple[list, list]:
    """SignedShell's SecureWindow() calls that always run, as (start, end) in [source], and the problems (D-270, F12,
    R12, REG-5, dead code). Read on the blanked text (comments, then string text; same length, so places hold): the
    one declaration, its body brace-matched (a nested block closing at its indent no longer ends it), linear in the
    file's length. A call counts when it stands as a statement (after a line start, `;` or `{`) and no enclosing block
    is conditional or never run (`_DEAD_HEAD`); a block of a call that runs its lambda (`run {`, `Box {`) or a
    template's `${...}` (after `$`, which no head ends in) is no condition. Spaces or a comment between the parentheses are a call."""
    b = strings_blanked(code_only(source))
    decls = list(_SHELL.finditer(b))
    if not decls:
        return [], ["MainActivity.kt: SignedShell not found"]
    if len(decls) > 1:
        return [], ["MainActivity.kt: more than one SignedShell, so the gate cannot tell which runs (fail closed)"]
    params_end = _close(b, decls[0].end() - 1, "(", ")")
    open_at = b.find("{", params_end) if params_end >= 0 else -1
    if open_at < 0 or not re.fullmatch(r"\s*(?::\s*[\w.<>?]+\s*)?", b[params_end + 1:open_at]):
        return [], ["MainActivity.kt: SignedShell's body not found (a block body is needed)"]
    end = _close(b, open_at, "{", "}")
    if end < 0:
        return [], ["MainActivity.kt: SignedShell's body is not closed"]
    calls, stack, left, k, parens = [], [], False, open_at + 1, []

    def statement_start(k):
        lo = max(open_at, k - 300)  # bounded: a longer lead is no statement start (fail closed)
        return max(lo, b.rfind("\n", lo, k), b.rfind(";", lo, k), b.rfind("{", lo, k) + 1)

    def starts_statement(start, k, block):
        """Nothing before [k] on its statement, and no bare head or skipping operator before that statement."""
        return b[start:k].strip() == "" and not _BARE_HEAD.search(b[max(block, start - 300):start].rstrip())

    def declares_body(statement):
        """A local function's own block: its declaration heads the statement, and the statement closes no paren it
        did not open (so `fun(a: Int) = a).forEach {`, an argument cut over lines, is none; round 6)."""
        depth = 0
        for ch in statement:
            depth += {"(": 1, ")": -1}.get(ch, 0)
            if depth < 0:
                return False
        return bool(_DECLARED_BODY.match(statement))

    def in_declaration(q):
        """The template at [q] stands in a declaration's parameter list (`fun g(`, `class L(`, `constructor(`): its
        innermost open paren, kept by the one forward pass (linear; round 6), follows one."""
        i = parens[-1] if parens else -1
        return i >= 0 and bool(re.search(r"\b(?:fun|class|constructor)\b[^(){};]*\Z", b[max(0, i - 300):i]))

    def runs_at_once(q):
        """The block opened at [q] is run at once, by a head that itself starts an ungoverned statement."""
        head = _RUN_HEAD.search(b[max(0, q - 300):q])
        if not head:
            return False
        if b[q - 1] == "$":  # a template: run where its string is, when no condition governs that statement
            start = statement_start(q)
            # A declaration's parameter list, also over lines (`fun g(\n a: String = "${...}"`), is no call (round 4).
            lo = max(open_at + 1, q - 300)  # a brace between (`= {}`, `"${x}"`) ends nothing (round 5; fail closed)
            return (not _GOVERNED.search(b[start:q]) and not _BARE_HEAD.search(b[max(open_at + 1, start - 300):start].rstrip())
                    and not re.search(r"\b(?:fun|class|constructor)\b", b[lo:q]) and not in_declaration(q))
        at = max(0, q - 300) + head.start()
        return starts_statement(statement_start(at), at, open_at + 1)
    found = {m.start(): m for m in _SECURE_CALL.finditer(b, open_at + 1, end)}
    leaves = {m.start() for m in _LEAVES.finditer(b, open_at + 1, end)}
    while k < end:
        c = b[k]
        if c == "(":
            parens.append(k)
        elif c == ")":
            if parens:
                parens.pop()
        elif c == "{":
            # Each block keeps whether it and every block around it run at once (linear: round 2, item 4).
            # and whether it is inside a loop's block or a local function's body (pushed once: linear, round 3).
            head = b[max(0, k - 300):k]
            parent = stack[-1] if stack else (k, True, False, False)
            stack.append((k, parent[1] and runs_at_once(k), parent[2] or bool(_LOOP_HEAD.search(head)),
                          parent[3] or declares_body(b[statement_start(k):k])))
        elif c == "}":
            if stack:
                stack.pop()
        elif k in found:
            m = found[k]
            start = statement_start(k)
            block = stack[-1][0] + 1 if stack else open_at + 1
            dead = not starts_statement(start, k, block) or left or (stack and not stack[-1][1])
            if not dead:
                calls.append((m.start(), m.end()))
        elif k in leaves and not left:  # once left, the rest is dead: no more to read
            inner = stack[-1] if stack else (k, True, False, False)
            loop_exit = b.startswith(("break", "continue"), k) and inner[2]
            if not loop_exit and not inner[3]:
                left = True  # a return or throw before the call, at any depth, that leaves SignedShell
        k += 1
    return calls, []


def signed_shell_problems(source: str) -> list:
    """SignedShell must call SecureWindow() in its code, a call that always runs (D-243: a comment or a string naming
    it is not a call; D-270: nor one under a condition, in a block never run or in a lambda never called)."""
    calls, problems = secure_calls(source)
    if problems:
        return problems
    if not calls:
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
    }
    # D-270 (REG-5): each regression is made at the calls the reader found, however they are written (`SecureWindow( )`,
    # a comment between the parentheses, in a lambda or a template), so a valid call is no false failure.
    spans = secure_calls(source)[0]

    def at_calls(new: str) -> str:
        out = source
        for start, end in reversed(spans):
            out = out[:start] + new + out[end:]
        return out
    for name, new in (("SecureWindow removed", ""), ("SecureWindow only in a comment", "/* SecureWindow() */"),
                      ("SecureWindow only in a string", '"SecureWindow()"'),
                      ("SecureWindow under if (false)", "if (false) {\nSecureWindow()\n}"),
                      ("SecureWindow under if (BuildConfig.DEBUG)", "if (BuildConfig.DEBUG) {\nSecureWindow()\n}"),
                      ("SecureWindow in a lambda never called", "val unused = {\nSecureWindow()\n}")):
        cases[name] = bool(spans) and bool(signed_shell_problems(at_calls(new)))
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
