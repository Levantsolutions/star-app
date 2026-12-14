#!/usr/bin/env python3
"""Demo gate (hardening step 9d).

shared/demo/demo-v1.json is built by scripts/demo/build_demo_dataset.py from the platform's demo files.
The committed file must be exactly what the script builds now, byte for byte, so a rebuild never drops
or changes a record. To change the demo, change the script and run it; never edit the file by hand.
Standard library only.
"""
import importlib.util
import sys

from common import ROOT, finish, rel

SCRIPT = ROOT / "scripts" / "demo" / "build_demo_dataset.py"


def main() -> None:
    sys.dont_write_bytecode = True
    spec = importlib.util.spec_from_file_location("build_demo_dataset", SCRIPT)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    # Bytes, not text: reading as text would turn CRLF line ends into LF and hide them.
    built_bytes, committed_bytes = module.render().encode("utf-8"), module.OUT.read_bytes()
    built, committed = built_bytes.decode("utf-8"), committed_bytes.decode("utf-8", errors="replace")
    problems = []
    if built_bytes != committed_bytes:
        lines_built, lines_committed = built.split("\n"), committed.split("\n")  # keeps any \r in the line
        first = next((n for n, (a, b) in enumerate(zip(lines_built, lines_committed)) if a != b),
                     min(len(lines_built), len(lines_committed)))
        problems.append(f"{rel(module.OUT)} differs from what {rel(SCRIPT)} builds, first at line {first + 1} "
                        f"({committed.count(chr(10))} lines committed, {built.count(chr(10))} built). "
                        f"Change the script and run: python3 -I {rel(SCRIPT)}")
    finish("Demo gate", problems)


if __name__ == "__main__":
    main()
