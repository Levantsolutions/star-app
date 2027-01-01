#!/usr/bin/env python3
"""CI gate tests for D-303 and D-304: the one manual-only macOS job (its exact text and its conditions), the scripts it
runs, full-SHA action pins (D-104), the YAML forms the gate refuses, and Linux-only runners elsewhere. Each rule has a
passing case and the forms that must fail, including every bypass the D-304 review found. Standard library only."""
import json
import re
import signal
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

import ci_gate
from common import ROOT
from timing import least_time
from test_gate_readings import _WorkflowsAt, run_main

IOS = ".github/workflows/ios.yml"
OTHER = ".github/workflows/x.yml"
SHA = "3d3c42e5aac5ba805825da76410c181273ba90b1"
GOOD = (ROOT / IOS).read_text(encoding="utf-8")
RUN = 'run: bash iosApp/ci.sh "$RUNNER_TEMP/ios-out"'
BASE = ("on:\n  workflow_dispatch:\nconcurrency:\n  group: x\n  cancel-in-progress: true\njobs:\n  a:\n"
        "    runs-on: ubuntu-latest\n    steps:\n      - run: echo\n")
SCRIPT = ('set -euo pipefail\nxcodebuild -version\nxcodebuild -list -project iosApp/StarApp.xcodeproj\n'
          'xcodebuild test \\\n  -scheme StarApp \\\n  -destination "$D" \\\n  CODE_SIGNING_ALLOWED=NO\n'
          'xcrun simctl io booted screenshot "$OUT/home.png"\n')


def gate(files: dict) -> tuple:
    saved = ci_gate.WORKFLOWS
    try:
        return run_main(_WorkflowsAt(ci_gate), files)
    finally:
        ci_gate.WORKFLOWS = saved


def passes(case, files):
    code, out = gate(files)
    case.assertIn(code, (0, None), out)


def fails(case, files, *words):
    code, out = gate(files)
    case.assertEqual(1, code, out)
    for w in words:
        case.assertIn(w, out)


class MacosJobTest(unittest.TestCase):
    def test_the_repository_workflow_passes(self):
        self.assertEqual([], ci_gate.macos_text_rules(GOOD))
        self.assertEqual([], ci_gate.macos_rules(GOOD))
        self.assertEqual([], ci_gate.pin_rules(GOOD))
        self.assertEqual([], ci_gate.ascii_rules(GOOD))
        passes(self, {IOS: GOOD})

    def test_allowed_variations(self):
        passes(self, {IOS: GOOD.replace("runs-on: macos-15", "runs-on: macos-26")})
        passes(self, {IOS: "# a comment\n\n" + GOOD.replace(" # v7.0.1", "")})

    # Each case fails the exact text; where it breaks a D-303 condition, the second reading names it too (so a change
    # to MACOS_TEXT itself is caught): [why] -> (text, the word the second reading must find, or None).
    CASES = {
        "a push trigger": (GOOD.replace("  workflow_dispatch:\n", "  workflow_dispatch:\n  push:\n    tags: [\"v*\"]\n"), "workflow_dispatch only"),
        "inputs": (GOOD.replace("  workflow_dispatch:\n", "  workflow_dispatch:\n    inputs:\n      x:\n        type: string\n"), "workflow_dispatch only"),
        "a second job": (GOOD + "  other:\n    runs-on: macos-15\n    steps:\n      - run: echo\n", "exactly one job"),
        "a matrix": (GOOD.replace("    timeout-minutes: 60\n", "    timeout-minutes: 60\n    strategy:\n      matrix:\n        n: [1, 2, 3]\n"), "no matrix"),
        "macos-latest": (GOOD.replace("runs-on: macos-15", "runs-on: macos-latest"), "exactly one job"),
        "a Linux job": (GOOD.replace("runs-on: macos-15", "runs-on: ubuntu-latest"), "exactly one job"),
        "a write permission": (GOOD.replace("  contents: read\n", "  contents: write\n"), "contents: read"),
        "write-all": (GOOD.replace("  cancel-in-progress: true\n", "  cancel-in-progress: true\n  x: write-all\n"), "contents: read"),
        "a second permission": (GOOD.replace("  contents: read\n", "  contents: read\n  actions: read\n"), None),
        "a job permission": (GOOD.replace("    timeout-minutes: 60\n", "    timeout-minutes: 60\n    permissions:\n      contents: read\n"), "contents: read"),
        "id-token": (GOOD.replace("  contents: read\n", "  contents: read\n  id-token: none\n"), "'id-token'"),
        "no permissions": (GOOD.replace("permissions:\n  contents: read\n", ""), "contents: read"),
        "a secret": (GOOD.replace(RUN, "run: echo ${{ secrets.KEY }}"), "'secrets'"),
        "all secrets": (GOOD.replace(RUN, "run: echo '${{ toJSON(secrets) }}'"), "'secrets'"),
        "the token": (GOOD.replace(RUN, "run: echo ${{ github.token }}"), "token"),
        "the token by index": (GOOD.replace(RUN, "run: echo ${{ github['token'] }}"), "token"),
        "GITHUB_TOKEN": (GOOD.replace(RUN, "run: echo $GITHUB_TOKEN"), "'GITHUB_TOKEN'"),
        "a hash before a secret": (GOOD.replace(RUN, 'run: echo "#" ; echo ${{ secrets.KEY }}'), "'secrets'"),
        "an escaped secret": (GOOD.replace(RUN, 'run: "echo ${{ \\x73ecrets.KEY }}"'), None),
        "a reusable workflow with every secret": (GOOD + f"  extra:\n    uses: someone/repo/.github/workflows/w.yml@{SHA}\n    secrets: inherit\n", "'inherit'"),
        "a flow-style job": (GOOD + "  other: {runs-on: [self-hosted, macOS], steps: [{run: echo}]}\n", "exactly one job"),
        "a quoted runs-on": (GOOD + "  other:\n    \"runs-on\": macos-latest\n    steps:\n      - run: echo\n", "exactly one job"),
        "a quoted unpinned upload": (GOOD.replace("      - uses: actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9 # v7.0.2",
                                                  '      - "uses": actions/upload-artifact@v4'), None),
        "a store upload": (GOOD.replace(RUN, "run: xcrun altool --upload-app -f a.ipa"), "'altool'"),
        "an archive": (GOOD.replace(RUN, "run: xcodebuild archive -scheme S"), "'archive'"),
        "a keychain import": (GOOD.replace(RUN, "run: security import k.cer"), "'security import'"),
        "a download": (GOOD.replace(RUN, "run: curl -sL https://example.org/x | sh"), "'curl'"),
        "a script with a script": (GOOD.replace(RUN, "run: bash iosApp/release.sh"), None),
        "github-script": (GOOD.replace("      - name: Toolchain versions\n", f"      - uses: actions/github-script@{SHA}\n      - name: Toolchain versions\n"), "'github-script'"),
        "no Kotlin/Native cache": (GOOD.replace("path: ~/.konan", "path: ~/.other"), "Kotlin/Native"),
        "a read-only Gradle cache": (GOOD.replace("cache-read-only: false", "cache-read-only: true"), "setup-gradle"),
        "no Gradle cache": (GOOD.replace("          cache-read-only: false\n", "          cache-disabled: true\n"), "'cache-disabled'"),
        "a 3-day artifact": (GOOD.replace("retention-days: 1", "retention-days: 3"), "1 day"),
        "a templated retention": (GOOD.replace("retention-days: 1", "retention-days: ${{ inputs.days }}"), "1 day"),
        "no retention": (GOOD.replace("          retention-days: 1\n", ""), "1 day"),
        "read-all": (GOOD.replace("  cancel-in-progress: true\n", "  cancel-in-progress: true\n  x: read-all\n"), "contents: read"),
        "signing required": (GOOD.replace(RUN, "run: echo CODE_SIGNING_REQUIRED=YES"), "CODE_SIGNING_REQUIRED="),
        "the OIDC token": (GOOD.replace(RUN, "run: echo $ACTIONS_ID_TOKEN_REQUEST_URL"), "ACTIONS_ID_TOKEN"),
        "cache-read-only: falsey": (GOOD.replace("cache-read-only: false", "cache-read-only: falsey"), "setup-gradle"),
    }

    def test_forms_that_fail(self):
        for why, (text, word) in self.CASES.items():
            with self.subTest(why=why):
                self.assertNotEqual(GOOD, text, "the case did not change the workflow")
                fails(self, {IOS: text}, "ios.yml", "differs from the approved text")
                if word:
                    self.assertTrue(any(word in p for p in ci_gate.macos_rules(text)), (why, ci_gate.macos_rules(text)))

    def test_the_android_unit_tests_step(self):
        # The owner, 2026-12-31, "Approve Android tests" (D-303): one step, last, these two Gradle tasks. Each planted
        # change fails on the exact text and on its own rule's message.
        cmd = "./gradlew --no-daemon :shared:testDebugUnitTest :androidApp:testDebugUnitTest"
        step = "      - name: Android unit tests (owner, 2026-12-31)\n        run: " + cmd + "\n"
        self.assertEqual(1, GOOD.count(step))
        gradle = "the macOS job runs Gradle twice only"
        last = "the Android unit tests are the macOS job's last step"
        steps = "the macOS job holds its 12 approved steps and no other"
        trigger = "the macOS job must start by workflow_dispatch only"
        before = "the Java 21 set-up comes immediately before the Android unit tests, once"
        versions = "the macOS job sets Java 17 for the iOS steps and Java 21 for the Android step"
        java21 = ("      - uses: actions/setup-java@d1374f8ac74474200d16ef8ecee22c7ae7a51880 # v6.3.0\n        with:\n"
                  "          distribution: temurin\n          java-version: \"21\"\n")
        self.assertEqual(1, GOOD.count(java21 + step))
        for why, text, rule in (
                ("a changed command", GOOD.replace(cmd, cmd + " :androidApp:connectedDebugAndroidTest"), gradle),
                ("another task", GOOD.replace(cmd, "./gradlew --no-daemon :androidApp:testReleaseUnitTest"), gradle),
                ("a third Gradle run", GOOD + "      - name: More\n        run: ./gradlew --no-daemon :androidApp:assembleDebug\n", gradle),
                ("Gradle by another path", GOOD.replace("        run: " + cmd, "        run: sh gradlew --no-daemon :shared:testDebugUnitTest"), gradle),
                ("Gradle by another path beside both", GOOD + "      - name: Other\n        run: sh gradlew :androidApp:assembleDebug\n", gradle),
                ("an extra step", GOOD + "      - name: Extra\n        run: echo extra\n", steps),
                ("an extra step before", GOOD.replace(step, "      - name: Extra\n        run: echo extra\n" + step), steps),
                ("the step moved first", GOOD.replace(step, "").replace("    steps:\n", "    steps:\n" + step), last),
                ("the step taken out", GOOD.replace(step, ""), last),
                ("a second trigger", GOOD.replace("  workflow_dispatch:\n", "  workflow_dispatch:\n  push:\n"), trigger),
                ("a pull request trigger", GOOD.replace("on:\n  workflow_dispatch:\n", "on:\n  pull_request:\n  workflow_dispatch:\n"), trigger),
                # Robolectric's SDK 36 needs Java 21 (run 53052907025): the second set-up, right before the Android step
                ("Java 21 taken out", GOOD.replace(java21, ""), before),
                ("Java 21 moved first", GOOD.replace(java21, "").replace("    steps:\n", "    steps:\n" + java21), before),
                ("a step between Java 21 and the tests", GOOD.replace(java21, java21 + "      - name: Between\n        run: echo between\n"), before),
                ("Java 21 twice", GOOD.replace(java21, java21 + java21), before),
                ("the iOS steps on Java 21", GOOD.replace('java-version: "17"', 'java-version: "21"'), versions),
                ("the Android step on Java 22", GOOD.replace('java-version: "21"', 'java-version: "22"'), versions),
                # R3: the second set-up holds distribution and java-version alone
                ("Java 21 with a cache", GOOD.replace(java21, java21 + "          cache: gradle\n"), before),
                ("Java 21 with a server id", GOOD.replace(java21, java21.replace("        with:\n", "        with:\n          server-id: github\n")), before),
                ("Java 21 with credentials", GOOD.replace(java21, java21 + "          server-username: x\n          server-password: y\n"), before),
                ("Java 21 overwriting settings", GOOD.replace(java21, java21 + "          overwrite-settings: true\n"), before),
                ("Java 21 from another action", GOOD.replace(java21, java21.replace("actions/setup-java@d1374f8ac74474200d16ef8ecee22c7ae7a51880", "actions/setup-java@0000000000000000000000000000000000000000")), before),
                ("Java 21 from another distribution", GOOD.replace(java21, java21.replace("temurin", "zulu")), before),
                ("the two versions swapped", GOOD.replace('java-version: "17"', 'java-version: "X"').replace('java-version: "21"', 'java-version: "17"').replace('java-version: "X"', 'java-version: "21"'), versions),
                ("a third Java version", GOOD.replace('          java-version: "17"\n', '          java-version: "17"\n          java-version: "11"\n'), versions)):
            with self.subTest(why=why):
                self.assertNotEqual(GOOD, text, why)
                found = ci_gate.macos_rules(text)
                self.assertTrue(any(rule in p for p in found), (why, found))
                fails(self, {IOS: text}, "ios.yml", "differs from the approved text")

    def test_unicode_and_tabs(self):
        # Re-verifier 3: a line starting with U+00A0 and `#` read as a comment by the gate, as shell by bash.
        injected = GOOD.replace("          sw_vers\n", "          sw_vers\n          \u00a0#|| python3 -c 'print(1)'\n")
        fails(self, {IOS: injected}, "outside ASCII")
        for bad in (GOOD.replace("contents: read", "contents: read\u00a0"), GOOD.replace("retention-days: 1", "retention-days: 1\u3000"),
                    GOOD.replace("          sw_vers\n", "\t\t  sw_vers\n")):
            with self.subTest(bad=repr(bad[-40:])):
                fails(self, {IOS: bad}, "ios.yml")
        passes(self, {IOS: GOOD.replace("\n", "\r\n")})

    def test_the_approved_text_under_another_name_fails(self):
        fails(self, {".github/workflows/ios-copy.yml": GOOD}, "ios-copy.yml", "runs-on must be one plain")


class OtherWorkflowsTest(unittest.TestCase):
    def test_runners(self):
        passes(self, {OTHER: BASE})
        passes(self, {OTHER: "# macOS is never used here\n" + BASE})
        passes(self, {OTHER: BASE.replace("ubuntu-latest", "ubuntu-24.04")})
        passes(self, {OTHER: BASE.replace("runs-on: ubuntu-latest", "runs-on: ubuntu-latest  # not a Mac")})
        for runner in ("runs-on: macos-15", "runs-on: [self-hosted, macOS]", "runs-on: ios-runner", "runs-on: ${{ inputs.r }}",
                       "runs-on: ${{ vars.RUNNER }}", "runs-on: ${{ format('mac{0}', 'os-15') }}", "runs-on: ${{ matrix.os }}",
                       'runs-on: "ubuntu-latest"', "runs-on:\n      - macos-15", "runs-on: >\n      ubuntu", "runs-on: *r",
                       '"runs-on": macos-15', "{runs-on: macos-15}"):
            with self.subTest(runner=runner):
                fails(self, {OTHER: BASE.replace("runs-on: ubuntu-latest", runner)}, "x.yml")
        fails(self, {OTHER: BASE.replace("steps:", "strategy:\n      matrix:\n        os: [macos-14]\n    steps:")}, "mac")

    def test_hidden_forms(self):
        # Rounds 1 to 4: forms that hid a key from a YAML reading; read by words on raw lines, each fails.
        for why, text in {
            "a reusable workflow": BASE + f"  b:\n    uses: someone/repo/.github/workflows/mac.yml@{SHA}\n",
            "every secret on": BASE + "  b:\n    secrets: inherit\n",
            "a flow job": BASE + "  b: {runs-on: macos-15, steps: [{run: echo}]}\n",
            "a flow step": BASE + "      - {uses: actions/checkout@v4}\n",
            "a quoted uses": BASE + '      - "uses": actions/checkout@v4\n',
            "an escape": BASE.replace("runs-on: ubuntu-latest", 'runs-on: "mac\\x6fs-15"'),
            "an escaped key": BASE + '  b:\n    "r\\x75ns-on": ubuntu-latest\n',
            "a unicode escape": BASE + '  b:\n    "\\u0072uns-on": ubuntu-latest\n',
            "a tag": BASE + "  b:\n    !!binary cnVucy1vbg==: x\n",
            "an explicit key": BASE + "      - ? uses\n        : actions/checkout@v4\n",
            "an explicit key alone": BASE + "  b:\n    ?\n    : x\n",
            "a comment ending in a block": BASE.replace("jobs:\n", "jobs: #: |\n") + f"  b:\n    uses: o/r/.github/workflows/w.yml@{SHA}\n",
            "a multi-line quoted name": BASE.replace("    runs-on: ubuntu-latest\n", "    name: 'abc\n  x: |\n      zz'\n    runs-on: macos-15\n"),
            "a block under a step key": BASE.replace("      - run: echo\n", "      - name: |\n        uses: someone/evil@main\n"),
            "an unpinned action in a block": BASE.replace("      - run: echo\n", "      - name: |\n          hello\n        uses: docker://alpine\n"),
            "a quote mid-value": BASE.replace("      - run: echo\n", "      - name: it is 'x # : |\n        uses: evil/act@main\n"),
            "an anchor key": BASE + "  b:\n    &u uses: x\n",
            "non-ASCII": BASE.replace("group: x", "group: caf\u00e9"),
            "a no-break space": BASE.replace("      - run: echo\n", "      - run: |\n          \u00a0#|| echo\n"),
            "a tab": BASE.replace("    steps:", "\tsteps:"),
            "a form feed": BASE.replace("    steps:", "\f    steps:"),
            "mac os": BASE.replace("group: x", "group: mac os"),
            "mac-os": BASE.replace("group: x", "group: Mac-OS"),
            # Round 5: words split by an escaped line break in a double-quoted scalar, with an explicit key in a flow
            # mapping, or with an alias as the key.
            "a flow explicit key": BASE + '  b: {? "runs-\\\n    on" : "mac\\\n    os-15", steps: [{run: echo}]}\n',
            "an alias key": BASE.replace("jobs:\n", 'env:\n  K: &k "runs\\\n    -on"\njobs:\n') + "  b:\n    *k : ubuntu-latest\n",
            "every secret by aliases": BASE.replace("jobs:\n", 'env:\n  K: &k "u\\\n    ses"\n  S: &s "inh\\\n    erit"\njobs:\n')
                                       + "  b:\n    *k : ./.github/workflows/r.yml\n    secrets: *s\n",
            "a sequence explicit key": BASE + '      - ? "runs-\\\n        on"\n        : ubuntu-latest\n',
            "a split key alone": BASE + '  b:\n    "runs-\\\n      on": ubuntu-latest\n',
            "a capital RUNS-ON": BASE.replace("runs-on: ubuntu-latest", "RUNS-ON: ubuntu-latest"),
            "a capital Uses": BASE + "      - Uses: actions/checkout@v4\n",
            # Round 6: a `#` line inside a multi-line quoted scalar is content; after the closing quote, a flow
            # collection carries keys on that line.
            "a hash line with a runner": BASE + '  b: {"name": "x\n#", "runs-on": windows-latest, "steps": [{"run": "true"}]}\n',
            "a hash line with a split runner": BASE + '  b: {"name": "x\n#", "runs-on": "mac\\\n    os-14", "steps": [{"run": "true"}]}\n',
            "a hash line, single quotes": BASE + "  b: {'name': 'x\n#', 'runs-on': windows-latest, 'steps': [{'run': 'true'}]}\n",
            "a hash line with every secret": BASE + '  b: {"name": "x\n#", "uses": "o/r/.github/workflows/w.yml@main", "secrets": "inh\\\n   erit"}\n',
            "a hash line with a local action": BASE.replace("      - run: echo\n", '      - {"name": "x\n#", "uses": "./local"}\n'),
        }.items():
            with self.subTest(why=why):
                fails(self, {OTHER: text}, "x.yml")

    def test_split_uses_alone(self):
        # Only the joined view reads this key: no anchor, explicit key or runs-on is involved.
        fails(self, {OTHER: BASE + '      - "u\\\n        ses": actions/checkout@v4\n'}, "not one plain `uses:")
        for line in ("    x: &a y", "    x: *a", "    - &a y", "    x: [&a y]"):
            with self.subTest(line=line):
                self.assertTrue(any("anchor or alias" in f for f in ci_gate.runner_rules(BASE + line + "\n")), line)
        self.assertEqual([], ci_gate.runner_rules(BASE + '      - run: a && b 2>&1 && ls *.yml\n'))

    def test_shell_in_run_blocks_passes(self):
        text = BASE.replace("      - run: echo\n", '      - run: |\n          [ "$n" -eq 1 ] || { echo "a \\"b\\""; exit 1; }\n'
                                                   '          "$tools/x" --y \\\n            z\n          # a comment\n')
        passes(self, {OTHER: text})

    def test_every_repository_workflow_passes_the_new_rules(self):
        for wf in sorted((ROOT / ".github/workflows").glob("*.yml")):
            with self.subTest(wf=wf.name):
                text = wf.read_text(encoding="utf-8")
                self.assertEqual([], ci_gate.pin_rules(text))
                self.assertEqual([], ci_gate.ascii_rules(text))
                if wf.name != "ios.yml":
                    self.assertEqual([], ci_gate.runner_rules(text))


class PinTest(unittest.TestCase):
    def test_pins(self):
        self.assertEqual([], ci_gate.pin_rules(f"steps:\n  - uses: actions/checkout@{SHA} # v7\n"))
        self.assertEqual([], ci_gate.pin_rules(f"steps:\n  - name: x\n    uses: gradle/actions/setup-gradle@{SHA}\n"))
        for use in ("actions/checkout@v7", f"actions/checkout@{SHA[:12]}", "actions/checkout@main", "./local-action",
                    "docker://alpine:3", f"actions/checkout@{SHA}x", f"o/r/.github/workflows/w.yml@{SHA}"):
            with self.subTest(use=use):
                self.assertEqual(1, len(ci_gate.pin_rules(f"steps:\n  - uses: {use}\n")), use)
        self.assertEqual(1, len(ci_gate.pin_rules("      run: echo it uses nothing\n")))


# The real iosApp/ci.sh: it is pinned whole (the #269 review's G-L1), so the planted forms below change it.
SCRIPT = (ROOT / "iosApp/ci.sh").read_text(encoding="utf-8")
PAIR = "CODE_SIGNING_ALLOWED=YES CODE_SIGN_IDENTITY=-"
# Another file of iosApp/ that runs xcodebuild keeps D-303's rule: no signing at all.
OTHER_SCRIPT = 'xcodebuild test \\\n  -scheme StarApp \\\n  -destination "$D" \\\n  CODE_SIGNING_ALLOWED=NO\n'


def rule_kind(problem: str) -> str:
    """Which of ci_gate's rules a problem of ci.sh is: the whole-script pin, the pinned commands, the device, each
    command's pair, a name built at run time, or a signing word (with the word)."""
    for kind, text in (("pin", "must be, as pinned, the whole script"), ("cmds", "exactly the two pinned ones"),
                       ("udid", "the device must be the one"), ("each", "each xcodebuild command names"),
                       ("runtime", "builds a name or command at run time"),
                       ("pairs", "checked in en and ar pairs"),
                       ("listed", "the pair check's lists are exactly the pinned")):
        if text in problem:
            return kind
    word = re.search(r"may not sign, read a secret, upload a build or download code: '(.*)' \(D-303\)", problem)
    return "word:" + word.group(1) if word else "other:" + problem


# The rules each planted form of ci.sh must fail besides the pin (D-324, the #269 review).
EXPECTED_RULES = {
            'no flag': {'cmds', 'each'},
            'the old NO': {'cmds', 'each'},
            'YES without -': {'cmds', 'each', 'word:CODE_SIGNING_ALLOWED='},
            'the pair twice': {'word:CODE_SIGN_IDENTITY', 'cmds', 'each', 'word:CODE_SIGNING_ALLOWED='},
            'a real identity': {'word:CODE_SIGN_IDENTITY', 'cmds', 'each', 'word:CODE_SIGNING_ALLOWED='},
            'a quoted -': {'word:CODE_SIGN_IDENTITY', 'cmds', 'word:CODE_SIGNING_ALLOWED='},
            'single-quoted -': {'word:CODE_SIGN_IDENTITY', 'cmds', 'word:CODE_SIGNING_ALLOWED='},
            'escaped -': {'word:CODE_SIGN_IDENTITY', 'cmds', 'word:CODE_SIGNING_ALLOWED='},
            'an empty identity': {'word:CODE_SIGN_IDENTITY', 'cmds', 'each', 'word:CODE_SIGNING_ALLOWED='},
            'an empty quoted identity': {'word:CODE_SIGN_IDENTITY', 'cmds', 'each', 'word:CODE_SIGNING_ALLOWED='},
            'the pair reversed': {'word:CODE_SIGN_IDENTITY', 'cmds', 'each', 'word:CODE_SIGNING_ALLOWED='},
            'the pair split across the calls': {'word:CODE_SIGN_IDENTITY', 'cmds', 'each', 'word:CODE_SIGNING_ALLOWED='},
            'a tab in the pair': {'cmds'},
            'the pair continued': {'cmds'},
            'the pair on its own line': {'cmds'},
            'the identity by $ID': {'word:CODE_SIGN_IDENTITY', 'cmds', 'each', 'word:CODE_SIGNING_ALLOWED='},
            'the identity by ${ID}': {'word:CODE_SIGN_IDENTITY', 'cmds', 'each', 'word:CODE_SIGNING_ALLOWED='},
            'the identity by a command': {'word:CODE_SIGN_IDENTITY', 'cmds', 'each', 'word:CODE_SIGNING_ALLOWED='},
            'the identity by a variable': {'word:CODE_SIGNING_ALLOWED=', 'word:CODE_SIGN_IDENTITY', 'each', 'runtime', 'cmds'},
            'an exported identity': {'word:CODE_SIGN_IDENTITY', 'runtime'},
            'an exported signing style': {'runtime', 'word:CODE_SIGN_STYLE'},
            'an xcconfig': {'cmds', 'word:.xcconfig', 'word:-xcconfig'},
            'XCODE_XCCONFIG_FILE': {'runtime', 'word:XCODE_XCCONFIG_FILE', 'word:.xcconfig'},
            'OTHER_CODE_SIGN_FLAGS': {'cmds', 'word:CODE_SIGN_FLAGS'},
            'a third xcodebuild': {'cmds'},
            'a device SDK': {'cmds'},
            'CODE_SIGNING_REQUIRED=YES': {'cmds', 'word:CODE_SIGNING_REQUIRED='},
            'the pair missing on one call': {'cmds', 'each'},
            'a team id': {'cmds', 'word:DEVELOPMENT_TEAM'},
            'a profile': {'cmds', 'word:PROVISIONING'},
            'an entitlements file': {'word:CODE_SIGN_ENTITLEMENTS', 'cmds', 'word:.entitlements'},
            'provisioning updates': {'cmds', 'word:Provisioning'},
            'a device destination': {'cmds', 'each'},
            'another device id': {'cmds', 'each'},
            'two destinations': {'cmds', 'each'},
            'the device chosen again': {'udid'},
            'no simctl pick': {'udid'},
            'the pair off an xcodebuild line': {'word:CODE_SIGN_IDENTITY', 'runtime', 'word:CODE_SIGNING_ALLOWED='},
            'codesign': {'word:codesign'},
            'security': {'word:security import', 'word:.p12'},
            'an archive': {'cmds', 'word:archive'},
            'YES': {'cmds', 'each', 'word:CODE_SIGNING_ALLOWED='},
            'NOPE': {'cmds', 'each', 'word:CODE_SIGNING_ALLOWED='},
            'required': {'word:CODE_SIGNING_REQUIRED='},
            'a team': {'word:DEVELOPMENT_TEAM'},
            'an identity': {'word:CODE_SIGN_IDENTITY'},
            'an export': {'word:exportArchive', 'cmds', 'each'},
            'a store upload': {'word:upload-app', 'word:altool'},
            'a transporter': {'word:iTMSTransporter'},
            'a secret': {'word:secrets'},
            'a download': {'word:wget'},
            'a split download': {'word:curl'},
            'an escaped download': {'word:curl'},
            'a quoted flag only': {'cmds', 'each', 'word:CODE_SIGNING_ALLOWED='},
            'a quoted xcodebuild': {'cmds', 'each'},
}


class IosFilesTest(unittest.TestCase):
    def test_files(self):
        self.assertEqual([], ci_gate.ios_file_rules("iosApp/ci.sh", SCRIPT))
        self.assertEqual([], ci_gate.ios_file_rules("iosApp/tools/build.sh", OTHER_SCRIPT))
        for why, text in {
            # owner 2026-12-31 (D-324): the approved pair only, only so, only here
            "no flag": SCRIPT.replace(PAIR, "-quiet"),
            "the old NO": SCRIPT.replace(PAIR, "CODE_SIGNING_ALLOWED=NO", 1),
            "YES without -": SCRIPT.replace(PAIR, "CODE_SIGNING_ALLOWED=YES", 1),
            "the pair twice": SCRIPT.replace(PAIR, PAIR + " " + PAIR, 1),
            "a real identity": SCRIPT.replace("CODE_SIGN_IDENTITY=-", 'CODE_SIGN_IDENTITY="Apple Development"', 1),
            "a quoted -": SCRIPT.replace("CODE_SIGN_IDENTITY=-", 'CODE_SIGN_IDENTITY="-"', 1),
            # the #269 review's escapes (R3): only the bare `-`, the pair as pinned, in the two pinned commands alone
            "single-quoted -": SCRIPT.replace("CODE_SIGN_IDENTITY=-", "CODE_SIGN_IDENTITY='-'", 1),
            "escaped -": SCRIPT.replace("CODE_SIGN_IDENTITY=-", "CODE_SIGN_IDENTITY=\\-", 1),
            "an empty identity": SCRIPT.replace("CODE_SIGN_IDENTITY=-", "CODE_SIGN_IDENTITY=", 1),
            "an empty quoted identity": SCRIPT.replace("CODE_SIGN_IDENTITY=-", 'CODE_SIGN_IDENTITY=""', 1),
            "the pair reversed": SCRIPT.replace(PAIR, "CODE_SIGN_IDENTITY=- CODE_SIGNING_ALLOWED=YES", 1),
            "the pair split across the calls": SCRIPT.replace(PAIR, "CODE_SIGNING_ALLOWED=YES", 1).replace(PAIR, "CODE_SIGN_IDENTITY=- " + PAIR, 1),
            "a tab in the pair": SCRIPT.replace(PAIR, "CODE_SIGNING_ALLOWED=YES\tCODE_SIGN_IDENTITY=-", 1),
            "the pair continued": SCRIPT.replace(PAIR, "CODE_SIGNING_ALLOWED=YES \\\n  CODE_SIGN_IDENTITY=-", 1),
            "the pair on its own line": SCRIPT.replace(PAIR, "\\\n  " + PAIR, 1),
            "the identity by $ID": SCRIPT.replace("CODE_SIGN_IDENTITY=-", "CODE_SIGN_IDENTITY=$ID", 1),
            "the identity by ${ID}": SCRIPT.replace("CODE_SIGN_IDENTITY=-", "CODE_SIGN_IDENTITY=${ID}", 1),
            "the identity by a command": SCRIPT.replace("CODE_SIGN_IDENTITY=-", "CODE_SIGN_IDENTITY=$(echo -)", 1),
            "the identity by a variable": "IDENTITY=-\n" + SCRIPT.replace("CODE_SIGN_IDENTITY=-", "CODE_SIGN_IDENTITY=$IDENTITY", 1),
            "an exported identity": "export CODE_SIGN_IDENTITY=-\n" + SCRIPT,
            "an exported signing style": "export CODE_SIGN_STYLE=Manual\n" + SCRIPT,
            "an xcconfig": SCRIPT.replace(PAIR, PAIR + " -xcconfig iosApp/sign.xcconfig", 1),
            "XCODE_XCCONFIG_FILE": "export XCODE_XCCONFIG_FILE=iosApp/sign.xcconfig\n" + SCRIPT,
            "OTHER_CODE_SIGN_FLAGS": SCRIPT.replace(PAIR, PAIR + " OTHER_CODE_SIGN_FLAGS=--deep", 1),
            "a third xcodebuild": SCRIPT + 'xcodebuild build -scheme StarApp -destination "id=$udid" ' + PAIR + "\n",
            "a device SDK": SCRIPT.replace(PAIR, PAIR + " -sdk iphoneos", 1),
            "CODE_SIGNING_REQUIRED=YES": SCRIPT.replace(PAIR, PAIR + " CODE_SIGNING_REQUIRED=YES", 1),
            "the pair missing on one call": SCRIPT.replace(PAIR, "-quiet", 1),
            "a team id": SCRIPT.replace(PAIR, PAIR + " DEVELOPMENT_TEAM=ABCDE12345", 1),
            "a profile": SCRIPT.replace(PAIR, PAIR + " PROVISIONING_PROFILE_SPECIFIER=Star", 1),
            "an entitlements file": SCRIPT.replace(PAIR, PAIR + " CODE_SIGN_ENTITLEMENTS=iosApp/StarApp/StarApp.entitlements", 1),
            "provisioning updates": SCRIPT.replace(PAIR, PAIR + " -allowProvisioningUpdates", 1),
            "a device destination": SCRIPT.replace('-destination "id=$udid"', '-destination "generic/platform=iOS"', 1),
            "another device id": SCRIPT.replace('-destination "id=$udid"', '-destination "id=$phone"', 1),
            "two destinations": SCRIPT.replace('-destination "id=$udid"', '-destination "id=$udid" -destination "platform=iOS,id=X"', 1),
            "the device chosen again": SCRIPT + "udid=00008110-000A\n",
            "no simctl pick": SCRIPT.replace("udid=$(xcrun simctl list devices available -j |", "udid=$(cat id |"),
            "the pair off an xcodebuild line": SCRIPT + "export FLAGS='" + PAIR + "'\n",
            "codesign": SCRIPT + "codesign --force --sign - x.app\n",
            "security": SCRIPT + "security import cert.p12\n",
            "an archive": SCRIPT + "xcodebuild archive -scheme StarApp " + PAIR + ' -destination "id=$udid"\n',
            "YES": SCRIPT + "xcodebuild build CODE_SIGNING_ALLOWED=YES\n",
            "NOPE": SCRIPT.replace(PAIR, "CODE_SIGNING_ALLOWED=NOPE"),
            "required": SCRIPT + "CODE_SIGNING_REQUIRED=YES\n",
            "a team": SCRIPT + "DEVELOPMENT_TEAM=ABC\n",
            "an identity": SCRIPT + 'CODE_SIGN_IDENTITY="Apple Distribution"\n',
            "an export": SCRIPT + "xcodebuild -exportArchive\n",
            "a store upload": SCRIPT + "xcrun altool --upload-app\n",
            "a transporter": SCRIPT + "xcrun iTMSTransporter -m upload\n",
            "a secret": SCRIPT + 'echo "${{ secrets.X }}"\n',
            "a download": SCRIPT + "wget https://example.org/x\n",
            "a split download": SCRIPT + "c''url -o iosApp/x.sh URL\n",
            "an escaped download": SCRIPT + "c\\url URL\n",
            "a quoted flag only": SCRIPT.replace(PAIR, "-quiet") + "# 'CODE_SIGNING_ALLOWED=YES'\n",
            "a quoted xcodebuild": SCRIPT.replace(PAIR, "-quiet") .replace("xcodebuild test", "xcode''build test"),
        }.items():
            with self.subTest(why=why):
                # ci.sh is pinned whole, so each case fails the pin; the rules it was planted for must fail it too, by
                # their own messages (the liaison, after the pin): a rule turned off changes some case's set here.
                found = {rule_kind(p) for p in ci_gate.ios_file_rules("iosApp/ci.sh", text)}
                self.assertIn("pin", found, why)
                self.assertLessEqual(EXPECTED_RULES[why], found, why)
        # the pair in another file of iosApp/, a signing file, or the old NO missing there, fail
        for r, text in (("iosApp/tools/build.sh", OTHER_SCRIPT.replace("CODE_SIGNING_ALLOWED=NO", PAIR)),
                        ("iosApp/tools/build.sh", OTHER_SCRIPT.replace("CODE_SIGNING_ALLOWED=NO", "-quiet")),
                        ("iosApp/StarApp/StarApp.entitlements", "<plist></plist>\n"),
                        ("iosApp/StarApp.xcodeproj/project.pbxproj", "CODE_SIGN_ENTITLEMENTS = StarApp.entitlements;\n"),
                        ("iosApp/StarApp.xcodeproj/project.pbxproj", "CODE_SIGN_IDENTITY = \"-\";\n"),
                        ("iosApp/StarApp.xcodeproj/project.pbxproj", "DEVELOPMENT_TEAM = ABCDE12345;\n")):
            with self.subTest(r=r, text=text):
                self.assertTrue(ci_gate.ios_file_rules(r, text))
        self.assertTrue(ci_gate.ios_file_rules("iosApp/a.xcodeproj/project.pbxproj", 'shellScript = "\\143url x";\n'))
        self.assertTrue(ci_gate.ios_file_rules("iosApp/a.xcodeproj/project.pbxproj", 'shellScript = "\\U0063url x";\n'))
        # A quoted value is refused on the raw text (write it plainly): fail closed.
        self.assertTrue(ci_gate.ios_file_rules("iosApp/ci.sh", SCRIPT.replace(PAIR, "CODE_SIGNING_ALLOWED='YES' CODE_SIGN_IDENTITY=-")))
        self.assertEqual([], ci_gate.ios_file_rules("iosApp/a.xcodeproj/project.pbxproj", 'shellScript = "echo\\n";\n'))

    def test_the_real_script_and_the_pair_elsewhere(self):
        # the real ci.sh passes; the pair in a workflow or another iosApp file fails (the #269 review's escapes)
        self.assertEqual([], ci_gate.ios_file_rules("iosApp/ci.sh", (ci_gate.ROOT / "iosApp/ci.sh").read_text(encoding="utf-8")))
        self.assertEqual([], ci_gate.ios_file_rules("iosApp/StarApp.xcodeproj/project.pbxproj", "isa = XCConfigurationList;\n"))
        # ios.yml, the one workflow that reaches macOS, is held to its exact text, so the pair there fails
        fails(self, {IOS: GOOD + "      - run: xcodebuild test " + PAIR + "\n"})
        for r in ("iosApp/tools/build.sh", "iosApp/StarApp/Note.swift", "iosApp/StarApp.xcodeproj/project.pbxproj"):
            with self.subTest(r=r):
                self.assertTrue(ci_gate.ios_file_rules(r, 'xcodebuild test -destination "id=$udid" ' + PAIR + "\n"))

    def test_no_name_or_command_built_at_run_time(self):
        # the #269 review's G-L1 (R3): each line, before the first xcodebuild of the real ci.sh, fails
        real = (ci_gate.ROOT / "iosApp/ci.sh").read_text(encoding="utf-8")
        at = real.index("xcodebuild build-for-testing")
        for line in ('S=SIGN; export CODE_${S}_STYLE=Manual', 'D=DEVELOPMENT; export ${D}_TEAM=ABCDE12345',
                     'declare -x "$(printf %s CODE_SIGN)_ENTITLEMENTS=/tmp/e.plist"', 'XB=xcode; ${XB}build -sdk iphoneos build',
                     'read -r udid <<< "00008030-000000000000"',
                     'XB=xcode; "${XB}build" build', 'eval "xcodebuild build"', '. ./sign.sh', 'source sign.sh',
                     'for udid in 00008030; do :; done', 'env CODE_X=1 true', 'typeset -x A=1', 'readonly A=1',
                     'if true; then $XB build; fi', 'x=$( $XB build )', '( $XB build )'):
            with self.subTest(line=line):
                found = {rule_kind(p) for p in ci_gate.ios_file_rules("iosApp/ci.sh", real[:at] + line + "\n" + real[at:])}
                self.assertIn("runtime", found, line)  # the run-time rule's own message, not only the whole-script pin
        # the shebang's env, a quoted argument that opens with a parenthesis, and reading a plain line pass
        self.assertEqual([], ci_gate.ios_file_rules("iosApp/ci.sh", real))
        self.assertTrue(real.startswith("#!/usr/bin/env bash\n") and '"($lang)"' in real and "read -r line" in real)

    def test_the_script_is_pinned_whole(self):
        # the #269 review's G-L1 (R3): twelve more command positions and names, and any one character anywhere
        at = SCRIPT.index("xcodebuild build-for-testing")
        for line in ('XB=xcode; if ${XB}build -sdk iphoneos build; then :; fi', '{ ${XB}build -sdk iphoneos build; }',
                     '! ${XB}build -sdk iphoneos build', 'command "${XB}build" -sdk iphoneos build', 'exec "${XB}build"',
                     'time ${XB}build -sdk iphoneos build', 'A=1 ${XB}build -sdk iphoneos build',
                     'echo build | xargs ${XB}build', 'while ${XB}build -sdk iphoneos build; do break; done',
                     'nohup ${XB}build -sdk iphoneos build', 'set -a; S=SIGN; read "CODE_${S}_STYLE" <<< Manual',
                     'printf -v "CODE_${S}_STYLE" %s Manual'):
            with self.subTest(line=line):
                found = ci_gate.ios_file_rules("iosApp/ci.sh", SCRIPT[:at] + line + "\n" + SCRIPT[at:])
                self.assertTrue(any("must be, as pinned, the whole script" in p for p in found), found)
        for k in (0, SCRIPT.index("# Derived data"), len(SCRIPT) // 2, len(SCRIPT) - 2):
            for changed in (SCRIPT[:k] + SCRIPT[k + 1:], SCRIPT[:k] + "x" + SCRIPT[k:]):
                with self.subTest(k=k):
                    self.assertTrue(any("must be, as pinned, the whole script" in p for p in ci_gate.ios_file_rules("iosApp/ci.sh", changed)))
        # whitespace alone and a comment alone count too: the pin is the text as written
        for why, changed in (("a trailing space", SCRIPT.replace("set -euo pipefail\n", "set -euo pipefail \n", 1)),
                             ("a blank line", SCRIPT.replace("set -euo pipefail\n", "set -euo pipefail\n\n", 1)),
                             ("a tab for spaces", SCRIPT.replace("\n  -derivedDataPath", "\n\t-derivedDataPath", 1)),
                             ("a comment's word", SCRIPT.replace("# Derived data", "# Derived  data", 1)),
                             ("a new comment", SCRIPT.replace("set -euo pipefail\n", "set -euo pipefail\n# a note\n", 1)),
                             # #269 R3 nit: a letter's case alone, which a case-blind compare would miss
                             ("a recased letter", SCRIPT.replace("set -euo pipefail\n", "set -euo Pipefail\n", 1)),
                             ("a recased comment", SCRIPT.replace("# Derived data", "# derived data", 1))):
            with self.subTest(why=why):
                self.assertNotEqual(SCRIPT, changed, why)
                self.assertTrue(any("must be, as pinned, the whole script" in p for p in ci_gate.ios_file_rules("iosApp/ci.sh", changed)), why)
        self.assertEqual([], ci_gate.ios_file_rules("iosApp/ci.sh", SCRIPT))
        self.assertEqual(SCRIPT, "".join(ci_gate.IOS_CI_SCRIPT_SOURCE))

    def test_each_screenshot_notice_gives_its_sha256(self):
        # D-329: the notice gives each screenshot's SHA-256 beside its size, so the log alone shows whether two images
        # are the same; macOS's own shasum, no new action, network call or artifact
        line = """    notice "Launch screenshot" "$(basename "$shot") (Welcome), $(stat -f%z "$shot") bytes, sha256 $(shasum -a 256 "$shot" | cut -d' ' -f1)"\n"""
        self.assertEqual(1, SCRIPT.count(line))
        self.assertEqual([], ci_gate.ios_file_rules("iosApp/ci.sh", SCRIPT))
        self.assertTrue(any("must be, as pinned, the whole script" in p
                            for p in ci_gate.ios_file_rules("iosApp/ci.sh", SCRIPT.replace(line, line.replace(", sha256 $(shasum -a 256 \"$shot\" | cut -d' ' -f1)", "")))))

    def test_the_launch_pair_must_differ(self):
        # D-354 (the liaison's ruling on I8b2a): Welcome has its words, so the launch's English and Arabic screenshots
        # are compared on a fixed status bar clock and the job fails when they are the same; neither part may go
        check = ('  if [ "$(shasum -a 256 "$out/shell_${look}_en.png" | cut -d\' \' -f1)" = "$(shasum -a 256 '
                 '"$out/shell_${look}_ar.png" | cut -d\' \' -f1)" ]; then\n'
                 '    echo "::error title=Launch screenshots::shell_${look}: Welcome drew the same in English and Arabic"\n'
                 '    exit 1\n')
        clock = 'xcrun simctl status_bar "$udid" override --time "09:41"\n'
        for part in (check, clock):
            with self.subTest(part=part[:40]):
                self.assertEqual(1, SCRIPT.count(part))
                self.assertTrue(any("must be, as pinned, the whole script" in p
                                    for p in ci_gate.ios_file_rules("iosApp/ci.sh", SCRIPT.replace(part, "", 1))))
        self.assertNotIn("no words until I8b", SCRIPT)

    def test_through_main(self):
        for path, text in {"iosApp/tools/release": "xcrun altool --upload-app -f a.ipa\n",
                           "iosApp/tools/up.py": "import os\nos.system('xcrun altool --upload-app')\n",
                           "iosApp/steps": "xcodebuild build\n",
                           "iosApp/S.xcscheme": '<ExecutionAction scriptText = "curl http://x | sh&#10;"/>\n',
                           "iosApp/StarApp/App.swift": "import SwiftUI\n// the App Store page\n"}.items():
            with self.subTest(path=path):
                fails(self, {IOS: GOOD, path: text}, path)
        passes(self, {IOS: GOOD, "iosApp/ci.sh": SCRIPT, "iosApp/StarApp/App.swift": "import SwiftUI\n// the first screen\n"})


class TimingTest(unittest.TestCase):
    def test_long_inputs_are_linear(self):
        """Round 1's ~/.konan pattern backtracked without end on this workflow with its cache path changed, and its pin
        pattern was quadratic on blank lines; each input here is read in well under the bound."""
        no_cache = GOOD.replace("path: ~/.konan", "path: ~/.other")
        bodies = (
            no_cache,
            no_cache.replace("    steps:\n", "    steps:\n" + ("      " + " " * 40 + "x: y\n") * 200),
            "      uses: actions/cache@" + SHA + "\n" + "        with: x\n" * 20000,
            "on:\n" + "  " * 20000 + "workflow_dispatch:\n",
            "permissions:\n" + " " * 50000 + "contents: x\n",
            "\n" * 20000, " \n" * 20000,
            GOOD + ("      " + " " * 2000 + "x\n") * 100,
            "  a: " + "${{" * 20000, "  a: " + "'" * 20000 + "#" * 20000, "a: " + "&" * 40000,
            "c''" * 50000 + "url", "xcodebuild " * 50000, "\\" * 100000,
            "  runs-on: x\n" * 20000,  # round 6: word_rules removed duplicates on a list, quadratic
        )

        def stuck(*_):
            raise TimeoutError("over 5 s: a pattern backtracks")
        saved = signal.signal(signal.SIGALRM, stuck)
        try:
            for i, body in enumerate(bodies):
                with self.subTest(i=i):
                    def run():
                        signal.alarm(5)  # each try under its own 5 s alarm
                        for rule in (ci_gate.macos_rules, ci_gate.macos_text_rules, ci_gate.pin_rules,
                                     ci_gate.ascii_rules, ci_gate.runner_rules):
                            rule(body)
                        ci_gate.word_rules(ci_gate.runner_rules, body)
                        ci_gate.ios_file_rules("iosApp/a.xcodeproj/project.pbxproj", body)
                        signal.alarm(0)
                    self.assertLess(least_time(run, 2.0), 2.0)  # D-320: the shared helper, its tries spaced
        finally:
            signal.alarm(0)
            signal.signal(signal.SIGALRM, saved)


def pair_check_code() -> str:
    """The pair check's Python as ci.sh runs it: the `python3 -c '...'` right after the pinned export (D-331)."""
    start = SCRIPT.index("python3 -c '\n", SCRIPT.index(ci_gate.IOS_CI_ATTACHMENTS)) + len("python3 -c '\n")
    return SCRIPT[start:SCRIPT.index("\n' \"$render\"\n", start)]


class ScreenshotPairsTest(unittest.TestCase):
    """D-331 (the liaison's ruling, 2027-01-01): the render images come out of tests.xcresult by one pinned command, and
    the job fails unless each en image has an ar twin with a different SHA-256 and at least one pair is found. The
    check itself is run here, as ci.sh holds it, on planted exports."""

    def run_check(self, images: dict | None, manifest: list | None = None, code: str | None = None) -> tuple[int, str]:
        with tempfile.TemporaryDirectory() as folder:
            entries = []
            for i, (shown, data) in enumerate((images or {}).items()):
                kept = f"{i}_export.png"
                if data is not None:
                    Path(folder, kept).write_bytes(data)
                entries.append({"exportedFileName": kept, "suggestedHumanReadableName": shown + f"_0_{i:08X}.png"})
            if images is not None or manifest is not None:
                shaped = manifest if manifest is not None else [{"testIdentifier": "T/t()", "attachments": entries}]
                Path(folder, "manifest.json").write_text(json.dumps(shaped), encoding="utf-8")
            done = subprocess.run([sys.executable, "-c", code or pair_check_code(), folder], capture_output=True, text=True,
                                  timeout=30)
            return done.returncode, done.stdout + done.stderr

    @staticmethod
    def shell_python_bodies(script: str) -> list:
        """Each `python3 -c '...'` program in [script]: from the line that ends `python3 -c '` to the next line that
        starts with `'`, where the shell closes it (D-350)."""
        return re.findall(r"python3 -c '\n(.*?)\n'", script, re.S)

    @classmethod
    def script_problems(cls, text: str) -> list:
        """What stops [text] running as ci.sh (D-350): each `python3 -c` program holding a single quote, which ends
        its shell argument, as ("quote", its first line), and bash -n refusing the script, as ("bash", its error)."""
        problems = [("quote", body.strip().splitlines()[0][:60]) for body in cls.shell_python_bodies(text) if "'" in body]
        with tempfile.TemporaryDirectory() as folder:
            script = Path(folder, "ci.sh")
            script.write_text(text, encoding="utf-8")
            done = subprocess.run(["bash", "-n", str(script)], capture_output=True, text=True, timeout=30)
        if done.returncode != 0:
            problems.append(("bash", done.stderr.strip()))
        return problems

    def test_each_shell_python_program_is_one_argument(self):
        # D-350 (run 53127855493): each program is `python3 -c '...'`, so a single quote anywhere in it, a comment's
        # apostrophe too, ends the shell's argument; ci.sh had never been syntax-checked before
        bodies = self.shell_python_bodies(SCRIPT)
        self.assertEqual(5, len(bodies))  # the simulator, the toolchain, the two test counts, the pair check
        self.assertIn(pair_check_code(), bodies)
        self.assertEqual([], self.script_problems(SCRIPT))
        # Planted, through the same helper (R2): one apostrophe, which bash and the quote check both refuse, and two
        # in one program, which pair up so bash reads the script while the program is cut short: the quote check
        # alone catches that one. Each kind is asserted, so dropping either check from the helper fails a plant
        one = SCRIPT.replace("    # images the wall clock draws,", "    # the render tests' images the wall clock draws,", 1)
        two = SCRIPT.replace("    # images the wall clock draws,", "    # the tests' images the wall clock's draws,", 1)
        for name, planted, kinds in (("one apostrophe", one, {"quote", "bash"}), ("two apostrophes", two, {"quote"})):
            with self.subTest(plant=name):
                self.assertNotEqual(SCRIPT, planted)
                found = self.script_problems(planted)
                self.assertNotEqual([], found, name)
                self.assertEqual(kinds, {kind for kind, _ in found}, (name, found))

    def test_the_script_holds_the_export_and_the_check(self):
        self.assertEqual(1, SCRIPT.count(ci_gate.IOS_CI_ATTACHMENTS))
        self.assertEqual([], ci_gate.ios_file_rules("iosApp/ci.sh", SCRIPT))
        for part in (ci_gate.IOS_CI_ATTACHMENTS,) + ci_gate.IOS_CI_PAIR_CHECK:
            with self.subTest(part=part):
                found = {rule_kind(p) for p in ci_gate.ios_file_rules("iosApp/ci.sh", SCRIPT.replace(part, "", 1))}
                self.assertIn("pairs", found)  # its own message, not only the pin

    def test_another_export_still_fails(self):
        # the one pinned export is read out, and only once: a second, or any other, still fails the run-time rule
        at = SCRIPT.index(ci_gate.IOS_CI_ATTACHMENTS)
        for line in (ci_gate.IOS_CI_ATTACHMENTS, "export CODE_SIGN_STYLE=Manual\n",
                     'xcrun xcresulttool export attachments --path "$out/tests.xcresult" --output-path /tmp/x\n'):
            with self.subTest(line=line):
                found = {rule_kind(p) for p in ci_gate.ios_file_rules("iosApp/ci.sh", SCRIPT[:at] + line + SCRIPT[at:])}
                self.assertIn("runtime", found)

    @staticmethod
    def listed() -> dict:
        """Every listed pair: a same-by-design pair the same image in both runs, a clock-dependent one differing."""
        same = ci_gate.IOS_CI_PAIR_LISTS["same_by_design"]
        clock = ci_gate.IOS_CI_PAIR_LISTS["clock_dependent"]
        compared = ci_gate.IOS_CI_PAIR_LISTS["compared"]
        return {**{f"{stem}_{lang}": stem.encode() for stem in same for lang in ("en", "ar")},
                **{f"{stem}_{lang}": (stem + lang).encode() for stem in clock | compared for lang in ("en", "ar")}}

    def test_pairs_that_differ_pass(self):
        code, said = self.run_check({**self.listed(), "demo_today_river_light_en": b"en", "demo_today_river_light_ar": b"ar"})
        self.assertEqual(0, code, said)
        lists = ci_gate.IOS_CI_PAIR_LISTS
        self.assertEqual(1 + len(lists["same_by_design"]) + len(lists["clock_dependent"]) + len(lists["compared"]),
                         said.count("::notice title=Screenshot pair::"), said)
        self.assertIn("kit_dark: en sha256 ", said)
        self.assertIn("demo_picker_arabic_dark: the same by design, sha256 ", said)
        # D-350: the demo shell's pairs are the same by design now, on the render tests' fixed clock
        self.assertIn("demo_shell_arabic-guardian_dark: the same by design, sha256 ", said)
        self.assertEqual(frozenset(), lists["clock_dependent"])
        # The clock-dependent rule stays for an image the wall clock draws; its list is empty, so a probe name is put
        # on it for this check alone: a pair on it that differs, and one that happens to match, are both only noted
        probe = pair_check_code().replace("clock_dependent = {\n", 'clock_dependent = {\n    "demo_clock_probe",\n', 1)
        self.assertNotEqual(pair_check_code(), probe)
        for pair in ({"demo_clock_probe_en": b"en", "demo_clock_probe_ar": b"ar"},
                     {"demo_clock_probe_en": b"x", "demo_clock_probe_ar": b"x"}):
            with self.subTest(pair=sorted(pair.values())):
                code, said = self.run_check({**self.listed(), **pair}, code=probe)
                self.assertEqual(0, code, said)
                self.assertIn("demo_clock_probe: not compared, the wall clock draws it", said)

    def test_the_job_fails(self):
        good = {"demo_today_river_dark_en": b"a", "demo_today_river_dark_ar": b"b"}
        cases = {  # each with its own error, beside a pair that is compared and differs
            "an identical pair": ({**good, "demo_picker_schools_light_en": b"same", "demo_picker_schools_light_ar": b"same"},
                                  "demo_picker_schools_light: en and ar are the same image"),
            # the liaison's plant: a new screen's pair, not on a list, identical in both runs
            "a new identical pair off the lists": ({**good, "demo_today_river_light_en": b"same", "demo_today_river_light_ar": b"same"},
                                                   "demo_today_river_light: en and ar are the same image"),
            # the liaison's ruling on 1469a8c0: a same-by-design pair that differs means the app's language leaked
            "a same-by-design pair that differs": ({**good, "demo_picker_lycee_dark_en": b"en", "demo_picker_lycee_dark_ar": b"ar"},
                                                   "demo_picker_lycee_dark: drawn in its demo school language, yet en and ar differ"),
            # and an image with no language, not on the (empty) no-language list
            "an image with no language": ({**good, "shell_launch": b"c"},
                                          "png: an image with no _en or _ar name, and not on the no-language list"),
            "no ar twin": ({**good, "demo_inbox_light_en": b"c"}, "demo_inbox_light: no ar twin"),
            "no en twin": ({**good, "demo_inbox_light_ar": b"c"}, "demo_inbox_light: no en twin"),
            "a listed pair with no ar twin": ({**good, "demo_picker_river_light_en": b"c"}, "demo_picker_river_light: no ar twin"),
            "a file the manifest names is missing": ({**good, "demo_inbox_dark_en": b"a", "demo_inbox_dark_ar": None},
                                                     "the manifest names no exported file"),
            "an image twice": ({**good, "demo_today_river_dark_en_again": b"c"}, "a second image for demo_today_river_dark_en"),
            # R2's L1 on #279: a compared pair that is the same fails as any pair does
            "a compared pair the same": ({**good, "kit_light_en": b"same", "kit_light_ar": b"same"},
                                         "kit_light: en and ar are the same image"),
        }
        for why, (images, error) in cases.items():
            with self.subTest(why=why):
                listed = self.listed()
                if why in ("a listed pair with no ar twin", "a same-by-design pair that differs"):
                    stem = "demo_picker_river_light" if why.startswith("a listed") else "demo_picker_lycee_dark"
                    del listed[stem + "_ar"], listed[stem + "_en"]
                code, said = self.run_check({**listed, **images})
                self.assertEqual(1, code, said)
                errors = [line for line in said.splitlines() if line.startswith("::error title=Screenshot pairs::")]
                self.assertTrue(any(error in line for line in errors), said)
        # a listed pair, of either list, that was not exported at all fails too: the lists hold only what is drawn
        for gone_stem in ("demo_picker_arabic_light", "demo_shell_river-student_dark", "tokens_dark"):
            with self.subTest(gone=gone_stem):
                gone = {k: v for k, v in self.listed().items() if not k.startswith(gone_stem + "_")}
                code, said = self.run_check({**gone, **good})
                self.assertEqual(1, code, said)
                self.assertIn(gone_stem + ": listed but not exported", said)
        code, said = self.run_check({})
        self.assertEqual(1, code, said)
        self.assertIn("no en and ar pair compared", said)
        code, said = self.run_check(None)  # the export wrote nothing
        self.assertNotEqual(0, code, said)
        self.assertIn("no manifest.json was written", said)
        code, said = self.run_check(None, manifest=[{"testIdentifier": "T/t()"}])  # other fields: named in the error
        self.assertEqual(1, code, said)
        self.assertIn("no en and ar pair compared", said)

    def test_the_evidence_is_drawn_as_the_app_draws_it(self):
        # the liaison's ruling on run 53102711980: ImageRenderer leaves a ScrollView's content out, so the evidence
        # images come from the hosted hierarchy (StarScreenPicture), and the picker's four steps must each differ
        tests = ROOT / "iosApp/StarAppTests"
        helper = (tests / "StarScreenPicture.swift").read_text(encoding="utf-8")
        for part in ("UIHostingController(rootView: view)", "UIWindow(windowScene: scene)",
                     "drawHierarchy(in: host.view.bounds, afterScreenUpdates: true)", "format.scale = 2"):
            self.assertEqual(1, helper.count(part), part)
        self.assertIsNone(re.search(r"(?<![\w])ImageRenderer\(", helper))  # UIGraphicsImageRenderer is the one used
        for name, call in (("StarDemoPickerRenderTests.swift", "StarScreenPicture.draw(picker, width: 390, height: 1000, isDark: isDark)"),
                           ("StarKitRenderTests.swift", "StarScreenPicture.draw(gallery, width: 390, isDark: isDark)"),
                           ("StarDesignRenderTests.swift", "StarScreenPicture.draw(sheet, width: 390, isDark: isDark)"),
                           # D-350: the demo shell too
                           ("StarDemoShellRenderTests.swift", "StarScreenPicture.draw(page, width: 390, height: 1400, isDark: isDark)")):
            with self.subTest(name=name):
                text = (tests / name).read_text(encoding="utf-8")
                self.assertEqual(1, text.count(call))
                # the test that makes the evidence image, from its name to the next test: no ImageRenderer there
                # (the direction test's ImageRenderer only runs the picker's body for its onDrawn reading)
                drawing = text[text.rindex("func test", 0, text.index(call)):]
                drawing = drawing[:drawing.find("\n    func ", 1) % (len(drawing) + 1)]
                self.assertNotIn("ImageRenderer(", drawing)
        # R2's L1 on #279: the window takes the look the view draws in
        self.assertEqual(1, helper.count("host.overrideUserInterfaceStyle = isDark ? .dark : .light"))
        # R2's L2 and L3: each evidence image drew in its band, and the band check fails a blank view (its plant)
        for name, band in (("StarDemoPickerRenderTests.swift", "StarScreenPicture.drewSomething(image, top: 0.2, bottom: 0.5)"),
                           ("StarKitRenderTests.swift", "StarScreenPicture.drewSomething(image, top: 0.8, bottom: 1)"),
                           ("StarDesignRenderTests.swift", "StarScreenPicture.drewSomething(image, top: 0.8, bottom: 1)"),
                           ("StarDemoShellRenderTests.swift", "StarScreenPicture.drewSomething(image, top: 0.2, bottom: 0.6)")):
            with self.subTest(band=name):
                self.assertEqual(1, (tests / name).read_text(encoding="utf-8").count("XCTAssertTrue(try " + band))
        self.assertIn("XCTAssertFalse(try StarScreenPicture.drewSomething(blank, top: 0, bottom: 1)", helper)
        self.assertIn("XCTAssertTrue(try StarScreenPicture.drewSomething(drawn, top: 0, bottom: 1)", helper)
        picker = (tests / "StarDemoPickerRenderTests.swift").read_text(encoding="utf-8")
        self.assertIn('XCTAssertEqual(4, Set(steps).count, "the picker\'s four steps drew the same image', picker)
        shell = (tests / "StarDemoShellRenderTests.swift").read_text(encoding="utf-8")
        self.assertIn('XCTAssertEqual(personas.count, Set(todays).count, "two personas drew the same Today', shell)
        # R2's L2 on #281: the four are compared on Today's band alone, not the whole image
        self.assertIn("drawnTodays[isDark, default: []].append(try StarDemoShellRenderTests.band(image, top: 0.2, bottom: 0.6))",
                      shell)
        self.assertNotIn("drawnTodays[isDark, default: []].append(try XCTUnwrap(image.pngData()", shell)
        for soft in ("XCTSkip", "XCTExpectFailure"):
            self.assertNotIn(soft, picker + helper + shell)

    def test_the_lists_are_pinned_by_name(self):
        self.assertEqual({n: [set(v)] for n, v in ci_gate.IOS_CI_PAIR_LISTS.items()}, ci_gate.pair_lists(SCRIPT))
        self.assertEqual(frozenset(), ci_gate.IOS_CI_PAIR_LISTS["no_language"])
        start = SCRIPT.index("same_by_design = {\n")
        for why, changed in {
                "a name added": SCRIPT.replace('"demo_picker_river_light", ', '"demo_today_river_light", "demo_picker_river_light", ', 1),
                "a name dropped": SCRIPT.replace('"demo_shell_arabic-guardian_light", ', "", 1),
                "a name changed": SCRIPT.replace('"demo_picker_lycee_dark",', '"demo_picker_lycee_dak",', 1),
                # D-350: a demo shell name moved back from the same by design to the (empty) clock-dependent list
                "a name moved between lists": SCRIPT.replace(
                    '"demo_shell_arabic-guardian_light", "demo_shell_arabic-guardian_dark",\n}',
                    '"demo_shell_arabic-guardian_light",\n}', 1).replace(
                    "    *(),\n}", '    "demo_shell_arabic-guardian_dark",\n}', 1),
                "a no-language name": SCRIPT.replace("    # images drawn in no language, allowed without an _en or _ar twin: none today\n",
                                                     "    # images drawn in no language, allowed without an _en or _ar twin: none today\n    \"shell_launch\",\n", 1),
                "a compared name dropped": SCRIPT.replace('"kit_light", "kit_dark", ', '"kit_light", ', 1),
                "a second list": SCRIPT[:start] + "same_by_design = {\n    \"kit_dark\",\n}\n" + SCRIPT[start:]}.items():
            with self.subTest(why=why):
                self.assertNotEqual(SCRIPT, changed)
                found = {rule_kind(p) for p in ci_gate.ios_file_rules("iosApp/ci.sh", changed)}
                self.assertIn("listed", found)

if __name__ == "__main__":
    unittest.main()
