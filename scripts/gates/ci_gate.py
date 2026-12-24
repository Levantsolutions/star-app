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
