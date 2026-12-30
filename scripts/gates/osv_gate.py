"""Known-vulnerability gate (MASVS-GAP-11, D-149): OSV-Scanner over what the release app ships.

The Gradle lockfiles (dependency locking) list every resolved dependency with the configurations that use it. This
gate takes the ones in the release runtime classpath (androidApp `releaseRuntimeClasspath`, shared
`releaseRuntimeClasspath` and `androidReleaseRuntimeClasspath`), writes them to one lockfile, and runs OSV-Scanner on it
in offline mode: the vulnerability database is downloaded from OSV's public bucket and the scan itself sends nothing
anywhere. Any known vulnerability in what ships fails the gate. Build and test tooling (the Android Gradle plugin, lint,
the test platform) is counted for information only, since none of it is in the app.

Usage:
  osv_gate.py                         run the scan (skipped with a note when OSV-Scanner is not installed)
  osv_gate.py --strict                the same, but a skip fails: no scanner, or a database that does not load
                                      (also with OSV_STRICT=1; required before any release or test build)
  osv_gate.py --write-shipped PATH    only write the shipped lockfile to PATH (CI's container step scans it)
OSV-Scanner: v2.7.1, from `go install github.com/google/osv-scanner/v2/cmd/osv-scanner@v2.7.1`, found on PATH, in
~/tools, or at $OSV_SCANNER. No paid service.
"""
import json
import os
import pathlib
import shutil
import subprocess
import sys
import tempfile

from common import NOT_UTF8, ROOT, finish, read_text, unreadable

SHIPPED = {
    "androidApp/gradle.lockfile": {"releaseRuntimeClasspath"},
    # D-316: the iOS device framework's too: what it is compiled and linked from, and what it exports. The simulator's
    # configurations are not shipped.
    "shared/gradle.lockfile": {"releaseRuntimeClasspath", "androidReleaseRuntimeClasspath", "iosArm64CompileKlibraries",
                               "iosArm64ReleaseFrameworkExport"},
}
ALL_LOCKFILES = ["gradle.lockfile", "androidApp/gradle.lockfile", "shared/gradle.lockfile", "baselineprofile/gradle.lockfile"]


def shipped_entries() -> list:
    return sorted(set().union(*shipped_by_lockfile().values()))


def shipped_by_lockfile() -> dict:
    """Each SHIPPED lockfile's shipped entries, on their own: one module's release configuration renamed (a product
    flavour) empties its own list, which the other's entries no longer hide (review A9)."""
    found = {}
    for name, confs in SHIPPED.items():
        out = found.setdefault(name, set())
        path = ROOT / name
        if not path.exists():
            raise SystemExit(f"OSV gate: {name} is missing; dependency locking writes it (docs/RUNBOOK.md)")
        if unreadable(path):
            raise SystemExit(f"OSV gate: {name}: {NOT_UTF8} (D-271, L6)")
        for line in (read_text(path) or "").removeprefix("\ufeff").splitlines():  # the index's copy (D-270)  # a BOM never hides the first entry (D-243)
            if "=" not in line or line.startswith("#"):
                continue
            dep, used = line.split("=", 1)
            # Blanks around an entry or a configuration name hide nothing (D-270, R14): `x=releaseRuntimeClasspath `.
            dep = dep.strip()
            if dep != "empty" and confs & {c.strip() for c in used.split(",")}:
                out.add(dep)
    return found


def missing_configurations() -> list:
    """The findings for each configuration SHIPPED names that its lockfile does not list, on an entry's line or on the
    `empty=` line (a locked configuration with nothing in it): a configuration renamed or no longer locked would
    otherwise be scanned as nothing (D-316, fail closed)."""
    out = []
    for name, confs in SHIPPED.items():
        path = ROOT / name
        if not path.exists() or unreadable(path):
            continue  # shipped_by_lockfile's finding
        listed = set()
        for line in (read_text(path) or "").removeprefix("\ufeff").splitlines():
            if "=" in line and not line.startswith("#"):
                listed |= {c.strip() for c in line.split("=", 1)[1].split(",")}
        out += [f"{name} does not lock the shipped configuration {c}, so its dependencies would not be scanned (D-316)"
                for c in sorted(confs - listed)]
    return out


def empty_lockfiles() -> list:
    """The findings for each SHIPPED lockfile with no shipped entry (fail closed)."""
    return [f"no shipped dependency found in {name}'s release classpaths ({', '.join(sorted(SHIPPED[name]))}), so its "
            f"dependencies would not be scanned; the configuration names in SHIPPED no longer match (D-243)"
            for name, deps in shipped_by_lockfile().items() if not deps]


def write_shipped(path: pathlib.Path) -> int:
    entries = shipped_entries()
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text("".join(f"{e}=releaseRuntimeClasspath\n" for e in entries) + "empty=\n", encoding="utf-8")
    return len(entries)


def scanner() -> str | None:
    for candidate in (os.environ.get("OSV_SCANNER"), shutil.which("osv-scanner"), str(pathlib.Path.home() / "tools/osv-scanner")):
        if candidate and pathlib.Path(candidate).is_file():
            return candidate
    return None


# D-270 (R11): a scan that hangs is a scan that did not run (skipped, or a failure with OSV_STRICT=1), never a hung run.
SCAN_TIMEOUT = 900  # seconds; OSV_TIMEOUT overrides it


def scan(tool: str, lockfiles: list) -> tuple[int, str]:
    """Number of vulnerabilities found, or -1 with the reason when the scan could not run."""
    args = [tool, "scan", "source", "--offline-vulnerabilities", "--download-offline-databases", "--format", "json"]
    for f in lockfiles:
        args += ["-L", str(f)]
    limit = int(os.environ.get("OSV_TIMEOUT") or SCAN_TIMEOUT)
    try:
        run = subprocess.run(args, capture_output=True, text=True, timeout=limit)
    except subprocess.TimeoutExpired:
        return -1, f"OSV-Scanner did not finish within {limit} s"
    last = (run.stderr.strip().splitlines() or ["no output"])[-1]
    # The report is read first: a vulnerability it lists fails, whatever the exit (review A9). OSV-Scanner exits 0
    # with nothing found and 1 with vulnerabilities found; any other exit is an error (D-243: an error's JSON can hold
    # no results, which read as none found), and exit 1 with none listed is a report that cannot be trusted (-2).
    # A report that cannot be read, or any part of it not of the expected shape, means the scan could not run at every
    # exit but 1 (D-243 re-verify H1: an exit-0 report cut off, empty or of another shape read as none found); at exit 1
    # it lists none, so it is a report that cannot be trusted (-2) and fails in every mode (D-247, F8).
    found, readable = report_count(run.stdout)
    if found:
        return found, ""
    if run.returncode == 1:
        return -2, "OSV-Scanner exited 1 (vulnerabilities found) but its report lists none"
    if run.returncode != 0 or not readable:
        reason = last if run.returncode != 0 else "its report could not be read"
        return -1, f"OSV-Scanner exited {run.returncode}: {reason}"
    return 0, ""


def report_count(text: str) -> tuple[int, bool]:
    """The vulnerabilities a report lists, and whether all of it had the expected shape: a dict whose "results" is a
    list of dicts, each with a list "packages" of dicts whose "vulnerabilities", if present, is a list. Vulnerabilities
    are counted in the parts of that shape, so one that can be read fails even beside a part that cannot."""
    try:
        report = json.loads(text)
    except (ValueError, RecursionError):  # JSONDecodeError is a ValueError, and so is a number too long to read (D-247)
        return 0, False
    results = report.get("results") if isinstance(report, dict) else None
    if not isinstance(results, list):
        return 0, False
    found, readable = 0, True
    for r in results:
        packages = r.get("packages") if isinstance(r, dict) else None
        if not isinstance(packages, list):
            readable = False
            continue
        for p in packages:
            vulns = p.get("vulnerabilities", []) if isinstance(p, dict) else None
            if not isinstance(vulns, list):
                readable = False
                continue
            found += len(vulns)
    return found, readable


def skipped(reason: str, strict: bool) -> None:
    """A scan that could not run: a note, or in strict mode a failure (CI is manual, so the local run is the check)."""
    if strict:
        finish("OSV gate (strict)", [f"the scan did not run: {reason}; a release or test build needs a full scan (D-149)"])
    print(f"OSV gate: SKIPPED ({reason})")


def main() -> None:
    strict = "--strict" in sys.argv or os.environ.get("OSV_STRICT") == "1"
    sys.argv = [a for a in sys.argv if a != "--strict"]
    missing = missing_configurations()  # read with or without a scanner, so a local run sees it (D-316)
    if missing:
        finish("OSV gate", missing)
    if len(sys.argv) == 3 and sys.argv[1] == "--write-shipped":
        if empty_lockfiles():
            finish("OSV gate", empty_lockfiles())
        n = write_shipped(pathlib.Path(sys.argv[2]))
        print(f"OSV gate: wrote {n} shipped dependencies to {sys.argv[2]}")
        return
    tool = scanner()
    if tool is None:
        skipped("OSV-Scanner v2.7.1 is not installed here; see docs/RUNBOOK.md", strict)
        return
    problems = []
    with tempfile.TemporaryDirectory() as d:
        shipped = pathlib.Path(d) / "gradle.lockfile"
        if empty_lockfiles():
            finish("OSV gate", empty_lockfiles())
        n = write_shipped(shipped)
        found, why = scan(tool, [shipped])
        if found == -2:
            finish("OSV gate", [f"the scan's report cannot be trusted: {why} (fail closed)"])
        if found < 0:
            skipped(f"the offline database could not be loaded, or the report read: {why}", strict)
            return
        if found:
            problems.append(f"{found} known vulnerabilities in the {n} dependencies the release app ships; "
                            f"run: osv-scanner scan source --offline-vulnerabilities -L <shipped lockfile> for the list")
    tooling, _ = scan(tool, [ROOT / f for f in ALL_LOCKFILES if (ROOT / f).exists()])
    if tooling > 0 and not problems:
        print(f"OSV gate: note: {tooling} known vulnerabilities in build and test tooling only (not in the app)")
    finish(f"OSV gate ({n} shipped dependencies)", problems)


if __name__ == "__main__":
    main()
