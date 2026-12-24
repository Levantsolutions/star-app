#!/usr/bin/env python3
"""Name gate (docs/PROMPT.md 2.1 and 19.3).

Fails if the platform's earlier internal name appears, in any letter case, in any tracked
file's content or path, the branch name, or the commit messages of the change being checked.
It also fails any tracked text file that is not UTF-8 or holds a NUL character: the gates read
text as UTF-8, and the other gates rely on this one for files outside what they read (D-243).
The word itself is not stored anywhere: the gate keeps only its length and SHA-256, and hashes
every run of letters of that length it finds, so neither this file nor the repository reveals it.

Usage: name_gate.py [--commits BASE..HEAD] [--branch NAME]
"""
import argparse
import hashlib
import os
import re
import subprocess

from common import (shown_resources, ROOT, decoded, finish, markdown_read, properties_read, read_bytes, read_text, rel,
                    templates_joined, tracked_files, tracked_links)

WORD_SHA256 = "d787f52c6f8bbc92225d6afa84881c49bffcdcf933840719a26a0c325bcd5598"
WORD_LENGTH = 8
LETTER_RUN = re.compile(r"[a-z]{%d,}" % WORD_LENGTH)
# The gates read text as UTF-8. The child-safety and privacy gates fail a file they read that is not UTF-8 (D-246);
# the others would read nothing in it, so this gate fails any tracked text file that is not UTF-8 or holds a NUL, so
# no check is passed unread (D-243). Only these kinds of file may be other than UTF-8.
BINARY_SUFFIXES = {".png", ".webp", ".jpg", ".jpeg", ".gif", ".ico", ".ttf", ".otf", ".woff", ".woff2", ".jar", ".aar",
                   ".klib", ".dex", ".apk", ".aab", ".dylib",  # the library kinds the privacy gate forbids (review A11)
                   ".zip", ".so", ".pdf", ".mp3", ".mp4", ".ogg", ".wav"}


def contains_word(text: str) -> bool:
    """True if the earlier name appears in text, in any letter case, also inside a longer word, as written or as a
    build or a screen would show it (`decoded`, D-243: escapes, character references, invisible characters)."""
    shown = decoded(text)
    return _contains(text) or (shown != text and _contains(shown))  # the decoded view read only when it differs


def _contains(text: str) -> bool:
    for run in LETTER_RUN.findall(text.lower()):
        for i in range(len(run) - WORD_LENGTH + 1):
            if hashlib.sha256(run[i:i + WORD_LENGTH].encode("ascii")).hexdigest() == WORD_SHA256:
                return True
    return False


def binary_contains_word(data: bytes) -> bool:
    # Font name tables and some binary formats store text as UTF-16, so also check with the zero bytes removed.
    return _contains(data.decode("latin-1")) or _contains(data.replace(b"\x00", b"").decode("latin-1"))


# D-270: a bidi embedding, override or isolate written as the character itself reorders how the text is shown, so a
# reader sees other code than what is compiled (Trojan Source, CVE-2021-42574); an escape (`\u202E`) shows itself.
BIDI_CONTROL = re.compile("[\u202a-\u202e\u2066-\u2069]")
# D-270: an XML document type with declarations (an internal subset, or an external DTD by SYSTEM or PUBLIC) can define
# entities, which no gate reads as the text they stand for (`<!ENTITY a "..."> &a;`); no file of the app needs one, so
# one is a finding in every markup file. A bare `<!DOCTYPE html>` declares nothing and passes.
DTD = re.compile(r"<!ENTITY\b|<!DOCTYPE\b[^>\[]*(?:\[|\b(?:SYSTEM|PUBLIC)\b)", re.I)
DTD_SUFFIXES = (".xml", ".svg", ".html", ".htm", ".xhtml", ".plist", ".xib", ".storyboard", ".xsd", ".xsl")
XML_MARKUP = re.compile(r"<!\[CDATA\[|\]\]>|<[^<>]*>")
MARKUP_SUFFIXES = (".xml", ".svg", ".html", ".htm")


def _comments_read(text: str) -> str:
    """XML comments removed in one pass (an unclosed one runs to the end), linear in the text's length."""
    out, i = [], 0
    while True:
        j = text.find("<!--", i)
        if j < 0:
            return "".join(out) + text[i:]
        out.append(text[i:j])
        k = text.find("-->", j + 4)
        if k < 0:
            return "".join(out)
        i = k + 3


def shown_by_markup(text: str) -> str:
    """An XML file's text as a screen shows it (re-verifier, D-243): tags, comments and CDATA markers read away, and
    the quotes Android's resource compiler drops (an unescaped `"`), so `foo<b></b>bar` or `foo"b"ar` is one word."""
    return XML_MARKUP.sub("", _comments_read(text)).replace('\\"', "\x00").replace('"', "").replace("\x00", '"')


def encoding_problems(path, text: str | None) -> list:
    """A file that is not UTF-8 and not a known binary kind (D-243): a gate that cannot read it would check nothing."""
    if path.suffix.lower() in BINARY_SUFFIXES or not path.exists():
        return []
    if text is None:
        return [f"{rel(path)}: not UTF-8 text, so the gates cannot read it; save it as UTF-8 (or, if it is a binary kind, "
                f"add its suffix to BINARY_SUFFIXES)"]
    if "\x00" in text:
        # UTF-16 without a BOM can be valid UTF-8 byte for byte, with a NUL between letters (review, D-243).
        return [f"{rel(path)}: text with NUL characters (UTF-16?), which the gates would misread; save it as UTF-8"]
    return []


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--commits", help="git range whose messages are checked, e.g. origin/main..HEAD")
    ap.add_argument("--branch", default=os.environ.get("GITHUB_HEAD_REF") or "")
    args = ap.parse_args()
    problems: list[str] = []

    files = tracked_files()
    for path in tracked_links(files):
        problems.append(f"{rel(path)}: a symbolic link, which the gates read as its target's path while a build "
                        f"follows it; commit the file itself (D-270)")
    for path in files:
        if contains_word(rel(path)):
            problems.append(f"path contains the earlier name: {rel(path)}")
        text = read_text(path)
        problems += encoding_problems(path, text)
        if text is not None and "\x00" in text and binary_contains_word(text.encode("utf-8")):
            problems.append(f"file with NUL characters contains the earlier name: {rel(path)}")
        if text is None:
            data = read_bytes(path) or b""
            if binary_contains_word(data):
                problems.append(f"binary file contains the earlier name: {rel(path)}")
            continue
        bidi = BIDI_CONTROL.search(text)
        if bidi:
            problems.append(f"{rel(path)}:{text.count(chr(10), 0, bidi.start()) + 1}: a bidi control character written "
                            f"as is (U+{ord(bidi.group()):04X}), which reorders what a reader sees; write it as an escape")
        if path.suffix.lower() in DTD_SUFFIXES and DTD.search(text):
            problems.append(f"{rel(path)}: an XML document type that can declare entities, which the gates do not read; "
                            f"remove it (D-270)")
        lines = [n for n, line in enumerate(text.splitlines(), 1) if contains_word(line)]
        problems += [f"{rel(path)}:{n}" for n in lines]
        if not lines and path.suffix.lower() == ".xml" and contains_word(shown_resources(text)):
            problems.append(f"{rel(path)}: contains the earlier name as the app shows its resources")  # review A8b
        elif not lines and path.suffix.lower() in MARKUP_SUFFIXES and contains_word(shown_by_markup(text)):
            problems.append(f"{rel(path)}: contains the earlier name once its XML markup is read")
        elif not lines and path.suffix.lower() in (".md", ".markdown") and contains_word(markdown_read(text)):
            problems.append(f"{rel(path)}: contains the earlier name as the Markdown is shown")  # D-270
        elif not lines and contains_word(templates_joined(text)):
            problems.append(f"{rel(path)}: contains the earlier name once its templates' constants are put in")  # D-270
        elif not lines and path.suffix.lower() == ".properties" and contains_word(properties_read(text)):
            problems.append(f"{rel(path)}: contains the earlier name once its continued lines are joined")  # D-270

    branch = args.branch or subprocess.run(["git", "rev-parse", "--abbrev-ref", "HEAD"], cwd=ROOT,
                                           capture_output=True, text=True).stdout.strip()
    if contains_word(branch):
        problems.append("branch name contains the earlier name")

    if args.commits:
        read = subprocess.run(["git", "log", "--format=%H%n%B", args.commits], cwd=ROOT, capture_output=True, text=True)
        log = read.stdout
        if read.returncode:  # a range git cannot read is no pass (D-270): fail closed, never a crash or a silent skip
            problems.append(f"the commit range {args.commits} cannot be read (fetch it, or pass a range git knows)")
        elif contains_word(log):
            problems.append(f"a commit message in {args.commits} contains the earlier name")

    finish("Name gate", problems)


if __name__ == "__main__":
    main()
