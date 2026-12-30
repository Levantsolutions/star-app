#!/usr/bin/env python3
"""Palette gate (docs/PROMPT.md 19.3): UI colours come only from the token file.

- The generated token code must match design/tokens/star-tokens.json.
- No colour literal (hex, Color(0x...), Color(r, g, b), named Color.Red and friends) in app
  UI code or resources outside the generated files. Vector drawables must use @color/ tokens.
  In Kotlin, comments are skipped (line, block and nested block comments, KDoc), read with the
  child-safety gate's `code_only` (D-183, D-202): a colour in a string, a raw string or after a nested
  comment is still caught, and a `//` inside a string no longer hides the rest of the line. Swift is
  read two ways, the line rule (a line cut at its first `//`) and `swift_comments_blanked` (D-213), and
  a line is flagged when either finds a colour.
- Every colour in the token file must be one of the brand kit's --star-* values
  (config/brand-palette.txt), so no new colour can be invented in the token file either.
"""
import json
import re
import subprocess
import sys

import bisect

from child_safety_gate import code_only, strings_blanked
from common import ROOT, finish, read_text, rel, text_or_problem, tracked_files, unreadable
# D-319: the Swift reader lives in common, so child_safety_gate reads Swift standing alone; these names stay here too
from common import _swift_read, swift_code_text, swift_comments_blanked, swift_string_text  # noqa: F401
from name_gate import BINARY_SUFFIXES

GENERATED = {
    "androidApp/src/main/java/com/starucation/app/ui/theme/StarTokens.kt",
    "androidApp/src/main/res/values/star_colors.xml",
    "iosApp/StarApp/StarTokens.swift",  # D-340: the iOS app's tokens, written by the same generator, checked with it
}
UI_ROOTS = ("androidApp/src/", "iosApp/")
HEX = re.compile(r"#[0-9A-Fa-f]{6}(?:[0-9A-Fa-f]{2})?\b|#[0-9A-Fa-f]{3}\b")
_NUM = r"[-+]?(?:\d+(?:\.\d*)?|\.\d+)(?:[eE][+-]?\d+)?[fF]?"  # one way to read each number (no backtracking)
_C = r"(?<!\w)Color(?:\.Companion)?"
KT_LITERAL = re.compile(
    _C + r"\(\s*0[xX][0-9A-Fa-f]+"
    # Components by position (Int or Float: Color(255, 0, 0), Color(0.5f, .2f, 1e0f)) or by name, in any order (D-204).
    + r"|" + _C + r"\(\s*" + _NUM + r"\s*,"
    + r"|" + _C + r"\([^()]{0,200}\b(?:red|green|blue)\s*=\s*" + _NUM
    + r"|" + _C + r"\(\s*(?:(?:value|color)\s*=\s*)?(?:0[xX][0-9A-Fa-f]+|-?\d+)[uU]?[lL]?\s*\)"
    + r"|" + _C + r"\.(?:hsv|hsl)\s*\(\s*" + _NUM
    + r"|" + _C + r"\.(Red|Green|Blue|Black|White|Gray|Grey|DarkGray|LightGray|Yellow|Cyan|Magenta)\b"
    # android.graphics.Color by its short name (D-204).
    + r"|" + _C + r"\.(?:WHITE|BLACK|RED|GREEN|BLUE|GRAY|DKGRAY|LTGRAY|YELLOW|CYAN|MAGENTA)\b"
    + r"|" + _C + r"\.(?:rgb|argb)\s*\(\s*" + _NUM + r"|" + _C + r"\.parseColor\s*\("
    + r"|android\.graphics\.Color\."
)
# D-211: a colour call read whole (across lines, by its top-level arguments), under its own name or an import alias.
_NUM_FULL = re.compile(r"^[(\s]*[-+]?[(\s]*(?:0[xX][0-9A-Fa-f_]+|0[bB][01_]+|(?:\d[\d_]*(?:\.[\d_]*)?|\.\d[\d_]*)"
                       r"(?:[eE][+-]?\d+)?)[fFdD]?[uU]?[lL]?[)\s]*$")
COLOR_IMPORT = re.compile(r"^\s*import\s+(?:androidx\.compose\.ui\.graphics|android\.graphics)\.Color\s+as\s+(\w+)", re.M)
BARE_ARGB = re.compile(r"(?<![\w.])0[xX][fF]_*[fF](?:_*[0-9A-Fa-f]){6}[uU]?[lL]?\s*\.\s*toInt\s*\(")
SWIFT_LITERAL = re.compile(r"Color\(\s*red:|UIColor\(\s*red:|Color\.(red|green|blue|black|white|gray|yellow|orange|pink|purple)\b")


def palette(problems: list | None = None) -> set[str]:
    problems = [] if problems is None else problems
    return {line.strip().upper() for line in text_or_problem(ROOT / "config/brand-palette.txt", problems).splitlines()
            if line.strip() and not line.startswith("# ")}


TOKEN_SECTIONS = (("color", True, 1), ("darkColor", False, 1), ("tags", True, 2), ("themes", True, 2), ("accents", False, 2))


def token_colours(tokens, problems: list | None = None) -> list[str]:
    """Every colour in the tokens: `color` and `darkColor` map names to colours, `tags`, `themes` and `accents` map
    names to such maps. A value of another shape (the file not an object, a section a list, a colour a number) or a
    required section missing is a finding in [problems], never a crash (#220's list, D-272); what can be read is read."""
    problems = [] if problems is None else problems
    where = "design/tokens/star-tokens.json"
    if not isinstance(tokens, dict):
        problems.append(f"{where} is not a JSON object, so no token colour is checked")
        return []
    out = []

    def read(value, name: str, depth: int):
        if not isinstance(value, dict):
            problems.append(f"{where}: {name} is not an object, so its colours are not checked")
            return
        for key, inner in value.items():
            if depth > 1:
                read(inner, f"{name}.{key}", depth - 1)
            elif isinstance(inner, str):
                out.append(inner.upper())
            else:
                problems.append(f"{where}: {name}.{key} is not a colour text, so it is not checked")
    for section, required, depth in TOKEN_SECTIONS:
        if section in tokens:
            read(tokens[section], section, depth)
        elif required:
            problems.append(f"{where}: {section} is missing, so its colours are not checked")
    return out


def _args(code: str, start: int) -> list | None:
    """The top-level arguments of the call whose `(` is at [start] in [code] (strings blanked, so a bracket in text,
    a template or a raw string never ends a call), or None when it does not close within 2,000 characters (a call
    that long is read line by line only)."""
    depth, cur, args = 0, "", []
    for c in code[start + 1:start + 2001]:
        if c in "([{":
            depth += 1
        elif c in ")]}":
            if depth == 0:
                args.append(cur.strip())
                return [a for a in args if a]
            depth -= 1
        elif c == "," and depth == 0:
            args.append(cur.strip())
            cur = ""
            continue
        cur += c
    return None


def _is_number(arg: str) -> bool:
    """A number literal, signed or in brackets, also as `.toInt()` or `.toLong()` of one (`0x80FF0000.toInt()`)."""
    arg = re.sub(r"\s*\.\s*to(?:Int|Long|ULong|UInt)\s*\(\s*\)\s*$", "", " ".join(arg.split()))
    return bool(_NUM_FULL.match(arg))


def fixed_text_to_color(code: str, plain: str) -> list:
    """The offsets of `.toColorInt()` on a string literal with no template (`"red".toColorInt()`, D-211). The string's
    bounds come from the blanked text, so a raw string's quotes or another string in a template never pass for one."""
    out = []
    for m in re.finditer(r'"\s*\.\s*toColorInt\s*\(', plain):
        end = m.start()
        if plain.endswith('"""', 0, end + 1):
            start = plain.rfind('"""', 0, end - 2)
            body = code[start + 3:end - 2] if start >= 0 else "$"
        else:
            # Back to the opening quote, past any template's braces (a string inside a template is not this one).
            start, depth = end - 1, 0
            while start >= 0 and (plain[start] != '"' or depth):
                depth += plain[start] == "}"
                depth -= plain[start] == "{" and depth > 0
                start -= 1
            body = code[start + 1:end] if start >= 0 else "$"
        if "$" not in body and "\n" not in body:
            out.append(start)
    return out


def colour_calls(code: str) -> list:
    """The offsets in Kotlin [code] (comments blanked) of colour calls that name a colour (D-211): `Color(...)` or an
    import alias of it, read whole across lines, with a number first by position, a number by name for red, green or
    blue (in any order, in brackets too), or a single number (hex, binary, decimal, with `_`, a sign); and
    `Color.valueOf` with a number first."""
    names = ["Color"] + COLOR_IMPORT.findall(code)
    plain = strings_blanked(code)
    out = []
    for name in names:
        # Qualified by its own package too (`androidx.compose.ui.graphics.Color(`), never another object's `Color`.
        own = r"(?:(?<![\w.])|(?<=androidx\.compose\.ui\.graphics\.)|(?<=android\.graphics\.))" if name == "Color" else r"(?<![\w.])"
        for m in re.finditer(own + re.escape(name) + r"(?:\.Companion)?(\.valueOf)?\s*\(", plain):
            args = _args(plain, m.end() - 1)
            if not args:
                continue
            named = [a.split("=", 1) for a in args if re.match(r"^\w+\s*=(?!=)", a)]
            if any(k.strip() in ("red", "green", "blue") and _is_number(v) for k, v in named):
                out.append(m.start())
            elif "=" not in args[0].split("(")[0] and _is_number(args[0]):
                out.append(m.start())  # by position, or a single number (`valueOf(0x7F00FF00)` too)
            elif len(args) == 1 and re.match(r"^(?:value|color)\s*=", args[0]) and _is_number(args[0].split("=", 1)[1]):
                out.append(m.start())
        if name != "Color":
            # An alias's named colours and android.graphics constants and helpers, as for Color itself.
            alias = re.compile(r"(?<![\w.])" + re.escape(name) + r"\.(?:Red|Green|Blue|Black|White|Gray|Grey|DarkGray|"
                               r"LightGray|Yellow|Cyan|Magenta|WHITE|BLACK|RED|GREEN|BLUE|GRAY|DKGRAY|LTGRAY|YELLOW|"
                               r"CYAN|MAGENTA|parseColor|rgb|argb|hsv|hsl)\b")
            out += [m.start() for m in alias.finditer(plain)]
    out += fixed_text_to_color(code, plain)
    out += [m.start() for m in BARE_ARGB.finditer(code)]
    return out


XML_COMMENT = re.compile(r"<!--.*?(?:-->|\Z)", re.S)


def xml_comments_blanked(text: str) -> str:
    """[text] with XML comments blanked, newlines kept (D-243): a colour on a line that also holds a comment is read.
    Before, a line with `<!--` was skipped whole; main's reading is kept beside this one (literal_problems), so a colour
    inside a comment over lines is still flagged, as main flags it."""
    return XML_COMMENT.sub(lambda m: re.sub(r"[^\n]", " ", m.group(0)), text)


def literal_problems(r: str, suffix: str, text: str) -> list[str]:
    """The colour literals in one UI file [r] (its [suffix] and [text]); Kotlin comments are skipped."""
    problems = []
    # Swift keeps the line rule (a line cut at its first `//`), and beside it reads `swift_comments_blanked`; a line is
    # flagged when either finds a colour, so the Swift reading can only add findings (D-213). There is no Swift file yet.
    swift_text = None
    if suffix == ".swift":
        swift_text = swift_comments_blanked(text)
        if len(swift_text.splitlines()) != len(text.splitlines()):
            swift_text = text
    if suffix == ".kt":
        code_text = code_only(text)
    elif suffix == ".swift":
        code_text = "\n".join(line.split("//")[0] for line in text.splitlines())
    elif suffix == ".xml":
        code_text = xml_comments_blanked(text)
    else:
        code_text = text
    if len(code_text.splitlines()) != len(text.splitlines()):
        code_text = text  # never skip anything when the reading cannot keep the lines (fail closed)
    kt_lines = set()
    if suffix == ".kt":
        joined = "\n".join(code_text.splitlines())
        breaks = [k for k, ch in enumerate(joined) if ch == "\n"]
        kt_lines = {bisect.bisect_left(breaks, pos) + 1 for pos in colour_calls(joined)}
    swift_lines = swift_text.splitlines() if swift_text is not None else []
    for n, (line, code) in enumerate(zip(text.splitlines(), code_text.splitlines()), 1):
        if swift_lines:
            code = code + "\n" + swift_lines[n - 1]  # both readings of the line (D-213)
        if suffix == ".xml" and "<!--" not in line:
            # Main's own reading of an XML line (a line holding `<!--` skipped, any other read as written), kept beside
            # the comment-blanked one: a `<!--` in CDATA, a processing instruction or a DOCTYPE entity, or one never
            # closed, then hides nothing main flags (D-243 review A1).
            code = code + "\n" + line
        if suffix in (".kt", ".swift", ".xml") and HEX.search(code):
            problems.append(f"{r}:{n}: colour literal; use a token")
        if suffix == ".kt" and (KT_LITERAL.search(code) or n in kt_lines):
            problems.append(f"{r}:{n}: colour literal; use StarColors or the theme")
        if suffix == ".swift" and SWIFT_LITERAL.search(code):
            problems.append(f"{r}:{n}: colour literal; use the token colours")
    return problems


# D-341 (I7b): one primary action per screen (docs/PROMPT.md's component library). A screen's Swift file calls the kit's
# StarPrimaryButton at most once, read with strings and comments blanked; the kit itself declares it. Two branches that
# each show one (`if a { StarPrimaryButton(...) } else { ... }`) count as two: the screen passes its words instead.
SWIFT_KIT = "iosApp/StarApp/StarKit.swift"
PRIMARY_NAME = re.compile(r"(?<![\w$])`?StarPrimaryButton(?![\w$])")
PRIMARY_CALL = re.compile(r"(?<![\w.$`])`?StarPrimaryButton`?\s*(?:\(|\{|\.\s*init\b)")


_BUILDER_HEAD = re.compile(r"(?:if\b.*|else\b.*|switch\b.*|[A-Z]\w*\s*(?:\(.*\))?|\.\w+\s*(?:\(.*\))?|\w+\s*:)", re.S)


def _primary_misplaced(code: str, at: int) -> str | None:
    """Why the primary call at [at] is not where it shows once (R2 M1), or None."""
    stack, braces = [], []  # braces: (open, close, head, depth)
    for i, c in enumerate(code):
        if c == "{":
            start = max(code.rfind(x, 0, i) for x in "{};\n") + 1
            stack.append((i, code[start:i].strip()))
        elif c == "}" and stack:
            o, head = stack.pop()
            braces.append((o, i, head, len(stack)))
    braces += [(o, len(code), head, d) for d, (o, head) in enumerate(stack)]
    tops = [b for b in braces if b[3] == 0 and re.fullmatch(r"struct\s+\w+\s*:\s*View\b.*", b[2], re.S)]
    if len(tops) != 1:
        return "is in a file with other than one top-level View"
    top = tops[0]
    around = sorted((b for b in braces if b[0] < at <= b[1]), key=lambda b: b[0])
    if not around or around[0] != top:
        return "is outside the file's View"
    if len(around) < 2 or around[1][3] != 1 or not re.fullmatch(r"var\s+body\s*:\s*some\s+View", around[1][2]):
        return "is outside `var body: some View`"
    for o, _, head, _ in around[2:]:
        params = re.match(r"\s*(?:\[[^\]]*\]\s*)?(?:\([^)]*\)|[\w\s,]+?)\s*in\b", code[o + 1:])
        if not _BUILDER_HEAD.fullmatch(head) or re.search(r"\b(?:ForEach|List|func|struct|class|enum)\b|=", head) or params:
            return f"is inside `{head or '{'}`, not a view-builder brace of the body"
    return None


def primary_action_problems(r: str, text: str) -> list[str]:
    """[r]'s findings for the one-primary rule (D-341): more than one StarPrimaryButton in an app Swift file."""
    if not r.startswith("iosApp/StarApp/") or not r.endswith(".swift") or r == SWIFT_KIT:
        return []
    code = swift_code_text(text)
    calls = list(PRIMARY_CALL.finditer(code))
    out = []
    if len(calls) > 1:
        out.append(f"{r}: {len(calls)} primary actions; a screen has one StarPrimaryButton, the others are secondary or "
                   f"quiet (D-341)")
    # The I7b review (M2): the button is only ever called where it shows. Bound to a name (`let row = ...`, a typealias,
    # a type annotation, a stored view), it could be shown twice from one call, so any other mention fails.
    # R2 on #262 (M1): only where it shows once, straight inside `var body: some View {` of the file's one top-level
    # View, through view-builder braces only (a stack, a button's label, an `if` or `else`); never in a func, a closure
    # (stored, or with parameters), another computed var, a ForEach or List, or another or nested struct, any of which
    # could show it twice. Reuse across files stays a review item.
    for m in calls:
        why = _primary_misplaced(code, m.start())
        if why:
            out.append(f"{r}: StarPrimaryButton {why}, so it could show more than once (D-341)")
    named = len(PRIMARY_NAME.findall(code))
    # Bound by `=` (on any line) or typed by `:` on its line; a switch case's `case .a:` before a line break is no binding.
    if named > len(calls) or re.search(r"=\s*`?StarPrimaryButton\b|:[ \t]*`?StarPrimaryButton\b", code):
        out.append(f"{r}: StarPrimaryButton named other than where it is called, so it could show more than once (D-341)")
    return out


def main() -> None:
    problems: list[str] = []
    check = subprocess.run([sys.executable, "-I", str(ROOT / "scripts/tokens/generate_tokens.py"), "--check"],
                           capture_output=True, text=True)
    if check.returncode != 0:
        problems.append(check.stdout.strip() or "token code is out of date")

    # A file that is not UTF-8 is a finding, never read as empty (D-271, L6).
    before = len(problems)
    try:
        tokens = json.loads(text_or_problem(ROOT / "design/tokens/star-tokens.json", problems) or "{}")
    except (ValueError, RecursionError) as e:  # not JSON, or nested past Python's reach (D-272): a finding, no crash
        problems.append(f"design/tokens/star-tokens.json is not JSON ({type(e).__name__}), so no token colour is checked")
        tokens = None
    else:
        if tokens is None:  # the text `null` (review 1)
            tokens = "null"
    if tokens == {} and len(problems) == before:
        problems.append("design/tokens/star-tokens.json is missing or empty, so no token colour is checked")
    allowed = palette(problems)
    for c in (token_colours(tokens, problems) if tokens is not None and tokens != {} else []):
        if c not in allowed:
            problems.append(f"token colour {c} is not in the brand palette (config/brand-palette.txt)")

    for path in tracked_files():
        r = rel(path)
        if not r.startswith(UI_ROOTS) or r in GENERATED:
            continue
        text = read_text(path)
        if text is None:
            if unreadable(path) and path.suffix.lower() not in BINARY_SUFFIXES:  # a font or an image is no text
                problems.append(f"{r}: the gate cannot read it as UTF-8 text; save it as UTF-8 (fail closed)")
            continue
        problems += literal_problems(r, path.suffix, text)
        problems += primary_action_problems(r, text)

    finish("Palette gate", problems)


if __name__ == "__main__":
    main()
