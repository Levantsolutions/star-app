#!/usr/bin/env python3
"""Palette gate (docs/PROMPT.md 19.3): UI colours come only from the token file.

- The generated token code must match design/tokens/star-tokens.json.
- No colour literal (hex, Color(0x...), Color(r, g, b), named Color.Red and friends) in app
  UI code or resources outside the generated files. Vector drawables must use @color/ tokens.
  In Kotlin, comments are skipped (line, block and nested block comments, KDoc), read with the
  child-safety gate's `code_only` (D-183, D-202): a colour in a string, a raw string or after a nested
  comment is still caught, and a `//` inside a string no longer hides the rest of the line. Swift keeps
  the line rule (a line is cut at its first `//`) until a Swift-aware reading exists.
- Every colour in the token file must be one of the brand kit's --star-* values
  (config/brand-palette.txt), so no new colour can be invented in the token file either.
"""
import json
import re
import subprocess
import sys

from child_safety_gate import code_only
from common import ROOT, finish, read_text, rel, tracked_files

GENERATED = {
    "androidApp/src/main/java/com/starucation/app/ui/theme/StarTokens.kt",
    "androidApp/src/main/res/values/star_colors.xml",
}
UI_ROOTS = ("androidApp/src/", "iosApp/")
HEX = re.compile(r"#[0-9A-Fa-f]{6}(?:[0-9A-Fa-f]{2})?\b|#[0-9A-Fa-f]{3}\b")
_NUM = r"-?(?:\d+\.?\d*|\.\d+)(?:[eE][+-]?\d+)?[fF]?"
_C = r"(?<!\w)Color(?:\.Companion)?"
KT_LITERAL = re.compile(
    _C + r"\(\s*0[xX][0-9A-Fa-f]+"
    # Components by position (Int or Float: Color(255, 0, 0), Color(0.5f, .2f, 1e0f)) or by name, in any order (D-204).
    + r"|" + _C + r"\(\s*" + _NUM + r"\s*,"
    + r"|" + _C + r"\([^()]{0,200}\b(?:red|green|blue)\s*=\s*" + _NUM
    + r"|" + _C + r"\(\s*(?:value\s*=\s*)?(?:0[xX][0-9A-Fa-f]+|-?\d+)[uU]?[lL]?\s*\)"
    + r"|" + _C + r"\.(?:hsv|hsl)\s*\(\s*" + _NUM
    + r"|" + _C + r"\.(Red|Green|Blue|Black|White|Gray|Grey|DarkGray|LightGray|Yellow|Cyan|Magenta)\b"
    # android.graphics.Color by its short name (D-204).
    + r"|" + _C + r"\.(?:WHITE|BLACK|RED|GREEN|BLUE|GRAY|DKGRAY|LTGRAY|YELLOW|CYAN|MAGENTA)\b"
    + r"|" + _C + r"\.(?:rgb|argb)\s*\(\s*" + _NUM + r"|" + _C + r"\.parseColor\s*\("
    + r"|android\.graphics\.Color\."
)
# D-211: a colour call read whole (across lines, by its top-level arguments), under its own name or an import alias.
_NUM_FULL = re.compile(r"^\(*\s*(?:-?(?:0[xX][0-9A-Fa-f_]+|0[bB][01_]+|(?:\d[\d_]*\.?[\d_]*|\.\d[\d_]*)(?:[eE][+-]?\d+)?)"
                       r"[fFdD]?[uU]?[lL]?)\s*\)*$")
COLOR_IMPORT = re.compile(r"^\s*import\s+(?:androidx\.compose\.ui\.graphics|android\.graphics)\.Color\s+as\s+(\w+)", re.M)
STRING_TO_COLOR = re.compile(r'"[^"\n]*"\s*\.\s*toColorInt\s*\(')
BARE_ARGB = re.compile(r"(?<![\w.])0[xX][fF]{2}[0-9A-Fa-f]{6}[uU]?[lL]?\s*\.\s*toInt\s*\(")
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


def _args(code: str, start: int) -> list | None:
    """The top-level arguments of the call whose `(` is at [start] in [code], or None when it does not close within
    2,000 characters (a call that long is read line by line only). Strings and char literals are skipped whole."""
    depth, cur, args, i, quote = 0, "", [], start + 1, None
    end = min(len(code), start + 2000)
    while i < end:
        c = code[i]
        if quote:
            cur += c
            if c == "\\":
                cur += code[i + 1:i + 2]
                i += 2
                continue
            if c == quote:
                quote = None
        elif c in "\"'":
            quote, cur = c, cur + c
        elif c in "([{":
            depth, cur = depth + 1, cur + c
        elif c in ")]}":
            if depth == 0:
                args.append(cur.strip())
                return [a for a in args if a] if args != [""] else []
            depth, cur = depth - 1, cur + c
        elif c == "," and depth == 0:
            args.append(cur.strip())
            cur = ""
        else:
            cur += c
        i += 1
    return None


def _is_number(arg: str) -> bool:
    return bool(_NUM_FULL.match(" ".join(arg.split())))


def colour_calls(code: str) -> list:
    """The offsets in Kotlin [code] (comments blanked) of colour calls that name a colour (D-211): `Color(...)` or an
    import alias of it, read whole across lines, with a number first by position, a number by name for red, green or
    blue (in any order, in brackets too), or a single number (hex, binary, decimal, with `_`); and `Color.valueOf`
    with a number first."""
    names = ["Color"] + COLOR_IMPORT.findall(code)
    out = []
    for name in names:
        for m in re.finditer(r"(?<![\w.])" + re.escape(name) + r"(?:\.Companion)?(\.valueOf)?\s*\(", code):
            args = _args(code, m.end() - 1)
            if not args:
                continue
            named = [a.split("=", 1) for a in args if re.match(r"^\w+\s*=(?!=)", a)]
            if any(k.strip() in ("red", "green", "blue") and _is_number(v) for k, v in named):
                out.append(m.start())
            elif "=" not in args[0].split("(")[0] and _is_number(args[0]) and (len(args) > 1 or m.group(1) is None):
                out.append(m.start())
            elif len(args) == 1 and re.match(r"^value\s*=", args[0]) and _is_number(args[0].split("=", 1)[1]):
                out.append(m.start())
        if name != "Color":
            # An alias's named colours and android.graphics constants and helpers, as for Color itself.
            alias = re.compile(r"(?<![\w.])" + re.escape(name) + r"\.(?:Red|Green|Blue|Black|White|Gray|Grey|DarkGray|"
                               r"LightGray|Yellow|Cyan|Magenta|WHITE|BLACK|RED|GREEN|BLUE|GRAY|DKGRAY|LTGRAY|YELLOW|"
                               r"CYAN|MAGENTA|parseColor|rgb|argb|hsv|hsl)\b")
            out += [m.start() for m in alias.finditer(code)]
    out += [m.start() for m in STRING_TO_COLOR.finditer(code)]
    out += [m.start() for m in BARE_ARGB.finditer(code)]
    return out


def literal_problems(r: str, suffix: str, text: str) -> list[str]:
    """The colour literals in one UI file [r] (its [suffix] and [text]); Kotlin comments are skipped."""
    problems = []
    # Swift keeps the line rule: `code_only` reads Kotlin, and Swift's raw strings (#"..."#) and regex literals could
    # make it read code as text (the cold review of D-202). There is no Swift file yet.
    if suffix == ".kt":
        code_text = code_only(text)
    elif suffix == ".swift":
        code_text = "\n".join(line.split("//")[0] for line in text.splitlines())
    else:
        code_text = text
    if len(code_text.splitlines()) != len(text.splitlines()):
        code_text = text  # never skip anything when the reading cannot keep the lines (fail closed)
    kt_lines = set()
    if suffix == ".kt":
        joined = "\n".join(code_text.splitlines())
        kt_lines = {joined.count("\n", 0, pos) + 1 for pos in colour_calls(joined)}
    for n, (line, code) in enumerate(zip(text.splitlines(), code_text.splitlines()), 1):
        if suffix in (".kt", ".swift", ".xml") and HEX.search(code) and (suffix != ".xml" or "<!--" not in line):
            problems.append(f"{r}:{n}: colour literal; use a token")
        if suffix == ".kt" and (KT_LITERAL.search(code) or n in kt_lines):
            problems.append(f"{r}:{n}: colour literal; use StarColors or the theme")
        if suffix == ".swift" and SWIFT_LITERAL.search(code):
            problems.append(f"{r}:{n}: colour literal; use the token colours")
    return problems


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
        problems += literal_problems(r, path.suffix, text)

    finish("Palette gate", problems)


if __name__ == "__main__":
    main()
