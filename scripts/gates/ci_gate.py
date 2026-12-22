#!/usr/bin/env python3
"""CI cost gate (owner rules of 2026-12-03; docs/PROMPT.md 19.2).

GitHub Actions minutes are shared and paid. Every workflow under .github/workflows must:
- start only when someone asks (owner, 2026-12-22, "Approve manual only"; D-124): no `pull_request`,
  `pull_request_target`, `schedule` or `workflow_run` trigger; `workflow_dispatch`, tag pushes and pushes to
  named branches only,
- set `concurrency` with `cancel-in-progress: true`,
- cache what it installs: `gradle/actions/setup-gradle` for Gradle, `cache: npm` on `actions/setup-node`,
- keep uploaded artifacts for at most 3 days (`retention-days` 1 to 3, always set),
- have no macOS or iOS runner (that needs the owner's approval).
Plain text checks, standard library only.
"""
import re

from common import ROOT, finish, rel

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


ALLOWED_BRANCHES = {"timing/**", "profile/**", "record/**"}
ALLOWED_TAGS = {"v*"}


def trigger_rules(code: str) -> list[str]:
    """Manual only (D-124): the `on:` block may hold only `workflow_dispatch` and pushes of `v*` tags or of the three
    named branch patterns. Anything else, in block or inline form, starts a run by itself."""
    m = re.search(r"^on\s*:(.*)$", code, re.M)
    if not m:
        return ["no `on:` block"]
    inline = m.group(1).strip()
    if inline:
        names = [n.strip() for n in inline.strip("[]").split(",") if n.strip()]
        bad = [n for n in names if n != "workflow_dispatch"]
        return [f"trigger '{n}' starts a run by itself; CI is manual only (D-124)" for n in bad]
    block = []
    for line in code[m.end():].splitlines()[1:]:
        if line.strip() and not line.startswith(" "):
            break
        block.append(line)
    out = []
    events = {}
    current = None
    for line in block:
        if not line.strip():
            continue
        indent = len(line) - len(line.lstrip())
        if indent == 2:
            key, _, rest = line.strip().partition(":")
            current = key.strip()
            events[current] = [rest.strip()]
        elif current is not None:
            events[current].append(line.strip())
    for name, lines in events.items():
        if name == "workflow_dispatch":
            continue
        if name != "push":
            out.append(f"trigger '{name}' starts a run by itself; CI is manual only (D-124)")
            continue
        text = " ".join(lines)
        branches = re.findall(r"branches\s*:\s*\[([^\]]*)\]", text)
        tags = re.findall(r"tags\s*:\s*\[([^\]]*)\]", text)
        if not branches and not tags:
            out.append("a push without tags or named branches starts a run on every push; CI is manual only (D-124)")
        if re.search(r"(branches-ignore|tags-ignore|paths)\s*:", text):
            out.append("push filters other than tags and branches are not allowed (D-124)")
        for group, allowed in ((branches, ALLOWED_BRANCHES), (tags, ALLOWED_TAGS)):
            for item in ",".join(group).split(","):
                value = item.strip().strip("\"'")
                if value and value not in allowed:
                    out.append(f"push of '{value}' is not one of the deliberate triggers (D-124)")
    return out


def main() -> None:
    problems = []
    for wf in sorted(list(WORKFLOWS.glob("*.yml")) + list(WORKFLOWS.glob("*.yaml"))):
        r = rel(wf)
        text = wf.read_text(encoding="utf-8")
        code = "\n".join(line.split("#", 1)[0] for line in text.splitlines())
        problems.extend(f"{r}: {p}" for p in trigger_rules(code))
        if re.search(r"runs-on:\s*\S*(macos|ios)", code, re.I):
            problems.append(f"{r}: macOS or iOS runner needs the owner's approval")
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
    finish("CI gate", problems)


if __name__ == "__main__":
    main()
