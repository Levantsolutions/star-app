"""Shared helpers for the repository gates. Standard library only, so gates run anywhere."""
import pathlib
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]


def tracked_files() -> list[pathlib.Path]:
    out = subprocess.run(["git", "ls-files", "-z"], cwd=ROOT, capture_output=True, check=True).stdout
    return [ROOT / p for p in out.decode("utf-8").split("\0") if p]


def read_text(path: pathlib.Path) -> str | None:
    try:
        return path.read_text(encoding="utf-8")
    except (UnicodeDecodeError, FileNotFoundError, IsADirectoryError):
        return None


def rel(path: pathlib.Path) -> str:
    return str(path.relative_to(ROOT))


def finish(name: str, problems: list[str]) -> None:
    if problems:
        print(f"{name}: FAILED")
        for p in problems:
            print(f"  - {p}")
        sys.exit(1)
    print(f"{name}: passed")
