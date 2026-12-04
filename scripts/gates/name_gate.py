#!/usr/bin/env python3
"""Name gate (docs/PROMPT.md 2.1 and 19.3).

Fails if the platform's earlier internal name appears, in any letter case, in any tracked
file's content or path, the branch name, or the commit messages of the change being checked.
The word is kept only in base64 and decoded at run time, so this file stays clean.

Usage: name_gate.py [--commits BASE..HEAD] [--branch NAME]
"""
import argparse
import base64
import os
import subprocess

from common import ROOT, finish, read_text, rel, tracked_files

WORD = base64.b64decode("YWxlZmJhc2U=").decode("ascii").lower()


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--commits", help="git range whose messages are checked, e.g. origin/main..HEAD")
    ap.add_argument("--branch", default=os.environ.get("GITHUB_HEAD_REF") or "")
    args = ap.parse_args()
    problems: list[str] = []

    for path in tracked_files():
        if WORD in rel(path).lower():
            problems.append(f"path contains the earlier name: {rel(path)}")
        text = read_text(path)
        if text is None:
            data = path.read_bytes() if path.exists() else b""
            # Font name tables and some binary formats store text as UTF-16, so check both encodings.
            lowered = data.lower()
            if WORD.encode() in lowered or WORD.encode("utf-16-be") in lowered:
                problems.append(f"binary file contains the earlier name: {rel(path)}")
            continue
        for n, line in enumerate(text.splitlines(), 1):
            if WORD in line.lower():
                problems.append(f"{rel(path)}:{n}")

    branch = args.branch or subprocess.run(["git", "rev-parse", "--abbrev-ref", "HEAD"], cwd=ROOT,
                                           capture_output=True, text=True).stdout.strip()
    if WORD in branch.lower():
        problems.append("branch name contains the earlier name")

    if args.commits:
        log = subprocess.run(["git", "log", "--format=%H%n%B", args.commits], cwd=ROOT,
                             capture_output=True, text=True, check=True).stdout
        if WORD in log.lower():
            problems.append(f"a commit message in {args.commits} contains the earlier name")

    finish("Name gate", problems)


if __name__ == "__main__":
    main()
