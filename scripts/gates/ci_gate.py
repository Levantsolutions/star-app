#!/usr/bin/env python3
"""CI cost gate (owner rules of 2026-12-03; docs/PROMPT.md 19.2).

GitHub Actions minutes are shared and paid. Every workflow under .github/workflows must:
- start only when someone asks (owner, 2026-12-22, "Approve manual only"; D-124): no `pull_request`,
  `pull_request_target`, `schedule` or `workflow_run` trigger; `workflow_dispatch`, tag pushes and pushes to
  named branches only,
- set `concurrency` with `cancel-in-progress: true`,
- cache what it installs: `gradle/actions/setup-gradle` for Gradle, `cache: npm` on `actions/setup-node`,
- keep uploaded artifacts for at most 3 days (`retention-days` 1 to 3, always set),
- pin every action by its full commit SHA (D-104); no local action, Docker image or reusable workflow,
- use no YAML form the line readings cannot see (a quoted key, a flow mapping, an escape in a double-quoted value,
  `secrets: inherit`; D-304),
- have no macOS or iOS runner: outside `.github/workflows/ios.yml` every `runs-on` is a literal ubuntu label and no
  line names macOS or iOS (D-303). ios.yml, the one job the owner approved (D-303), must be MACOS_TEXT line for line
  (D-304) and is read again for D-303's conditions: workflow_dispatch only, one job on a pinned `macos-<n>`, top-level
  `permissions: contents: read` only, Gradle and Kotlin/Native caches, artifacts 1 day, no secret, token, signing,
  upload or download. The scripts it runs, `iosApp/*.sh`, are held to the same words, and each xcodebuild call in
  them but a read-only one builds with `CODE_SIGNING_ALLOWED=NO`.
Plain text checks, standard library only.
"""
import re

from common import ROOT, finish, read_text, rel, text_or_problem, tracked_files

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
"""
BLOCK_OPENER = re.compile(r":[ \t]+[|>](?:[1-9][+-]?|[+-][1-9]?)?$")
# A structure line is a plain key (`key:` or `- key:`) or a plain sequence item; anything else, an explicit key
# (`? key`), an alias, anchor or tag, a quoted or flow form, fails (D-304 re-verifier 2).
PLAIN_LINE = re.compile(r"[ \t]*(?:-[ \t]+)?(?:[A-Za-z0-9_][A-Za-z0-9_.-]*:(?:[ \t]|$)|[A-Za-z0-9_$~./(][^\n]*)")
MACOS_RUNS_ON = re.compile(r"    runs-on: macos-\d+")
PIN_NOTE = re.compile(r"^([ \t]*(?:-[ \t]+)?uses: \S+@[0-9a-f]{40}) # v\d+(?:\.\d+)*$")
# Anything that signs, reads a secret or token, uploads a build or downloads code (D-303), without regard to case.
NO_SIGN_OR_UPLOAD = re.compile(
    r"\bsecrets\b|github[ \t]*(?:\.|\[[ \t]*['\"])[ \t]*token|GITHUB_TOKEN|ACTIONS_RUNTIME_TOKEN|ACTIONS_ID_TOKEN|id-token|"
    r"\baltool\b|notarytool|iTMSTransporter|exportArchive|-archivePath|\barchive\b|fastlane|testflight|app[ \t_-]*store|"
    r"appstoreconnect|upload-app|\bpilot\b|security[ \t]+(?:import|create-keychain|unlock-keychain|set-key-partition-list)|"
    r"\.p12\b|\.p8\b|\.mobileprovision|provisioning|CODE_SIGN_IDENTITY|DEVELOPMENT_TEAM|PROVISIONING_PROFILE|"
    r"CODE_SIGNING_ALLOWED=(?!NO(?![\w=]))|CODE_SIGNING_REQUIRED=(?!NO(?![\w=]))|apple-actions/|\bcodesign\b|\bcurl\b|"
    r"\bwget\b|github-script|cache-disabled|\binherit\b",
    re.I)
PINNED_USE = re.compile(r"^[^\s@]+@[0-9a-f]{40}$")
# Script lines that run the app's build: each must build without signing (D-303). Read-only calls are not builds.
XCODEBUILD = re.compile(r"\bxcodebuild\b")
XCODEBUILD_READ_ONLY = re.compile(r"[ \t]*xcodebuild[ \t]+-(?:version|list|showsdks|showdestinations|showBuildSettings|"
                                  r"resolvePackageDependencies)\b")
XCODEBUILD_ACTION = re.compile(r"(?:^|[ \t])(?:build|build-for-testing|test|test-without-building|archive|analyze|install|"
                               r"installsrc|docbuild)(?=[ \t]|$)")
NO_SIGNING = re.compile(r"(?:^|[ \t])CODE_SIGNING_ALLOWED=NO(?=[ \t]|$)")
# Outside ios.yml a job runs on a literal Linux label only, so no input, variable or expression can pick macOS (D-303).
LINUX_RUNS_ON = re.compile(r"[ \t]+runs-on: ubuntu-(?:latest|\d+(?:\.\d+)?)")


def structure_lines(text: str) -> list[tuple[int, str]]:
    """A workflow's lines outside block scalars (`run: |` and the like), with full-line comments and blank lines left
    out: the lines that are YAML keys and values, numbered from 1."""
    out = []
    block = None  # indent of the key whose block scalar is open
    for n, line in enumerate(text.splitlines(), 1):
        if not line.strip(" \t"):
            continue
        indent = len(line) - len(line.lstrip(" \t"))
        if block is not None:
            if indent > block:
                continue
            block = None
        if line.lstrip(" \t").startswith("#"):
            continue
        out.append((n, line))
        # A block scalar opens only when the indicator is the whole value, its trailing comment cut first, so a
        # comment ending in `: |` opens nothing (D-304 re-verifier 1).
        if BLOCK_OPENER.search(without_comment(line)):
            block = indent
    return out


def without_expressions(line: str) -> str:
    """[line] with each `${{ ... }}` taken out, read once from the left (linear; an unclosed one is kept)."""
    out, at = [], 0
    while True:
        start = line.find("${{", at)
        end = line.find("}}", start + 3) if start >= 0 else -1
        if end < 0:
            return "".join(out) + line[at:]
        out.append(line[at:start])
        at = end + 2


def without_comment(line: str) -> str:
    """[line] up to a YAML comment: a `#` at the start or after a blank, outside quotes."""
    quote = None
    for i, c in enumerate(line):
        if quote:
            if c == quote:
                quote = None
        elif c in "\"'" and (i == 0 or line[i - 1] in " \t:-[{,"):
            quote = c
        elif c == "#" and (i == 0 or line[i - 1] in " \t"):
            return line[:i].rstrip(" \t")
    return line.rstrip(" \t")


def pin_rules(text: str) -> list[str]:
    """Every `uses:` names an action at a full commit SHA (D-104); a local action (`./...`), a Docker image or a
    reusable workflow fails too, so nothing unpinned or out of view can run."""
    out = []
    for _, line in structure_lines(text):
        m = re.match(r"^[ \t]*(?:-[ \t]*)?uses[ \t]*:[ \t]*[\"']?([^\s\"'#]*)", line)
        if not m:
            continue
        if not PINNED_USE.match(m.group(1)):
            out.append(f"action '{m.group(1)}' is not pinned by a full commit SHA (D-104)")
        elif "/.github/workflows/" in m.group(1):
            out.append(f"reusable workflow '{m.group(1)}' runs jobs this gate cannot read (D-303)")
    return out


def shape_rules(text: str) -> list[str]:
    """Every workflow: YAML forms the gate's line readings cannot see fail (D-303 review): a quoted key, a flow mapping
    outside an expression, a backslash escape in a double-quoted value, `secrets: inherit`; and outside ios.yml every
    `runs-on` names a literal Linux label."""
    out = []
    if any(ord(c) > 127 for c in text):
        out.append("a character outside ASCII: YAML and the shell read some as text where Python strips them (D-304)")
    for n, line in structure_lines(text):
        bare = without_expressions(line)
        if not PLAIN_LINE.fullmatch(without_comment(line)):
            out.append(f"line {n}: not a plain `key:` or sequence item (an explicit key, alias, anchor, tag, quoted or "
                       f"flow form); write it plainly (D-304)")
        if re.match(r"^[ \t]*(?:-[ \t]*)?[\"']", line):
            out.append(f"line {n}: a quoted key or value at the start of a line; write it plainly (D-304)")
        if re.search(r"(?<!\$)\{", bare):
            out.append(f"line {n}: a flow mapping `{{...}}`; write it as indented lines (D-304)")
        if re.search(r'"[^"\n]*\\', line):
            out.append(f"line {n}: a backslash escape in a double-quoted value (D-304)")
        if re.search(r"\binherit\b", line):
            out.append(f"line {n}: `secrets: inherit` passes every secret on (D-303)")
    return out


def runner_rules(text: str) -> list[str]:
    """Outside ios.yml: no macOS or iOS runner in any form (D-303)."""
    out = []
    for n, line in structure_lines(text):
        if "runs-on" in line and not LINUX_RUNS_ON.fullmatch(without_comment(line)):
            out.append(f"line {n}: runs-on must be a literal ubuntu label; a macOS or iOS runner needs the owner's "
                       f"approval, and only {MACOS_WORKFLOW} has it (D-303)")
        elif re.search(r"mac[ \t_-]*os|\bios\b", re.sub(r"[ \t]#.*$", "", line), re.I):
            out.append(f"line {n}: names macOS or iOS; only {MACOS_WORKFLOW} may run there (D-303)")
    return out


def macos_text_rules(text: str) -> list[str]:
    """ios.yml is the approved text, line for line (D-304)."""
    if any(ord(c) > 127 or c in "\t\r\f\v" for c in text.replace("\r\n", "\n")):
        return ["a tab, a lone carriage return or a character outside ASCII: the approved text has none (D-304)"]
    have = [line.rstrip(" ") for line in text.splitlines() if line.strip(" ") and not line.lstrip(" ").startswith("#")]
    have = [PIN_NOTE.sub(r"\1", line) for line in have]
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
    lines = [PIN_NOTE.sub(r"\1", line.rstrip()) for _, line in structure_lines(text)]
    flat = "\n".join(lines)
    if not re.search(r"^on:[ \t]*\n([ \t]+)workflow_dispatch:[ \t]*\n(?![ \t])", flat + "\nend:", re.M):
        out.append("the macOS job must start by workflow_dispatch only, with no inputs and no other trigger (D-303)")
    runs = re.findall(r"^[ \t]*runs-on[ \t]*:[ \t]*(.*)$", flat, re.M)
    if len(runs) != 1 or len(re.findall(r"runs-on", flat)) != 1 or not re.fullmatch(r"macos-\d+", runs[0].strip()) or re.search(r"^[ \t]*(?:strategy|matrix)[ \t]*:", flat, re.M):
        out.append("the macOS workflow must hold exactly one job, on a pinned macos-<n> image, with no matrix (D-303)")
    if not re.search(r"^permissions:[ \t]*\n[ \t]+contents: read[ \t]*\n(?=\S)", flat + "\nend:", re.M) or \
            len(re.findall(r"permissions", flat)) != 1 or re.search(r"\bwrite\b|write-all|read-all", flat):
        out.append("the macOS workflow needs top-level permissions: contents: read and no other permission (D-303)")
    if not re.search(r"uses: gradle/actions/setup-gradle@\S+[ \t]*\n[ \t]+with:[ \t]*\n[ \t]+cache-read-only: false$", flat, re.M) or \
            not re.search(r"uses: actions/cache@[^\s]+[ \t]*\n(?:[ \t]+[^ \t\n][^\n]*\n){0,8}?[ \t]+path: ~/\.konan[ \t]*$", flat, re.M):
        out.append("the macOS workflow must cache Gradle (setup-gradle, written on any branch) and Kotlin/Native "
                   "(actions/cache of ~/.konan) (D-303)")
    retentions = re.findall(r"retention-days[ \t]*:[ \t]*(\S+)", flat)
    if len(retentions) != len(re.findall(r"actions/upload-artifact@", flat)) or any(d != "1" for d in retentions):
        out.append("the macOS workflow keeps every artifact for 1 day only (D-303)")
    for m in NO_SIGN_OR_UPLOAD.finditer(text):  # the whole text, comments too: a `#` may sit inside a string
        out.append(f"the macOS workflow may not sign, read a secret or upload a build: '{m.group(0)}' (D-303)")
    return out


def ios_script_kind(path) -> str | None:
    """What under iosApp/ the macOS job may run (D-304 re-verifier 4): a shell script (`.sh`, `.bash`, `.zsh`, or a
    shebang naming a shell), another script (`.py`, `.rb`, `.pl`, `.swift` with a shebang, or any other shebang), an
    Xcode project (its build phase scripts), or none."""
    if path.name == "project.pbxproj":
        return "project"
    if path.suffix in (".sh", ".bash", ".zsh"):
        return "shell"
    if path.suffix in (".py", ".rb", ".pl"):
        return "other"
    try:
        head = path.read_bytes()[:64]
    except OSError:
        return "other"  # fail closed: read it
    if head.startswith(b"#!"):
        return "shell" if re.match(rb"#![^\n]*\b(?:sh|bash|zsh)\b", head) else "other"
    return None


def macos_script_rules(name: str, text: str) -> list[str]:
    """iosApp/*.sh, which the macOS job runs: no signing, secret, upload or download, read on the whole text (comments
    too), and every xcodebuild call but a read-only one builds with CODE_SIGNING_ALLOWED=NO (D-303)."""
    out = [f"{name}: may not sign, read a secret, upload a build or download code: '{m.group(0)}' (D-303)"
           for m in NO_SIGN_OR_UPLOAD.finditer(text)]
    joined = re.sub(r"\\\n", " ", text)  # a call continued over lines is one call
    for line in joined.splitlines():
        for call in re.split(r"(?:&&|\|\||;|\|)", line):
            call = re.split(r"(?:^|[ \t])#", call, maxsplit=1)[0]  # the token in a shell comment counts for nothing
            if not XCODEBUILD.search(call):
                continue
            if "$(" in call or "`" in call:
                out.append(f"{name}: an xcodebuild call with a command substitution (D-303): '{call.strip()[:80]}'")
            elif XCODEBUILD_READ_ONLY.match(call) and not XCODEBUILD_ACTION.search(call):
                continue
            elif not NO_SIGNING.search(call):
                out.append(f"{name}: every xcodebuild call builds with CODE_SIGNING_ALLOWED=NO (D-303): '{call.strip()[:80]}'")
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
        problems.extend(f"{r}: {p}" for p in pin_rules(text))
        problems.extend(f"{r}: {p}" for p in shape_rules(text))
        if r == MACOS_WORKFLOW:
            problems.extend(f"{r}: {p}" for p in macos_text_rules(text))
            problems.extend(f"{r}: {p}" for p in macos_rules(text))
        else:
            problems.extend(f"{r}: {p}" for p in runner_rules(text))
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
        if r.startswith("iosApp/"):
            kind = ios_script_kind(path)
            if kind == "shell":
                problems.extend(macos_script_rules(r, text_or_problem(path, problems)))
            elif kind == "other":
                problems.extend(f"{r}: may not sign, read a secret, upload a build or download code: '{m.group(0)}' (D-303)"
                                for m in NO_SIGN_OR_UPLOAD.finditer(text_or_problem(path, problems)))
            elif kind == "project":
                for m in re.finditer(r'shellScript = "((?:[^"\\]|\\.)*)"', text_or_problem(path, problems)):
                    script = m.group(1).replace("\\n", "\n").replace('\\"', '"')
                    problems.extend(macos_script_rules(f"{r} (build phase script)", script))
    finish("CI gate", problems)


if __name__ == "__main__":
    main()
