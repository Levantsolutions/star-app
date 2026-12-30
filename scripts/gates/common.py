"""Shared helpers for the repository gates. Standard library only, so gates run anywhere."""
import html
import pathlib
import re
import subprocess
import sys
import unicodedata

ROOT = pathlib.Path(__file__).resolve().parents[2]


def tracked_files() -> list[pathlib.Path]:
    drop_index()  # each gate's run reads the index as it is now
    out = subprocess.run(["git", "ls-files", "-z"], cwd=ROOT, capture_output=True, check=True).stdout
    return [ROOT / p for p in out.decode("utf-8").split("\0") if p]


# D-270: the gates read what is committed, the index, not the working tree: an edit not yet staged neither hides a
# finding that is staged nor lends a pass to one. Outside a git work tree (the tests' trees) the files are read.
_INDEX: dict = {}
_EMPTY_BLOB = "e69de29bb2d1d6434b8b29ae775ad8c2e48c5391"


def drop_index() -> None:
    for index in _INDEX.values():
        if index is not None:
            index[1].stdin.close()
            index[1].stdout.close()
            index[1].wait()
    _INDEX.clear()


def _index_of(root: pathlib.Path):
    if root not in _INDEX:
        top = subprocess.run(["git", "rev-parse", "--show-toplevel"], cwd=root, capture_output=True, text=True)
        if top.returncode or pathlib.Path(top.stdout.strip()).resolve() != root.resolve():
            _INDEX[root] = None
        else:
            out = subprocess.run(["git", "ls-files", "-s", "-z"], cwd=root, capture_output=True, check=True).stdout
            entries = {}
            for item in out.decode("utf-8").split("\0"):
                if item:
                    meta, name = item.split("\t", 1)
                    mode, sha, _stage = meta.split()
                    # A submodule has no blob; an entry added with `git add -N` (intent to add, the fonts job) holds
                    # the empty blob: its file is read from disk, as before (review H1, fail closed).
                    if mode != "160000" and sha != _EMPTY_BLOB:
                        entries[name] = sha
            _INDEX[root] = (entries, subprocess.Popen(["git", "cat-file", "--batch"], cwd=root, stdin=subprocess.PIPE,
                                                      stdout=subprocess.PIPE))
    return _INDEX[root]


def tracked_links(files: list[pathlib.Path]) -> list[pathlib.Path]:
    """Each of [files] that is a symbolic link (D-270, F15, R10): mode 120000 in the index, or a link on disk outside a
    work tree. A link's blob is its target's path, so a gate reading it reads a path, while a build follows it."""
    index = _index_of(ROOT)
    if index is None:
        return [p for p in files if p.is_symlink()]
    out = subprocess.run(["git", "ls-files", "-s", "-z"], cwd=ROOT, capture_output=True, check=True).stdout
    links = {item.split("\t", 1)[1] for item in out.decode("utf-8").split("\0") if item.startswith("120000 ")}
    return [p for p in files if rel(p) in links]


def read_bytes(path: pathlib.Path) -> bytes | None:
    """[path]'s bytes as the index holds them (D-270); a file not in the index (or outside a work tree) from disk."""
    index = _index_of(ROOT)
    if index is not None:
        try:
            name = path.resolve().relative_to(ROOT.resolve()).as_posix()
        except ValueError:
            name = None
        if name in index[0]:
            proc = index[1]
            proc.stdin.write(index[0][name].encode("ascii") + b"\n")
            proc.stdin.flush()
            header = proc.stdout.readline().split()
            data = proc.stdout.read(int(header[2]))
            proc.stdout.read(1)  # the newline after each object
            return data
    try:
        return path.read_bytes()
    except (FileNotFoundError, IsADirectoryError, NotADirectoryError):
        return None


def read_text(path: pathlib.Path) -> str | None:
    data = read_bytes(path)
    try:
        # Line ends read as Python's text mode reads them, as before (CRLF and CR are LF).
        return None if data is None else data.decode("utf-8").replace("\r\n", "\n").replace("\r", "\n")
    except UnicodeDecodeError:
        return None


NOT_UTF8 = "the gate cannot read it as UTF-8 text; save it as UTF-8 (fail closed)"


def unreadable(path: pathlib.Path) -> bool:
    """[path] is there (in the index, or on disk outside a work tree) but is not UTF-8 text: a gate must fail it, not
    read it as empty (D-271, L6; the name gate and the card scan already did)."""
    return read_bytes(path) is not None and read_text(path) is None


def text_or_problem(path: pathlib.Path, problems: list) -> str:
    """[path]'s text, or "" when it is missing; one that is not UTF-8 adds a problem and reads as "" (D-271, L6)."""
    if unreadable(path):
        try:
            name = str(path.relative_to(ROOT))
        except ValueError:
            name = str(path)
        problems.append(f"{name}: {NOT_UTF8}")
        return ""
    return read_text(path) or ""


def rel(path: pathlib.Path) -> str:
    return str(path.relative_to(ROOT))


def finish(name: str, problems: list[str]) -> None:
    if problems:
        print(f"{name}: FAILED")
        for p in problems:
            print(f"  - {p}")
        sys.exit(1)
    print(f"{name}: passed")


_U_ESCAPE = re.compile(r"\\u+([0-9A-Fa-f]{4})|\\U([0-9A-Fa-f]{8})|\\u\{([0-9A-Fa-f]{1,8})\}")  # Swift's \u{...} too
# D-270: Java's (and Groovy's) octal escapes, `\141` is `a`, `\0` to `\377`.
_OCTAL_ESCAPE = re.compile(r"\\([0-3][0-7]{2}|[0-7]{1,2})")
# Bounded (a longer one is no character), after any leading zeros, which XML allows (`&#0000097;` is `a`).
_CHAR_REF = re.compile(r"&#(?:[xX]0*[0-9A-Fa-f]{1,8}|0*\d{1,10});")
# Invisible besides category Cf: Unicode's whole Default_Ignorable_Code_Point set, unassigned ones included (review
# A8c: U+2065, U+FFF0 to U+FFF8, U+E0000 to U+E0FFF), and the braille blank.
_INVISIBLE = re.compile("[\u00ad\u034f\u061c\u115f\u1160\u17b4\u17b5\u180b-\u180f\u200b-\u200f\u202a-\u202e"
                        "\u2060-\u206f\u3164\ufe00-\ufe0f\ufeff\uffa0\ufff0-\ufff8\U0001bca0-\U0001bca3"
                        "\U0001d173-\U0001d17a\U000e0000-\U000e0fff\u2800]")


def decoded(text: str) -> str:
    """[text] as a build or a screen may turn it into letters (D-243): `\\u0061` escapes (Kotlin, Java, JSON, Android
    resources) and XML character references (`&#97;`, `&#x61;`) read, invisible format characters (zero-width space
    and joiner, soft hyphen, BOM, direction marks) removed, and compatibility forms (fullwidth letters) folded by NFKC.
    For the whole-text checks, beside the text as written: a word hidden in either is found."""
    if text.isascii() and "\\" not in text and "&#" not in text:
        return text  # nothing to read differently (most files): fast
    def unescape(m):
        try:
            return chr(int(m.group(1) or m.group(2) or m.group(3), 16))
        except (ValueError, OverflowError):
            return m.group(0)
    # References first, as XML is parsed before aapt2 reads `\u` (`&#92;u0062` is `b`), and again after (Kotlin's
    # `\u0026#97;`); escaped surrogate halves joined into one character before NFKC (review A8a, A8d).
    text = _CHAR_REF.sub(lambda m: html.unescape(m.group(0)), text)
    text = _U_ESCAPE.sub(unescape, text)
    text = _OCTAL_ESCAPE.sub(lambda m: chr(int(m.group(1), 8)), text)
    text = _CHAR_REF.sub(lambda m: html.unescape(m.group(0)), text)
    text = text.encode("utf-16-le", "surrogatepass").decode("utf-16-le", "surrogatepass")
    if "\u202d" in text or "\u202e" in text:
        # D-270: an override shows the letters after it in reverse (`\u202E` then `drow` is seen as `word`), up to the
        # pop, an isolate's end or the line's end: each such run is read reversed too, after the text, when that
        # differs (a run of one letter reads the same).
        shown = _OVERRIDE_RUN.sub(lambda m: m.group(1)[::-1], text)
        if _OVERRIDE_RUN.sub(lambda m: m.group(1), text) != shown:
            text += "\n" + shown
    text = _INVISIBLE.sub("", "".join(ch for ch in text if unicodedata.category(ch) != "Cf"))
    return unicodedata.normalize("NFKC", text)


_OVERRIDE_RUN = re.compile("[\u202d\u202e]([^\u202c\u2069\n]*)")
# D-270 (F14): a constant a file declares with a plain string (`const val A = "ab"`, `val A = "ab"`, Swift's `let`,
# Groovy's `def`), and a template that names it (`"$A$B"`, `"${A}cd"`, Swift's `"\(A)"`).
_CONSTANT = re.compile(r"""(?m)^[ \t]*(?:(?:private|internal|public|protected|static|final|const)\s+)*"""
                       r"""(?:val|var|let|def|String)\s+(\w+)\s*(?::\s*String\s*)?=\s*(?:"([^"\\$\n]*)"|'([^'\\$\n]*)')""")
_TEMPLATE_REF = re.compile(r"\$\{\s*(\w+)\s*\}|\$(\w+)|\\\(\s*(\w+)\s*\)")


def templates_joined(text: str) -> str:
    """[text]'s templates with each constant [text] declares put in, so `"$A$B"` reads as what it shows (D-270, F14);
    a template of anything else is left as written; "" when [text] declares no constant or names none."""
    constants = {m.group(1): m.group(2) if m.group(2) is not None else m.group(3) for m in _CONSTANT.finditer(text)}
    if not constants:
        return ""
    def put(m):
        name = m.group(1) or m.group(2) or m.group(3)
        return constants.get(name, m.group(0))
    out = _TEMPLATE_REF.sub(put, text)  # one pass: a constant holds no `$`, so it names no other
    return "" if out == text else out


def properties_read(text: str) -> str:
    """A .properties file's logical lines (D-270): a line ending in an odd number of backslashes goes on in the next,
    whose leading blanks are dropped, so `key=ab\\` then `  cd` is `key=abcd`, as Java's Properties reads it."""
    return re.sub(r"(?<!\\)((?:\\\\)*)\\\n[ \t\f]*", r"\1", text)


_MD_MARKS = re.compile(r"<!--.*?(?:-->|\Z)|<[^<>\n]*>|[*_~`]", re.S)  # an unclosed comment runs to the end once (linear)


def markdown_read(text: str) -> str:
    """A Markdown file's text as it is shown (D-270): emphasis and code marks (`*`, `_`, `~`, a backquote), HTML tags
    and comments read away, so `ab*cd*ef` is `abcdef`."""
    return _MD_MARKS.sub("", text)


_ANDROID_ESCAPE = re.compile(r"\\(u[0-9A-Fa-f]{4}|.)", re.S)


def android_text(el) -> str:
    """An entry's text as the app shows it (D-243): all of it, also after an inline element (`<b>`, `<xliff:g>`), with
    Android's own escapes read (`\\u0663` is the digit, `\\'` the apostrophe, and aapt2 drops a backslash before any
    other character: `\\X` is `X`)."""
    def unescape(m):
        e = m.group(1)
        if e.startswith("u") and len(e) == 5:
            return chr(int(e[1:], 16))
        return {"n": "\n", "t": "\t"}.get(e, e)
    return _ANDROID_ESCAPE.sub(unescape, "".join(el.itertext()))


def shown_resources(text: str) -> str:
    """A res values file's entries as aapt2 shows them (review A8b): each element's own text, inline markup read
    through and Android's escapes applied, one a line; "" for a file XML cannot parse (the text as written is read)."""
    import xml.etree.ElementTree as ET
    try:
        root = ET.fromstring(text)
    except ET.ParseError:
        return ""
    return "\n".join(android_text(el) for el in root.iter() if el.tag in ("string", "item"))



# D-270: the gates' scopes are read from settings.gradle(.kts), not written out, so a module, a build type, a flavour
# or a target source set (src/release, src/debug, src/free, iosArm64Main) is read as soon as it exists. Every source
# set that is not a test set is the module's own code (fail closed); iosApp/ (Swift, no Gradle module) ships too.
_INCLUDE = re.compile(r"""\binclude\s*\(?((?:\s*,?\s*["'][^"'\n]*["'])+)""")
# A test set: Android's `test`, `androidTest` and `testFixtures` (with a variant: `testDebug`), and a Kotlin target's
# `<target>Test` for the targets Kotlin names (D-271, L8: any `...Test` was one, so a flavour named `freeTest` went
# unread; Android reserves only these names). A set of a target named otherwise is read as shipped (fail closed).
_KMP_TARGET = (r"common|android(?:Unit|Instrumented|Host|Device)|jvm|js|wasmJs|wasmWasi|native|apple|ios(?:Arm64|X64|SimulatorArm64)?|"
               r"macos(?:Arm64|X64)?|tvos(?:Arm64|X64|SimulatorArm64)?|watchos(?:Arm32|Arm64|DeviceArm64|X64|SimulatorArm64)?|"
               r"linux(?:X64|Arm64)?|mingw(?:X64)?|androidNative(?:Arm32|Arm64|X86|X64)?")
_TEST_SET = re.compile(r"^(?:test|androidTest|testFixtures)(?:[A-Z][A-Za-z0-9]*)?$|"
                       r"^(?:" + _KMP_TARGET + r")Test(?:[A-Z][A-Za-z0-9]*)?$")


def settings_modules(root: pathlib.Path | None = None) -> set[str]:
    """Each project included in settings.gradle(.kts), as its folder (`:a:b` is a/b), comments not read."""
    root = root or ROOT
    out = set()
    for name in ("settings.gradle.kts", "settings.gradle"):
        text = read_text(root / name) or ""
        text = re.sub(r"/\*.*?\*/|//[^\n]*", " ", decoded(text), flags=re.S)
        for m in _INCLUDE.finditer(text):
            out |= {p.strip(":").replace(":", "/") for p in re.findall(r"""["']([^"']*)["']""", m.group(1)) if p.strip(":")}
    return out


def is_test_set(name: str) -> bool:
    """A source set only tests build: test, androidTest, testDebug, commonTest, androidUnitTest, iosArm64Test,
    androidInstrumentedTest, testFixtures."""
    return bool(_TEST_SET.search(name))


def shipped_source(r: str, modules: set[str] | None = None) -> bool:
    """[r] (a path relative to the repository) is the app's own source: in a module settings includes, under
    src/<set>/ for a set that is not a test set, or in iosApp/."""
    if r.startswith("iosApp/"):
        return True
    for m in (settings_modules() if modules is None else modules):
        if r.startswith(m + "/src/"):
            parts = r[len(m) + 5:].split("/")
            return len(parts) > 1 and not is_test_set(parts[0])
    return False


# The Swift reader (D-213, D-318, D-319), moved from palette_gate so every gate can read Swift with common alone.
_SWIFT_OPEN = re.compile(r'(#*)("""|")')
_SWIFT_REGEX_OPEN = re.compile(r"(#+)/")
_SWIFT_HASHES = re.compile(r"#+")


def swift_comments_blanked(text: str) -> str:
    """[text] (Swift) with its comments blanked, newlines kept (D-213): line comments, nested block comments; strings,
    multi-line strings, raw strings (`#"..."#`, any number of `#`), their interpolations `\\(...)` (code again, so a
    comment or string inside one is read as such) and regex literals `#/.../#` are kept as written. A bare `/.../`
    regex is read as code, so a `//` or `/*` in one blanks as a comment would: the line rule beside this still reads
    such a line, as before."""
    return "".join(_swift_read(text)[0])


def swift_string_text(text: str, joined: bool = False) -> str:
    """[text] (Swift) with only the text of its string literals kept, everything else blanked (newlines kept), read as
    `swift_comments_blanked` reads it: multi-line and raw strings, escapes, and a string inside an interpolation are
    string text; the delimiters, an interpolation's code and comments are not (D-318)."""
    out, flags = _swift_read(text)
    if joined:  # each line's string text with what is not string text taken out, so a literal split by an
        # interpolation or a `+` on one line reads whole (newlines kept)
        return "".join(chunk if keep else re.sub(r"[^\n]", "", chunk) for chunk, keep in zip(out, flags))
    return "".join(chunk if keep else re.sub(r"[^\n]", " ", chunk) for chunk, keep in zip(out, flags))


def swift_code_text(text: str) -> str:
    """[text] (Swift) with its comments and its strings' text blanked (newlines kept): the code alone, a string's
    delimiters and an interpolation's code kept (D-319)."""
    out, flags = _swift_read(text)
    return "".join(re.sub(r"[^\n]", " ", chunk) if keep else chunk for chunk, keep in zip(out, flags))


def _swift_read(text: str) -> tuple:
    """[text] (Swift) with its comments blanked, newlines kept (D-213): line comments, nested block comments; strings,
    multi-line strings, raw strings (`#"..."#`, any number of `#`), their interpolations `\\(...)` (code again, so a
    comment or string inside one is read as such) and regex literals `#/.../#` are kept as written. A bare `/.../`
    regex is read as code, so a `//` or `/*` in one blanks as a comment would: the line rule beside this still reads
    such a line, as before."""
    out, flags, i, n = [], [], 0, len(text)

    def put(chunk: str, in_string: bool = False) -> None:
        out.append(chunk)
        flags.append(in_string)
    # ["str", hashes, close, interp, escape] for text; ["interp", depth] for an interpolation's code; ["re", hashes, close].
    # The closing, interpolation and escape texts are built once, when the string opens, so each character costs the same.
    stack: list = []
    while i < n:
        top = stack[-1] if stack else None
        c = text[i]
        if top and top[0] in ("str", "re"):
            hashes, close = top[1], top[2]
            if top[0] == "str":
                if text.startswith(top[3], i):
                    k = 2 + hashes
                    put(text[i:i + k])
                    stack.append(["interp", 0])
                    i += k
                    continue
                if text.startswith(top[4], i):
                    # An escape: `\\x` in a string, `\\#x` in a `#` raw string (so `\\#"` never closes it).
                    k = 1 + hashes + 1
                    put(text[i:i + k], True)
                    i += k
                    continue
            if text.startswith(close, i):
                stack.pop()
                put(close)
                i += len(close)
            else:
                put(c, top[0] == "str")
                i += 1
            continue
        # code, at the top or in an interpolation
        m = _SWIFT_OPEN.match(text, i) if c in "#\"" else None
        if m and (m.group(1) or c == '"'):
            h = len(m.group(1))
            stack.append(["str", h, m.group(2) + "#" * h, "\\" + "#" * h + "(", "\\" + "#" * h])
            put(m.group(0))
            i += len(m.group(0))
        elif c == "#" and _SWIFT_REGEX_OPEN.match(text, i):
            k = len(_SWIFT_REGEX_OPEN.match(text, i).group(1))
            stack.append(["re", k, "/" + "#" * k])
            put(text[i:i + k + 1])
            i += k + 1
        elif c == "#":
            # A run of `#` that opens neither a raw string nor a regex: taken whole, so each `#` is looked at once.
            k = len(_SWIFT_HASHES.match(text, i).group(0))
            put(text[i:i + k])
            i += k
        elif text.startswith("//", i):
            j = text.find("\n", i)
            j = n if j < 0 else j
            put(" " * (j - i))
            i = j
        elif text.startswith("/*", i):
            j, depth = i + 2, 1
            while j < n and depth:
                if text.startswith("/*", j):
                    depth, j = depth + 1, j + 2
                elif text.startswith("*/", j):
                    depth, j = depth - 1, j + 2
                else:
                    j += 1
            put(re.sub(r"[^\n]", " ", text[i:j]))
            i = j
        else:
            if top and top[0] == "interp":
                if c == "(":
                    top[1] += 1
                elif c == ")":
                    if top[1] == 0:
                        stack.pop()
                    else:
                        top[1] -= 1
            put(c)
            i += 1
    return out, flags
