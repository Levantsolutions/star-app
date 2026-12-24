"""Shared helpers for the repository gates. Standard library only, so gates run anywhere."""
import html
import pathlib
import re
import subprocess
import sys
import unicodedata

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


_U_ESCAPE = re.compile(r"\\u+([0-9A-Fa-f]{4})|\\U([0-9A-Fa-f]{8})|\\u\{([0-9A-Fa-f]{1,8})\}")  # Swift's \u{...} too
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
    if text.isascii() and "\\u" not in text and "\\U" not in text and "&#" not in text:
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
    text = _CHAR_REF.sub(lambda m: html.unescape(m.group(0)), text)
    text = text.encode("utf-16-le", "surrogatepass").decode("utf-16-le", "surrogatepass")
    text = _INVISIBLE.sub("", "".join(ch for ch in text if unicodedata.category(ch) != "Cf"))
    return unicodedata.normalize("NFKC", text)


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
_TEST_SET = re.compile(r"^(?:test|androidTest|testFixtures)(?:[A-Z][A-Za-z0-9]*)?$|^[a-z][A-Za-z0-9]*[a-z0-9]Test$")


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
