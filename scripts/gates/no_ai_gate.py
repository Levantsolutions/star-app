#!/usr/bin/env python3
"""No-AI gate (docs/PROMPT.md 2.7 and 19.3).

Fails if the app's dependencies include an AI or LLM SDK, or if app source or configuration
holds an AI provider endpoint or key. Patterns are stored base64-encoded so the gate does not
match itself and its word list does not read as an endorsement.

Checked (D-270, F6 and L-06): dependency words in every catalogue (.toml), build script (.gradle, .gradle.kts),
file under buildSrc/ or build-logic/, gradle.properties, lockfile, Podfile, Podfile.lock, Package.swift and
Package.resolved; endpoints, keys and AI SDK package names in every tracked file outside docs/. Docs are not
checked: they may name the tools used to design and build the app, which the app itself never calls.
"""
import base64
import re

from common import shown_resources, decoded, finish, markdown_read, properties_read, read_text, templates_joined, rel, tracked_files

# Dependency coordinates and package names of AI / LLM SDKs (lower case).
DEPENDENCY_PATTERNS_B64 = [
    "YW50aHJvcGlj",            # vendor SDKs
    "b3BlbmFp",
    "Y29tLmdvb2dsZS5haS5jbGllbnQuZ2VuZXJhdGl2ZWFp",
    "Z29vZ2xlLWdlbmVyYXRpdmVhaQ==",
    "ZmlyZWJhc2UtdmVydGV4YWk=",
    "ZmlyZWJhc2UtYWk=",
    "Z2VuZXJhdGl2ZWFp",
    "bGFuZ2NoYWlu",
    "bGxhbWE=",
    "bWVkaWFwaXBlLnRhc2tzLmdlbmFp",
    "bWxraXQuZ2VuYWk=",
    "aHVnZ2luZ2ZhY2U=",
    "Y29oZXJl",
    "bWlzdHJhbA==",
    "YmVkcm9jay1ydW50aW1l",
    "YXp1cmUtYWktb3BlbmFp",
    "Z2VtaW5p",
]
# Endpoints and key formats of AI services.
SOURCE_PATTERNS_B64 = [
    "YXBpLmFudGhyb3BpYy5jb20=",
    "YXBpLm9wZW5haS5jb20=",
    "Z2VuZXJhdGl2ZWxhbmd1YWdlLmdvb2dsZWFwaXMuY29t",
    "YWlwbGF0Zm9ybS5nb29nbGVhcGlzLmNvbQ==",
    "b3BlbmFpLmF6dXJlLmNvbQ==",
    "YmVkcm9jay1ydW50aW1l",
    "YXBpLmNvaGVyZS5haQ==",
    "YXBpLm1pc3RyYWwuYWk=",
    "c2stYW50LQ==",
]


# Package and module names of AI / LLM SDKs as sources import them (D-270): Kotlin and Java packages (lower case, read
# where a package name starts), then Swift modules (read on an import line, as written).
PACKAGE_PATTERNS_B64 = [
    "Y29tLmFudGhyb3BpYy4=", "Y29tLm9wZW5haS4=", "Y29tLmFhbGxhbS5vcGVuYWk=", "Y29tLmdvb2dsZS5haS5jbGllbnQuZ2VuZXJhdGl2ZWFp",
    "Y29tLmdvb2dsZS5maXJlYmFzZS52ZXJ0ZXhhaQ==", "Y29tLmdvb2dsZS5maXJlYmFzZS5haQ==", "Y29tLmdvb2dsZS5tZWRpYXBpcGUudGFza3MuZ2VuYWk=",
    "Y29tLmdvb2dsZS5tbGtpdC5nZW5haQ==", "ZGV2LmxhbmdjaGFpbjRq", "YWkua29vZw==", "Y29tLmdvb2dsZS5nZW5haQ==",
    "aW8uZ2l0aHViLm9sbGFtYTRq", "YWkuZGpsLmh1Z2dpbmdmYWNl", "ZGV2LnNocmV5YXNwYXRpbC5haS5jbGllbnQuZ2VuZXJhdGl2ZWFp",
]
SWIFT_MODULES_B64 = ["T3BlbkFJ", "R29vZ2xlR2VuZXJhdGl2ZUFJ", "QW50aHJvcGlj", "U3dpZnRBbnRocm9waWM=", "RmlyZWJhc2VWZXJ0ZXhBSQ==",
                     "RmlyZWJhc2VBSQ==", "TGFuZ0NoYWlu", "TUxDU3dpZnQ=", "Rm91bmRhdGlvbk1vZGVscw=="]


def decode(items):
    return [base64.b64decode(x).decode("ascii").lower() for x in items]


# D-316: the Xcode project (its package references) and Carthage's files too.
DEPENDENCY_FILES = ("Podfile", "Podfile.lock", "Package.swift", "Package.resolved", "gradle.properties", "project.pbxproj",
                    "Cartfile", "Cartfile.resolved")
DEPENDENCY_SUFFIXES = (".toml", ".gradle", ".gradle.kts", ".lockfile")


def is_dependency_file(r: str, name: str) -> bool:
    """Whether [r] may name a dependency (D-270, F6): a catalogue, a build script, a lockfile, the build's own logic."""
    return name in DEPENDENCY_FILES or name.endswith(DEPENDENCY_SUFFIXES) or r.startswith(("buildSrc/", "build-logic/")) \
        or "/buildSrc/" in r or "/build-logic/" in r
KEY_SHAPE = re.compile(r"\bsk-[A-Za-z0-9]{20,}")


def file_problems(r: str, name: str, text: str) -> list:
    """What one tracked file [r] (its [name] and [text]) holds of an AI SDK, endpoint or key."""
    deps, sources = decode(DEPENDENCY_PATTERNS_B64), decode(SOURCE_PATTERNS_B64)
    problems = []
    # As written and as a build would read it (D-243: escapes, character references, invisible characters).
    low = text.lower() + "\n" + decoded(text).lower()
    if name.endswith(".xml"):
        low += "\n" + shown_resources(text).lower()  # resources as the app shows them (review A8b)
    if name.endswith(".properties"):
        low += "\n" + decoded(properties_read(text)).lower()  # continued lines joined (D-270)
    joined = templates_joined(text)
    if joined:
        low += "\n" + joined.lower() + "\n" + decoded(joined).lower()  # templates' constants put in (D-270, F14)
    if name.endswith((".md", ".markdown")):
        low += "\n" + markdown_read(text).lower()  # emphasis read away (D-270)
    if is_dependency_file(r, name):
        for d in deps:
            if d in low:
                problems.append(f"{r}: dependency looks like an AI/LLM SDK")
    if not r.startswith("docs/"):  # every tracked file outside docs/ (D-270, L-06)
        for s in sources:
            if s in low:
                problems.append(f"{r}: AI provider endpoint or key")
        if KEY_SHAPE.search(text) or KEY_SHAPE.search(decoded(text)):
            problems.append(f"{r}: looks like an AI provider key")
        for pkg in decode(PACKAGE_PATTERNS_B64):
            if re.search(r"(?<![\w.])" + re.escape(pkg) + (r"" if pkg.endswith(".") else r"(?![\w])"), low):
                problems.append(f"{r}: AI/LLM SDK package")
        both = text + "\n" + decoded(text)
        for module in (base64.b64decode(x).decode("ascii") for x in SWIFT_MODULES_B64):
            if re.search(r"(?m)^\s*(?:@\w+\s+)*import\s+(?:\w+\s+)?" + module + r"\b", both):
                problems.append(f"{r}: AI/LLM SDK module import")
    return problems


def main() -> None:
    problems = []
    for path in tracked_files():
        text = read_text(path)
        if text is not None:
            problems += file_problems(rel(path), path.name, text)
    finish("No-AI gate", sorted(set(problems)))


if __name__ == "__main__":
    main()
