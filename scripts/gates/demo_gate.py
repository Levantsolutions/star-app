#!/usr/bin/env python3
"""Demo gate (hardening step 9d).

shared/demo/demo-v1.json is built by scripts/demo/build_demo_dataset.py from the platform's demo files.
The committed file must be exactly what the script builds now, byte for byte, so a rebuild never drops
or changes a record. To change the demo, change the script and run it; never edit the file by hand.
Also (D-178, MASVS-GAP-17): a name with a title (Mr, Ms, Mme, M., Dr, Herr, Frau, أ., د.) in a screenshot test must be
a demo dataset name, or part of one ("Ms Helen"), or a placeholder ("Teacher One"); the images are published, so a
realistic invented name must not reach them.
Standard library only.
"""
import importlib.util
import sys

import json
import re

from common import ROOT, finish, read_bytes, read_text, rel, text_or_problem, tracked_files

SCRIPT = ROOT / "scripts" / "demo" / "build_demo_dataset.py"


SHOTS = "androidApp/src/test/java/com/starucation/app/screenshots/"
TITLED = re.compile(r'"((?:Mr|Ms|Mrs|Mme|M\.|Dr|Herr|Frau|أ\.|د\.) [^"$]+?)"')
PLACEHOLDER = re.compile(r"\b(One|Two|Three|Four|Five|Six)$")


def demo_names(text: str) -> set:
    """Every string value in the demo dataset (names among them)."""
    out = set()

    def walk(v):
        if isinstance(v, dict):
            for x in v.values():
                walk(x)
        elif isinstance(v, list):
            for x in v:
                walk(x)
        elif isinstance(v, str):
            out.add(v)
    walk(json.loads(text))
    return out


def titled_name_problems(source: str, names: set) -> list:
    """Titled names in a screenshot test that are neither demo names (or part of one) nor placeholders."""
    out = []
    for n, line in enumerate(source.splitlines(), 1):
        for m in TITLED.finditer(line):
            name = m.group(1)
            if PLACEHOLDER.search(name) or any(name == d or d.startswith(name + " ") for d in names):
                continue
            out.append((n, name))
    return out


def self_test(names: set) -> list:
    problems = []
    if not titled_name_problems('x("Ms Jordan Lee")', names):
        problems.append("self-test: a realistic invented titled name was not caught")
    if titled_name_problems('x("Teacher One", "Mr Teacher One")', names):
        problems.append("self-test: a placeholder was refused")
    return problems


def main() -> None:
    sys.dont_write_bytecode = True
    spec = importlib.util.spec_from_file_location("build_demo_dataset", SCRIPT)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    # Bytes, not text: reading as text would turn CRLF line ends into LF and hide them.
    built_bytes, committed_bytes = module.render().encode("utf-8"), (read_bytes(module.OUT) or b"")
    built, committed = built_bytes.decode("utf-8"), committed_bytes.decode("utf-8", errors="replace")
    problems = []
    if built_bytes != committed_bytes:
        lines_built, lines_committed = built.split("\n"), committed.split("\n")  # keeps any \r in the line
        first = next((n for n, (a, b) in enumerate(zip(lines_built, lines_committed)) if a != b),
                     min(len(lines_built), len(lines_committed)))
        problems.append(f"{rel(module.OUT)} differs from what {rel(SCRIPT)} builds, first at line {first + 1} "
                        f"({committed.count(chr(10))} lines committed, {built.count(chr(10))} built). "
                        f"Change the script and run: python3 -I {rel(SCRIPT)}")
    names = demo_names(committed)
    problems += self_test(names)
    for path in tracked_files():
        r = rel(path)
        if r.startswith(SHOTS) and path.suffix == ".kt":
            for n, name in titled_name_problems(text_or_problem(path, problems), names):
                problems.append(f"{r}:{n}: \"{name}\" is not a demo dataset name or a placeholder (D-061, GAP-17)")
    finish("Demo gate", problems)


if __name__ == "__main__":
    main()
