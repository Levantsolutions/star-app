#!/usr/bin/env python3
"""CI cost gate (owner rules of 2026-12-03; docs/PROMPT.md 19.2).

GitHub Actions minutes are shared and paid. Every workflow under .github/workflows must:
- run pull_request jobs only for non-draft PRs (an `if:` on each job that checks `draft == false`),
- set `concurrency` with `cancel-in-progress: true`,
- cache what it installs: `gradle/actions/setup-gradle` for Gradle, `cache: npm` on `actions/setup-node`,
- keep uploaded artifacts for at most 3 days (`retention-days` 1 to 3, always set),
- have no `schedule:` trigger and no macOS or iOS runner (those need the owner's approval).
Plain text checks, standard library only.
"""
import re

from common import ROOT, finish, rel

WORKFLOWS = ROOT / ".github" / "workflows"


def main() -> None:
    problems = []
    for wf in sorted(list(WORKFLOWS.glob("*.yml")) + list(WORKFLOWS.glob("*.yaml"))):
        r = rel(wf)
        text = wf.read_text(encoding="utf-8")
        code = "\n".join(line.split("#", 1)[0] for line in text.splitlines())
        if re.search(r"^\s*schedule\s*:", code, re.M):
            problems.append(f"{r}: scheduled trigger")
        if re.search(r"runs-on:\s*\S*(macos|ios)", code, re.I):
            problems.append(f"{r}: macOS or iOS runner needs the owner's approval")
        if not re.search(r"^concurrency\s*:", code, re.M) or "cancel-in-progress: true" not in code:
            problems.append(f"{r}: needs top-level concurrency with cancel-in-progress: true")
        if re.search(r"^\s*pull_request\s*:", code, re.M):
            jobs = code.split("\njobs:", 1)[1] if "\njobs:" in code else ""
            for name, body in re.findall(r"^  ([A-Za-z0-9_-]+):\n((?:    .*\n|\s*\n)*)", jobs, re.M):
                gated = "draft == false" in body or re.search(r"^    needs\s*:", body, re.M) or "refs/tags/" in body
                if not gated:
                    problems.append(f"{r}: job '{name}' runs on draft PRs")
        if "./gradlew" in code and "gradle/actions/setup-gradle" not in code:
            problems.append(f"{r}: uses Gradle without gradle/actions/setup-gradle caching")
        for m in re.finditer(r"uses:\s*actions/setup-node@\S+((?:\n\s{8,}.*)*)", code):
            if "cache: npm" not in m.group(1):
                problems.append(f"{r}: actions/setup-node without cache: npm")
        uploads = len(re.findall(r"uses:\s*actions/upload-artifact@", code))
        retentions = [int(x) for x in re.findall(r"retention-days:\s*(\d+)", code)]
        if len(retentions) < uploads:
            problems.append(f"{r}: an artifact upload has no retention-days")
        if any(d < 1 or d > 3 for d in retentions):
            problems.append(f"{r}: artifact retention over 3 days")
    finish("CI gate", problems)


if __name__ == "__main__":
    main()
