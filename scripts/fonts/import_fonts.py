#!/usr/bin/env python3
"""Imports the app's three fonts, unmodified, from the public google/fonts repository.

Reads scripts/fonts/google-fonts.lock (one google/fonts commit, then a SHA-256, a path in google/fonts
and a destination per file), downloads each file at that commit, refuses any file whose SHA-256 differs,
refuses a licence that is not SIL OFL 1.1 or that reserves a font name, and writes the files under
androidApp/src/main unchanged: TrueType fonts to assets/fonts (only the file name changes, to plain
lower-case names), licence texts to assets/licences, plus FONTS-SOURCE.txt. Python standard
library only; no third-party code runs. The app finds the fonts at run time (StarTheme.kt, StarFonts).

It runs in the "Import fonts" GitHub Actions workflow (.github/workflows/fonts.yml). Nothing runs on
the owner's computer.

Usage: python3 scripts/fonts/import_fonts.py [--from <local google/fonts checkout at that commit>]
"""
import argparse
import hashlib
import pathlib
import sys
import urllib.parse
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parents[2]
LOCK = ROOT / "scripts" / "fonts" / "google-fonts.lock"
DEST = ROOT / "androidApp" / "src" / "main"
RAW = "https://raw.githubusercontent.com/google/fonts/{commit}/{path}"
MAX_BYTES = 4 * 1024 * 1024


def read_lock() -> tuple[str, list[tuple[str, str, str]]]:
    commit, files = "", []
    for line in LOCK.read_text(encoding="utf-8").splitlines():
        parts = line.split()
        if not parts or parts[0].startswith("#"):
            continue
        if parts[0] == "commit" and len(parts) == 2:
            commit = parts[1]
        elif len(parts) == 3:
            files.append((parts[0], parts[1], parts[2]))
        else:
            raise SystemExit(f"google-fonts.lock: cannot read line: {line}")
    if len(commit) != 40 or not all(c in "0123456789abcdef" for c in commit):
        raise SystemExit("google-fonts.lock: the commit must be a full 40-character SHA")
    return commit, files


def fetch(commit: str, path: str, local: pathlib.Path | None) -> bytes:
    if local is not None:
        return (local / path).read_bytes()
    url = RAW.format(commit=commit, path=urllib.parse.quote(path))
    with urllib.request.urlopen(url, timeout=60) as response:  # noqa: S310 (fixed https host)
        data = response.read(MAX_BYTES + 1)
    if len(data) > MAX_BYTES:
        raise SystemExit(f"{path}: larger than expected")
    return data


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--from", dest="local", type=pathlib.Path, help="local google/fonts checkout at the pinned commit")
    args = ap.parse_args()
    commit, files = read_lock()
    lines = [f"Original files from https://github.com/google/fonts at commit {commit}, unmodified.",
             "Each was checked against its SHA-256 in scripts/fonts/google-fonts.lock.", ""]
    out: list[tuple[pathlib.Path, bytes]] = []
    for sha, path, dest in files:
        if not (dest.startswith("assets/fonts/") and dest.endswith(".ttf")) and not dest.startswith("assets/licences/OFL-"):
            raise SystemExit(f"{dest}: unexpected destination")
        data = fetch(commit, path, args.local)
        got = hashlib.sha256(data).hexdigest()
        if got != sha:
            raise SystemExit(f"{path}: SHA-256 {got} does not match the lock; stop and check")
        if dest.startswith("assets/licences/"):
            text = data.decode("utf-8")
            if "SIL Open Font License, Version 1.1" not in text or "with Reserved Font Name" in text:
                raise SystemExit(f"{path}: not OFL 1.1 without a Reserved Font Name; stop and ask the owner")
        elif data[:4] not in (b"\x00\x01\x00\x00", b"true"):
            raise SystemExit(f"{path}: not a TrueType font")
        out.append((DEST / dest, data))
        lines.append(f"{sha}  {path} -> {dest}")
        print(f"ok  {path} -> {dest}")
    for target, data in out:
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(data)
    (DEST / "assets" / "licences" / "FONTS-SOURCE.txt").write_text("\n".join(lines) + "\n", encoding="utf-8")
    return 0


if __name__ == "__main__":
    sys.exit(main())
