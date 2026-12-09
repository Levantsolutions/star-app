#!/usr/bin/env python3
"""CI cost gate (owner rules of 2026-12-03; docs/PROMPT.md 19.2).

GitHub Actions minutes are shared and paid. Every workflow under .github/workflows must:
- run pull_request jobs only for non-draft PRs (an `if:` on each job that checks `draft == false`),
- set `concurrency` with `cancel-in-progress: true`,
- cache what it installs: `gradle/actions/setup-gradle` for Gradle, `cache: npm` on `actions/setup-node`,
- keep uploaded artifacts for at most 3 days (`retention-days` 1 to 3, always set),
- have no `schedule:` trigger and no macOS or iOS runner (those need the owner's approval). The one approved
  schedule is timing.yml, at most once a week (owner instruction of 2026-12-05, D-061).
Plain text checks, standard library only.
"""
import re

from common import ROOT, finish, rel

WORKFLOWS = ROOT / ".github" / "workflows"


def draft_jobs(code: str) -> list[str]:
    """Jobs that can run on a draft PR. A job is safe when its own `if:` skips drafts or runs only on
    tags, or when every job it `needs` is safe (a skipped job skips its dependants)."""
    jobs_text = code.split("\njobs:", 1)[1] if "\njobs:" in code else ""
    jobs = dict(re.findall(r"^  ([A-Za-z0-9_-]+):\n((?:    .*\n|\s*\n)*)", jobs_text, re.M))
    def own_gate(body: str) -> bool:
        cond = " ".join(re.findall(r"^    if\s*:(.*)$", body, re.M))
        skips_draft = re.search(r"pull_request\.draft\s*==\s*false", cond) and "||" not in cond.split("draft")[0].split("pull_request")[-1]
        tag_only = re.search(r"startsWith\(\s*github\.ref\s*,\s*'refs/tags/", cond) and "||" not in cond
        return bool(skips_draft or tag_only)
    def needs(body: str) -> list[str]:
        m = re.search(r"^    needs\s*:\s*(.*)$", body, re.M)
        if not m:
            return []
        return [n.strip() for n in m.group(1).strip("[] ").split(",") if n.strip()]
    safe: set[str] = {n for n, b in jobs.items() if own_gate(b)}
    changed = True
    while changed:
        changed = False
        for n, b in jobs.items():
            deps = needs(b)
            if n not in safe and deps and all(d in safe for d in deps):
                safe.add(n)
                changed = True
    return [n for n in jobs if n not in safe]


def weekly_timing(name: str, code: str) -> bool:
    """The timing job may run once a week: one cron line with a fixed minute, hour and weekday."""
    crons = re.findall(r"cron:\s*\"([^\"]+)\"", code)
    if name != "timing.yml" or len(crons) != 1:
        return False
    minute, hour, day, month, weekday = (crons[0].split() + [""] * 5)[:5]
    return minute.isdigit() and hour.isdigit() and day == "*" and month == "*" and weekday.isdigit()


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


def main() -> None:
    problems = []
    for wf in sorted(list(WORKFLOWS.glob("*.yml")) + list(WORKFLOWS.glob("*.yaml"))):
        r = rel(wf)
        text = wf.read_text(encoding="utf-8")
        code = "\n".join(line.split("#", 1)[0] for line in text.splitlines())
        if re.search(r"^\s*schedule\s*:", code, re.M) and not weekly_timing(wf.name, code):
            problems.append(f"{r}: scheduled trigger")
        if re.search(r"runs-on:\s*\S*(macos|ios)", code, re.I):
            problems.append(f"{r}: macOS or iOS runner needs the owner's approval")
        if not re.search(r"^concurrency\s*:", code, re.M) or "cancel-in-progress: true" not in code:
            problems.append(f"{r}: needs top-level concurrency with cancel-in-progress: true")
        if re.search(r"^\s*pull_request\s*:", code, re.M):
            for name in draft_jobs(code):
                problems.append(f"{r}: job '{name}' runs on draft PRs")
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
