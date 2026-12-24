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


_U_ESCAPE = re.compile(r"\\u+([0-9A-Fa-f]{4})|\\U([0-9A-Fa-f]{8})")
# Bounded (a longer one is no character), after any leading zeros, which XML allows (`&#0000097;` is `a`).
_CHAR_REF = re.compile(r"&#(?:[xX]0*[0-9A-Fa-f]{1,8}|0*\d{1,10});")
# Invisible besides category Cf: the combining grapheme joiner, variation selectors, Hangul fillers, the braille blank.
# Also Mongolian free variation selectors and Khmer inherent vowels, which show nothing between letters.
_INVISIBLE = re.compile("[\u034f\ufe00-\ufe0f\u115f\u1160\u3164\uffa0\u2800\u180b-\u180f\u17b4\u17b5"
                        "\U000e0100-\U000e01ef]")


def decoded(text: str) -> str:
    """[text] as a build or a screen may turn it into letters (D-243): `\\u0061` escapes (Kotlin, Java, JSON, Android
    resources) and XML character references (`&#97;`, `&#x61;`) read, invisible format characters (zero-width space
    and joiner, soft hyphen, BOM, direction marks) removed, and compatibility forms (fullwidth letters) folded by NFKC.
    For the whole-text checks, beside the text as written: a word hidden in either is found."""
    if text.isascii() and "\\u" not in text and "\\U" not in text and "&#" not in text:
        return text  # nothing to read differently (most files): fast
    def unescape(m):
        try:
            return chr(int(m.group(1) or m.group(2), 16))
        except (ValueError, OverflowError):
            return m.group(0)
    text = _U_ESCAPE.sub(unescape, text)
    text = _CHAR_REF.sub(lambda m: html.unescape(m.group(0)), text)
    text = _INVISIBLE.sub("", "".join(ch for ch in text if unicodedata.category(ch) != "Cf"))
    return unicodedata.normalize("NFKC", text)
