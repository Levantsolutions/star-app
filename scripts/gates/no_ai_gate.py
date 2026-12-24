#!/usr/bin/env python3
"""No-AI gate (docs/PROMPT.md 2.7 and 19.3).

Fails if the app's dependencies include an AI or LLM SDK, or if app source or configuration
holds an AI provider endpoint or key. Patterns are stored base64-encoded so the gate does not
match itself and its word list does not read as an endorsement.

Checked: gradle/libs.versions.toml, every *.gradle.kts, Podfile, Package.swift, and all files
under androidApp/, shared/, iosApp/, config/. Docs are not checked: they may name the tools
used to design and build the app, which the app itself never calls.
"""
import base64
import re

from common import shown_resources, decoded, finish, read_text, rel, tracked_files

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


def decode(items):
    return [base64.b64decode(x).decode("ascii").lower() for x in items]


DEPENDENCY_FILES = ("libs.versions.toml", "Podfile", "Package.swift", "Package.resolved")
KEY_SHAPE = re.compile(r"\bsk-[A-Za-z0-9]{20,}")


def file_problems(r: str, name: str, text: str) -> list:
    """What one tracked file [r] (its [name] and [text]) holds of an AI SDK, endpoint or key."""
    deps, sources = decode(DEPENDENCY_PATTERNS_B64), decode(SOURCE_PATTERNS_B64)
    problems = []
    # As written and as a build would read it (D-243: escapes, character references, invisible characters).
    low = text.lower() + "\n" + decoded(text).lower()
    if name.endswith(".xml"):
        low += "\n" + shown_resources(text).lower()  # resources as the app shows them (review A8b)
    if name in DEPENDENCY_FILES or name.endswith(".gradle.kts"):
        for d in deps:
            if d in low:
                problems.append(f"{r}: dependency looks like an AI/LLM SDK")
    if r.startswith(("androidApp/", "shared/", "iosApp/", "config/")) or name.endswith(".gradle.kts"):
        for s in sources:
            if s in low:
                problems.append(f"{r}: AI provider endpoint or key")
        if KEY_SHAPE.search(text) or KEY_SHAPE.search(decoded(text)):
            problems.append(f"{r}: looks like an AI provider key")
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
