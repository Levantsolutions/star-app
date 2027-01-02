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
import json
import re
import xml.etree.ElementTree as ET

from child_safety_gate import code_only, strings_blanked
from common import ROOT, finish, read_text, rel, swift_code_text, swift_comments_blanked, text_or_problem, tracked_files, unreadable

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
    if unreadable(path):  # never read as empty (D-271, L6)
        problems.append(f"{label}: android:{attr} points at a file the gate cannot read as UTF-8 text: {path.name}")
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
# A condition that holds no name, so it never changes (D-272; review 1 and re-verifier 1): literals of any kind
# (strings blanked, chars, `null`, `1L`, `0x1`, `1e3`), operators, `in` ranges and the infix words.
# A hex literal takes no `f` suffix, so `0x1f` reads one way only (re-verifier 5: two ways, exponential).
_NO_NAME = (r"(?:\s|[()!&|=<>+\-*/%.]|\b(?:true|false|null|in|or|and|xor|until|downTo|step|shl|shr|ushr)\b"
            r"|\b(?:0[xXbB][0-9a-fA-F_]+[uU]?[lL]?|\d[\d_]*(?:[eE][+-]?\d+)?[uU]?[lLfF]?)\b|\"[^\"\n]*\"|'(?:\\.|[^'\\\n])+')*")
# `null`, in parentheses (`(null)`), blanks around it. A cast of it (`null as T`) is read on its own below.
_NULL = r"[\s(]*null[\s)]*"
_ZERO = r"(?:0[xXbB]0[0_]*|0[0_]*)[lLuU]*(?![\w.])"  # a literal zero (D-273)
# A cast or a type test after a condition that holds no name (D-273), and where such a check's argument ends.
_CAST = r"(?:as|is)(?![\w$])"  # after _NO_NAME, which ends before any word
_END = r"(?:[,)]|" + _CAST + ")"
_KOTLIN = r"(?:`?kotlin`?\s*\.\s*(?:`?system`?\s*\.\s*)?)?"
_LEAVES = re.compile(r"(?<![\w.])(?:(?:return(?!@(?!SignedShell\b))|throw|break|continue)\b|"  # `return@SignedShell` leaves
                     # D-271: a call that never returns (`TODO()`, `error(...)`, `exitProcess(...)`, bare or qualified)
                     # and an endless loop (`while (true)`; one that breaks is read as endless too: fail closed).
                     + _KOTLIN + r"`?(?:TODO|error|exitProcess)`?\s*\(|"
                     # A check whose condition holds no name (`check(false)`, `require(value = !true)`, `check(1 == 2)`;
                     # `check(true)` too, fail closed), also one cast or tested after it (D-273: `check(false as
                     # Boolean)`, `check(!(1 is Int))`; fail closed whatever follows), and a not-null check of `null`.
                     + _KOTLIN + r"`?(?:check|require)`?\s*\((?:\s*value\s*=)?" + _NO_NAME + _END + "|"  # no `\s*` before _NO_NAME,
                     # which reads blanks itself (re-verifier 2: the two together backtracked over a long comment)
                     # A not-null check of `null`, with a type argument too.
                     + _KOTLIN + r"`?(?:check|require)NotNull`?\s*(?:<[\w.<>, ?*()\->@]{0,200}>\s*)?\((?:\s*value\s*=)?"
                     + _NULL + r"[,)]|"
                     # `null!!`, `(null)!!`; and `null` cast to any type, wherever it stands (D-273: `null as String`
                     # throws, `(null as String?)?.length!!` leaves by `!!`, so every cast of `null` is read as an exit;
                     # `listOf(null as String?)` and `(null as String?) ?: x` too, accepted, fail closed)
                     + r"(?<![\w.])null[\s)]*(?:!!|as(?![\w$])|\??\.)|"  # a call on `null` too (review 1: `null.let`)
                     # A check whose condition holds `false` anywhere on its line (review 1 and
                     # re-verifier 1: `false && x`, `x && false`, `!!false`, `false and x`; fail closed), and a
                     # division or remainder by a literal zero in any spelling (`/ 0`, `%= 0L`, `/ -0x0`, `.div(0)`;
                     # fail closed: `1.0 / 0` does not throw).
                     + _KOTLIN + r"`?(?:check|require)`?\s*\([^;{}\n]{0,200}?(?<![\w$.])(?:false|!\s*true)(?![\w$])|"
                     + r"(?!)|"
                     # D-272: a loop whose condition holds no name (`while (!false)`, `while (1 in 0 until 3)`), also
                     # one cast or tested after it (D-273: `while (true as Boolean)`).
                     r"while\s*\(" + _NO_NAME + r"(?:\)|" + _CAST + r"))"
                     # D-272: the JVM's and Android's exits, on any receiver or bare after an import (`System.exit(0)`,
                     # `Runtime.getRuntime().halt(1)`, `r.exit(0)`, `Process.killProcess(pid)`, `Os.kill(pid, 9)`;
                     # fail closed).
                     r"|(?<![\w`])`?(?:exit|halt|killProcess|sendSignal|kill)`?\s*\("
                     # D-273 (re-verifier 1): a division by zero as a call, after its receiver's dot.
                     r"|(?<=\.)\s*`?(?:div|rem|mod|floorDiv|floorMod)`?\s*\((?:\s*other\s*=)?[\s(+-]*" + _ZERO
                     # and as an operator, after a word too (re-verifier 2: `x/0`, `x / -(0)`, `x / +0`).
                     + r"|[/%]=?[\s(+-]*" + _ZERO)
# An exit that leaves only a loop: `break` or `continue` inside a loop's block (round 2, item 8). Any other exit before
# the call, also one in a local function's body, makes it dead (round 7: fail closed, as a local function is rare).
_LOOP_HEAD = re.compile(r"\b(?:for|while)\s*\((?:[^()]|\((?:[^()]|\([^()]*\))*\))*\)\s*\Z|\bdo\s*\Z")
# The one template form that counts as a call (round 7): the statement, or a plain val's value, is a string that
# opens with the template.
_PLAIN_TEMPLATE = re.compile(r"\s*(?:va[lr]\s+\w+(?:\s*:\s*[\w.<>?]+)?\s*=\s*)?\"\s*")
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

    def bare_head(start, lo):
        """The statement at [start] is the body of a bare head before it (`if (x)`, `else`, `?:`, ...). A head's
        condition is matched by parentheses, however deep (round 8): when the text before ends in `)`, its `(` is found
        by a backward scan (2,000 characters at most, else fail closed) and an `if`, `while` or `for` before it is one."""
        before = b[max(lo, start - 300):start].rstrip()
        if _BARE_HEAD.search(before):
            return True
        end = start
        while end > lo and b[end - 1].isspace():
            end -= 1
        if end == 0 or b[end - 1] != ")" or end - 1 < lo:
            return False
        depth, floor = 0, max(lo, end - 2000)
        for i in range(end - 1, floor - 1, -1):
            depth += {")": 1, "(": -1}.get(b[i], 0)
            if depth == 0:
                # Blanks (and blanked comments) between the keyword and its `(` skipped, however long (round 9).
                j, stop = i, max(lo, i - 2000)
                while j > stop and b[j - 1].isspace():
                    j -= 1
                if j == stop and j > lo:
                    return True  # blanks beyond reach: fail closed
                return re.search(r"\b(?:if|while|for)\Z", b[max(lo, j - 10):j]) is not None
        return True  # no matching paren within reach: fail closed

    def starts_statement(start, k, block):
        """Nothing before [k] on its statement, and no bare head or skipping operator before that statement."""
        return b[start:k].strip() == "" and not bare_head(start, block)

    def runs_at_once(q):
        """The block opened at [q] is run at once, by a head that itself starts an ungoverned statement. A template
        counts only in the one plain form (round 7, fail closed): its string is the whole statement or a plain
        `val`/`var`'s value, opening with the template, outside any paren (`val s = "${SecureWindow()}"`); a template
        in an argument, a default, a condition or a declaration is no call."""
        head = _RUN_HEAD.search(b[max(0, q - 300):q])
        if not head:
            return False
        if b[q - 1] == "$":
            start = statement_start(q)
            return (not parens and _PLAIN_TEMPLATE.fullmatch(b[start:q - 1]) is not None
                    and not bare_head(start, open_at + 1))
        at = max(0, q - 300) + head.start()
        return starts_statement(statement_start(at), at, open_at + 1)
    found = {m.start(): m for m in _SECURE_CALL.finditer(b, open_at + 1, end)}
    # Exits read with backtick names kept (review 1: ``System.`exit`(0)`` was blanked to no name).
    code, named = code_only(source), list(b)
    for t in re.finditer(r"`[^`\n]+`", code):
        if b[t.start()] == "`":  # a name in code, not text in a string
            named[t.start():t.end()] = code[t.start():t.end()]
    leaves = {m.start() for m in _LEAVES.finditer("".join(named), open_at + 1, end)}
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
                          False))
        elif c == "}":
            if stack:
                stack.pop()
        elif k in found:
            m = found[k]
            start = statement_start(k)
            block = stack[-1][0] + 1 if stack else open_at + 1
            # D-271: a call inside a parenthesis opened in its own block (`if (c) (\nSecureWindow())`, `f(SecureWindow())`)
            # is an operand, not a statement: dead (fail closed).
            wrapped = bool(parens) and parens[-1] > (stack[-1][0] if stack else open_at)
            dead = not starts_statement(start, k, block) or left or wrapped or (stack and not stack[-1][1])
            if not dead:
                calls.append((m.start(), m.end()))
        elif k in leaves and not left:  # once left, the rest is dead: no more to read
            inner = stack[-1] if stack else (k, True, False, False)
            loop_exit = b.startswith(("break", "continue"), k) and inner[2]
            if not loop_exit:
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


# D-318 (I4b): the Xcode project and its files, pinned by closed lists. The project is read as Xcode writes it (an
# OpenStep property list); a file the reader cannot read fails closed.
XCODE_PROJECT = "iosApp/StarApp.xcodeproj/project.pbxproj"
XCODE_SCHEME = "iosApp/StarApp.xcodeproj/xcshareddata/xcschemes/StarApp.xcscheme"
XCODE_TEST_PLAN = "iosApp/StarApp.xctestplan"
APP_TARGET, TEST_TARGET = "5A0000000000000000000D01", "5A0000000000000000000D02"


class PbxError(ValueError):
    pass

_BARE = re.compile(r"[A-Za-z0-9_$/:.\-+]+")

def parse_pbx(text: str):
    """An Xcode project file (OpenStep plist) read as dicts, lists and strings; anything else raises PbxError."""
    i, n = 0, len(text)
    def skip():
        nonlocal i
        while i < n:
            if text[i].isspace():
                i += 1
            elif text.startswith("/*", i):
                j = text.find("*/", i + 2)
                if j < 0:
                    raise PbxError("an unclosed comment")
                i = j + 2
            elif text.startswith("//", i):
                j = text.find("\n", i)
                i = n if j < 0 else j + 1
            else:
                return
    def value():
        nonlocal i
        skip()
        if i >= n:
            raise PbxError("the file ends inside a value")
        c = text[i]
        if c == "{":
            i += 1
            out = {}
            while True:
                skip()
                if i < n and text[i] == "}":
                    i += 1
                    return out
                k = scalar()
                skip()
                if i >= n or text[i] != "=":
                    raise PbxError(f"no '=' after the key {k!r}")
                i += 1
                v = value()
                skip()
                if i >= n or text[i] != ";":
                    raise PbxError(f"no ';' after the key {k!r}")
                i += 1
                if k in out:
                    raise PbxError(f"the key {k!r} twice in one dictionary")
                out[k] = v
        if c == "(":
            i += 1
            out = []
            while True:
                skip()
                if i < n and text[i] == ")":
                    i += 1
                    return out
                out.append(value())
                skip()
                if i < n and text[i] == ",":
                    i += 1
                elif i < n and text[i] == ")":
                    continue
                else:
                    raise PbxError("no ',' or ')' in a list")
        return scalar()
    def scalar():
        nonlocal i
        skip()
        if i < n and text[i] == '"':
            i += 1
            out = []
            while i < n and text[i] != '"':
                if text[i] == "\\":
                    if i + 1 >= n:
                        raise PbxError("an escape at the end")
                    e = text[i + 1]
                    if e not in 'nt"\\':  # round 1 (8): an octal or \U escape would hide a path's dots or slash
                        raise PbxError(f"an escape the gate does not read (\\{e})")
                    out.append({"n": "\n", "t": "\t", '"': '"', "\\": "\\"}[e])
                    i += 2
                else:
                    out.append(text[i])
                    i += 1
            if i >= n:
                raise PbxError("an unclosed string")
            i += 1
            return "".join(out)
        m = _BARE.match(text, i)
        if not m:
            raise PbxError(f"an unreadable value at {text[i:i + 20]!r}")
        i = m.end()
        return m.group(0)
    root = value()
    skip()
    if i != n:
        raise PbxError("text after the project's dictionary")
    return root


# Each kind of object the project may hold, and the keys each may have: a Run Script phase, a package reference or
# product, a build rule, a synchronised folder, a copy-files phase or an aggregate target is no kind here, so it fails.
XCODE_KEYS = {
    "PBXBuildFile": {"isa", "fileRef"},
    "PBXContainerItemProxy": {"isa", "containerPortal", "proxyType", "remoteGlobalIDString", "remoteInfo"},
    "PBXFileReference": {"isa", "explicitFileType", "includeInIndex", "lastKnownFileType", "name", "path", "sourceTree"},
    "PBXFrameworksBuildPhase": {"isa", "buildActionMask", "files", "runOnlyForDeploymentPostprocessing"},
    "PBXGroup": {"isa", "children", "name", "path", "sourceTree"},
    "PBXNativeTarget": {"isa", "buildConfigurationList", "buildPhases", "buildRules", "dependencies", "name", "productName",
                        "productReference", "productType"},
    "PBXProject": {"isa", "attributes", "buildConfigurationList", "compatibilityVersion", "developmentRegion",
                   "hasScannedForEncodings", "knownRegions", "mainGroup", "productRefGroup", "projectDirPath", "projectRoot",
                   "targets"},
    "PBXResourcesBuildPhase": {"isa", "buildActionMask", "files", "runOnlyForDeploymentPostprocessing"},
    "PBXSourcesBuildPhase": {"isa", "buildActionMask", "files", "runOnlyForDeploymentPostprocessing"},
    "PBXTargetDependency": {"isa", "target", "targetProxy"},
    "PBXVariantGroup": {"isa", "children", "name", "sourceTree"},
    "XCBuildConfiguration": {"isa", "buildSettings", "name"},
    "XCConfigurationList": {"isa", "buildConfigurations", "defaultConfigurationIsVisible", "defaultConfigurationName"},
}
XCODE_FILE_TYPES = {"sourcecode.swift", "text.plist.strings", "wrapper.application", "wrapper.cfbundle", "file", "text",
                    "text.json.xcstrings", "text.json"}  # D-342: the wording catalogue; D-345: the demo dataset
XCODE_SOURCE_TREES = {"<group>", "BUILT_PRODUCTS_DIR", "SOURCE_ROOT"}
# D-340 (I7a): the app bundles the three fonts the Android app bundles, from the same files, with their licences, so
# the repository holds one copy (the "Import fonts" workflow writes it). Each is a file reference from the project's
# folder (SOURCE_ROOT, iosApp/) whose path is exactly "../" and one of these, built by the app's Resources phase only;
# the app builds all seven, so a font never ships without its licence. No other path leaves iosApp/, and no other
# file reference has the SOURCE_ROOT tree. A font is typed "file" and a licence "text", as Xcode types them.
IOS_CATALOGUE = "iosApp/StarApp/Localizable.xcstrings"  # D-342: the app's resources alone, never the tests'
XCODE_SHARED_RESOURCES = (
    "androidApp/src/main/assets/fonts/plus_jakarta_sans.ttf",
    "androidApp/src/main/assets/fonts/nunito.ttf",
    "androidApp/src/main/assets/fonts/noto_sans_arabic.ttf",
    "androidApp/src/main/assets/licences/OFL-PlusJakartaSans.txt",
    "androidApp/src/main/assets/licences/OFL-Nunito.txt",
    "androidApp/src/main/assets/licences/OFL-NotoSansArabic.txt",
    "androidApp/src/main/assets/licences/FONTS-SOURCE.txt",
    # D-345 (I8a): the demo dataset, the one copy Android's assets read (demo data only), read by DemoBundle.kt
    "shared/demo/demo-v1.json",
)
# Round 1 (1, 6): every object that is not a file, a built file, or a phase's or group's list of them, pinned whole as
# it is today: the project (its attributes, regions, targets), both targets (their phases, configuration lists,
# dependencies, products), the configuration lists, the proxy and the dependency, the phases and the groups. A new
# target, phase, group or list, or one changed, fails. Files are added only to the lists, under the rules below.
XCODE_PINNED_OBJECTS = {'5A0000000000000000000100': {'isa': 'PBXGroup', 'sourceTree': '<group>'},
 '5A0000000000000000000101': {'isa': 'PBXGroup', 'path': 'StarApp', 'sourceTree': '<group>'},
 '5A0000000000000000000102': {'isa': 'PBXGroup', 'path': 'StarAppTests', 'sourceTree': '<group>'},
 '5A0000000000000000000103': {'isa': 'PBXGroup', 'name': 'Products', 'sourceTree': '<group>'},
 '5A0000000000000000000300': {'buildConfigurations': ['5A0000000000000000000201', '5A0000000000000000000202'],
                              'defaultConfigurationIsVisible': '0',
                              'defaultConfigurationName': 'Release',
                              'isa': 'XCConfigurationList'},
 '5A0000000000000000000301': {'buildConfigurations': ['5A0000000000000000000203', '5A0000000000000000000204'],
                              'defaultConfigurationIsVisible': '0',
                              'defaultConfigurationName': 'Release',
                              'isa': 'XCConfigurationList'},
 '5A0000000000000000000302': {'buildConfigurations': ['5A0000000000000000000205', '5A0000000000000000000206'],
                              'defaultConfigurationIsVisible': '0',
                              'defaultConfigurationName': 'Release',
                              'isa': 'XCConfigurationList'},
 '5A0000000000000000000401': {'buildActionMask': '2147483647',
                              'isa': 'PBXResourcesBuildPhase',
                              'runOnlyForDeploymentPostprocessing': '0'},
 '5A0000000000000000000402': {'buildActionMask': '2147483647',
                              'isa': 'PBXResourcesBuildPhase',
                              'runOnlyForDeploymentPostprocessing': '0'},
 '5A0000000000000000000501': {'buildActionMask': '2147483647',
                              'isa': 'PBXSourcesBuildPhase',
                              'runOnlyForDeploymentPostprocessing': '0'},
 '5A0000000000000000000502': {'buildActionMask': '2147483647',
                              'isa': 'PBXSourcesBuildPhase',
                              'runOnlyForDeploymentPostprocessing': '0'},
 '5A0000000000000000000601': {'isa': 'PBXTargetDependency',
                              'target': '5A0000000000000000000D01',
                              'targetProxy': '5A0000000000000000000C01'},
 '5A0000000000000000000701': {'isa': 'PBXVariantGroup', 'name': 'InfoPlist.strings', 'sourceTree': '<group>'},
 '5A0000000000000000000C01': {'containerPortal': '5A0000000000000000000E00',
                              'isa': 'PBXContainerItemProxy',
                              'proxyType': '1',
                              'remoteGlobalIDString': '5A0000000000000000000D01',
                              'remoteInfo': 'StarApp'},
 '5A0000000000000000000D01': {'buildConfigurationList': '5A0000000000000000000301',
                              'buildPhases': ['5A0000000000000000000501',
                                              '5A0000000000000000000F01',
                                              '5A0000000000000000000401'],
                              'buildRules': [],
                              'dependencies': [],
                              'isa': 'PBXNativeTarget',
                              'name': 'StarApp',
                              'productName': 'StarApp',
                              'productReference': '5A0000000000000000000A11',
                              'productType': 'com.apple.product-type.application'},
 '5A0000000000000000000D02': {'buildConfigurationList': '5A0000000000000000000302',
                              'buildPhases': ['5A0000000000000000000502',
                                              '5A0000000000000000000F02',
                                              '5A0000000000000000000402'],
                              'buildRules': [],
                              'dependencies': ['5A0000000000000000000601'],
                              'isa': 'PBXNativeTarget',
                              'name': 'StarAppTests',
                              'productName': 'StarAppTests',
                              'productReference': '5A0000000000000000000A12',
                              'productType': 'com.apple.product-type.bundle.unit-test'},
 '5A0000000000000000000E00': {'attributes': {'BuildIndependentTargetsInParallel': '1',
                                             'LastSwiftUpdateCheck': '1500',
                                             'LastUpgradeCheck': '1500',
                                             'TargetAttributes': {'5A0000000000000000000D01': {'CreatedOnToolsVersion': '15.0'},
                                                                  '5A0000000000000000000D02': {'CreatedOnToolsVersion': '15.0',
                                                                                               'TestTargetID': '5A0000000000000000000D01'}}},
                              'buildConfigurationList': '5A0000000000000000000300',
                              'compatibilityVersion': 'Xcode 14.0',
                              'developmentRegion': 'en',
                              'hasScannedForEncodings': '0',
                              'isa': 'PBXProject',
                              'knownRegions': ['en', 'ar', 'fr', 'de', 'Base'],
                              'mainGroup': '5A0000000000000000000100',
                              'productRefGroup': '5A0000000000000000000103',
                              'projectDirPath': '',
                              'projectRoot': '',
                              'targets': ['5A0000000000000000000D01', '5A0000000000000000000D02']},
 '5A0000000000000000000F01': {'buildActionMask': '2147483647',
                              'isa': 'PBXFrameworksBuildPhase',
                              'runOnlyForDeploymentPostprocessing': '0'},
 '5A0000000000000000000F02': {'buildActionMask': '2147483647',
                              'isa': 'PBXFrameworksBuildPhase',
                              'runOnlyForDeploymentPostprocessing': '0'}}
# Every build setting of every configuration, as it is today: one more, one fewer or one changed fails (no Info.plist
# file or preprocessing, no entitlements, no .xcconfig base, no Swift or linker flags, Swift 5 mode, so no bare-slash
# regex), until a decision changes this table with its review.
XCODE_BUILD_SETTINGS = {'5A0000000000000000000201': ('Debug',
                              {'ALWAYS_SEARCH_USER_PATHS': 'NO',
                               'CLANG_ENABLE_MODULES': 'YES',
                               'DEBUG_INFORMATION_FORMAT': 'dwarf',
                               'ENABLE_TESTABILITY': 'YES',
                               'IPHONEOS_DEPLOYMENT_TARGET': '16.0',
                               'ONLY_ACTIVE_ARCH': 'YES',
                               'SDKROOT': 'iphoneos',
                               'SWIFT_ACTIVE_COMPILATION_CONDITIONS': 'DEBUG',
                               'SWIFT_OPTIMIZATION_LEVEL': '-Onone',
                               'SWIFT_VERSION': '5.0'}),
 '5A0000000000000000000202': ('Release',
                              {'ALWAYS_SEARCH_USER_PATHS': 'NO',
                               'CLANG_ENABLE_MODULES': 'YES',
                               'DEBUG_INFORMATION_FORMAT': 'dwarf-with-dsym',
                               'IPHONEOS_DEPLOYMENT_TARGET': '16.0',
                               'SDKROOT': 'iphoneos',
                               'SWIFT_COMPILATION_MODE': 'wholemodule',
                               'SWIFT_OPTIMIZATION_LEVEL': '-O',
                               'SWIFT_VERSION': '5.0',
                               'VALIDATE_PRODUCT': 'YES'}),
 '5A0000000000000000000203': ('Debug',
                              {'CURRENT_PROJECT_VERSION': '1',
                               'FRAMEWORK_SEARCH_PATHS[sdk=iphoneos*]': '$(SRCROOT)/../shared/build/bin/iosArm64/debugFramework',
                               'FRAMEWORK_SEARCH_PATHS[sdk=iphonesimulator*]': '$(SRCROOT)/../shared/build/bin/iosSimulatorArm64/debugFramework',
                               'GENERATE_INFOPLIST_FILE': 'YES',
                               'INFOPLIST_KEY_CFBundleDisplayName': 'STARUCATION',
                               'INFOPLIST_KEY_UIApplicationSceneManifest_Generation': 'YES',
                               'INFOPLIST_KEY_UILaunchScreen_Generation': 'YES',
                               'INFOPLIST_KEY_UISupportedInterfaceOrientations': 'UIInterfaceOrientationPortrait '
                                                                                 'UIInterfaceOrientationLandscapeLeft '
                                                                                 'UIInterfaceOrientationLandscapeRight',
                               'INFOPLIST_KEY_UISupportedInterfaceOrientations_iPad': 'UIInterfaceOrientationPortrait '
                                                                                      'UIInterfaceOrientationPortraitUpsideDown '
                                                                                      'UIInterfaceOrientationLandscapeLeft '
                                                                                      'UIInterfaceOrientationLandscapeRight',
                               'LD_RUNPATH_SEARCH_PATHS': ['$(inherited)', '@executable_path/Frameworks'],
                               'MARKETING_VERSION': '0.1.0',
                               'OTHER_LDFLAGS': ['$(inherited)', '-framework', 'StarCore'],
                               'PRODUCT_BUNDLE_IDENTIFIER': 'com.starucation.ios.preview',
                               'PRODUCT_NAME': '$(TARGET_NAME)',
                               'SWIFT_EMIT_LOC_STRINGS': 'YES',
                               'TARGETED_DEVICE_FAMILY': '1,2'}),
 '5A0000000000000000000204': ('Release',
                              {'CURRENT_PROJECT_VERSION': '1',
                               'FRAMEWORK_SEARCH_PATHS[sdk=iphoneos*]': '$(SRCROOT)/../shared/build/bin/iosArm64/releaseFramework',
                               'FRAMEWORK_SEARCH_PATHS[sdk=iphonesimulator*]': '$(SRCROOT)/../shared/build/bin/iosSimulatorArm64/releaseFramework',
                               'GENERATE_INFOPLIST_FILE': 'YES',
                               'INFOPLIST_KEY_CFBundleDisplayName': 'STARUCATION',
                               'INFOPLIST_KEY_UIApplicationSceneManifest_Generation': 'YES',
                               'INFOPLIST_KEY_UILaunchScreen_Generation': 'YES',
                               'INFOPLIST_KEY_UISupportedInterfaceOrientations': 'UIInterfaceOrientationPortrait '
                                                                                 'UIInterfaceOrientationLandscapeLeft '
                                                                                 'UIInterfaceOrientationLandscapeRight',
                               'INFOPLIST_KEY_UISupportedInterfaceOrientations_iPad': 'UIInterfaceOrientationPortrait '
                                                                                      'UIInterfaceOrientationPortraitUpsideDown '
                                                                                      'UIInterfaceOrientationLandscapeLeft '
                                                                                      'UIInterfaceOrientationLandscapeRight',
                               'LD_RUNPATH_SEARCH_PATHS': ['$(inherited)', '@executable_path/Frameworks'],
                               'MARKETING_VERSION': '0.1.0',
                               'OTHER_LDFLAGS': ['$(inherited)', '-framework', 'StarCore'],
                               'PRODUCT_BUNDLE_IDENTIFIER': 'com.starucation.ios.preview',
                               'PRODUCT_NAME': '$(TARGET_NAME)',
                               'SWIFT_EMIT_LOC_STRINGS': 'YES',
                               'TARGETED_DEVICE_FAMILY': '1,2'}),
 '5A0000000000000000000205': ('Debug',
                              {'BUNDLE_LOADER': '$(TEST_HOST)',
                               'CURRENT_PROJECT_VERSION': '1',
                               'FRAMEWORK_SEARCH_PATHS[sdk=iphoneos*]': '$(SRCROOT)/../shared/build/bin/iosArm64/debugFramework',
                               'FRAMEWORK_SEARCH_PATHS[sdk=iphonesimulator*]': '$(SRCROOT)/../shared/build/bin/iosSimulatorArm64/debugFramework',
                               'GENERATE_INFOPLIST_FILE': 'YES',
                               'MARKETING_VERSION': '0.1.0',
                               'PRODUCT_BUNDLE_IDENTIFIER': 'com.starucation.ios.preview.tests',
                               'PRODUCT_NAME': '$(TARGET_NAME)',
                               'TARGETED_DEVICE_FAMILY': '1,2',
                               'TEST_HOST': '$(BUILT_PRODUCTS_DIR)/StarApp.app/$(BUNDLE_EXECUTABLE_FOLDER_PATH)/StarApp'}),
 '5A0000000000000000000206': ('Release',
                              {'BUNDLE_LOADER': '$(TEST_HOST)',
                               'CURRENT_PROJECT_VERSION': '1',
                               'FRAMEWORK_SEARCH_PATHS[sdk=iphoneos*]': '$(SRCROOT)/../shared/build/bin/iosArm64/releaseFramework',
                               'FRAMEWORK_SEARCH_PATHS[sdk=iphonesimulator*]': '$(SRCROOT)/../shared/build/bin/iosSimulatorArm64/releaseFramework',
                               'GENERATE_INFOPLIST_FILE': 'YES',
                               'MARKETING_VERSION': '0.1.0',
                               'PRODUCT_BUNDLE_IDENTIFIER': 'com.starucation.ios.preview.tests',
                               'PRODUCT_NAME': '$(TARGET_NAME)',
                               'TARGETED_DEVICE_FAMILY': '1,2',
                               'TEST_HOST': '$(BUILT_PRODUCTS_DIR)/StarApp.app/$(BUNDLE_EXECUTABLE_FOLDER_PATH)/StarApp'})}
# Round 1 (3, 4): the scheme and the test plan pinned whole: every element with all its attributes, in order (the
# test plan it names, the containers, the configurations, a custom LLDB file or working folder), and the test plan's
# whole JSON value (its targets, configurations, languages and the one environment variable).
XCODE_SCHEME_PINNED = [('Scheme', {'LastUpgradeVersion': '1500', 'version': '1.7'}),
 ('BuildAction', {'buildImplicitDependencies': 'YES', 'parallelizeBuildables': 'YES'}),
 ('BuildActionEntries', {}),
 ('BuildActionEntry',
  {'buildForAnalyzing': 'YES', 'buildForProfiling': 'YES', 'buildForRunning': 'YES', 'buildForTesting': 'YES'}),
 ('BuildableReference',
  {'BlueprintIdentifier': '5A0000000000000000000D01',
   'BlueprintName': 'StarApp',
   'BuildableIdentifier': 'primary',
   'BuildableName': 'StarApp.app',
   'ReferencedContainer': 'container:StarApp.xcodeproj'}),
 ('TestAction',
  {'buildConfiguration': 'Debug',
   'selectedDebuggerIdentifier': 'Xcode.DebuggerFoundation.Debugger.LLDB',
   'selectedLauncherIdentifier': 'Xcode.DebuggerFoundation.Launcher.LLDB',
   'shouldUseLaunchSchemeArgsEnv': 'YES'}),
 ('TestPlans', {}),
 ('TestPlanReference', {'default': 'YES', 'reference': 'container:StarApp.xctestplan'}),
 ('LaunchAction',
  {'allowLocationSimulation': 'YES',
   'buildConfiguration': 'Debug',
   'debugDocumentVersioning': 'YES',
   'debugServiceExtension': 'internal',
   'ignoresPersistentStateOnLaunch': 'NO',
   'launchStyle': '0',
   'selectedDebuggerIdentifier': 'Xcode.DebuggerFoundation.Debugger.LLDB',
   'selectedLauncherIdentifier': 'Xcode.DebuggerFoundation.Launcher.LLDB',
   'useCustomWorkingDirectory': 'NO'}),
 ('BuildableProductRunnable', {'runnableDebuggingMode': '0'}),
 ('BuildableReference',
  {'BlueprintIdentifier': '5A0000000000000000000D01',
   'BlueprintName': 'StarApp',
   'BuildableIdentifier': 'primary',
   'BuildableName': 'StarApp.app',
   'ReferencedContainer': 'container:StarApp.xcodeproj'})]
XCODE_TEST_PLAN_PINNED = {'configurations': [{'id': '5A0E4A1C-0001-4E00-8000-000000000001',
                     'name': 'English',
                     'options': {'environmentVariableEntries': [{'key': 'STAR_EXPECTED_LANGUAGE', 'value': 'en'}],
                                 'language': 'en',
                                 'region': 'GB'}},
                    {'id': '5A0E4A1C-0002-4E00-8000-000000000002',
                     'name': 'Arabic',
                     'options': {'environmentVariableEntries': [{'key': 'STAR_EXPECTED_LANGUAGE', 'value': 'ar'}],
                                 'language': 'ar',
                                 'region': 'QA'}}],
 'defaultOptions': {},
 'testTargets': [{'target': {'containerPath': 'container:StarApp.xcodeproj',
                             'identifier': '5A0000000000000000000D02',
                             'name': 'StarAppTests'}}],
 'version': 1}
# The files iosApp/ may hold: the app's and the tests' Swift, the two InfoPlist.strings, the project, its scheme, the test
# plan and ci.sh (D-304). Any other (a .plist, .entitlements, .xcconfig, .xcprivacy, a script, a workspace, a package
# manifest) waits for a decision that gives it rules.
IOS_FILES = re.compile(r"iosApp/StarApp(?:Tests)?/(?:[\w-]+/)*[\w-]+\.swift|iosApp/StarApp/(?:en|ar)\.lproj/InfoPlist\.strings|"
                       r"iosApp/StarApp/Localizable\.xcstrings|"  # D-342: the wording catalogue, generated
                       r"iosApp/StarApp\.xcodeproj/project\.pbxproj|"
                       r"iosApp/StarApp\.xcodeproj/xcshareddata/xcschemes/StarApp\.xcscheme|iosApp/StarApp\.xctestplan|iosApp/ci\.sh")
# Anywhere else in the repository: Apple's package, property-list, signing, project, scheme, test-plan and strings kinds.
APPLE_KINDS = re.compile(r"(?:^|/)(?:Package\.swift|Package\.resolved|Podfile|Podfile\.lock|Cartfile|Cartfile\.resolved)$|"
                         r"\.(?:plist|entitlements|xcconfig|xcprivacy|xcworkspacedata|mobileprovision|xcfilelist|xctestplan|"
                         r"xcscheme|xcstrings|strings|stringsdict|pbxproj)$|"
                         r"\.(?:xcodeproj|xcworkspace|playground|xcassets|lproj)(?:/|$)", re.I)


def xcode_project_problems(text: str | None, paths: list | None = None) -> list:
    """The Xcode project's findings against its closed lists (D-318). [paths]: the tracked paths (the index's)."""
    label = XCODE_PROJECT
    if text is None:
        return [f"{label}: missing or not UTF-8 text, so the gate cannot check it (fail closed)"]
    if paths is None:
        paths = [rel(p) for p in tracked_files()]
    tracked = set(paths)
    try:
        root = parse_pbx(text)
    except PbxError as e:
        return [f"{label}: {e}, so the gate cannot read it (fail closed)"]
    objects = root.get("objects") if isinstance(root, dict) else None
    if not isinstance(objects, dict) or set(root) != {"archiveVersion", "classes", "objectVersion", "objects", "rootObject"} \
            or root.get("classes") != {} or root.get("archiveVersion") != "1" or root.get("objectVersion") != "56" \
            or root.get("rootObject") != "5A0000000000000000000E00" or not all(isinstance(o, dict) for o in objects.values()):
        return [f"{label}: not the shape Xcode writes, or not this project (fail closed)"]
    out = []

    def obj(oid):
        return objects.get(oid) if isinstance(oid, str) else None

    for oid, o in objects.items():
        isa = o.get("isa")
        if isa not in XCODE_KEYS:
            out.append(f"{label}: {oid} is a {isa}, a kind outside the closed list (a script phase, a package or a build "
                       f"rule waits for a decision)")
            continue
        extra = set(o) - XCODE_KEYS[isa]
        if extra:
            out.append(f"{label}: {oid} ({isa}) has keys outside the closed list: {', '.join(sorted(extra))}")
        if isa in ("PBXFileReference", "PBXBuildFile", "XCBuildConfiguration"):
            continue
        want = XCODE_PINNED_OBJECTS.get(oid)
        got = {k: v for k, v in o.items() if not (k == "files" and isa.endswith("BuildPhase")
                                                  or k == "children" and isa in ("PBXGroup", "PBXVariantGroup"))}
        if want is None:
            out.append(f"{label}: {oid} ({isa}) is an object the pinned project does not have (a decision adds it)")
        elif got != want:
            changed = sorted(k for k in set(got) | set(want) if got.get(k) != want.get(k))
            out.append(f"{label}: {oid} ({isa}) differs from the pinned project in {', '.join(changed)}")
    for oid in sorted(set(XCODE_PINNED_OBJECTS) - set(objects)):
        out.append(f"{label}: the pinned object {oid} is gone")

    # Files: each reached once from the main group, its path resolved through the groups, a tracked file iosApp/ takes.
    resolved, seen = {}, set()

    def walk(gid, base):
        g = obj(gid)
        if not g or gid in seen:
            out.append(f"{label}: {gid} is reached twice, or is no object")
            return
        seen.add(gid)
        for child in g.get("children", []) if isinstance(g.get("children"), list) else [None]:
            c = obj(child)
            if not c:
                out.append(f"{label}: {gid} lists {child}, which is no object")
                continue
            sub = c.get("path")
            if c.get("sourceTree") not in XCODE_SOURCE_TREES or not (sub is None or isinstance(sub, str)):
                out.append(f"{label}: {child} has a source tree or path outside the closed list")
                continue
            if c.get("sourceTree") == "SOURCE_ROOT":  # D-340: a shared font or licence, by its exact path
                shared = sub[3:] if isinstance(sub, str) and sub.startswith("../") else None
                if c.get("isa") != "PBXFileReference" or shared not in XCODE_SHARED_RESOURCES:
                    out.append(f"{label}: {child} is from the project's folder but not one of the shared fonts, "
                               f"licences or demo dataset: {sub} (D-340, D-345)")
                    continue
                if child in resolved:
                    out.append(f"{label}: {child} is listed twice")
                resolved[child] = shared
                continue
            if isinstance(sub, str) and (sub.startswith(("/", "~")) or ".." in sub.split("/") or "$" in sub or "\\" in sub):
                out.append(f"{label}: {child} names a path outside the project: {sub}")
                continue
            here = base + "/" + sub if sub else base
            if c.get("isa") in ("PBXGroup", "PBXVariantGroup"):
                walk(child, here)
            elif c.get("isa") == "PBXFileReference":
                if child in resolved:
                    out.append(f"{label}: {child} is listed twice")
                resolved[child] = here if c.get("sourceTree") == "<group>" else None
            else:
                out.append(f"{label}: {gid} lists a {c.get('isa')}")

    walk("5A0000000000000000000100", "iosApp")
    # Round 2 (N6): the products group holds the two products only.
    if sorted(objects.get("5A0000000000000000000103", {}).get("children", [])) != sorted(
            [objects[t].get("productReference") for t in (APP_TARGET, TEST_TARGET) if t in objects]):
        out.append(f"{label}: the products group holds something other than the two products")
    products = {t.get("productReference") for t in objects.values() if t.get("isa") == "PBXNativeTarget"}
    for oid, o in objects.items():
        if o.get("isa") != "PBXFileReference":
            continue
        types = [o[k] for k in ("lastKnownFileType", "explicitFileType") if k in o]
        where = resolved.get(oid)
        if len(types) != 1 or types[0] not in XCODE_FILE_TYPES:
            out.append(f"{label}: {oid} has the file type {types}, outside the closed list")
        # Round 2 (N6): the type goes with the name both ways, a product's type with a product only; a file's `name` is
        # absent, or, for a localised strings file, its region (the path's .lproj).
        path_ = str(o.get("path", ""))
        want_type = ("sourcecode.swift" if path_.endswith(".swift") else "text.plist.strings" if path_.endswith(".strings")
                     else "wrapper.application" if path_.endswith(".app") else "wrapper.cfbundle" if path_.endswith(".xctest")
                     else "file" if path_.endswith(".ttf") else "text" if path_.endswith(".txt")
                     else "text.json.xcstrings" if path_.endswith(".xcstrings")
                     else "text.json" if path_ == "../shared/demo/demo-v1.json"  # D-345 (review L6): that one file
                     else None)
        if types != [want_type]:
            out.append(f"{label}: {oid} ({path_}) has the type {types}, not its name's ({want_type})")
        if (want_type in ("wrapper.application", "wrapper.cfbundle")) != (o.get("sourceTree") == "BUILT_PRODUCTS_DIR"):
            out.append(f"{label}: {oid} is a product kind outside the products, or the reverse")
        if "name" in o and not (want_type == "text.plist.strings" and path_ == f"{o['name']}.lproj/InfoPlist.strings"):
            out.append(f"{label}: {oid} has a name ({o['name']}) other than its strings file's region")
        if oid not in resolved:
            out.append(f"{label}: {oid} is a file no group lists")
        elif where is None:
            if oid not in products or o.get("sourceTree") != "BUILT_PRODUCTS_DIR":
                out.append(f"{label}: {oid} is a built product no target makes")
        else:
            shared = o.get("sourceTree") == "SOURCE_ROOT" and where in XCODE_SHARED_RESOURCES
            if where not in tracked or not (IOS_FILES.fullmatch(where) or shared):
                out.append(f"{label}: {oid} resolves to {where}, not a tracked file iosApp/ takes")
            if (types == ["sourcecode.swift"]) != where.endswith(".swift"):
                out.append(f"{label}: {oid} ({where}) is typed {types}, which its name does not match")

    # Round 1 (1): what each target builds, by where the file is: the app's Swift and strings in the app, the tests'
    # Swift in the tests, so a file under iosApp/StarAppTests/ (read as test code) never ships in the app.
    def built(phase_id):
        files = []
        for bid in (obj(phase_id) or {}).get("files", []):
            b = obj(bid)
            ref = obj(b.get("fileRef")) if b and b.get("isa") == "PBXBuildFile" else None
            if not ref or ref.get("isa") not in ("PBXFileReference", "PBXVariantGroup"):
                out.append(f"{label}: {phase_id} builds {bid}, which is not a file of the project")
                continue
            refs = [b["fileRef"]] if ref["isa"] == "PBXFileReference" else list(ref.get("children", []))
            files += [resolved.get(r) for r in refs]
        return files

    shared_built = []
    for target, folder in ((APP_TARGET, "iosApp/StarApp/"), (TEST_TARGET, "iosApp/StarAppTests/")):
        compiled = set()
        for phase in (obj(target) or {}).get("buildPhases", []):
            kind_ = (obj(phase) or {}).get("isa")
            for where in built(phase):
                if kind_ == "PBXSourcesBuildPhase" and isinstance(where, str):
                    compiled.add(where)
                ok = isinstance(where, str) and where.startswith(folder) and (
                    kind_ == "PBXSourcesBuildPhase" and where.endswith(".swift")
                    or kind_ == "PBXResourcesBuildPhase" and where.endswith(".strings")
                    or target == APP_TARGET and kind_ == "PBXResourcesBuildPhase" and where == IOS_CATALOGUE)
                if target == APP_TARGET and kind_ == "PBXResourcesBuildPhase" and where in XCODE_SHARED_RESOURCES:
                    ok = True  # D-340: a shared font or licence, into the app's bundle only
                    shared_built.append(where)
                if not ok:
                    out.append(f"{label}: the {'app' if target == APP_TARGET else 'tests'} target's {kind_} builds {where}, "
                               f"outside {folder} or of the wrong kind")
        # D-343 (I9a): every tracked Swift file under the target's folder is one its Sources phase builds, so a file
        # the gates read and pass is never left out of the build (and its render tests) unnoticed.
        for where in sorted(f for f in tracked if f.startswith(folder) and f.endswith(".swift") and f not in compiled):
            out.append(f"{label}: {where} is tracked but the {'app' if target == APP_TARGET else 'tests'} target's "
                       f"Sources phase does not build it")

    if sorted(shared_built) != sorted(XCODE_SHARED_RESOURCES):
        out.append(f"{label}: the app's resources hold the shared fonts, licences and demo dataset other than "
                   f"once each, all eight (a font never ships without its licence, D-340; the demo dataset, D-345)")

    settings = {oid: (o.get("name"), o.get("buildSettings")) for oid, o in objects.items() if o.get("isa") == "XCBuildConfiguration"}
    for oid in sorted(set(settings) | set(XCODE_BUILD_SETTINGS)):
        if oid not in XCODE_BUILD_SETTINGS:
            out.append(f"{label}: {oid} is a build configuration the pinned table does not have")
            continue
        if oid not in settings:
            out.append(f"{label}: the pinned build configuration {oid} is gone")
            continue
        name, got = settings[oid]
        want_name, want = XCODE_BUILD_SETTINGS[oid]
        if name != want_name:
            out.append(f"{label}: {oid} is named {name}, pinned as {want_name}")
        got = got if isinstance(got, dict) else {}
        for key in sorted(set(got) | set(want)):
            if got.get(key) != want.get(key):
                out.append(f"{label}: {oid} ({want_name}) build setting {key} is {got.get(key)!r}, pinned as "
                           f"{want.get(key)!r} (a change waits for a decision)")
    return out


def xcode_scheme_problems(text: str | None) -> list:
    label = XCODE_SCHEME
    if text is None:
        return [f"{label}: missing or not UTF-8 text, so the gate cannot check it (fail closed)"]
    try:
        root = ET.fromstring(text)
    except ET.ParseError as e:
        return [f"{label}: not well-formed XML ({e}), so the gate cannot check it (fail closed)"]
    got = [(el.tag, dict(el.attrib)) for el in root.iter()]
    if got != XCODE_SCHEME_PINNED:
        return [f"{label}: differs from the pinned scheme (an element or attribute added, removed or changed: a pre- or "
                f"post-action, another test plan or container, a custom LLDB file, environment or arguments wait for a "
                f"decision)"]
    return []


def xcode_test_plan_problems(text: str | None) -> list:
    label = XCODE_TEST_PLAN
    if text is None:
        return [f"{label}: missing or not UTF-8 text, so the gate cannot check it (fail closed)"]
    def no_twice(pairs):  # round 2 (N4): a key twice is a plan two readers may read apart
        keys = [k for k, _ in pairs]
        if len(keys) != len(set(keys)):
            raise ValueError("a key twice")
        return dict(pairs)
    try:
        plan = json.loads(text, object_pairs_hook=no_twice)
    except ValueError:
        return [f"{label}: not JSON, or a key twice, so the gate cannot check it (fail closed)"]
    # Compared as written, kinds too: `1.0` or `true` is not the pinned `1`.
    if json.dumps(plan, sort_keys=True) != json.dumps(XCODE_TEST_PLAN_PINNED, sort_keys=True):
        return [f"{label}: differs from the pinned test plan (its targets, configurations, options and environment are a "
                f"closed value)"]
    return []


def ios_file_problems(paths: list) -> list:
    """Every tracked path against the iOS app's closed file list and Apple's kinds (D-318)."""
    out = []
    lowered = {}
    for r in paths:
        lowered.setdefault(r.lower(), []).append(r)
        if r.lower().startswith("iosapp/") and not r.startswith("iosApp/"):
            out.append(f"{r}: iosApp/ in another case, which a case-insensitive checkout reads as iosApp/ (D-318)")
        elif r.startswith("iosApp/") and not IOS_FILES.fullmatch(r):
            out.append(f"{r}: a file iosApp/ does not take (its kind waits for a decision that gives it rules, D-318)")
        elif not r.startswith("iosApp/") and APPLE_KINDS.search(r):
            out.append(f"{r}: an Apple package, property-list, signing or project file outside the pinned project (D-318)")
    for same in lowered.values():
        if len(same) > 1:
            out.append(f"{', '.join(sorted(same))}: paths that differ only in case, one file on a case-insensitive checkout (D-318)")
    return out

def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--merged-manifest", action="append", default=[])
    args = ap.parse_args()
    problems: list = []
    # The index's copies (D-270); one that is not UTF-8 is a finding, never read as empty (D-271, L6).
    manifest = text_or_problem(MAIN, problems)
    source = text_or_problem(MAIN_ACTIVITY, problems)
    problems += parsed(lambda: manifest_problems(
        manifest, lambda app, attr, out: xml_ref(app, attr, "AndroidManifest.xml", out), "AndroidManifest.xml"),
        "AndroidManifest.xml")
    problems += signed_shell_problems(source)
    if not problems:
        problems += self_test(manifest, lambda app, attr, out: xml_ref(app, attr, "AndroidManifest.xml", out), source)
    for merged in args.merged_manifest:
        problems += merged_file_problems(merged)
    # D-318: the Xcode project, its scheme and test plan, and the files iosApp/ may hold, from the index (D-270).
    files = {rel(p): p for p in tracked_files()}
    paths = list(files)
    problems += ios_file_problems(paths)
    for name, check in ((XCODE_PROJECT, xcode_project_problems), (XCODE_SCHEME, xcode_scheme_problems),
                        (XCODE_TEST_PLAN, xcode_test_plan_problems)):
        text = read_text(files[name]) if name in files else None
        problems += check(text, paths) if check is xcode_project_problems else check(text)
    problems += ios_cover_problems({name: read_text(path) for name, path in files.items()
                                    if name.startswith("iosApp/StarApp/") and name.endswith(".swift")})
    problems += ios_store_problems({name: read_text(path) for name, path in files.items() if name.startswith("iosApp/")})
    problems += ios_cover_window_problems({name: read_text(path) for name, path in files.items() if name.startswith("iosApp/")})
    problems += ios_files_problems({name: read_text(path) for name, path in files.items() if name.startswith("iosApp/")})
    problems += ios_lock_problems({name: read_text(path) for name, path in files.items() if name.startswith("iosApp/")})
    problems += ios_lock_call_site_problems({name: read_text(path) for name, path in files.items()
                                             if name.startswith("shared/src/") and "Main/" in name and name.endswith(".kt")})
    problems += ios_config_run_problems({name: read_text(path) for name, path in files.items()
                                         if name.startswith("shared/src/") and "Main/" in name and name.endswith(".kt")})
    problems += ios_config_swift_problems({name: read_text(path) for name, path in files.items()
                                           if name.startswith("iosApp/") and name.endswith(".swift")})
    problems += ios_record_problems({name: read_text(path) for name, path in files.items() if name in IOS_RECORD_FILES})
    problems += lock_parity_problems({name: read_text(path) for name, path in files.items() if name in LOCK_PARITY_FILES})
    problems += android_sealed_problems({name: read_text(path) for name, path in files.items()
                                         if name.startswith("androidApp/src/main/") and name.endswith(".kt")})
    problems += android_lock_active_problems({name: read_text(path) for name, path in files.items()
                                              if name == ANDROID_LOCK_LAYER_FILE})
    problems += ios_session_lock_problems({name: read_text(path) for name, path in files.items()
                                           if (name.startswith("shared/src/ios") and name.endswith(".kt"))
                                           or (name.startswith("iosApp/") and name.endswith(".swift"))})
    problems += ios_session_store_problems({name: read_text(path) for name, path in files.items()
                                            if (name.startswith("shared/src/ios") and name.endswith(".kt"))
                                            or (name.startswith("iosApp/") and name.endswith(".swift"))})
    problems += ios_request_hold_problems({name: read_text(path) for name, path in files.items()
                                           if (name.startswith("shared/src/") and "Main/" in name and name.endswith(".kt"))
                                           or (name.startswith("iosApp/") and name.endswith(".swift"))})
    problems += ios_language_problems({name: read_text(path) for name, path in files.items() if name.startswith("iosApp/")})
    problems += ios_appearance_problems({name: read_text(path) for name, path in files.items() if name.startswith("iosApp/")})
    problems += ios_onboarding_problems({name: read_text(path) for name, path in files.items()
                                         if name.startswith(("iosApp/", IOS_KOTLIN_MAIN))})
    finish("Manifest gate", problems)


# I5a (D-321): the cover view called by the app's scene (docs/IOS.md section 6). The app's entry point reads the
# scene's phase and lays the cover over the shell whenever the phase is not active, so the app switcher's snapshot
# shows the wordmark only; the cover itself is the wordmark on the system background, filling the window. Both are
# pinned as written (comments blanked, white space collapsed), so a change to either is a reviewed change here.
IOS_APP = "iosApp/StarApp/StarApp.swift"
IOS_COVER_FILE = "iosApp/StarApp/ShellView.swift"
IOS_APP_SCENE = ("@main struct StarApp: App { @Environment(\\.scenePhase) private var phase init() { StarSecureStore.prepare() "
                 "StarCoverWindow.install() _ = IosConfig.shared.refresh() } var body: some Scene { WindowGroup { ShellRoot() } "
                 ".onChange(of: phase) { next in if next == .active { _ = IosConfig.shared.refresh() } } } } "
                 "struct ShellRoot: View { @Environment(\\.scenePhase) private var phase var body: some View { "
                 "ShellView() .overlay { if phase != .active { ShellCover() } } } }")
# #259 review (Z1): the pinned files hold no conditional compilation (an `#if false` branch could hold the pinned text
# while another branch builds), and the app has exactly one entry point, in StarApp.swift. Read on the code alone,
# strings and comments blanked.
IOS_PINNED_SWIFT_DIRECTIVE = re.compile(r"#\s*(?:if|elseif|else|endif|sourceLocation)\b")
IOS_COVER = (
    # D-353 (the liaison's ruling 1): the cover takes the chosen light or dark from the hold in memory, opaque and
    # full-bleed; Z3b: VoiceOver reads the wordmark in the app's language, from the catalogue (ستاريوكيشن in Arabic)
    'struct ShellCover: View { @ObservedObject private var looks: StarAppearanceHold = StarAppearanceHold'
    '.current ?? StarAppearanceHold.untouched @Environment(\\.colorScheme) private var phone var body: som'
    'e View { let keeper: StarAppearanceHold = looks Text(verbatim: "STARUCATION") .font(.largeTitle.bold'
    '()) .accessibilityLabel(StarWords.phrase(StarWordKey.brandWordmark, shown: nil)) .frame(maxWidth: .i'
    'nfinity, maxHeight: .infinity) .background(.background) .environment(\\.colorScheme, keeper.scheme ??'
    ' phone) } }'
)


# I5d (D-324): the Keychain store, pinned where it holds the owner's terms: Android's seven store files and twelve
# entry names, the fixed service prefix (no bundle look-up), the query that is never synchronised, and the wipe at
# launch that clears every store after a reinstall before anything reads (the app's init calls it, above). No access
# group anywhere in iosApp/, comments and strings too, and no keychain-access-groups entitlement.
IOS_STORE_FILE = "iosApp/StarApp/Platform/SecureStore.swift"
# #269 review (S-M1): the whole store, as written (comments blanked, whitespace collapsed), as ShellCover and
# KeepNothingDarwin are pinned: a write to a plain file, an item synchronised, a write that always succeeds or an
# update that drops the accessibility class fails, wherever in the file it stands. A change to the store is a change
# here, reviewed against the owner's terms (D-324).
IOS_STORE_SOURCE = (
    'import Foundation import Security enum StarStoreRead: Equatable { case found(String), absent, '
    'unavailable } enum StarStoreName: String, CaseIterable { case session, demo, pending, pending2, '
    'offline, checkout, lock case choices } enum StarStoreEntry: String, CaseIterable { case sessions, sessionKey = '
    '"session-key", held, checkoutHeld = "checkout:held", lockInfo = "lock-info" case appLock, '
    'appLockOwner = "appLock.owner", appLockEarlierOwner = "appLock.earlierOwner", expiredTryAt, owner '
    'case demoProgress = "demo-progress", pendingSignOut = "pending-sign-out" case offlineKey = '
    '"offline-key" case lockDataKey = "lock-data-key" case chosenLanguage = "language" case chosenTheme = "theme" case chosenDarkMode = "darkMode" case displaySizes } final class StarSecureStore { static let '
    'servicePrefix = "com.starucation.app.store." private let store: StarStoreName init(store: '
    'StarStoreName) { self.store = store } private func query(_ entry: StarStoreEntry?) -> [CFString: '
    'Any] { var base: [CFString: Any] = [kSecClass: kSecClassGenericPassword, kSecAttrService: '
    'StarSecureStore.servicePrefix + store.rawValue, kSecAttrSynchronizable: kCFBooleanFalse as Any] if '
    'let entry { base[kSecAttrAccount] = entry.rawValue } return base } func read(_ entry: '
    'StarStoreEntry) -> StarStoreRead { var search = query(entry) search[kSecReturnData] = true '
    'search[kSecMatchLimit] = kSecMatchLimitOne var found: CFTypeRef? let status = '
    'SecItemCopyMatching(search as CFDictionary, &found) return StarSecureStore.reading(status, found) } '
    'static func reading(_ status: OSStatus, _ found: CFTypeRef?) -> StarStoreRead { if status == '
    'errSecItemNotFound { return StarStoreRead.absent } guard status == errSecSuccess, let data = found '
    'as? Data, let kept = String(data: data, encoding: .utf8) else { return StarStoreRead.unavailable } '
    'return StarStoreRead.found(kept) } @discardableResult func put(_ entry: StarStoreEntry, _ secret: '
    'String) -> Bool { let data = Data(secret.utf8) var item = query(entry) item[kSecValueData] = data '
    'item[kSecAttrAccessible] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly let added = SecItemAdd(item '
    'as CFDictionary, nil) guard added == errSecDuplicateItem else { return added == errSecSuccess } let '
    'change: [CFString: Any] = [kSecValueData: data, kSecAttrAccessible: '
    'kSecAttrAccessibleWhenUnlockedThisDeviceOnly] return SecItemUpdate(query(entry) as CFDictionary, '
    'change as CFDictionary) == errSecSuccess } func add(_ entry: StarStoreEntry, _ secret: String) -> '
    'StarStoreRead { var item = query(entry) item[kSecValueData] = Data(secret.utf8) '
    'item[kSecAttrAccessible] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly let added = SecItemAdd(item '
    'as CFDictionary, nil) if added == errSecSuccess { return StarStoreRead.found(secret) } return added '
    '== errSecDuplicateItem ? read(entry) : StarStoreRead.unavailable } @discardableResult func delete(_ '
    'entry: StarStoreEntry) -> Bool { StarSecureStore.gone(SecItemDelete(query(entry) as CFDictionary)) '
    '} @discardableResult func clear() -> Bool { StarSecureStore.gone(SecItemDelete(query(nil) as '
    'CFDictionary)) } private static func gone(_ status: OSStatus) -> Bool { status == errSecSuccess || '
    'status == errSecItemNotFound } static func prepare(folder: URL? = try? FileManager.default.url(for: '
    '.applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true), wipe: () -> '
    'Bool = { let stores = StarSecureStore.clearAll(); let key = StarEnclaveLockKey().delete(); return '
    'stores && key }) { let files = FileManager.default guard var marker = '
    'folder?.appendingPathComponent("set-up") else { _ = wipe() return } if files.fileExists(atPath: '
    'marker.path) { return } guard wipe() else { return } if files.createFile(atPath: marker.path, '
    'contents: Data()) { var values = URLResourceValues() values.isExcludedFromBackup = true try? '
    'marker.setResourceValues(values) } } static func clearAll() -> Bool { var cleared = true for kind '
    'in StarStoreName.allCases { cleared = StarSecureStore(store: kind).clear() && cleared } return '
    'cleared } }'
)
IOS_STORE_NEVER = re.compile(r"kSecAttrAccessGroup|keychain-access-groups|kSecUseDataProtectionKeychain|kSecAttrSynchronizableAny|kCFBooleanTrue")


def ios_store_problems(files: dict) -> list:
    """The store holds the owner's terms as pinned, and no file of iosApp/ names an access group (D-324). [files]: path
    to text for iosApp/'s files."""
    out = []
    for name, text in sorted(files.items()):
        if text is not None and IOS_STORE_NEVER.search(text):
            out.append(f"{name}: names {IOS_STORE_NEVER.search(text).group(0)}; the Keychain items have no access group "
                       f"and are never synchronised (D-324)")
    # #269 review (W-L1): only the scene's pinned `init() { StarSecureStore.prepare() }` runs the launch wipe, and only the
    # store names `wipe`, so no app file can write the set-up marker without wiping (`prepare(wipe: { true })`).
    # A reference, a trailing closure or a backticked name counts too. Calling clearAll() elsewhere stays allowed.
    for name, text in sorted(files.items()):
        if text is None or not name.startswith("iosApp/StarApp/") or not name.endswith(".swift") or name == IOS_STORE_FILE:
            continue
        code = swift_code_text(text)  # a backtick is no word character, so `prepare` is read as prepare
        uses = len(re.findall(r"(?<![\w$])prepare(?![\w$])", code))
        if uses != (1 if name == IOS_APP else 0):
            out.append(f"{name}: names prepare {uses} time(s); only StarApp's pinned init() runs the launch wipe (D-324)")
        if re.search(r"(?<![\w$])wipe(?![\w$])", code):
            out.append(f"{name}: names wipe; only the store chooses how the launch wipe runs (D-324)")
    if IOS_APP not in files and IOS_STORE_FILE not in files:
        return out
    store = _swift_collapsed(files.get(IOS_STORE_FILE) or "")
    store_code = " ".join(swift_code_text(files.get(IOS_STORE_FILE) or "").split())
    if store_code.count(IOS_LOCK_WIPE) != 1 or store_code.count("StarEnclaveLockKey") != 1 \
            or "if files.fileExists(atPath: marker.path) { return } guard wipe() else { return } if files.createFile(" not in store_code:
        out.append(f"{IOS_STORE_FILE}: the launch wipe clears every store and the lock key, both always, and writes the marker "
                   f"only when both did (D-333, D-324)")
    if store != IOS_STORE_SOURCE:
        at = next((k for k, (x, y) in enumerate(zip(store, IOS_STORE_SOURCE)) if x != y), min(len(store), len(IOS_STORE_SOURCE)))
        out.append(f"{IOS_STORE_FILE}: must hold, as pinned, the whole store; it differs at: {store[max(0, at - 30):at + 40]!r} (D-324)")
    return out


# Z3 (D-327): the cover as a window of its own, above the alert level, so a view presented over the shell (StarConfirm's
# alert) is covered too; ShellRoot's overlay stays as the second layer. One reviewed file, pinned whole as written
# (comments blanked, whitespace collapsed), as the store is. Besides the pin, each of the owner's terms has its own rule
# and message, so a change to the pin cannot hide one: the one level, the one root (ShellCover alone), never key, no
# look-up of the app's windows, and the window's names in its file and its test file alone. The app's init alone calls
# install, once; the test file posts the scene's three notifications and nothing else.
IOS_COVER_WINDOW_FILE = "iosApp/StarApp/Platform/CoverWindow.swift"
IOS_COVER_WINDOW_TESTS = "iosApp/StarAppTests/StarCoverWindowTests.swift"
IOS_COVER_WINDOW_SOURCE = (
    'import SwiftUI import UIKit enum StarCoverWindow { @MainActor private static var covers: '
    '[ObjectIdentifier: UIWindow] = [:] @MainActor static func install() { '
    'NotificationCenter.default.addObserver(forName: UIScene.willDeactivateNotification, object: nil, '
    'queue: OperationQueue.main) { note in let scene = note.object as? UIWindowScene '
    'MainActor.assumeIsolated { cover(scene) } } NotificationCenter.default.addObserver(forName: '
    'UIScene.didActivateNotification, object: nil, queue: OperationQueue.main) { note in let scene = '
    'note.object as? UIWindowScene MainActor.assumeIsolated { uncover(scene) } } '
    'NotificationCenter.default.addObserver(forName: UIScene.didDisconnectNotification, object: nil, '
    'queue: OperationQueue.main) { note in let scene = note.object as? UIWindowScene '
    'MainActor.assumeIsolated { drop(scene) } } } @MainActor private static func cover(_ scene: '
    'UIWindowScene?) { guard let scene else { return } if covers[ObjectIdentifier(scene)] == nil { let '
    'window = UIWindow(windowScene: scene) window.windowLevel = UIWindow.Level.alert + 1 '
    'window.rootViewController = UIHostingController(rootView: ShellCover()) '
    'covers[ObjectIdentifier(scene)] = window } covers[ObjectIdentifier(scene)]?.isHidden = false '
    'covers[ObjectIdentifier(scene)]?.accessibilityElementsHidden = false } @MainActor private static '
    'func uncover(_ scene: UIWindowScene?) { guard let scene else { return } '
    'covers[ObjectIdentifier(scene)]?.accessibilityElementsHidden = true '
    'covers[ObjectIdentifier(scene)]?.isHidden = true } @MainActor private static func drop(_ scene: '
    'UIWindowScene?) { guard let scene else { return } covers[ObjectIdentifier(scene)]?.isHidden = true '
    'covers[ObjectIdentifier(scene)] = nil } }'
)
IOS_COVER_WINDOW_NAMES = re.compile(
    r"(?<![\w$])(UIWindow|UIWindowScene|UIHostingController|windowLevel|rootViewController|isHidden|NotificationCenter|"
    r"addObserver|willDeactivateNotification|didActivateNotification|didDisconnectNotification|StarCoverWindow)(?![\w$])")
IOS_COVER_WINDOW_TEST_HELD = frozenset({"UIWindow", "UIWindowScene", "UIHostingController", "windowLevel",
                                        "rootViewController", "isHidden"})
# D-357 (the liaison's capture ruling): the one capture reader, pinned whole as written (comments blanked, whitespace
# collapsed): UIKit alone, the scene's capture state on iOS 17 and later and the window's own screen on iOS 16 (no
# UIScreen.main), the iOS 16 change heard through one capture notification; so it alone, besides the cover window's
# file, may name NotificationCenter and addObserver
IOS_CAPTURE_FILE = "iosApp/StarApp/StarCapture.swift"
IOS_CAPTURE_SOURCE = (
    'import SwiftUI import UIKit struct StarCaptureWatch: UIViewRepresentable { let tell: (Bool) -> Void '
    'init(whenChanged: @escaping (Bool) -> Void) { self.tell = whenChanged } func makeUIView(context: '
    'Context) -> StarCaptureProbe { StarCaptureProbe(told: tell) } func updateUIView(_ uiView: '
    'StarCaptureProbe, context: Context) {} } final class StarCaptureProbe: UIView { let told: (Bool) -> '
    'Void var watching: NSObjectProtocol? init(told: @escaping (Bool) -> Void) { self.told = told '
    'super.init(frame: CGRect()) isUserInteractionEnabled = false isAccessibilityElement = false if '
    '#available(iOS 17.0, *) { registerForTraitChanges([UITraitSceneCaptureState.self]) { [weak self] (_: '
    'StarCaptureProbe, _: UITraitCollection) in self?.look() } } else { watching = '
    'NotificationCenter.default.addObserver(forName: UIScreen.capturedDidChangeNotification, object: nil, '
    'queue: OperationQueue.main) { [weak self] _ in self?.look() } } } required init?(coder: NSCoder) { '
    'nil } deinit { if let watching { NotificationCenter.default.removeObserver(watching) } } override '
    'func didMoveToWindow() { look() } func look() { if #available(iOS 17.0, *) { '
    'told(traitCollection.sceneCaptureState == UISceneCaptureState.active) } else { '
    'told(window?.windowScene?.screen.isCaptured ?? false) } } }'
)
IOS_CAPTURE_PINNED = "".join(IOS_CAPTURE_SOURCE)
IOS_COVER_WINDOW_KEY = re.compile(r"(?<![\w$])(makeKeyAndVisible|makeKey|becomeKey|UIApplication|connectedScenes|"
                                  r"windows|keyWindow|isKeyWindow)(?![\w$])")
IOS_COVER_WINDOW_LEVEL = "window.windowLevel = UIWindow.Level.alert + 1"
IOS_COVER_WINDOW_ROOT = "window.rootViewController = UIHostingController(rootView: ShellCover())"
IOS_COVER_WINDOW_INIT = re.compile(r"(?<![\w$])init\(\) \{ StarSecureStore\.prepare\(\) StarCoverWindow\.install\(\) "
                                   r"_ = IosConfig\.shared\.refresh\(\) \}")  # D-334: then the config run
IOS_COVER_WINDOW_POST = re.compile(r"NotificationCenter\.default\.post\(name: UIScene\.(?:willDeactivate|didActivate|"
                                   r"didDisconnect)Notification, object: scene\)")


def ios_cover_window_problems(files: dict) -> list:
    """The cover window holds the owner's terms (Z3, D-327). [files]: path to text for iosApp/'s files."""
    swift = {name: text for name, text in files.items() if name.endswith(".swift") and text is not None}
    if IOS_APP not in files and IOS_COVER_WINDOW_FILE not in files:
        return []  # no iOS app in this tree
    out = []
    window = swift.get(IOS_COVER_WINDOW_FILE)
    if window is None:
        return [f"{IOS_COVER_WINDOW_FILE}: missing; the cover window lies over what is presented above the shell (D-327)"]
    code = " ".join(swift_code_text(window).split())
    if IOS_PINNED_SWIFT_DIRECTIVE.search(code):
        out.append(f"{IOS_COVER_WINDOW_FILE}: conditional compilation in a pinned file, so the pinned text may not be "
                   f"what is built (D-327)")
    if code.count("windowLevel") != 1 or code.count(IOS_COVER_WINDOW_LEVEL) != 1:
        out.append(f"{IOS_COVER_WINDOW_FILE}: the cover's one level is UIWindow.Level.alert + 1, set once, above the "
                   f"window holding an alert (D-327)")
    if code.count("rootViewController") != 1 or code.count("rootView:") != 1 or code.count(IOS_COVER_WINDOW_ROOT) != 1:
        out.append(f"{IOS_COVER_WINDOW_FILE}: the cover's one root hosts ShellCover() alone, so it shows the wordmark and "
                   f"no pupil's data (D-327)")
    # D-327: hidden from VoiceOver whenever the cover is hidden: true in uncover, false in cover, once each
    at = {f: code.find(f"private static func {f}(") for f in ("cover", "uncover", "drop")}
    hidden, shown = code.find("accessibilityElementsHidden = true"), code.find("accessibilityElementsHidden = false")
    if (code.count("accessibilityElementsHidden") != 2 or code.count("accessibilityElementsHidden = true") != 1
            or min(at.values()) < 0  # with two in all and one true, the one false follows
            or not at["uncover"] < hidden < at["drop"] or not at["cover"] < shown < at["uncover"]):
        out.append(f"{IOS_COVER_WINDOW_FILE}: the cover's elements are hidden from VoiceOver in uncover and shown in "
                   f"cover, once each, so VoiceOver never stops on a hidden cover (D-327)")
    for m in IOS_COVER_WINDOW_KEY.finditer(code):
        out.append(f"{IOS_COVER_WINDOW_FILE}: names {m.group(1)}; the cover is never made key and looks up no window "
                   f"of the app's, so input and focus stay with the scene's own (D-327)")
    collapsed = _swift_collapsed(window)
    if collapsed != IOS_COVER_WINDOW_SOURCE:
        at = next((k for k, (x, y) in enumerate(zip(collapsed, IOS_COVER_WINDOW_SOURCE)) if x != y),
                  min(len(collapsed), len(IOS_COVER_WINDOW_SOURCE)))
        out.append(f"{IOS_COVER_WINDOW_FILE}: must hold, as pinned, the whole cover window; it differs at: "
                   f"{collapsed[max(0, at - 30):at + 40]!r} (D-327)")
    capture = swift.get(IOS_CAPTURE_FILE)
    if capture is not None and " ".join(swift_code_text(capture).replace("`", "").split()) != IOS_CAPTURE_PINNED:
        out.append(f"{IOS_CAPTURE_FILE}: must hold, as pinned, the whole capture reader (D-357)")
    for name, text in sorted(swift.items()):
        if name == IOS_COVER_WINDOW_FILE:
            continue
        other = swift_code_text(text).replace("`", "")
        flat = " ".join(other.split())
        if name == IOS_CAPTURE_FILE and flat == IOS_CAPTURE_PINNED:
            continue  # D-357: the pinned capture reader's one notification
        if name == IOS_APP:
            if not IOS_COVER_WINDOW_INIT.search(flat) or flat.count("install") != 1 or flat.count("StarCoverWindow") != 1:
                out.append(f"{IOS_APP}: the scene's init() alone calls StarCoverWindow.install(), once, after the launch "
                           f"wipe (D-327)")
            continue
        if re.search(r"(?<![\w$])install(?![\w$])", other):
            out.append(f"{name}: names install; the scene's init() alone installs the cover window, once (D-327)")
        if name == IOS_COVER_WINDOW_TESTS:
            for m in IOS_COVER_WINDOW_KEY.finditer(other):
                if m.group(1) in ("makeKeyAndVisible", "makeKey", "becomeKey"):
                    out.append(f"{name}: names {m.group(1)}; no window is made key here (D-327)")
            if len(re.findall(r"(?<![\w$])NotificationCenter(?![\w$])", flat)) != len(IOS_COVER_WINDOW_POST.findall(flat)) \
                    or re.search(r"(?<![\w$])(?:addObserver|StarCoverWindow)(?![\w$])", flat):
                out.append(f"{name}: the tests post the scene's will-deactivate, did-activate and did-disconnect "
                           f"notifications for the scene and nothing else (D-327)")
            continue
        for m in IOS_COVER_WINDOW_NAMES.finditer(other):
            # Another test may host a view in a window of its own (StarKitRenderTests, D-341), so in the tests the
            # cover's own names alone are confined: the scene's notifications, an observer and the cover's type.
            if name.startswith("iosApp/StarApp/") or m.group(1) not in IOS_COVER_WINDOW_TEST_HELD:
                out.append(f"{name}: names {m.group(1)}, which the cover window's file and its tests alone may (D-327)")
    return out


# I5e (D-330): the offline copy's files, one reviewed file, pinned whole as written (comments blanked, whitespace
# collapsed), as the store and the cover window are. Besides the pin, each of the liaison's terms has its own rule and
# message, so a change to the pin cannot hide one: every write atomic with complete file protection; the one folder out
# of backup; a file named `offline-` and the SHA-256's hex alone (the Q3 allowance, exact text, this file alone); the
# entry's name as the seal's authenticated data; the key through StarSecureStore's one entry; CryptoKit on its closed
# list (Q2: no nonce, HMAC, private key or agreement); and nothing of iCloud.
IOS_FILES_FILE = "iosApp/StarApp/Platform/EncryptedFiles.swift"
IOS_FILES_SOURCE = (
    'import CryptoKit import Foundation import StarCore final class StarEncryptedFiles: NSObject, '
    'EncryptedEntries { private let folder: URL? init(folder: URL? = StarEncryptedFiles.home()) { '
    'self.folder = folder } static func home() -> URL? { let files = FileManager.default guard let '
    'support = try? files.url(for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: '
    'nil, create: true) else { return nil } var folder = support.appendingPathComponent("offline", '
    'isDirectory: true) guard (try? files.createDirectory(at: folder, withIntermediateDirectories: '
    'true)) != nil else { return nil } var values = URLResourceValues() values.isExcludedFromBackup = '
    'true guard (try? folder.setResourceValues(values)) != nil else { return nil } return folder } '
    'static let writeOptions: Data.WritingOptions = [.atomic, .completeFileProtection] private static '
    'let digits = Array("0123456789abcdef") static func fileName(_ entry: String) -> String { '
    'SHA256.hash(data: Data(entry.utf8)).reduce(into: "offline-") { hex, byte in '
    'hex.append(StarEncryptedFiles.digits[Int(byte >> 4)]) hex.append(StarEncryptedFiles.digits[Int(byte '
    '& 15)]) } } private func key() -> SymmetricKey? { switch StarSecureStore(store: '
    'StarStoreName.offline).read(StarStoreEntry.offlineKey) { case StarStoreRead.found(let kept): if let '
    'usable = StarEncryptedFiles.symmetric(kept) { return usable } guard StarSecureStore(store: '
    'StarStoreName.offline).delete(StarStoreEntry.offlineKey) else { return nil } return madeKey() case '
    'StarStoreRead.absent: return madeKey() case StarStoreRead.unavailable: return nil } } private func '
    'madeKey() -> SymmetricKey? { let made = SymmetricKey(size: .bits256) let encoded = '
    'made.withUnsafeBytes { bytes in Data(bytes) }.base64EncodedString() guard case '
    'StarStoreRead.found(let kept) = StarSecureStore(store: StarStoreName.offline) '
    '.add(StarStoreEntry.offlineKey, encoded) else { return nil } return '
    'StarEncryptedFiles.symmetric(kept) } static func symmetric(_ kept: String) -> SymmetricKey? { '
    'Data(base64Encoded: kept).flatMap { data in data.count == 32 ? SymmetricKey(data: data) : nil } } '
    'func read(entry: String) -> EntryRead { StarEncryptedFiles.reading(entry, folder, '
    'StarSecureStore(store: StarStoreName.offline).read(StarStoreEntry.offlineKey)) } static func '
    'reading(_ entry: String, _ folder: URL?, _ kept: StarStoreRead) -> EntryRead { guard let folder '
    'else { return EntryRead(outcome: EntryOutcome.unreadable, entryText: nil) } let key: SymmetricKey '
    'switch kept { case StarStoreRead.found(let stored): guard let usable = '
    'StarEncryptedFiles.symmetric(stored) else { return EntryRead(outcome: EntryOutcome.missing, '
    'entryText: nil) } key = usable case StarStoreRead.absent: return EntryRead(outcome: '
    'EntryOutcome.missing, entryText: nil) case StarStoreRead.unavailable: return EntryRead(outcome: '
    'EntryOutcome.unreadable, entryText: nil) } let file = '
    'folder.appendingPathComponent(StarEncryptedFiles.fileName(entry)) guard '
    'FileManager.default.fileExists(atPath: file.path) else { return EntryRead(outcome: '
    'EntryOutcome.missing, entryText: nil) } guard let sealed = try? Data(contentsOf: file) else { '
    'return EntryRead(outcome: EntryOutcome.unreadable, entryText: nil) } guard let box = try? '
    'AES.GCM.SealedBox(combined: sealed), let plain = try? AES.GCM.open(box, using: key, authenticating: '
    'Data(entry.utf8)), let opened = StarEncryptedFiles.utf8Words(plain) else { try? '
    'FileManager.default.removeItem(at: file) return EntryRead(outcome: EntryOutcome.missing, entryText: '
    'nil) } return EntryRead(outcome: EntryOutcome.present, entryText: opened) } func put(entry: String, '
    'words: String) -> Bool { guard let folder, let key = key(), let box = try? '
    'AES.GCM.seal(Data(words.utf8), using: key, authenticating: Data(entry.utf8)), let sealed = '
    'box.combined else { return false } let file = '
    'folder.appendingPathComponent(StarEncryptedFiles.fileName(entry)) return (try? sealed.write(to: '
    'file, options: StarEncryptedFiles.writeOptions)) != nil } func clear() { if let folder, let kept = '
    'try? FileManager.default.contentsOfDirectory(atPath: folder.path) { for listed in kept where '
    'listed.hasPrefix("offline-") { try? FileManager.default.removeItem(at: '
    'folder.appendingPathComponent(listed)) } } StarSecureStore(store: '
    'StarStoreName.offline).delete(StarStoreEntry.offlineKey) } static func lockSeal(_ words: String, _ '
    'key: Data, _ entry: String) -> String? { guard key.count == 32, !entry.isEmpty, let box = try? '
    'AES.GCM.seal(Data(words.utf8), using: SymmetricKey(data: key), authenticating: Data(entry.utf8)), '
    'let sealed = box.combined else { return nil } return "L1:" + sealed.base64EncodedString() } static '
    'func lockOpen(_ stored: String, _ key: Data, _ entry: String) -> String? { let parts = '
    'stored.components(separatedBy: "L1:") guard key.count == 32, !entry.isEmpty, parts.count == 2, '
    'parts[0].isEmpty, let bytes = Data(base64Encoded: parts[1]), let box = try? '
    'AES.GCM.SealedBox(combined: bytes), let plain = try? AES.GCM.open(box, using: SymmetricKey(data: '
    'key), authenticating: Data(entry.utf8)) else { return nil } return '
    'StarEncryptedFiles.utf8Words(plain) } static func utf8Words(_ plain: Data) -> String? { '
    'String(data: plain, encoding: .utf8) } }'
)
IOS_FILES_WRITE = "sealed.write(to: file, options: StarEncryptedFiles.writeOptions)"
# The liaison's ruling on run 53101320387: the write's options are one named constant, used once, so the simulator's
# tests check the very options every write uses; the file's class itself is read on a device (DEVICE-ROUND.md).
IOS_FILES_WRITE_OPTIONS = "static let writeOptions: Data.WritingOptions = [.atomic, .completeFileProtection]"
IOS_FILES_PATHS = ('appendingPathComponent("offline", isDirectory: true)', "appendingPathComponent(StarEncryptedFiles.fileName(entry))",
                   "appendingPathComponent(listed)")
IOS_FILES_NAME = 'SHA256.hash(data: Data(entry.utf8)).reduce(into: "offline-") { hex, byte in'
IOS_FILES_SEAL = "AES.GCM.seal(Data(words.utf8), using: key, authenticating: Data(entry.utf8))"
IOS_FILES_OPEN = "AES.GCM.open(box, using: key, authenticating: Data(entry.utf8))"
# D-333 (the liaison's ruling): the app lock's values, in Android LockLayer's format, under a key passed for the one call
IOS_LOCK_SEAL = "AES.GCM.seal(Data(words.utf8), using: SymmetricKey(data: key), authenticating: Data(entry.utf8))"
IOS_LOCK_OPEN = "AES.GCM.open(box, using: SymmetricKey(data: key), authenticating: Data(entry.utf8))"
IOS_LOCK_VALUE_TERMS = (
    "static func lockSeal(_ words: String, _ key: Data, _ entry: String) -> String? { guard key.count == 32, !entry.isEmpty,",
    "static func lockOpen(_ stored: String, _ key: Data, _ entry: String) -> String? { let parts = stored.components(separatedBy: ",
    "guard key.count == 32, !entry.isEmpty, parts.count == 2, parts[0].isEmpty,",
)
IOS_FILES_NEVER = re.compile(r"(?<![\w$])(Nonce|HMAC|P256|P384|P521|Curve25519|KeyAgreement|PrivateKey|PublicKey|ChaChaPoly|"
                             r"SharedSecret|HKDF|Insecure|SecItem\w*|kSec\w+|ubiquity\w*|Ubiquit\w*|iCloud\w*)(?![\w$])")


def ios_files_problems(files: dict) -> list:
    """The offline copy's files hold the liaison's terms (I5e, D-330). [files]: path to text for iosApp/'s files."""
    if IOS_APP not in files and IOS_FILES_FILE not in files:
        return []  # no iOS app in this tree
    text = files.get(IOS_FILES_FILE)
    if text is None:
        return [f"{IOS_FILES_FILE}: missing; the offline copy's encrypted files are kept there (D-330)"]
    out = []
    code = " ".join(swift_code_text(text).split())
    if IOS_PINNED_SWIFT_DIRECTIVE.search(code):
        out.append(f"{IOS_FILES_FILE}: conditional compilation in a pinned file, so the pinned text may not be what is built (D-330)")
    if code.count(".write(") != 1 or code.count(IOS_FILES_WRITE) != 1 or code.count(IOS_FILES_WRITE_OPTIONS) != 1 \
            or code.count("writeOptions") != 2 or code.count(".completeFileProtection") != 1 or code.count(".atomic") != 1:
        out.append(f"{IOS_FILES_FILE}: each file is written once, atomically, with complete file protection (D-330)")
    if code.count("values.isExcludedFromBackup = true") != 1 or code.count("setResourceValues(values)") != 1:
        out.append(f"{IOS_FILES_FILE}: the offline folder is excluded from backup (D-330)")
    # Read with the strings kept (comments blanked): the names are literals; the whole-file pin covers a string that
    # only looks like code.
    kept = _swift_collapsed(text)
    paths = re.findall(r"appendingPathComponent\((?:[^()]|\([^()]*\))*\)", kept)
    if sorted(set(paths)) != sorted(IOS_FILES_PATHS) or paths.count(IOS_FILES_PATHS[1]) != 2 or len(paths) != 4 \
            or kept.count(IOS_FILES_NAME) != 1 or kept.count('"offline-"') != 2:
        out.append(f"{IOS_FILES_FILE}: a file here is named `offline-` and its entry name's SHA-256 hex alone, never from "
                   f"the entry's text (the liaison's Q3, D-330)")
    if code.count("AES.GCM.seal(") != 2 or code.count(IOS_FILES_SEAL) != 1 or code.count("AES.GCM.open(") != 2 \
            or code.count(IOS_FILES_OPEN) != 1 or code.count(IOS_LOCK_SEAL) != 1 or code.count(IOS_LOCK_OPEN) != 1:
        out.append(f"{IOS_FILES_FILE}: each seal and open binds the entry's name as the authenticated data (D-330)")
    # R3's E-L2 on #278: the key is also read for each file and deleted when it is not 32 bytes, so five uses; still one add
    if code.count("StarStoreEntry.offlineKey") != 5 or code.count(".add(StarStoreEntry.offlineKey, encoded)") != 1 \
            or code.count("SymmetricKey(data:") != 3 or "data.count == 32 ? SymmetricKey(data: data) : nil" not in code \
            or code.count("SymmetricKey(size: .bits256)") != 1:
        out.append(f"{IOS_FILES_FILE}: the key is the offline store's one key entry, made once at 256 bits and added, "
                   f"never replaced (the liaison's Q1, D-330)")
    # D-333: the lock's values, in Android's format ("L1:", standard base64 of nonce, ciphertext and tag), the key 32
    # bytes and used for the one call only (no stored property in the file), the entry named
    kept_text = _swift_collapsed(text)
    if any(code.count(t) != 1 for t in IOS_LOCK_VALUE_TERMS) or kept_text.count('return "L1:" + sealed.base64EncodedString()') != 1 \
            or kept_text.count('components(separatedBy: "L1:")') != 1 \
            or re.search(r"(?<![\w$])(?:static\s+)?var\s+\w+\s*:", re.sub(r"func [^{]*\{.*", "", code)):
        out.append(f"{IOS_FILES_FILE}: the lock's values are sealed in Android's format under a 32-byte key passed for the one "
                   f"call, never kept, for a named entry (D-333)")
    for name, other in sorted(files.items()):
        if name.endswith(".swift") and other and name.startswith("iosApp/StarApp/") and name not in (IOS_FILES_FILE, IOS_LOCK_FILE) \
                and re.search(r"(?<![\w$])(lockSeal|lockOpen)(?![\w$])", swift_code_text(other)):
            out.append(f"{name}: seals the lock's values; only StarLockLayer (LockKeys.swift) and the tests call lockSeal and "
                       f"lockOpen (D-333)")
    for m in IOS_FILES_NEVER.finditer(code):
        out.append(f"{IOS_FILES_FILE}: names {m.group(1)}; CryptoKit chooses every nonce, and no other key, MAC, agreement, "
                   f"Keychain call or iCloud name is used here (the liaison's Q2, D-330)")
    collapsed = _swift_collapsed(text)
    if collapsed != IOS_FILES_SOURCE:
        at = next((k for k, (x, y) in enumerate(zip(collapsed, IOS_FILES_SOURCE)) if x != y), min(len(collapsed), len(IOS_FILES_SOURCE)))
        out.append(f"{IOS_FILES_FILE}: must hold, as pinned, the whole file; it differs at: "
                   f"{collapsed[max(0, at - 30):at + 40]!r} (D-330)")
    # the key entry is the offline files' alone
    for name, other in sorted(files.items()):
        if name.endswith(".swift") and other and name.startswith("iosApp/StarApp/") and name not in (IOS_FILES_FILE, IOS_STORE_FILE) \
                and re.search(r"(?<![\w$])offlineKey(?![\w$])", swift_code_text(other)):
            out.append(f"{name}: names offlineKey; the offline files' key is theirs alone (D-330)")
    return out


# I5f1 (D-332, the liaison's rulings of 2027-01-01): the app lock's key in one file. The app's one kind is the Secure
# Enclave's P-256 key, tagged, made permanent under the passcode and user presence; the public half seals the data key
# with no prompt and the private half opens it. One ECIES algorithm, its name read in Apple's documentation, checked
# before every use. No LocalAuthentication until I5f3, and no software key in app code: that is the test target's.
IOS_LOCK_FILE = "iosApp/StarApp/Platform/LockKeys.swift"
IOS_LOCK_TESTS = "iosApp/StarAppTests/StarLockKeysTests.swift"
# D-333 (the liaison's ruling (ii)): the launch wipe clears every store and the lock key, both always, and writes its
# marker only when both did: one exact text in SecureStore.swift, the one place outside LockKeys.swift that names the key
IOS_LOCK_WIPE = ("wipe: () -> Bool = { let stores = StarSecureStore.clearAll(); let key = StarEnclaveLockKey().delete(); "
                 "return stores && key }")
IOS_LOCK_SOURCE = (
    'import Foundation import Security import StarCore protocol StarLockKeyProvider { func makeKey() -> '
    'Bool func wrap(_ dataKey: Data) -> Data? func unwrap(_ wrapped: Data) -> Data? func delete() -> '
    'Bool } enum StarLockKeyRead { case found(SecKey), absent, unavailable } enum StarLockAlgorithm { '
    'static let wrapping: SecKeyAlgorithm = .eciesEncryptionCofactorVariableIVX963SHA256AESGCM } final '
    'class StarEnclaveLockKey: StarLockKeyProvider { static let keyTag = '
    'Data("com.starucation.app.lock-key".utf8) private func query() -> [CFString: Any] { [kSecClass: '
    'kSecClassKey, kSecAttrApplicationTag: StarEnclaveLockKey.keyTag, kSecAttrKeyType: '
    'kSecAttrKeyTypeECSECPrimeRandom, kSecAttrTokenID: kSecAttrTokenIDSecureEnclave] } private func '
    'kept() -> StarLockKeyRead { var search = query() search[kSecReturnRef] = true '
    'search[kSecMatchLimit] = kSecMatchLimitOne var found: CFTypeRef? let status = '
    'SecItemCopyMatching(search as CFDictionary, &found) return StarEnclaveLockKey.reading(status, '
    'found) } static func reading(_ status: OSStatus, _ found: CFTypeRef?) -> StarLockKeyRead { if '
    'status == errSecItemNotFound { return StarLockKeyRead.absent } guard status == errSecSuccess, let '
    'found else { return StarLockKeyRead.unavailable } guard CFGetTypeID(found) == SecKeyGetTypeID() '
    'else { return StarLockKeyRead.unavailable } return StarLockKeyRead.found(found as! SecKey) } func '
    'makeKey() -> Bool { guard !Thread.isMainThread else { return false } switch kept() { case '
    'StarLockKeyRead.found: return true case StarLockKeyRead.unavailable: return false case '
    'StarLockKeyRead.absent: break } guard let access = SecAccessControlCreateWithFlags(nil, '
    'kSecAttrAccessibleWhenPasscodeSetThisDeviceOnly, [.privateKeyUsage, .userPresence], nil) else { '
    'return false } let privateAttributes: [CFString: Any] = [kSecAttrIsPermanent: true, '
    'kSecAttrApplicationTag: StarEnclaveLockKey.keyTag, kSecAttrAccessControl: access] let attributes: '
    '[CFString: Any] = [kSecAttrKeyType: kSecAttrKeyTypeECSECPrimeRandom, kSecAttrKeySizeInBits: 256, '
    'kSecAttrTokenID: kSecAttrTokenIDSecureEnclave, kSecPrivateKeyAttrs: privateAttributes] return '
    'SecKeyCreateRandomKey(attributes as CFDictionary, nil) != nil } func wrap(_ dataKey: Data) -> Data? '
    '{ guard case StarLockKeyRead.found(let privateKey) = kept() else { return nil } return '
    'SecKeyCopyPublicKey(privateKey).flatMap { publicKey in StarEnclaveLockKey.sealing(dataKey, '
    'publicKey) } } func unwrap(_ wrapped: Data) -> Data? { guard !Thread.isMainThread else { return nil '
    '} guard case StarLockKeyRead.found(let privateKey) = kept() else { return nil } return '
    'StarEnclaveLockKey.opening(wrapped, privateKey) } func delete() -> Bool { let status = '
    'SecItemDelete(query() as CFDictionary) return status == errSecSuccess || status == '
    'errSecItemNotFound } static func sealing(_ dataKey: Data, _ publicKey: SecKey) -> Data? { guard '
    'SecKeyIsAlgorithmSupported(publicKey, .encrypt, StarLockAlgorithm.wrapping) else { return nil } '
    'return SecKeyCreateEncryptedData(publicKey, StarLockAlgorithm.wrapping, dataKey as CFData, nil) as '
    'Data? } static func opening(_ wrapped: Data, _ privateKey: SecKey) -> Data? { guard '
    'SecKeyIsAlgorithmSupported(privateKey, .decrypt, StarLockAlgorithm.wrapping) else { return nil } '
    'return SecKeyCreateDecryptedData(privateKey, StarLockAlgorithm.wrapping, wrapped as CFData, nil) as '
    'Data? } } final class StarLockLayer: NSObject, LockLayerSeam { private let keys: '
    'StarLockKeyProvider private var dataKey: Data? init(keys: StarLockKeyProvider = '
    'StarEnclaveLockKey()) { self.keys = keys } func makeKey() -> Bool { let provider: '
    'StarLockKeyProvider = keys return provider.makeKey() } func holdsWrappedKey() -> Bool { switch '
    'StarSecureStore(store: StarStoreName.lock).read(StarStoreEntry.lockDataKey) { case '
    'StarStoreRead.absent: return false case StarStoreRead.found, StarStoreRead.unavailable: return true '
    '} } func isOpen() -> Bool { dataKey != nil } func turnOn() -> Bool { let provider: '
    'StarLockKeyProvider = keys guard provider.makeKey(), var made = StarLockLayer.randomKey() else { '
    'return false } guard let wrapped = provider.wrap(made) else { StarLockLayer.zero(&made) return '
    'false } guard StarSecureStore(store: StarStoreName.lock).put(StarStoreEntry.lockDataKey, '
    'wrapped.base64EncodedString()) else { StarLockLayer.zero(&made) return false } replaceKey(made) '
    'return true } func turnOff() { closeKey() StarSecureStore(store: '
    'StarStoreName.lock).delete(StarStoreEntry.lockDataKey) let provider: StarLockKeyProvider = keys _ = '
    'provider.delete() } func closeKey() { if let held = dataKey?.count { dataKey?.resetBytes(in: 0 ..< '
    'held) } dataKey = nil } func openKey() -> Bool { let provider: StarLockKeyProvider = keys let '
    'stored: StarStoreRead = StarSecureStore(store: StarStoreName.lock).read(StarStoreEntry.lockDataKey) '
    'guard case StarStoreRead.found(let kept) = stored, let wrapped = Data(base64Encoded: kept), var '
    'opened = provider.unwrap(wrapped) else { return false } guard opened.count == 32 else { '
    'StarLockLayer.zero(&opened) return false } replaceKey(opened) return true } func sealWords(entry: '
    'String, words: String) -> String? { dataKey.flatMap { key in StarEncryptedFiles.lockSeal(words, '
    'key, entry) } } func openWords(entry: String, stored: String) -> String? { dataKey.flatMap { key in '
    'StarEncryptedFiles.lockOpen(stored, key, entry) } } private func replaceKey(_ key: Data) { '
    'closeKey() dataKey = key } static func randomKey() -> Data? { var bytes = Data(count: 32) let '
    'status = bytes.withUnsafeMutableBytes { raw in SecRandomCopyBytes(kSecRandomDefault, 32, '
    'raw.baseAddress!) } return status == errSecSuccess ? bytes : nil } static func zero(_ key: inout '
    'Data) { key.resetBytes(in: 0 ..< key.count) } }'
)
IOS_LOCK_ENCLAVE = "kSecAttrTokenID: kSecAttrTokenIDSecureEnclave"
IOS_LOCK_ACCESS = ("SecAccessControlCreateWithFlags(nil, kSecAttrAccessibleWhenPasscodeSetThisDeviceOnly, "
                   "[.privateKeyUsage, .userPresence], nil)")
IOS_LOCK_ALGORITHM = "static let wrapping: SecKeyAlgorithm = .eciesEncryptionCofactorVariableIVX963SHA256AESGCM"
IOS_LOCK_TAG = 'static let keyTag = Data("com.starucation.app.lock-key".utf8)'
# a software key's forms, and the prompt's, which I5f1 does not hold (the liaison's Q3 and Q6 rulings)
IOS_LOCK_NEVER = re.compile(r"(?<![\w$])(LAContext|LocalAuthentication|kSecUseAuthenticationContext|kSecUseAuthenticationUI|"
                            r"SecKeyCreateWithData|SecKeyGeneratePair|kSecAttrIsPermanent:\s*false|kSecAttrTokenIDSecureEnclave\s*\?|"
                            r"kSecAttrAccessibleAlways\w*|kSecAttrAccessibleAfterFirstUnlock\w*|kSecAttrSynchronizable|"
                            r"\.biometryCurrentSet|\.devicePasscode)(?![\w$])")


def ios_lock_problems(files: dict) -> list:
    """The app lock's key holds the liaison's terms (I5f1, D-332). [files]: path to text for iosApp/'s files."""
    if IOS_APP not in files and IOS_LOCK_FILE not in files:
        return []  # no iOS app in this tree
    text = files.get(IOS_LOCK_FILE)
    if text is None:
        return [f"{IOS_LOCK_FILE}: missing; the app lock's key is kept there (D-332)"]
    out = []
    code = " ".join(swift_code_text(text).split())
    kept = _swift_collapsed(text)
    if IOS_PINNED_SWIFT_DIRECTIVE.search(code):
        out.append(f"{IOS_LOCK_FILE}: conditional compilation in a pinned file, so the pinned text may not be what is built (D-332)")
    if re.findall(r"kSecAttrTokenID\w*", code) != ["kSecAttrTokenID", "kSecAttrTokenIDSecureEnclave"] * 2 \
            or code.count(IOS_LOCK_ENCLAVE) != 2 or code.count("SecKeyCreateRandomKey(") != 1 \
            or code.count("kSecAttrKeySizeInBits: 256") != 1 or code.count("kSecAttrKeyTypeECSECPrimeRandom") != 2:
        out.append(f"{IOS_LOCK_FILE}: the one key is the Secure Enclave's P-256 key, found and made with its token id alone "
                   f"(the liaison's Q3, D-332)")
    if code.count(IOS_LOCK_ACCESS) != 1 or code.count("kSecAttrAccessControl: access") != 1 \
            or code.count("kSecAttrIsPermanent: true") != 1:
        out.append(f"{IOS_LOCK_FILE}: the key is permanent under the passcode and user presence, this device only (D-142, D-332)")
    if code.count(IOS_LOCK_ALGORITHM) != 1 or code.count("StarLockAlgorithm.wrapping") != 4 \
            or code.count("SecKeyIsAlgorithmSupported(") != 2 or code.count("ecies") != 1:
        out.append(f"{IOS_LOCK_FILE}: every seal and open uses the one algorithm, checked before each use (D-332)")
    # the liaison's ruling b: making the key and opening the data key refuse the main thread, failing closed
    if "func makeKey() -> Bool { guard !Thread.isMainThread else { return false }" not in code \
            or "func unwrap(_ wrapped: Data) -> Data? { guard !Thread.isMainThread else { return nil }" not in code \
            or code.count("isMainThread") != 2 or "async" in code or "@MainActor" in code:
        out.append(f"{IOS_LOCK_FILE}: making the key and opening the data key refuse the main thread, failing closed (D-332)")
    # R3's M1 on #282: the key is read three ways, as the store's (D-324): only "not found" is absent, and makeKey makes a
    # key only then; unavailable makes none, and wrap and unwrap seal and open only a key that is found
    if code.count("return StarEnclaveLockKey.reading(status, found)") != 1 \
            or "if status == errSecItemNotFound { return StarLockKeyRead.absent }" not in code \
            or "guard status == errSecSuccess, let found else { return StarLockKeyRead.unavailable }" not in code \
            or "guard CFGetTypeID(found) == SecKeyGetTypeID() else { return StarLockKeyRead.unavailable }" not in code \
            or ("switch kept() { case StarLockKeyRead.found: return true case StarLockKeyRead.unavailable: return false "
                "case StarLockKeyRead.absent: break }") not in code \
            or code.count("guard case StarLockKeyRead.found(let privateKey) = kept() else { return nil }") != 2:
        out.append(f"{IOS_LOCK_FILE}: the key is read three ways, and a key is made only when none is found, never while the "
                   f"Keychain does not answer (R3's M1, D-324, D-332)")
    # D-333 (the liaison's conditions 3 and 4): the one random call, failing closed; best-effort zeroing on close and on
    # a failed turn-on; the layer makes the key through the provider alone, twice (ahead of a sign-in, and at turn-on)
    if code.count("SecRandomCopyBytes(kSecRandomDefault, 32, raw.baseAddress!)") != 1 or code.count("SecRandomCopyBytes(") != 1 \
            or code.count("return status == errSecSuccess ? bytes : nil") != 1 or code.count("resetBytes(in: 0 ..<") != 2 \
            or code.count("provider.makeKey()") != 2 or code.count("StarLockLayer.zero(&") != 3:
        out.append(f"{IOS_LOCK_FILE}: the data key's 32 bytes come from the one random call, failing closed, and are zeroed "
                   f"on close, as best effort (D-333)")
    if kept.count(IOS_LOCK_TAG) != 1 or code.count("StarEnclaveLockKey.keyTag") != 2 \
            or code.count("SecItemDelete(") != 1 or code.count("SecItemDelete(query() as CFDictionary)") != 1:
        out.append(f"{IOS_LOCK_FILE}: the key is found by its one fixed tag (D-332)")
    for m in IOS_LOCK_NEVER.finditer(code):
        out.append(f"{IOS_LOCK_FILE}: names {m.group(1)}; no prompt, software key or other protection here until I5f3 "
                   f"(the liaison's rulings, D-332)")
    if kept != IOS_LOCK_SOURCE:
        at = next((k for k, (x, y) in enumerate(zip(kept, IOS_LOCK_SOURCE)) if x != y), min(len(kept), len(IOS_LOCK_SOURCE)))
        out.append(f"{IOS_LOCK_FILE}: must hold, as pinned, the whole file; it differs at: {kept[max(0, at - 30):at + 40]!r} (D-332)")
    # the liaison's ruling d: a key is made (SecKeyCreateRandomKey) only here, with the Enclave's token, and in the test
    # target's software key alone, nowhere else under iosApp/
    for name, other in sorted(files.items()):
        if name.endswith(".swift") and other and name not in (IOS_LOCK_FILE, IOS_LOCK_TESTS) \
                and re.search(r"(?<![\w$])SecKeyCreateRandomKey(?![\w$])", swift_code_text(other)):
            out.append(f"{name}: makes a key; a software key is StarLockKeysTests.swift's alone (the liaison's ruling d, D-332)")
    tests = files.get(IOS_LOCK_TESTS)
    if tests is not None and (swift_code_text(tests).count("SecKeyCreateRandomKey(") != 1
                              or "kSecAttrTokenID" in swift_code_text(tests).split("private final class StarSoftwareLockKey")[-1]
                              .split("\n    }\n")[0]):  # R3's L1 on #282: code alone, so a comment is no token
        out.append(f"{IOS_LOCK_TESTS}: the software P-256 key is made once, in StarSoftwareLockKey, with no token (D-332)")
    # no other app file makes or holds a key: a software key, or any SecKey, is the test target's alone
    for name, other in sorted(files.items()):
        seen = swift_code_text(other or "")
        if name == IOS_STORE_FILE:  # D-333: the launch wipe's one exact text, there alone
            seen = " ".join(seen.split()).replace(IOS_LOCK_WIPE, "", 1)
        if name.endswith(".swift") and other and name.startswith("iosApp/StarApp/") and name != IOS_LOCK_FILE \
                and re.search(r"(?<![\w$])(SecKey\w*|kSecClassKey|kSecAttrTokenID\w*|StarEnclaveLockKey|StarLockAlgorithm|StarLockKeyProvider|StarLockKeyRead|StarLockLayer)(?![\w$])",
                              seen):
            out.append(f"{name}: makes or names a key; the app lock's key is LockKeys.swift's alone, and a software key the "
                       f"test target's (the liaison's Q3, D-332)")
    return out

# D-333 (the liaison's condition 3): the lock key is made at one Kotlin call site, IosAppGraph's prepareLockKey, on the
# background dispatcher under the account lock, and nothing waits for it. Read on the code alone.
IOS_GRAPH_FILE = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosAppGraph.kt"
IOS_LOCK_CALL_SITE = ("fun prepareLockKey(): Job? = lockLayer?.let { layer -> lockScope.launch { accountLock.withLock { "
                      "layer.makeKey() } } }")
IOS_LOCK_SCOPE = "private val lockScope = CoroutineScope(SupervisorJob() + lockRun.background)"
IOS_LOCK_LAYER_FILE = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosLockLayer.kt"
IOS_LOCK_BACKGROUND = "val background: CoroutineDispatcher = Dispatchers.Default,"
# D-335: the seam members no main Kotlin file calls until I5f2b pins where; D-400 (I5f2b1) pins turnOn's one call site
# and turnOff's, each as exact text in IosSessionLock.kt; openKey stays the declaration's alone until I5f3's prompt
IOS_LOCK_SEAM_GUARDED = ("turnOn", "openKey", "turnOff")
IOS_SESSION_LOCK_FILE = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosSessionLock.kt"
IOS_LOCK_SEAM_SITES = {
    "turnOn": "if (!layer.turnOn()) return@withLock null",
    "turnOff": "private fun turnOffLayer() { layer?.turnOff() counting.withLock { closeCount += 1 } }",
}


def ios_lock_call_site_problems(files: dict) -> list:
    """makeKey's one Kotlin call site (D-333). [files]: path to text for shared/'s main Kotlin files."""
    graph = files.get(IOS_GRAPH_FILE)
    if graph is None:
        return []
    out = []
    code = " ".join(code_only(graph).split())
    run = " ".join(code_only(files.get(IOS_LOCK_LAYER_FILE) or "").split())
    if code.count(IOS_LOCK_CALL_SITE) != 1 or code.count(IOS_LOCK_SCOPE) != 1 or run.count(IOS_LOCK_BACKGROUND) != 1 \
            or code.count("private val accountLock: PlatformLock = lockRun.lock") != 1 \
            or re.search(r"(?<![\w$])(runBlocking|Dispatchers\.Main|Dispatchers\.Unconfined|\.join\(\))", code + " " + run):
        out.append(f"{IOS_GRAPH_FILE}: the lock key is made at prepareLockKey alone, on the background dispatcher, under the "
                   f"account lock, and nothing waits for it (D-333)")
    # R3's M1 on #283: the bare word, so a function reference counts; the declaration in IosLockLayer.kt, the one call in
    # IosAppGraph.kt, nothing else. prepareLockKey is named in IosAppGraph.kt alone until I5f2b pins its one wiring site.
    for name, text in sorted(files.items()):
        kept = code_only(text)
        uses = len(re.findall(r"(?<![\w$])makeKey(?![\w$])", kept))
        if uses != (1 if name in (IOS_GRAPH_FILE, IOS_LOCK_LAYER_FILE) else 0):
            out.append(f"{name}: names makeKey {uses} time(s); the lock key is made at IosAppGraph.prepareLockKey alone (D-333)")
        if name != IOS_GRAPH_FILE and re.search(r"(?<![\w$])prepareLockKey(?![\w$])", kept):
            out.append(f"{name}: names prepareLockKey; it is IosAppGraph's alone until I5f2b pins its one wiring site (D-333)")
        # D-335 (R3's L4 on #283): turnOn makes the lock key inside Swift and openKey unwraps the data key, so, as makeKey,
        # each is named as a bare word in shared/'s main Kotlin at the seam's declaration alone (IosLockLayer.kt) until
        # I5f2b pins its call sites; a call, a function reference or a second declaration anywhere is found
        for member in IOS_LOCK_SEAM_GUARDED:
            named = len(re.findall(rf"(?<![\w$]){member}(?![\w$])", kept))
            site = IOS_LOCK_SEAM_SITES.get(member)
            wanted = 1 if name == IOS_LOCK_LAYER_FILE or (site and name == IOS_SESSION_LOCK_FILE) else 0
            if named != wanted or (site and name == IOS_SESSION_LOCK_FILE and " ".join(kept.split()).count(site) != 1):
                out.append(f"{name}: names {member} {named} time(s); it is the seam's declaration and D-400's pinned call site "
                           f"alone (D-335, D-400)")
    return out


# I9c1 (D-351, the liaison's ruling 2): the language chosen under More > Language is the one entry of the Keychain's
# choices store, kept and read in StarLanguageView.swift alone: only one of the closed enum's tags is stored (a pick's
# raw value), "Same as phone" deletes it, and reading it writes nothing, whatever it finds.
IOS_LANGUAGE_FILE = "iosApp/StarApp/StarLanguageView.swift"
IOS_LANGUAGE_READ = (
    "static func reading(_ given: StarStoreRead) -> StarLanguage? { switch given { case StarStoreRead.found(let stored): "
    "guard let known = LanguagePickKt.keptLanguage(storedTag: stored) else { return nil } return "
    "StarLanguage.school(known) case StarStoreRead.absent, StarStoreRead.unavailable: return nil } }"
)
IOS_LANGUAGE_ON_PHONE = (
    "static func onPhone() -> StarLanguage? { "
    "StarLanguageKeep.reading(StarSecureStore(store: StarStoreName.choices).read(StarStoreEntry.chosenLanguage)) }"
)
IOS_LANGUAGE_KEEP = (
    "static func keep(_ pick: StarLanguage?) -> Bool { let place: StarSecureStore = StarSecureStore(store: "
    "StarStoreName.choices) guard let saved = pick else { return place.delete(StarStoreEntry.chosenLanguage) } return "
    "place.put(StarStoreEntry.chosenLanguage, saved.rawValue) }"
)
IOS_STORE_WRITES = re.compile(r"\.(?:put|add|delete|clear)\(|SecItem\w+")


def _swift_function(code: str, head: str) -> str:
    """The function of [code] whose declaration starts [head], to its matching closing brace, or "" when there is none."""
    at = code.find(head)
    if at < 0:
        return ""
    depth, i = 0, code.find("{", at)
    while 0 <= i < len(code):
        depth += {"{": 1, "}": -1}.get(code[i], 0)
        if depth == 0:
            return code[at:i + 1]
        i += 1
    return code[at:]


def ios_language_problems(files: dict) -> list:
    """The chosen language's one Keychain entry holds the liaison's terms (I9c1, D-351). [files]: path to text."""
    if IOS_APP not in files and IOS_LANGUAGE_FILE not in files:
        return []  # no iOS app in this tree
    text = files.get(IOS_LANGUAGE_FILE)
    if text is None:
        return [f"{IOS_LANGUAGE_FILE}: missing; the chosen language is kept there (D-351)"]
    out = []
    kept = _swift_collapsed(text)
    if kept.count(IOS_LANGUAGE_READ) != 1 or kept.count(IOS_LANGUAGE_ON_PHONE) != 1:
        out.append(f"{IOS_LANGUAGE_FILE}: the kept language is read as pinned, one of the four tags or \"Same as phone\" (D-351)")
    for body in (IOS_LANGUAGE_READ, IOS_LANGUAGE_ON_PHONE):
        if IOS_STORE_WRITES.search(_swift_function(kept, body[:body.index("{")])):
            out.append(f"{IOS_LANGUAGE_FILE}: reading the kept language writes to the Keychain; a read writes nothing, "
                       f"whatever it finds (D-351)")
    if kept.count(IOS_LANGUAGE_KEEP) != 1 or kept.count(".put(") != 1 or kept.count(".delete(") != 1:
        out.append(f"{IOS_LANGUAGE_FILE}: a pick is kept as pinned: its language's raw value put, \"Same as phone\" "
                   f"deleted, and nothing else stored (D-351)")
    if re.findall(r"StarStoreEntry\.\w+", kept) != ["StarStoreEntry.chosenLanguage"] * 3 \
            or kept.count("StarStoreName.choices") != 2 or re.search(r"StarStoreName\.(?!choices\b)\w+", kept):
        out.append(f"{IOS_LANGUAGE_FILE}: the choices store holds the one entry, the chosen language, read once and "
                   f"kept once (D-351)")
    for name, other in files.items():
        if other is None or name == IOS_LANGUAGE_FILE or not name.startswith("iosApp/StarApp/") or not name.endswith(".swift"):
            continue
        # D-353: the appearance's file keeps its own three entries in the choices store, never the language's
        names = r"StarStoreEntry\.chosenLanguage\b" if name == IOS_APPEARANCE_FILE else r"StarStoreName\.choices\b|StarStoreEntry\.chosenLanguage\b"
        if re.search(names, _swift_collapsed(other)):
            out.append(f"{name}: names the choices store or the chosen language's entry, which StarLanguageView.swift "
                       f"alone keeps (D-351)")
    return out


# I9c2b (D-353, the liaison's rulings): the appearance's three entries of the choices store, kept and read in
# StarAppearance.swift alone. A read writes nothing, whatever it finds; each pick is one put of a value from a closed
# set; the display size's key comes only from the shared core's hash, at one call; and the cover reads the hold in
# memory, never the Keychain.
IOS_APPEARANCE_FILE = "iosApp/StarApp/StarAppearance.swift"
IOS_APPEARANCE_ENTRIES = ("StarStoreEntry.chosenTheme", "StarStoreEntry.chosenDarkMode", "StarStoreEntry.displaySizes")
IOS_APPEARANCE_READS = ("static func theme(_ given: StarStoreRead)", "static func mode(_ given: StarStoreRead)",
                        "static func sizes(_ given: StarStoreRead)",
                        "static func readTheme()", "static func readMode()", "static func readSizes()",
                        "static func onPhone() -> StarAppearanceHold")
IOS_APPEARANCE_KEEPS = (
    "static func keepTheme(_ picked: StarThemeName) -> Bool { StarSecureStore(store: StarStoreName.choices)"
    ".put(StarStoreEntry.chosenTheme, StarAppearanceKeep.themeTag(picked)) }",
    "static func keepMode(_ picked: StarDarkMode) -> Bool { StarSecureStore(store: StarStoreName.choices)"
    ".put(StarStoreEntry.chosenDarkMode, StarAppearanceKeep.modeTag(picked)) }",
    "static func keepSizes(_ book: [DisplaySizeLine]) -> Bool { StarSecureStore(store: StarStoreName.choices)"
    ".put(StarStoreEntry.displaySizes, DisplaySizesKt.writeDisplaySizes(keptLines: book)) }",
)
IOS_APPEARANCE_KEY = "AccountKeyHashes.shared.displaySizeKey(who: who)"
# R2's L1 on #287: the choices reach the app: the root applies the modifier, and the modifier applies all three
IOS_APPEARANCE_APPLIED = ("content .dynamicTypeSize(StarAppearanceOrder.stepped(phoneSize, by: step.steps)) "
                          ".environment(\\.starTheme, keeper.theme) .preferredColorScheme(keeper.scheme) }")
IOS_APPEARANCE_ROOT = ".modifier(StarAppearanceApplied(hold: style, sizeKey: ShellView.sizeKey(held)))"
IOS_COVER_FILE = "iosApp/StarApp/ShellView.swift"


def ios_appearance_problems(files: dict) -> list:
    """The appearance's Keychain entries and the cover hold the liaison's terms (I9c2b, D-353). [files]: path to text."""
    if IOS_APP not in files and IOS_APPEARANCE_FILE not in files:
        return []  # no iOS app in this tree
    text = files.get(IOS_APPEARANCE_FILE)
    if text is None:
        return [f"{IOS_APPEARANCE_FILE}: missing; the appearance's choices are kept there (D-353)"]
    out = []
    kept = _swift_collapsed(text)
    if sorted(set(re.findall(r"StarStoreEntry\.\w+", kept))) != sorted(IOS_APPEARANCE_ENTRIES) \
            or re.search(r"StarStoreName\.(?!choices\b)\w+", kept):
        out.append(f"{IOS_APPEARANCE_FILE}: the choices store's appearance entries are the theme, light or dark, and the "
                   f"display sizes, and no other store (D-353)")
    for head in IOS_APPEARANCE_READS:
        if IOS_STORE_WRITES.search(_swift_function(kept, head)) or kept.count(head) != 1:
            out.append(f"{IOS_APPEARANCE_FILE}: {head.split('(')[0].split()[-1]} writes to the Keychain or is not the "
                       f"pinned reader; a read writes nothing, whatever it finds (D-353)")
    if any(kept.count(keep) != 1 for keep in IOS_APPEARANCE_KEEPS) or kept.count(".put(") != 3 \
            or re.search(r"\.(?:add|delete|clear)\(", kept):
        out.append(f"{IOS_APPEARANCE_FILE}: each pick is one put of a value from its closed set, as pinned, and nothing "
                   f"else is stored (D-353)")
    if kept.count("AccountKeyHashes") != 1 or kept.count(IOS_APPEARANCE_KEY) != 1:
        out.append(f"{IOS_APPEARANCE_FILE}: the display size's key comes only from the shared core's hash, at one call (D-353)")
    for name, other in files.items():
        if other is None or name == IOS_APPEARANCE_FILE or not name.startswith("iosApp/StarApp/") or not name.endswith(".swift"):
            continue
        code = _swift_collapsed(other)
        if re.search(r"StarStoreEntry\.(?:chosenTheme|chosenDarkMode|displaySizes)\b|AccountKeyHashes", code):
            out.append(f"{name}: names an appearance entry or the display size's hash, which StarAppearance.swift alone "
                       f"keeps (D-353)")
    if _swift_function(kept, "struct StarAppearanceApplied: ViewModifier").count(IOS_APPEARANCE_APPLIED) != 1:
        out.append(f"{IOS_APPEARANCE_FILE}: StarAppearanceApplied applies the display size, the theme and light or dark, "
                   f"as pinned (R2's L1 on #287, D-353)")
    cover = _swift_collapsed(files.get(IOS_COVER_FILE) or "")
    if cover.count(IOS_APPEARANCE_ROOT) != 1:
        out.append(f"{IOS_COVER_FILE}: the root applies the chosen appearance once, as pinned (R2's L1 on #287, D-353)")
    path = _swift_function(cover, "struct ShellCover: View")
    if "= StarAppearanceHold.current ?? StarAppearanceHold.untouched" not in path \
            or re.search(r"StarSecureStore|StarAppearanceKeep|onPhone|\.read\(|SecItem", path):
        out.append(f"{IOS_COVER_FILE}: the cover reads the appearance hold in memory alone, never the Keychain (D-353)")
    return out


# I8b2a (D-354, the liaison's rulings): the onboarding pages send nothing. No app file calls the model's sending steps
# before the sign-in switch (I8b1a) exists and I8b2b wires them; the onboarding files hold no field and name no store,
# so no typed text is kept anywhere; and the root's onboarding page takes exactly its three screen changes.
IOS_ONBOARDING_FILES = ("iosApp/StarApp/StarOnboarding.swift", "iosApp/StarApp/StarFormScreen.swift",
                        "iosApp/StarApp/StarWelcomeSignIn.swift")
# the name in any form, a call, a method reference or a key path (R2's M1 on #295, D-355: the frame's parts are
# `signInParts`, so no app name is a send's)
IOS_ONBOARDING_SENDS = re.compile(r"\.\s*`?(chooseSignIn|signIn|submitCode|setUpTwoStep|submitNewPassword)`?\b")
# R2's L1 on #295: nor does the iOS Kotlin that Swift calls (shared/src/iosMain), where a call hides in a bridge
# function; there the name in any form fails (a call, `model::name`, a wrapper, `with(model) { name(...) }`)
IOS_KOTLIN_MAIN = "shared/src/iosMain/"
IOS_KOTLIN_SENDS = re.compile(r"(?<![\w$])`?(chooseSignIn|signIn|submitCode|setUpTwoStep|submitNewPassword)`?(?![\w$])")
# D-356 (R2's note on #295, the liaison's ruling 4): the primary guard: MobileApi and its `api()` appear in iosMain only
# at IosAppGraph's pinned texts; and MobileApi's and AccountSecurity's send names that no iosMain text shares, as a call
# or a reference (`me`, `signOut`, `confirm`, `markRead` and the like collide with the session's and the shell's own)
IOS_GRAPH_API_FILE = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosAppGraph.kt"
IOS_GRAPH_API_ALLOWED = (
    "import com.starucation.core.api.MobileApi",
    "override fun api(): MobileApi = MobileApi(sharedTransport, host, appVersion, delay = { delay(it) }, "
    "platform = DevicePlatform.IOS)",
    # #296 (D-338): the platform's part of sign-out, over the held transport
    "unregisterDevice = { token -> api().unregisterDevice(token) }",
    "endSessions = { token -> api().signOut(token) }",
)
IOS_KOTLIN_API = re.compile(r"(?<![\w$])`?MobileApi`?(?![\w$])|(?<![\w$])`?api`?\s*\(|::\s*`?api`?(?![\w$])")
IOS_KOTLIN_API_SENDS = re.compile(r"(?:\.\s*`?(secondStep|stepUp|enrol|changeTemporaryPassword|changePassword|"
                                  r"newRecoveryCodes|registerDevice|unregisterDevice)`?\s*\(|::\s*`?(secondStep|stepUp|"
                                  r"enrol|changeTemporaryPassword|changePassword|newRecoveryCodes|registerDevice|"
                                  r"unregisterDevice)`?(?![\w$]))")
IOS_ONBOARDING_KEEPS = re.compile(r"(?<![\w.])(StarTextField|StarSecretEntry|TextField|SecureField|TextEditor|StarSecureStore|"
                                  r"StarStoreName|StarStoreEntry|UserDefaults|AppStorage|SceneStorage|SecItem\w*)\b")
# D-355: Sign in's file holds its two fields' text in the view's memory alone, as pinned, names no store, and its
# button stays inert until I8b2b wires it after the sign-in switch (I8b1a).
IOS_SIGN_IN_FILE = "iosApp/StarApp/StarSignIn.swift"
IOS_SIGN_IN_STATE = ('@State private var account = ""', '@State private var secret = ""')
IOS_SIGN_IN_READY = ("StarPrimaryButton(saying: StarWords.phrase(StarWordKey.signInButton, shown: words), amber: false, "
                     "ready: !given.busy && OnboardingFrameKt.filledIn(typed: entered) && !word.isEmpty "
                     "&& OnboardingFrameKt.withinCap(typed: entered, most: 254) "
                     "&& OnboardingFrameKt.withinCap(typed: word, most: 256)) { "
                     "whenSent(OnboardingFrameKt.typedUpTo(typed: entered, most: 254), "
                     "OnboardingFrameKt.typedUpTo(typed: word, most: 256)) }")
# D-356: the two-step page holds its code and its recovery toggle in its own memory, keeps nothing, and its one button
# sends the code cut at Android's 64 characters through its closure alone
# D-356 (the liaison's ruling 1): Welcome's Sign in is drawn only where the frame, from the bridge's switch read, offers
# it; no app Swift builds a frame or chooses the offer itself
IOS_WELCOME_SIGN_IN = "if onboard.offersSignIn { StarWelcomeSignIn(shown: words, onSignIn: onSignIn) }"
IOS_FRAME_MADE = re.compile(r"(?<![\w$])(OnboardingFrame\s*\(|OnboardingFrameKt\s*\.\s*onboardingFrame|signInOffered)")
# D-357: set-up, the recovery codes and the new password: each page's @State values, its one button as pinned (the caps
# within, a backstop at send) and its closures' calls, counted; and the two pages that show a secret hold it in plain
# text only inside their pinned captured branch, with no selection, copy, share, drag, QR code, log or identifier
IOS_ACCOUNT_PAGES = {
    "iosApp/StarApp/StarSetUpTwoStep.swift": (
        ('@State private var code = ""',),
        "StarPrimaryButton(saying: StarWords.phrase(keyed ? StarWordKey.setupTwoStepTurnOn : StarWordKey.setupTwoStepShowKey, "
        "shown: words), amber: false, ready: !given.busy && (!keyed || OnboardingFrameKt.setupCodeReady(typed: digits))) "
        "{ if keyed { whenSent(OnboardingFrameKt.typedUpTo(typed: digits, most: 8)) } else { whenKey() } }",
        {"whenSent(": 1, "whenKey(": 2}),
    "iosApp/StarApp/StarRecoveryCodes.swift": (
        (),
        "StarPrimaryButton(saying: StarWords.phrase(StarWordKey.recoveryCodesKept, shown: words), amber: false) { whenKept() }",
        {"whenKept(": 1}),
    "iosApp/StarApp/StarNewPassword.swift": (
        ('@State private var secret = ""',),
        "StarPrimaryButton(saying: StarWords.phrase(StarWordKey.newPasswordSave, shown: words), amber: false, "
        "ready: !given.busy && !word.isEmpty && OnboardingFrameKt.withinCap(typed: word, most: 256)) { "
        "whenSent(OnboardingFrameKt.typedUpTo(typed: word, most: 256)) }",
        {"whenSent(": 1}),
}
IOS_SECRET_SHOWN = {
    "iosApp/StarApp/StarSetUpTwoStep.swift": "if captured { Spacer() .frame(height: 32) .accessibilityHidden(true) } else "
                                             "{ StarText(words: key, which: StarTextRole.headlineSmall, paint: colors.ink, "
                                             "look: look) .environment(\\.layoutDirection, .leftToRight) }",
    "iosApp/StarApp/StarRecoveryCodes.swift": "if captured { Spacer() .frame(height: 32) .accessibilityHidden(true) } else "
                                              "{ VStack(alignment: .leading, spacing: StarSpace.xs) { ForEach(Array("
                                              "given.codes.enumerated()), id: \\.offset) { item in StarText(words: "
                                              "item.element, which: StarTextRole.titleMedium, paint: colors.ink, look: look) } } "
                                              ".environment(\\.layoutDirection, .leftToRight) }",
}
IOS_SECRET_LEAKS = re.compile(r"(?<![\w$])(textSelection|UIPasteboard|ShareLink|contextMenu|draggable|onDrag|CIFilter|"
                              r"CIQRCodeGenerator|accessibilityIdentifier|accessibilityValue|print|debugPrint|NSLog|os_log|"
                              r"Logger|dump)(?![\w$])")
# R2's L1 on #301: fail closed; the watch's state starts unknown, and unknown counts as captured until its first reading
IOS_CAPTURE_USE = ("@State private var watchedCapture: Bool? = nil",
                   "let captured: Bool = givenCapture ?? watchedCapture ?? true",
                   ".background(StarCaptureWatch { now in watchedCapture = now })")
IOS_TWO_STEP_FILE = "iosApp/StarApp/StarTwoStep.swift"
IOS_TWO_STEP_STATE = ('@State private var code = ""', '@State private var recovery = false')
IOS_TWO_STEP_READY = ("StarPrimaryButton(saying: StarWords.phrase(StarWordKey.twoStepVerify, shown: words), amber: false, "
                      "ready: !given.busy && OnboardingFrameKt.filledIn(typed: digits) "
                      "&& OnboardingFrameKt.withinCap(typed: digits, most: 64)) { "
                      "whenSent(OnboardingFrameKt.typedUpTo(typed: digits, most: 64)) }")
IOS_SIGN_IN_STORES = re.compile(r"(?<![\w.])(StarSecureStore|StarStoreName|StarStoreEntry|UserDefaults|AppStorage|SceneStorage|"
                                r"SecItem\w*|FileManager|NSKeyedArchiver|UIPasteboard)\b")
# D-356: the model calls the root may make, each once, as pinned (D-357 adds set-up's two and the new password's)
IOS_ONBOARDING_ROOT_SENDS = ("core.model.chooseSignIn()", "core.model.signIn(id: entered, password: word)",
                             "core.model.submitCode(code: digits)",
                             # D-357: set-up's key (shown or replaced) and its code, and the new password
                             "core.model.setUpTwoStep(code: nil)", "core.model.setUpTwoStep(code: code)",
                             "core.model.submitNewPassword(password: fresh)")
IOS_ONBOARDING_ROOT = (
    "} else if let showing = held.app.onboarding() { let core: IosApp = held.app "
    "StarOnboardingView(showing: showing, shown: talk.picked, onDemo: { core.model.openDemo(schoolId: nil) }, "
    "onBackToSignIn: { core.model.startAgain() }, onBackToWelcome: { core.model.backToWelcome() }, onSignIn: { "
    "core.model.chooseSignIn() }, onSubmitSignIn: { entered, word in core.model.signIn(id: entered, password: word) }, "
    "onSubmitCode: { digits in core.model.submitCode(code: digits) }, onShowKey: { core.model.setUpTwoStep(code: nil) "
    "}, onTurnOn: { code in core.model.setUpTwoStep(code: code) }, onCodesKept: { core.model.codesKept() }, "
    "onSubmitPassword: { fresh in core.model.submitNewPassword(password: fresh) }) } else {"
)


def ios_onboarding_problems(files: dict) -> list:
    """The onboarding pages send nothing and keep nothing (I8b2a, D-354). [files]: path to text."""
    if IOS_APP not in files:
        return []  # no iOS app in this tree
    out = []
    for name, text in sorted(files.items()):
        if text is None:
            continue
        if name.startswith(IOS_KOTLIN_MAIN) and name.endswith(".kt"):
            kotlin = _swift_collapsed(text)
            for m in IOS_KOTLIN_SENDS.finditer(kotlin):
                out.append(f"{name}: names the model's {m.group(1)}, which sends; no iOS Kotlin reaches a send before "
                           f"I8b2b's wiring step (D-356; R2's L1 on #295, D-355)")
            if name == IOS_GRAPH_API_FILE:
                for allowed in IOS_GRAPH_API_ALLOWED:
                    if kotlin.count(allowed) > 1:
                        out.append(f"{name}: holds a pinned MobileApi text more than once (D-356)")
                    kotlin = kotlin.replace(allowed, " ")
            for m in IOS_KOTLIN_API.finditer(kotlin):
                out.append(f"{name}: names MobileApi or its api() outside IosAppGraph's pinned texts; no iOS Kotlin "
                           f"builds or reaches the API elsewhere (D-356)")
            for m in IOS_KOTLIN_API_SENDS.finditer(kotlin):
                out.append(f"{name}: names MobileApi's {m.group(1) or m.group(2)}, which sends (D-356)")
            continue
        if not name.startswith("iosApp/StarApp/") or not name.endswith(".swift"):
            continue
        code = _swift_collapsed(text)
        scanned = code
        if name == IOS_COVER_FILE:
            for allowed in IOS_ONBOARDING_ROOT_SENDS:
                if scanned.count(allowed) != 1:
                    out.append(f"{name}: the root makes its pinned model call {allowed} once, in the onboarding branch (D-356)")
                scanned = scanned.replace(allowed, " ", 1)
        for m in IOS_ONBOARDING_SENDS.finditer(scanned):
            out.append(f"{name}: calls the model's {m.group(1)}, which sends; a send is the root's pinned call alone "
                       f"(D-354, D-356)")
        if name in IOS_ONBOARDING_FILES:
            for m in IOS_ONBOARDING_KEEPS.finditer(code):
                out.append(f"{name}: names {m.group(1)}; an onboarding page holds no field and keeps nothing (D-354)")
    pages = _swift_collapsed(files.get("iosApp/StarApp/StarOnboarding.swift") or "")
    named = sum(_swift_collapsed(t or "").count("StarWelcomeSignIn") for n, t in files.items()
                if n.startswith("iosApp/StarApp/") and n.endswith(".swift") and n != "iosApp/StarApp/StarWelcomeSignIn.swift")
    if pages.count(IOS_WELCOME_SIGN_IN) != 1 or named != 1:
        out.append("iosApp/StarApp/StarOnboarding.swift: Welcome's Sign in is drawn once, where the frame offers it, as "
                   "pinned (D-356)")
    for name, text in sorted(files.items()):
        if text is not None and name.startswith("iosApp/StarApp/") and name.endswith(".swift"):
            for m in IOS_FRAME_MADE.finditer(_swift_collapsed(text)):
                out.append(f"{name}: names {m.group(1).split('(')[0].strip()}; the onboarding frame comes from the bridge "
                           f"alone, so no app file offers Sign in itself (D-356)")
    sign_in = files.get(IOS_SIGN_IN_FILE)
    if sign_in is None:
        out.append(f"{IOS_SIGN_IN_FILE}: missing; Sign in is drawn there (D-355)")
    else:
        code = _swift_collapsed(sign_in)
        states = re.findall(r"@\w*State\b[^\n]*|@Binding\b[^\n]*|@\w*Storage\b[^\n]*", sign_in)
        if sorted(x.strip() for x in states) != sorted(IOS_SIGN_IN_STATE):
            out.append(f"{IOS_SIGN_IN_FILE}: Sign in holds the email and the password in its two @State values alone, as "
                       f"pinned (D-355)")
        for m in IOS_SIGN_IN_STORES.finditer(code):
            out.append(f"{IOS_SIGN_IN_FILE}: names {m.group(1)}; Sign in keeps nothing it is typed (D-355)")
        if code.count(IOS_SIGN_IN_READY) != 1 or code.count("StarPrimaryButton") != 1 or code.count("whenSent(") != 1:
            out.append(f"{IOS_SIGN_IN_FILE}: Sign in's one button sends the capped email and password through its closure "
                       f"alone, as pinned (D-356)")
    for page, (kept, button, calls) in IOS_ACCOUNT_PAGES.items():
        text = files.get(page)
        if text is None:
            out.append(f"{page}: missing; the page is drawn there (D-357)")
            continue
        code = _swift_collapsed(text)
        states = re.findall(r"@\w*State\b[^\n]*|@Binding\b[^\n]*|@\w*Storage\b[^\n]*|@StateObject\b[^\n]*", text)
        if sorted(x.strip() for x in states) != sorted(kept):
            out.append(f"{page}: the page holds what is typed in its pinned @State values alone (D-357)")
        for m in IOS_SIGN_IN_STORES.finditer(code):
            out.append(f"{page}: names {m.group(1)}; the page keeps nothing (D-357)")
        if code.count(button) != 1 or code.count("StarPrimaryButton") != 1 or any(
                code.count(call) != count for call, count in calls.items()):
            out.append(f"{page}: the page's one button and its closures' calls are as pinned (D-357)")
        if page in IOS_SECRET_SHOWN:
            if code.count(IOS_SECRET_SHOWN[page]) != 1:
                out.append(f"{page}: the secret shows as plain text only while the screen is not captured, as pinned (D-357)")
            for m in IOS_SECRET_LEAKS.finditer(code):
                out.append(f"{page}: names {m.group(1)}; a secret is never selected, copied, shared, drawn as a code, logged "
                           f"or named (D-357)")
    pages_code = _swift_collapsed(files.get("iosApp/StarApp/StarOnboarding.swift") or "")
    if any(pages_code.count(use) != 1 for use in IOS_CAPTURE_USE) or pages_code.count("StarCaptureWatch") != 1:
        out.append("iosApp/StarApp/StarOnboarding.swift: the pages read the screen's capture through the one watch, as pinned (D-357)")
    for name, text in sorted(files.items()):
        if text is not None and name.startswith("iosApp/StarApp/") and name.endswith(".swift") and name not in (
                IOS_CAPTURE_FILE, "iosApp/StarApp/StarOnboarding.swift") and re.search(
                r"(?<![\w$])(StarCaptureWatch|StarCaptureProbe|sceneCaptureState|isCaptured|capturedDidChangeNotification)"
                r"(?![\w$])", _swift_collapsed(text)):
            out.append(f"{name}: reads the screen's capture; the one watch in StarCapture.swift, used by the onboarding "
                       f"pages, alone does (D-357)")
    two = files.get(IOS_TWO_STEP_FILE)
    if two is None:
        out.append(f"{IOS_TWO_STEP_FILE}: missing; the two-step page is drawn there (D-356)")
    else:
        code = _swift_collapsed(two)
        states = re.findall(r"@\w*State\b[^\n]*|@Binding\b[^\n]*|@\w*Storage\b[^\n]*", two)
        if sorted(x.strip() for x in states) != sorted(IOS_TWO_STEP_STATE):
            out.append(f"{IOS_TWO_STEP_FILE}: the two-step page holds the code and its toggle in its two @State values "
                       f"alone, as pinned (D-356)")
        for m in IOS_SIGN_IN_STORES.finditer(code):
            out.append(f"{IOS_TWO_STEP_FILE}: names {m.group(1)}; the two-step page keeps nothing it is typed (D-356)")
        if code.count(IOS_TWO_STEP_READY) != 1 or code.count("StarPrimaryButton") != 1 or code.count("whenSent(") != 1:
            out.append(f"{IOS_TWO_STEP_FILE}: the two-step page's one button sends the capped code through its closure "
                       f"alone, as pinned (D-356)")
    for name in IOS_ONBOARDING_FILES:
        if files.get(name) is None:
            out.append(f"{name}: missing; the onboarding pages are drawn there (D-354)")
    root = _swift_collapsed(files.get(IOS_COVER_FILE) or "")
    if root.count(IOS_ONBOARDING_ROOT) != 1 or root.count("onboarding()") != 1:
        out.append(f"{IOS_COVER_FILE}: the root's onboarding page takes only its three screen changes (openDemo, "
                   f"startAgain, backToWelcome), as pinned (D-354)")
    return out


def _swift_collapsed(text: str) -> str:
    return " ".join(swift_comments_blanked(text).split())


def ios_cover_problems(files: dict) -> list:
    """The app's scene lays the cover over the shell while it is not active, and the cover is the wordmark alone
    (I5a, D-321). [files]: path to text, None when the file is missing or unreadable."""
    app, cover = files.get(IOS_APP), files.get(IOS_COVER_FILE)
    if app is None and cover is None:
        return []  # no iOS app in this tree
    out = []
    for name, text in ((IOS_APP, app), (IOS_COVER_FILE, cover)):
        if text is not None and IOS_PINNED_SWIFT_DIRECTIVE.search(swift_code_text(text)):
            out.append(f"{name}: conditional compilation in a pinned file, so the pinned text may not be what is built "
                       f"(#259 review Z1, D-321)")
    mains = [(name, len(re.findall(r"(?<![\w$])@\s*main\b", swift_code_text(text))))
             for name, text in files.items() if name.startswith("iosApp/StarApp/") and name.endswith(".swift") and text]
    if app is not None and [(n, c) for n, c in mains if c] != [(IOS_APP, 1)]:
        out.append(f"{IOS_APP}: the app must have exactly one @main, StarApp's (#259 review Z1, D-321)")
    # #259 review (Z5): the cover's three types are declared in their pinned files alone, once, and ShellRoot and
    # ShellCover are never extended, so no other file can shadow ShellCover inside ShellRoot (a typealias or a nested
    # type in an extension). Read on the code alone, every app file.
    homes = {"ShellRoot": IOS_APP, "ShellCover": IOS_COVER_FILE, "ShellView": IOS_COVER_FILE}
    for name, text in sorted(files.items()):
        if not (name.startswith("iosApp/StarApp/") and name.endswith(".swift") and text):
            continue
        code = swift_code_text(text).replace("`", "")
        for m in re.finditer(r"(?<![\w.])(struct|class|enum|actor|protocol|typealias|associatedtype)\s+(ShellRoot|ShellCover|ShellView)\b", code):
            if name != homes[m.group(2)]:
                out.append(f"{name}: declares {m.group(2)} outside {homes[m.group(2)]}, so it could stand in for the cover's "
                           f"own (#259 review Z5, D-322)")
        for m in re.finditer(r"(?<![\w.])extension\s+(?:[\w.]+\.)?(ShellRoot|ShellCover)\b", code):
            out.append(f"{name}: extends {m.group(1)}, which could shadow the cover inside the root (#259 review Z5, D-322)")
    app_code = " ".join(swift_code_text(app).split()) if app is not None else ""
    if (app is None or IOS_APP_SCENE not in app_code or app_code.count("struct ShellRoot") != 1
            or app_code.count("struct StarApp") != 1):  # Z1: on the code alone, so a string holding the text is none
        out.append(f"{IOS_APP}: the app's scene must lay ShellCover() over the shell whenever its phase is not "
                   f"active, exactly as pinned, so the app switcher's snapshot shows no screen (I5a, D-321)")
    cover_code = " ".join(swift_code_text(cover).split()) if cover is not None else ""
    if (cover is None or cover_code.count("struct ShellCover") != 1 or IOS_COVER not in _swift_collapsed(cover)
            or IOS_COVER.replace('"STARUCATION"', '" "') not in cover_code):  # Z1: the pinned text is code
        out.append(f"{IOS_COVER_FILE}: ShellCover must be the wordmark on the system background, filling the window, "
                   f"exactly as pinned (I5a, D-321)")
    return out


def parsed(check, label: str) -> list:
    """[check]'s problems, or one problem when its XML cannot be parsed: a clear message that fails, not a traceback
    (D-271)."""
    try:
        return check()
    except ET.ParseError as e:
        return [f"{label}: not well-formed XML ({e}), so the gate cannot check it (fail closed)"]


def merged_file_problems(merged: str) -> list:
    """The merged manifest at [merged], a build output read from disk: missing, not UTF-8 or not XML is a clear
    finding, never a traceback (D-271, #216's replay low)."""
    try:
        with open(merged, "rb") as f:
            data = f.read()
    except OSError as e:
        return [f"merged manifest {merged}: cannot be read ({e.strerror or e}); run assembleDebug, or give its path"]
    try:
        text = data.decode("utf-8")
    except UnicodeDecodeError:
        return [f"merged manifest {merged}: the gate cannot read it as UTF-8 text (fail closed)"]
    return parsed(lambda: merged_problems(text), f"merged manifest {merged}")


# D-334 (I6b, the liaison's conditions 1 to 3): the config update is wired, and still asks nothing. The process's one
# run is the unpinned update (no keys, no store, no request); no main file makes another update or names the keys; the
# run is started at refresh alone, on its background scope; the graph reads the verified config at two pinned places.
IOS_CONFIG_UPDATE_FILE = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosConfigUpdate.kt"
IOS_CONFIG_STORE_HOME_FILE = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosConfigStore.kt"
IOS_CONFIG_SHARED = ("object IosConfig { val run: IosConfigRun = IosConfigRun({ IosConfigUpdate.unpinned() }) fun refresh(): "
                     "Deferred<UpdateSummary?> = run.refresh() }")
IOS_CONFIG_UNPINNED = "fun unpinned(): IosConfigUpdate = IosConfigUpdate(store = null, updater = null, nowMillis = ::systemNowMillis)"
IOS_CONFIG_REFRESH = "counting.withLock { refreshes++ } return scope.async { update.runIfDue() }"
IOS_CONFIG_SCOPE = "private val scope = CoroutineScope(SupervisorJob() + background)"
IOS_CONFIG_BACKGROUND = "background: CoroutineDispatcher = Dispatchers.Default,"
IOS_CONFIG_GRAPH_TERMS = (
    "internal val config: IosConfigRun = IosConfig.run,",
    "val min = config.verified()?.config?.minAppVersionIos ?: return false",
    "return runCatching { AppVersion.parse(appVersion) < min }.getOrDefault(false)",
    'override fun demoDataset(): DemoDataset = checkNotNull(config.verified()?.demo ?: bundledDemo) { "no demo in this build" }',
    "val offersDemo: Boolean get() = bundledDemo != null",
)


def ios_config_run_problems(files: dict) -> list:
    """The config update's wiring (D-334). [files]: path to text for shared/'s main Kotlin files."""
    update = files.get(IOS_CONFIG_UPDATE_FILE)
    if update is None:
        return []
    out = []
    code = " ".join(code_only(update).split())
    if code.count(IOS_CONFIG_SHARED) != 1 or code.count(IOS_CONFIG_UNPINNED) != 1 or code.count(IOS_CONFIG_REFRESH) != 1 \
            or code.count(IOS_CONFIG_SCOPE) != 1 or code.count(IOS_CONFIG_BACKGROUND) != 1 \
            or re.search(r"(?<![\w$])(runBlocking|Dispatchers\.Main|Dispatchers\.Unconfined|\.join\(\)|\.await\(\))", code):
        out.append(f"{IOS_CONFIG_UPDATE_FILE}: the process's one config run is the unpinned update, started at refresh alone on "
                   f"its background scope, and nothing waits for it (D-334)")
    graph = " ".join(code_only(files.get(IOS_GRAPH_FILE) or "").split())
    if any(graph.count(t) != 1 for t in IOS_CONFIG_GRAPH_TERMS) or graph.count("config.verified()") != 2:
        out.append(f"{IOS_GRAPH_FILE}: the update-required read and the demo come from the verified config alone, at their two "
                   f"places, as Android's graph reads them (D-334)")
    # condition 1: no request. In the iOS sources the keys are named only where the update takes them, no file makes an
    # update with keys (create is its own file's, called nowhere), a second update or a second run, and the update runs
    # at refresh alone. ConfigUpdater (commonMain) is the shared core's and Android's too, so it is not read here.
    for name, text in sorted(files.items()):
        if not (name.startswith("shared/src/iosMain/") or name.startswith("shared/src/appleMain/")):
            continue
        kept = code_only(text)
        mine = name == IOS_CONFIG_UPDATE_FILE
        if len(re.findall(r"(?<![\w$])PinnedKeys(?![\w$])", kept)) != (2 if mine else 0):
            out.append(f"{name}: names the pinned keys; an iOS build pins none (the owner's build-file step, D-325) (D-334)")
        if re.search(r"(?<![\w$])IosConfigUpdate\s*\.\s*create(?![\w$])", kept) \
                or (mine and len(re.findall(r"(?<![\w$.])create\s*\(", kept)) != 1):
            out.append(f"{name}: makes a config update with keys; the app's one is IosConfig's unpinned run (D-334)")
        makes = len(re.findall(r"(?<![\w$.])IosConfigUpdate\s*\(", kept)), len(re.findall(r"(?<![\w$.])IosConfigRun\s*\(", kept))
        if makes != ((2, 1) if mine else (0, 0)):
            out.append(f"{name}: makes a config update or run; the app's one is IosConfig's unpinned run (D-334)")
        if len(re.findall(r"(?<![\w$])runIfDue(?![\w$])", kept)) != (2 if mine else 0):
            out.append(f"{name}: runs the config update; it runs at IosConfigRun.refresh alone (D-334)")
        # R3's L1 on #286: the verified config is read at the graph's two pinned reads alone (its declarations and the
        # run's one pass-through are the update's file's five)
        reads = {IOS_CONFIG_UPDATE_FILE: 5, IOS_GRAPH_FILE: 2}.get(name, 0)
        if len(re.findall(r"(?<![\w$])verified(?![\w$])", kept)) != reads:
            out.append(f"{name}: reads the verified config; the graph's update-required read and demo alone read it (D-334)")
        if len(re.findall(r"(?<![\w$])refresh(?![\w$])", kept)) != (3 if mine else 0):
            out.append(f"{name}: names refresh; the config run's refresh is IosConfigUpdate.kt's alone, called by StarApp (D-334)")
        # the liaison's condition: nothing but IosConfig makes the update or the store; the store is made at its one
        # home (IosConfigStore.kt, pinned by D-325) and only the update's create names that home
        homes = len(re.findall(r"(?<![\w$.])IosConfigStore\s*\(", kept)), len(re.findall(r"(?<![\w$])inApplicationSupport(?![\w$])", kept))
        if homes != {IOS_CONFIG_UPDATE_FILE: (0, 1), IOS_CONFIG_STORE_HOME_FILE: (1, 1)}.get(name, (0, 0)):
            out.append(f"{name}: makes the config store; only IosConfigUpdate's create names its one home (D-334, D-325)")
    return out



def ios_config_swift_problems(files: dict) -> list:
    """StarApp's two refresh calls, and no other Swift caller (D-334). [files]: path to text for iosApp/'s Swift."""
    app = files.get(IOS_APP)
    if app is None:
        return []
    out = []
    code = " ".join(swift_code_text(app).split())
    if code.count("_ = IosConfig.shared.refresh()") != 2 or len(re.findall(r"(?<![\w$])refresh(?![\w$])", code)) != 2 \
            or ".onChange(of: phase) { next in if next == .active { _ = IosConfig.shared.refresh() } }" not in code:
        out.append(f"{IOS_APP}: the config run is asked at the process start and at each return to the foreground, once "
                   f"each, and nowhere else (D-334)")
    for name, text in sorted(files.items()):
        if name == IOS_APP or not name.endswith(".swift") or text is None:
            continue
        seen = swift_code_text(text)
        # the tests may read the run (its count, its verified config) but never ask for one
        if re.search(r"(?<![\w$])(refresh|runIfDue)(?![\w$])", seen) \
                or (name.startswith("iosApp/StarApp/") and re.search(r"(?<![\w$])(IosConfig\w*|verified)(?![\w$])", seen)):
            out.append(f"{name}: runs or reads the config update; StarApp alone asks for a run (D-334)")
    return out


# D-336 (I18a, the liaison's terms): the iOS security record names only decisions that were taken. Every row of
# docs/MASVS.md's iOS section and of docs/SECURITY.md's iOS section, and every item of docs/DEVICE-ROUND.md section 7,
# cites at least one D-nnn, and each it cites is a row of docs/DECISIONS.md; the iOS sections state evidence and make
# no claim of certification (G2).
IOS_RECORD_MASVS = "docs/MASVS.md"
IOS_RECORD_SECURITY = "docs/SECURITY.md"
IOS_RECORD_DEVICE = "docs/DEVICE-ROUND.md"
IOS_RECORD_DECISIONS = "docs/DECISIONS.md"
IOS_RECORD_FILES = (IOS_RECORD_MASVS, IOS_RECORD_SECURITY, IOS_RECORD_DEVICE, IOS_RECORD_DECISIONS)
IOS_RECORD_CLAIMS = re.compile(r"\b(certified|certifies|certify|certification|compl(?:y|ies|ied|iant|iance)|conform\w*|passes\s+MASVS|"
                               r"meets\s+(?:the\s+)?MASVS)\b", re.I)


def _ios_record_section(text: str, heading: str) -> str:
    """The text of the ## section whose heading starts with [heading], up to the next ## heading."""
    m = re.search(rf"^## {re.escape(heading)}.*?(?=^## |\Z)", text, re.M | re.S)
    return m.group(0) if m else ""


IOS_RECORD_TABLE_RULE = re.compile(r"^\s*\|?\s*:?-{3,}:?\s*(\|\s*:?-{3,}:?\s*)*\|?\s*$")


def _ios_record_rows(part: str) -> list:
    """Every line GitHub renders as a table row (R3's M1 and N1 on #289): a line that starts with `|`, indented or not,
    and inside a table (after its `|---|` rule, until a blank or pipeless line) one with no leading `|`; never a table's
    header (the line above its rule) or the rule itself."""
    lines, rows, inside = part.splitlines(), [], False
    for k, line in enumerate(lines):
        if IOS_RECORD_TABLE_RULE.match(line) and "-" in line:
            inside = True
            continue
        if k + 1 < len(lines) and "|" in lines[k + 1] and IOS_RECORD_TABLE_RULE.match(lines[k + 1]):
            continue  # a header
        if not line.strip():
            inside = False
        elif line.lstrip().startswith("|") or (inside and "|" in line):
            rows.append(line)
        else:
            inside = False
    return rows


def ios_record_problems(files: dict) -> list:
    """The iOS record cites taken decisions only (D-336). [files]: the four docs by path."""
    masvs, security = files.get(IOS_RECORD_MASVS), files.get(IOS_RECORD_SECURITY)
    device, decisions = files.get(IOS_RECORD_DEVICE), files.get(IOS_RECORD_DECISIONS)
    if masvs is None or decisions is None:
        return []
    taken = set(re.findall(r"^\| (D-\d{3}) \|", decisions, re.M))
    out = []
    parts = {IOS_RECORD_MASVS: _ios_record_section(masvs, "iOS (M8)"),
             IOS_RECORD_SECURITY: _ios_record_section(security or "", "iOS (M8"),
             IOS_RECORD_DEVICE: _ios_record_section(device or "", "7. iPhone and iPad")}
    for name, part in parts.items():
        if not part:
            out.append(f"{name}: the iOS section is missing (D-336)")
            continue
        if IOS_RECORD_CLAIMS.search(part):
            out.append(f"{name}: the iOS section claims a certification; it states evidence only (G2, D-336)")
        if name == IOS_RECORD_DEVICE:
            rows = re.findall(r"^### 7\.\d+.*?(?=^### |\Z)", part, re.M | re.S)
        else:
            rows = _ios_record_rows(part)
        if not rows:
            out.append(f"{name}: the iOS section has no rows (D-336)")
        for row in rows:
            cited = set(re.findall(r"\bD-\d{3}\b", row))
            label = row.strip().splitlines()[0][:60]
            # exempt from citing a decision only by the MASVS row's status cell: Not yet, Gap (info), or a Gap whose
            # evidence names an Android-style GAP-n; nothing else in a row exempts it
            cells = [c.strip() for c in row.strip().strip("|").split("|")] if name == IOS_RECORD_MASVS else []
            exempt = len(cells) >= 3 and (cells[1] in ("Not yet", "Gap (info)")
                                          or (cells[1] == "Gap" and re.search(r"\bGAP-\d+\b", cells[2])))
            if not cited and not exempt:
                out.append(f"{name}: {label!r} cites no decision (D-336)")
            for d in sorted(cited - taken):
                out.append(f"{name}: {label!r} cites {d}, which is no row of DECISIONS.md (D-336)")
    return out

# D-338 (I8b1, the liaison's terms): the one session store on iOS. The `sessions` entry is read at keptSessions and
# written at writeSessions alone, each through the session's text seam; the session's entries are IosSessionStore's
# alone; the process's one run is made in IosSessions.kt alone, handed over once by IosApp, and named by no test; no
# iOS source overrides the session lock (SessionLock.None until I5f2b); the wipe and the save keep their order; the
# app's Swift hands the Keychain over once, where its state is made, and the seam's Swift names no Security API.
IOS_SESSION_STORE_FILE = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosSessionStore.kt"
IOS_SESSIONS_FILE = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosSessions.kt"
IOS_APP_FILE = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosApp.kt"
IOS_SESSION_SWIFT = "iosApp/StarApp/Platform/SessionEntries.swift"
IOS_SESSION_HANDOVER = "iosApp/StarApp/StarAppState.swift"
IOS_SESSIONS_READ = "private fun keptSessions(): EntryRead = session.readKept(SESSIONS)"
IOS_SESSIONS_OPEN = "private fun readSessions(): String? = keptWords()?.let { text.fromStore(SESSIONS, it) }"
IOS_SESSIONS_WRITE = "private fun writeSessions(store: IosSecureStore, stored: StoredSession): Boolean = store.put(SESSIONS, stored.text)"
IOS_SESSION_SAVE = ("fun save(s: SchoolSession): Boolean = saves.save(s.token) { val stored = text.forStore(SESSIONS, s, savedText(s)) ?: return@save "
                    "val store = session if (stored.sealed) store.put(LOCK_INFO, \"${s.me.role.wire}|${s.expiresAtMillis}\") "
                    "else store.delete(LOCK_INFO) store.delete(SESSIONS) store.delete(SESSION_KEY) "
                    "if (store.put(SESSION_KEY, Refusals.tokenKey(s.token)) && writeSessions(store, stored)) text.noteStored(stored.sealed) }")
IOS_SESSION_WIPE = ("private fun wipeInOrder(forgetLock: () -> Unit, offline: () -> Unit, files: () -> Unit) { try { "
                    "session.clearStore() } finally { try { forgetLock() } finally { try { offline() } finally { files() } } } }")
IOS_SESSION_GRAPH = ("private val sessions: IosSessionRun = IosSessionRun.keepsNothing(),",
                     "private fun wipeAccount() = store.wipe(forgetLock = { sessions.lock.forget() }, offline = { offlineFiles?.clear() }, files = {})",
                     # D-400: the process's lock, with prepareLock wired to prepareLockKey, and the copy sealed through it
                     "override val sessionLock: SessionLock = object : SessionLock by sessions.lock { override fun prepareLock() { prepareLockKey() } }",
                     "claimOfflineCopy(files, s, live = { store.claimable(s.token) }, nowMillis = ::systemNowMillis, lock = accountLock, seal = sessions.lock)",
                     # the platform's part and the wait for it, over the graph's (held) transport, once #294 landed
                     "sessions.signOutCall { signOutSteps.onPlatform(s.token, s.me.role) }",
                     "override suspend fun awaitSignOutsSettled() = sessions.signOuts.awaitSettled()")
IOS_SESSION_HANDOVER_TEXT = "demoStore: MemoryDemoProgressStore(), keychain: StarSessionEntries.stores)"
# R3's L1 on #296 (children's-safety insurance): the seam's allowed entries and its main-thread refusals, as whole lines
IOS_SESSION_SWIFT_PINS = (
    # R3's low on #296 at 2f0bdafd: the store the seam opens is the one named, and only while it has listed entries
    ("    init(store: String) {",
     "        let named: StarStoreName? = StarStoreName(rawValue: store)",
     "        allowed = StarSessionEntries.entries(named)",
     "        kind = allowed.isEmpty ? nil : named",
     "    }"),
    ("    static func entries(_ kind: StarStoreName?) -> [StarStoreEntry] {",
     "        guard let kind else {",
     "            return []",
     "        }",
     "        switch kind {",
     "        case StarStoreName.session:",
     "            return [StarStoreEntry.sessions, StarStoreEntry.sessionKey, StarStoreEntry.lockInfo]",
     "        case StarStoreName.pending:",
     "            return [StarStoreEntry.pendingSignOut]",
     "        default:",
     "            return []",
     "        }",
     "    }"),
    ("    private func known(_ entry: String) -> StarStoreEntry? {",
     "        guard !Thread.isMainThread, let listed = StarStoreEntry(rawValue: entry) else {",
     "            return nil",
     "        }",
     "        return allowed.contains(listed) ? listed : nil",
     "    }"),
    # D-400 (ruling d): the three-way read, pinned whole
    ("    func readKept(entry: String) -> EntryRead {",
     "        guard let kind, let listed = known(entry) else {",
     "            return EntryRead(outcome: EntryOutcome.unreadable, entryText: nil)",
     "        }",
     "        switch StarSecureStore(store: kind).read(listed) {",
     "        case StarStoreRead.found(let words):",
     "            return EntryRead(outcome: EntryOutcome.present, entryText: words)",
     "        case StarStoreRead.absent:",
     "            return EntryRead(outcome: EntryOutcome.missing, entryText: nil)",
     "        case StarStoreRead.unavailable:",
     "            return EntryRead(outcome: EntryOutcome.unreadable, entryText: nil)",
     "        }",
     "    }"),
    ("    func put(entry: String, words: String) -> Bool {",
     "        guard let kind, let listed = known(entry) else {"),
    ("    func delete(entry: String) -> Bool {",
     "        guard let kind, let listed = known(entry) else {"),
    ("    func clearStore() -> Bool {",
     "        guard let kind, !Thread.isMainThread else {",
     "            return false",
     "        }",
     "        return StarSecureStore(store: kind).clear()",
     "    }"),
)
IOS_SESSION_ENTRIES = re.compile(r'"(?:sessions|session-key|lock-info|pending-sign-out)"|(?<![\w$])(?:SESSIONS|SESSION_KEY|LOCK_INFO)(?![\w$])')


def ios_session_store_problems(files: dict) -> list:
    """The one session store (D-338). [files]: path to text for shared/'s iOS Kotlin and iosApp/'s Swift."""
    store = files.get(IOS_SESSION_STORE_FILE)
    if store is None and IOS_SESSIONS_FILE not in files:
        return []
    out = []
    code = " ".join(code_only(store or "").split())
    if any(code.count(t) != 1 for t in (IOS_SESSIONS_READ, IOS_SESSIONS_OPEN, IOS_SESSIONS_WRITE)) \
            or code.count("session.readKept(SESSIONS)") != 1 or code.count("put(SESSIONS") != 1 \
            or code.count("text.forStore(") != 1 or len(re.findall(r"(?<![\w$])SESSIONS(?![\w$])", code)) != 10:
        out.append(f"{IOS_SESSION_STORE_FILE}: the sessions entry is read at keptSessions and written at writeSessions "
                   f"alone, through the session's text seam (D-338)")
    if code.count(IOS_SESSION_SAVE) != 1 or code.count(IOS_SESSION_WIPE) != 1:
        out.append(f"{IOS_SESSION_STORE_FILE}: the save and the wipe keep Android's order (D-338)")
    graph = " ".join(code_only(files.get(IOS_GRAPH_FILE) or "").split())
    if any(graph.count(t) != 1 for t in IOS_SESSION_GRAPH):
        out.append(f"{IOS_GRAPH_FILE}: the graph's session is its run's, wiped in one order (D-338)")
    made = {"IosSessionStore(": 1, "SessionSaves(": 1, "IosSessionRun(": 2, "LockRun(": 1, "IosSessionLock(": 1}
    for name, text in sorted(files.items()):
        if name.endswith(".swift"):
            continue
        kept = code_only(text)
        main = name.startswith("shared/src/iosMain/")
        if main and name != IOS_SESSION_STORE_FILE and IOS_SESSION_ENTRIES.search(kept):
            out.append(f"{name}: names the session's entries; they are IosSessionStore's alone (D-338)")
        for call, times in made.items():
            found = len(re.findall(r"(?<![\w$.])(?<!class )" + re.escape(call), kept)) if main else 0
            if found != (times if name == IOS_SESSIONS_FILE else 0):
                out.append(f"{name}: makes {call.rstrip('(')} {found} time(s); the process's one session run is made in "
                           f"IosSessions.kt alone (D-338)")
        named = len(re.findall(r"(?<![\w$])IosSessions(?![\w$])", kept))
        if named != {IOS_SESSIONS_FILE: 1, IOS_APP_FILE: 1}.get(name, 0):
            out.append(f"{name}: names IosSessions {named} time(s); IosApp hands the Keychain over once, and no test names "
                       f"the process's run (D-338)")
        retries = len(re.findall(r"(?<![\w$])retryPendingSignOut(?![\w$])", kept))
        if main and retries != (1 if name in (IOS_GRAPH_FILE, IOS_APP_FILE) else 0):
            out.append(f"{name}: names retryPendingSignOut {retries} time(s); IosApp retries the pending sign-outs once, "
                       f"when its graph is made (D-338)")
        if main and len(re.findall(r"\boverride\s+val\s+sessionLock\b", kept)) != (1 if name == IOS_GRAPH_FILE else 0):
            out.append(f"{name}: overrides the session lock; it is the process's one, IosSessionRun's, wired in IosAppGraph.kt "
                       f"alone (D-338, D-400)")
    swift = {n: swift_code_text(t or "") for n, t in files.items() if n.startswith("iosApp/StarApp/") and n.endswith(".swift")}
    if IOS_SESSION_SWIFT in swift or IOS_SESSION_HANDOVER in swift:
        seam = swift.get(IOS_SESSION_SWIFT, "")
        if re.search(r"\bimport\s+Security\b|\bSecItem|\bkSec|\bSecKey", seam) \
                or "final class StarSessionEntries: NSObject, IosSecureStore {" not in seam:
            out.append(f"{IOS_SESSION_SWIFT}: the session's seam calls StarSecureStore's own API alone (D-338)")
        # each pin once, as whole lines of code (a comment is blanked, so a pin moved into one is missing), every store
        # the seam opens its own (`kind`), and no store's or entry's whole list
        lines = seam.split("\n")
        pinned = [sum(lines[i:i + len(pin)] == list(pin) for i in range(len(lines))) for pin in IOS_SESSION_SWIFT_PINS]
        guards = [line for line in lines if "Thread.isMainThread" in line]
        if any(n != 1 for n in pinned) or len(guards) != 2 or len(set(guards)) != 2 or seam.count("StarSecureStore(") != 4 \
                or seam.count("StarSecureStore(store: kind)") != 4 or re.search(r"\ballCases\b", seam):
            out.append(f"{IOS_SESSION_SWIFT}: the seam keeps its own store's listed entries alone, and refuses the main "
                       f"thread (D-338)")
        handed = sum(t.count("keychain:") for t in swift.values())
        if handed != 1 or swift.get(IOS_SESSION_HANDOVER, "").count(IOS_SESSION_HANDOVER_TEXT) != 1:
            out.append(f"{IOS_SESSION_HANDOVER}: the Keychain's session entries are handed to IosApp once, where the app's "
                       f"state is made (D-338)")
        for name, text in sorted(swift.items()):
            if name not in (IOS_SESSION_SWIFT, IOS_SESSION_HANDOVER) and re.search(r"(?<![\w$])StarSessionEntries(?![\w$])", text):
                out.append(f"{name}: names StarSessionEntries; the seam is handed over where the app's state is made alone (D-338)")
    return out


# D-339 (I8b1a, the liaison's rulings): no request leaves an iOS build until the owner says yes. One compile-time
# constant, off, read at the one transport choke point alone; while off, the transport is HeldTransport, which opens
# nothing; no other transport is made in the iOS sources; the graph's default reaches the choke point; the app's Swift
# names none of it.
IOS_REQUESTS_FILE = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosRequests.kt"
IOS_BRIDGE_FILE = "shared/src/iosMain/kotlin/com/starucation/core/ios/StarCoreBridge.kt"
IOS_REQUESTS_OFF = "const val IOS_REQUESTS_ALLOWED = false"
# D-356 (the liaison's ruling 3): the switch's one other reader, in its own file, and that reader's one use, pinned
IOS_REQUESTS_READER = "fun requestsAllowed(): Boolean = IOS_REQUESTS_ALLOWED"
IOS_APP_FILE_KT = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosApp.kt"
IOS_REQUESTS_READ = "onboardingFrame(model.screen.value, model.demoEnabled, appVersion, signInOffered = requestsAllowed())"
IOS_HELD_TRANSPORT = ("internal object HeldTransport : HttpTransport { override suspend fun execute(request: HttpRequest): "
                      "HttpResponse = throw NetworkUnavailable() }")
IOS_HOLD_CHOKE = ("fun transport(): HttpTransport = when (IOS_REQUESTS_ALLOWED) { true -> KtorTransport(KeepNothingDarwin); "
                  "false -> HeldTransport }")
IOS_GRAPH_TRANSPORT = "private val transport: () -> HttpTransport = { StarCoreBridge.transport() },"


def ios_request_hold_problems(files: dict) -> list:
    """The hold switch (D-339). [files]: path to text for shared/'s main Kotlin and iosApp/'s Swift."""
    held = files.get(IOS_REQUESTS_FILE)
    if held is None and IOS_BRIDGE_FILE not in files:
        return []
    out = []
    code = " ".join(code_only(held or "").split())
    if code.count(IOS_REQUESTS_OFF) != 1 or code.count(IOS_HELD_TRANSPORT) != 1 or code.count(IOS_REQUESTS_READER) != 1:
        out.append(f"{IOS_REQUESTS_FILE}: requests are held, by the one constant set to false and the transport that opens "
                   f"nothing (D-339)")
    bridge = " ".join(code_only(files.get(IOS_BRIDGE_FILE) or "").split())
    if bridge.count(IOS_HOLD_CHOKE) != 1:
        out.append(f"{IOS_BRIDGE_FILE}: transport() is the one choke point, held while requests are held (D-339)")
    graph = " ".join(code_only(files.get(IOS_GRAPH_FILE) or "").split())
    if graph.count(IOS_GRAPH_TRANSPORT) != 1:
        out.append(f"{IOS_GRAPH_FILE}: the graph's default transport is StarCoreBridge.transport(), the held choke point (D-339)")
    for name, text in sorted(files.items()):
        if name.endswith(".swift"):
            if name.startswith("iosApp/StarApp/") and re.search(
                    r"(?<![\w$])(IOS_REQUESTS_ALLOWED|HeldTransport|IosRequestsKt|transport|requestsAllowed)(?![\w$])",
                    swift_code_text(text or "")):
                out.append(f"{name}: names the transport or the hold switch; requests are held in the shared core alone (D-339)")
            continue
        if not (name.startswith("shared/src/iosMain/") or name.startswith("shared/src/appleMain/")):
            continue
        kept = code_only(text)
        uses = len(re.findall(r"(?<![\w$])IOS_REQUESTS_ALLOWED(?![\w$])", kept))
        if uses != {IOS_REQUESTS_FILE: 2, IOS_BRIDGE_FILE: 1}.get(name, 0):
            out.append(f"{name}: names IOS_REQUESTS_ALLOWED {uses} time(s); it is declared in IosRequests.kt and read at "
                       f"transport() and requestsAllowed() alone (D-339, D-356)")
        reads = len(re.findall(r"(?<![\w$])requestsAllowed(?![\w$])", kept))
        collapsed = " ".join(kept.split())
        if reads != {IOS_REQUESTS_FILE: 1, IOS_APP_FILE_KT: 1}.get(name, 0) or (
                name == IOS_APP_FILE_KT and collapsed.count(IOS_REQUESTS_READ) != 1):
            out.append(f"{name}: names requestsAllowed {reads} time(s); it is declared in IosRequests.kt and read once, "
                       f"for Welcome's Sign in, in IosApp.kt, as pinned (D-356)")
        # no other transport in the iOS sources: no class or object of HttpTransport but HeldTransport
        # a supertype position: after a class's constructor `)`, after `object Name`, `class Name` or `interface Name`
        # (which reads a `fun interface` too, and a type's own `<...>`, one level nested), or an anonymous `object :`, possibly
        # after other supertypes, and followed by `,`, `{`, a delegation `by`, a `where` or the line's end; a parameter
        # or a return type is never one. An interface of HttpTransport is a transport for whatever implements it, so it
        # is refused where it is declared, as an abstract base is (R3's N1 on #294)
        made = re.findall(r"(?:\)|\b(?:interface|object|class)\s+(\w+)(?:\s*<(?:[^<>]|<[^<>]*>)*>)?|\bobject)"
                          r"\s*:\s*(?:[\w.<>?*]+\s*(?:\([^)]*\))?\s*,\s*)*"
                          r"(?:com\.starucation\.core\.net\.)?HttpTransport\b\s*(?=[,{]|by\b|where\b|$)", kept, re.M)
        # nor HttpTransport under another name, which the supertype reading would not know (R3's L1 on #294)
        if re.search(r"\btypealias\s+\w+(?:\s*<[^>]*>)?\s*=\s*(?:com\.starucation\.core\.net\.)?HttpTransport\b", kept) or \
                re.search(r"^\s*import\s+com\.starucation\.core\.net\.HttpTransport\s+as\b", kept, re.M):
            out.append(f"{name}: names HttpTransport by another name; the iOS sources name it by its own (D-339)")
        others = [m for m in made if m != "HeldTransport"] if name == IOS_REQUESTS_FILE else made
        if others:
            out.append(f"{name}: makes a transport of its own; the iOS sources reach the network through transport() alone (D-339)")
        calls = len(re.findall(r"(?<![\w$])StarCoreBridge\s*\.\s*transport\s*\(", kept))
        if calls != (1 if name == IOS_GRAPH_FILE else 0):
            out.append(f"{name}: calls StarCoreBridge.transport() {calls} time(s); the graph's default alone calls it (D-339)")
    return out

# D-400 (I5f2b1, the liaison's rulings and R3's design review): the app lock's SessionLock on iOS. Each of D-333's
# conditions 1 to 5 keeps its lines as exact text (the seal, the copy, the locked session, the forget paths, the sealed
# start); the lock is held off (LockChoice.Held) while requests are held, and requests cannot be turned on before
# I5f3's RoleLockChoice is the process's choice and openKey's prompt call site exists; a sealed value is "L1:" in the
# Kotlin lock and in Swift's lockSeal and lockOpen alike.
IOS_REQUESTS_ON = "const val IOS_REQUESTS_ALLOWED = true"
IOS_LOCK_HELD = "object Held : LockChoice { override fun lockOn(role: Role): Boolean = false }"
IOS_LOCK_CHOICES = ("choice: LockChoice = LockChoice.Held,", "choice: LockChoice = RoleLockChoice,")
IOS_LOCK_TEXT_SEAM = "internal val store: IosSessionStore = IosSessionStore(stores, saves, lockRun.lock, host, text ?: lock)"
IOS_LOCK_PINS = {
    IOS_SESSION_LOCK_FILE: (
        # (1) the seal: wanted by the choice alone (H1 at R3's re-check: no layer failure takes the lock-off path until
        # D-401's supported()), no layer or a turn-on or seal that fails writes nothing; the open key's seal, or a new
        # key in one hold; not wanted, the layer off and, when it was on, the copy cleared. forStore is pinned whole,
        # up to the next declaration, as save is (L1 of R3's code review: a clear fallback after a failed new-key seal
        # kept every shorter pin)
        "private fun wanted(role: Role): Boolean = choice.lockOn(role) private fun closeKey() {",
        "override fun forStore(entry: String, s: SchoolSession, text: String): StoredSession? = accountLock.withLock { "
        "if (wanted(s.me.role)) { val layer = layer ?: return@withLock null val sealed = if (layer.isOpen()) "
        "layer.sealWords(entry, text) else null if (sealed != null) return@withLock StoredSession(sealed, sealed = true) "
        "if (!layer.turnOn()) return@withLock null val fresh = layer.sealWords(entry, text) "
        "runCatching { clearOfflineCopy() } return@withLock fresh?.let { StoredSession(it, sealed = true) } } "
        "val wasActive = layer?.holdsWrappedKey() == true turnOffLayer() if (wasActive) clearOfflineCopy() "
        "StoredSession(text, sealed = false) } override fun fromStore(",
        # (2) the copy, sealed while the layer is on: nothing written while closed, nothing read in the clear
        "if (layer != null && layer.holdsWrappedKey()) layer.sealWords(entry, value) else value",
        "isSealed(raw) -> layer?.openWords(entry, raw) layer?.holdsWrappedKey() == true -> null else -> raw",
        # (5) the sealed start: a sealed value opens only through the key; the reseal
        "override fun fromStore(entry: String, raw: String): String? = if (isSealed(raw)) layer?.openWords(entry, raw) else raw",
        "override fun isSealed(raw: String): Boolean = raw.startsWith(SEALED)",
        "val wanted = wanted(s.me.role) if (sealedNow != wanted) reseal() else if (!wanted) turnOffLayer()",
        # M2: a sealed session only when one was written, and the layer on
        "override fun sealsSession(): Boolean = savedSealed && layer?.holdsWrappedKey() == true",
        "override fun gone() { savedSealed = false closeKey() }",
        # (4) what a forgotten session takes, in order
        "private fun forgetSession() { savedSealed = false clearOfflineCopy() turnOffLayer() "
        "noteSessionEnd(SessionEnd.WIPED, SessionEnd.Cause.ENDED) }",
        "fun forget() { savedSealed = false turnOffLayer() }",
        'const val SEALED = "L1:"',
    ),
    IOS_SESSION_STORE_FILE: (
        # (3) the locked session: sealed and closed only; no readable expiry is 0
        "if (!seal.isSealed(raw) || seal.keyOpen()) return@withLock null",
        "LockedSession(role, info?.getOrNull(1)?.toLongOrNull() ?: 0L, session.readWords(SESSION_KEY))",
        # (4) another token's session is left: only the lock's own token ends
        "val own = onlyFor ?: learnt if (stored != null && stored != own) { own?.let(saves::endKey) return }",
        # (5) and ruling d: no answer is never none kept
        "EntryOutcome.UNREADABLE -> throw Unavailable()",
        "if (claimable(found.token)) text.started(found, keptSealed()) { save(found) } } text.noteStored(keptSealed())",
    ),
    "shared/src/iosMain/kotlin/com/starucation/core/ios/IosOfflineStore.kt": (
        "if (mine()) entries.found(COPY + name)?.let { seal.copyFromStore(COPY + name, it) } else null",
        "val kept = seal.copyToStore(COPY + name, value) if (mine() && kept != null && entries.put(COPY + name, kept))",
    ),
}
IOS_LOCK_SWIFT_PREFIX = {"iosApp/StarApp/Platform/EncryptedFiles.swift": ('return "L1:" + sealed.base64EncodedString()',
                                                                          'components(separatedBy: "L1:")')}


def ios_session_lock_problems(files: dict) -> list:
    """The app lock's SessionLock (D-400). [files]: path to text for shared/'s iOS Kotlin and iosApp/'s Swift."""
    lock = files.get(IOS_SESSION_LOCK_FILE)
    if lock is None:
        return []
    out = []
    flat = {n: " ".join(code_only(t or "").split()) for n, t in files.items() if n.endswith(".kt")}
    for name, pins in IOS_LOCK_PINS.items():
        if any(flat.get(name, "").count(pin) != 1 for pin in pins):
            out.append(f"{name}: the app lock keeps D-333's conditions as written: the seal, the copy, the locked session, "
                       f"the forget paths and the sealed start (D-400)")
    for name, pins in IOS_LOCK_SWIFT_PREFIX.items():
        seen = swift_comments_blanked(files.get(name) or "")  # the strings kept: the prefix is a string
        if any(seen.count(pin) != 1 for pin in pins):
            out.append(f"{name}: a sealed value is \"L1:\" in Swift as in the Kotlin lock (D-400)")
    run = flat.get(IOS_SESSIONS_FILE, "")
    chosen = [c for c in IOS_LOCK_CHOICES if run.count(c) == 1]
    if len(chosen) != 1 or run.count("choice: LockChoice =") != 1 or run.count(IOS_LOCK_TEXT_SEAM) != 1:
        out.append(f"{IOS_SESSIONS_FILE}: the process's lock choice is LockChoice.Held or I5f3's RoleLockChoice, and the "
                   f"session's text is the lock's (D-400)")
    if flat.get(IOS_SESSION_LOCK_FILE, "").count(IOS_LOCK_HELD) != 1:
        out.append(f"{IOS_SESSION_LOCK_FILE}: LockChoice.Held is off for every role (D-400)")
    if flat.get(IOS_REQUESTS_FILE, "").count(IOS_REQUESTS_ON) or re.search(r"IOS_REQUESTS_ALLOWED\s*=\s*true", flat.get(IOS_REQUESTS_FILE, "")):
        # main code alone: a test's fake layer opens its own key
        main = {n: t for n, t in flat.items() if n.startswith("shared/src/iosMain/")}
        choices = [m.group(1) for m in re.finditer(r"\bobject\s+(\w+)\s*:\s*LockChoice\b", " ".join(main.values()))]
        opens = sum(len(re.findall(r"(?<![\w$])openKey\s*\(", t)) for n, t in main.items() if n != IOS_LOCK_LAYER_FILE)
        if chosen != [IOS_LOCK_CHOICES[1]] or "RoleLockChoice" not in choices or opens < 1:
            out.append(f"{IOS_REQUESTS_FILE}: requests stay held until I5f3's RoleLockChoice is the process's lock choice and "
                       f"openKey's prompt is wired: no staff session on iOS without its lock (D-400)")
    return out

# D-400 (condition 7, the liaison's ruling c): androidApp's tests cannot see shared's commonTest without a build change, so
# the lock parity table is kept twice; the two marked blocks are the same text, and each harness lists every row's id
# (L1 of R3's review), so a row added to one copy, or dropped from a harness, is found.
LOCK_PARITY_TABLES = ("shared/src/commonTest/kotlin/com/starucation/core/session/LockParityTable.kt",
                      "androidApp/src/test/java/com/starucation/app/LockParityTable.kt")
LOCK_PARITY_HARNESSES = ("shared/src/iosTest/kotlin/com/starucation/core/ios/IosLockParityTest.kt",
                         "androidApp/src/test/java/com/starucation/app/LockParityTest.kt")
LOCK_PARITY_FILES = LOCK_PARITY_TABLES + LOCK_PARITY_HARNESSES
LOCK_PARITY_BLOCK = re.compile(r"^// LOCK PARITY TABLE BEGIN\n(.*?)^// LOCK PARITY TABLE END$", re.S | re.M)


def lock_parity_problems(files: dict) -> list:
    """The lock parity table's two copies and its two harnesses (D-400). [files]: path to text for those four files."""
    if not any(name in files for name in LOCK_PARITY_FILES):
        return []
    out = []
    blocks = []
    for name in LOCK_PARITY_TABLES:
        found = LOCK_PARITY_BLOCK.findall(files.get(name) or "")
        if len(found) != 1:
            out.append(f"{name}: holds the lock parity table once, between its BEGIN and END lines (D-400)")
        blocks.append(found[0] if len(found) == 1 else None)
    if None not in blocks and blocks[0] != blocks[1]:
        out.append(f"{LOCK_PARITY_TABLES[1]}: the lock parity table is not the same text as {LOCK_PARITY_TABLES[0]}'s (D-400)")
    ids = re.findall(r'\bLockRow\("([^"]+)"', blocks[0] or "")
    if len(ids) != len(set(ids)) or not ids:
        out.append(f"{LOCK_PARITY_TABLES[0]}: every row of the lock parity table has an id of its own (D-400)")
    for name in LOCK_PARITY_HARNESSES:
        text = code_only(files.get(name) or "")
        listed = re.search(r"private val rowIds = listOf\((.*?)\)\n", text, re.S)
        named = re.findall(r'"([^"]+)"', listed.group(1)) if listed else []
        if named != ids or "assertEquals(rowIds, LOCK_PARITY.map { it.id }" not in text \
                or "assertEquals(LOCK_PARITY.size, ran" not in text:
            out.append(f"{name}: runs every row of the lock parity table, listed by id, and counts them (D-400)")
    return out


# D-402: Android's lock layer caches whether a wrapped data key is kept; active() is read without the layer's lock (the
# main thread at a lock, AppLockStores.sealsSession), so a first read that raced a turn-on or turn-off is kept only through
# the generation compare. Each line is pinned as exact text, and activeKnown is named nowhere else.
ANDROID_LOCK_LAYER_FILE = "androidApp/src/main/java/com/starucation/app/platform/LockLayer.kt"
ANDROID_LOCK_ACTIVE_PINS = (
    "fun active(): Boolean { val seen = activeKnown.get() seen.active?.let { return it } val stored = "
    "entries.read(WRAPPED) != null if (activeKnown.compareAndSet(seen, Known(seen.generation, stored))) return stored "
    "return activeKnown.get().active ?: stored } private fun knownNow(active: Boolean) = "
    "activeKnown.updateAndGet { Known(it.generation + 1, active) } ",
    "stored = true } finally { if (!stored) key.fill(0) } knownNow(true) replaceKey(key) return true }",
    "fun turnOff() { close() entries.delete(WRAPPED) knownNow(false) keys.delete() }",
)
ANDROID_LOCK_ACTIVE_NAMES = 5
ANDROID_LOCK_KNOWN_NOW_NAMES = 3  # its declaration, turnOn's and turnOff's


def android_lock_active_problems(files: dict) -> list:
    """Android's cached lock flag (D-402). [files]: path to text for androidApp's LockLayer.kt."""
    text = files.get(ANDROID_LOCK_LAYER_FILE)
    if text is None:
        return []
    flat = " ".join(code_only(text).split())
    if any(flat.count(pin) != 1 for pin in ANDROID_LOCK_ACTIVE_PINS) \
            or len(re.findall(r"\bactiveKnown\b", flat)) != ANDROID_LOCK_ACTIVE_NAMES \
            or len(re.findall(r"\bknownNow\b", flat)) != ANDROID_LOCK_KNOWN_NOW_NAMES:
        return [f"{ANDROID_LOCK_LAYER_FILE}: the lock flag is kept only through the generation compare, moved by every "
                f"turn-on and turn-off after its write or delete (D-402)"]
    return []


# D-403 (R3's L1 and L2 on D-402): the graph's sealed flag (E2) is read and set with the store under the account lock at
# a start, as every save sets it; only the start and the save set it from the store, AppLockStores only clears it; and a
# start's read that throws (R3's M1) or a lock store that cannot be read answers sealed, the protective answer at each of the model's callers (D-324, as iOS).
ANDROID_GRAPH_FILE = "androidApp/src/main/java/com/starucation/app/AppGraph.kt"
ANDROID_LOCK_STORES_FILE = "androidApp/src/main/java/com/starucation/app/AppLockStores.kt"
ANDROID_SEALED_PINS = {
    ANDROID_GRAPH_FILE: (
        "accountLock.withLock { if (session != null && claimable(session.token)) sessionLock.resealIfNeeded(session, "
        "::saveSession) sessionLock.savedSealed = runCatching { sessionStore.read(SESSIONS)?.let(sessionLock.lock::isSealed) "
        "== true }.getOrDefault(true) } return session }",
        "sessionStore.write(SESSIONS, stored) sessionLock.savedSealed = sessionLock.lock.isSealed(stored)",
        # R3's M2: none kept once the save's delete ran, until its write lands
        "sessionStore.delete(SESSIONS) sessionLock.savedSealed = false sessionStore.delete(AppLockStores.SESSION_KEY)",
    ),
    ANDROID_LOCK_STORES_FILE: (
        "override fun sealsSession(): Boolean = savedSealed && runCatching { lock.active() }.getOrDefault(true)",
    ),
}
ANDROID_GRAPH_SEALED_SETS = 3  # the start's, under the account lock; the save's clear after its delete; its set after its write
ANDROID_LOCK_SEAM = "accountLockQueuedForTest"  # a test seam (R3's L1): named by its declaration alone in androidApp's main code


def android_sealed_problems(files: dict) -> list:
    """The graph's sealed flag on Android (D-403). [files]: path to text for androidApp's main Kotlin."""
    if any(files.get(name) is None for name in ANDROID_SEALED_PINS):
        return []
    seam = sum(len(re.findall(rf"\b{ANDROID_LOCK_SEAM}\b", " ".join(code_only(text or "").split())))
               for name, text in files.items() if name.startswith("androidApp/src/main/"))
    flat = {name: " ".join(code_only(files[name]).split()) for name in ANDROID_SEALED_PINS}
    sets = re.compile(r"\bsavedSealed\s*=(?!=)")
    graph_sets = len(sets.findall(flat[ANDROID_GRAPH_FILE]))
    stores_sets = len(sets.findall(flat[ANDROID_LOCK_STORES_FILE]))
    stores_clears = len(re.findall(r"\bsavedSealed\s*=\s*false\b", flat[ANDROID_LOCK_STORES_FILE]))
    if any(flat[name].count(pin) != 1 for name, pins in ANDROID_SEALED_PINS.items() for pin in pins) \
            or graph_sets != ANDROID_GRAPH_SEALED_SETS or stores_sets != stores_clears or seam != 1:
        return [f"{ANDROID_GRAPH_FILE}: the sealed flag is set from the store only by a save and, under the account lock, "
                f"by the start, and an unreadable lock store answers sealed (D-403)"]
    return []


if __name__ == "__main__":
    main()
