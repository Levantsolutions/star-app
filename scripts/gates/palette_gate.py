#!/usr/bin/env python3
"""Palette gate (docs/PROMPT.md 19.3): UI colours come only from the token file.

- The generated token code must match design/tokens/star-tokens.json.
- No colour literal (hex, Color(0x...), Color(r, g, b), named Color.Red and friends) in app
  UI code or resources outside the generated files. Vector drawables must use @color/ tokens.
- Every colour in the token file must be one of the brand kit's --star-* values
  (config/brand-palette.txt), so no new colour can be invented in the token file either.
"""
import json
import re
import subprocess
import sys

from common import ROOT, finish, read_text, rel, tracked_files

GENERATED = {
    "androidApp/src/main/java/com/starucation/app/ui/theme/StarTokens.kt",
    "androidApp/src/main/res/values/star_colors.xml",
}
UI_ROOTS = ("androidApp/src/", "iosApp/")
HEX = re.compile(r"#[0-9A-Fa-f]{6}(?:[0-9A-Fa-f]{2})?\b|#[0-9A-Fa-f]{3}\b")
KT_LITERAL = re.compile(r"Color\(\s*0x[0-9A-Fa-f]+|Color\(\s*\d+\s*,|Color\.(Red|Green|Blue|Black|White|Gray|Grey|DarkGray|LightGray|Yellow|Cyan|Magenta)\b|android\.graphics\.Color\.")
SWIFT_LITERAL = re.compile(r"Color\(\s*red:|UIColor\(\s*red:|Color\.(red|green|blue|black|white|gray|yellow|orange|pink|purple)\b")


def palette() -> set[str]:
    return {line.strip().upper() for line in (ROOT / "config/brand-palette.txt").read_text().splitlines()
            if line.strip() and not line.startswith("# ")}


def token_colours(tokens: dict) -> list[str]:
    out = list(tokens["color"].values()) + list(tokens.get("darkColor", {}).values())
    out += [v for pair in tokens["tags"].values() for v in pair.values()]
    out += [v for theme in tokens["themes"].values() for v in theme.values()]
    out += [v for family in tokens.get("accents", {}).values() for v in family.values()]
    return [c.upper() for c in out]


def main() -> None:
    problems: list[str] = []
    check = subprocess.run([sys.executable, "-I", str(ROOT / "scripts/tokens/generate_tokens.py"), "--check"],
                           capture_output=True, text=True)
    if check.returncode != 0:
        problems.append(check.stdout.strip() or "token code is out of date")

    tokens = json.loads((ROOT / "design/tokens/star-tokens.json").read_text(encoding="utf-8"))
    allowed = palette()
    for c in token_colours(tokens):
        if c not in allowed:
            problems.append(f"token colour {c} is not in the brand palette (config/brand-palette.txt)")

    for path in tracked_files():
        r = rel(path)
        if not r.startswith(UI_ROOTS) or r in GENERATED:
            continue
        text = read_text(path)
        if text is None:
            continue
        for n, line in enumerate(text.splitlines(), 1):
            code = line.split("//")[0] if path.suffix in (".kt", ".swift") else line
            if path.suffix in (".kt", ".swift", ".xml") and HEX.search(code) and "<!--" not in line:
                problems.append(f"{r}:{n}: colour literal; use a token")
            if path.suffix == ".kt" and KT_LITERAL.search(code):
                problems.append(f"{r}:{n}: colour literal; use StarColors or the theme")
            if path.suffix == ".swift" and SWIFT_LITERAL.search(code):
                problems.append(f"{r}:{n}: colour literal; use the token colours")

    finish("Palette gate", problems)


if __name__ == "__main__":
    main()
