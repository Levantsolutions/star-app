#!/usr/bin/env python3
"""Strings gate (docs/PROMPT.md 19.3; four languages, owner decision of 2026-12-09).

- The Arabic, French and German catalogues have exactly the same keys as English (strings, plurals,
  arrays), except keys marked translatable="false". A key missing in any language fails.
- Every plural has exactly its language's quantities (Arabic six, French one/many/other, English and
  German one/other); arrays have the same length; every translation keeps English's placeholders.
- No empty translation, and the formal register in French ("vous", never "tu") and German ("Sie", never "du").
- No hard-coded user-facing text in Kotlin UI code: Text("..."), contentDescription = "...",
  label/title/text = "..." with letters in them.
- Glossary rules that can be checked mechanically: never the misspelt Arabic product name,
  never الأسرة for family.
"""
import re
import xml.etree.ElementTree as ET

from common import ROOT, finish, read_text, rel, tracked_files

RES = ROOT / "androidApp/src/main/res"
EN = RES / "values/strings.xml"
# Each translation and the plural quantities Android (CLDR) asks of it.
LANGUAGES = {
    "Arabic": (RES / "values-ar/strings.xml", {"zero", "one", "two", "few", "many", "other"}),
    "French": (RES / "values-fr/strings.xml", {"one", "many", "other"}),
    "German": (RES / "values-de/strings.xml", {"one", "other"}),
}
ENGLISH_QUANTITIES = {"one", "other"}
PLACEHOLDER = re.compile(r"%(?:\d+\$)?[sdf]|\{[dmy]\}")
# Informal "you" in any form, as a whole word (case-insensitive).
INFORMAL = {
    "French": re.compile(r"\b(?:tu|toi|ton|ta|tes|t’|te)\b", re.IGNORECASE),
    "German": re.compile(r"\b(?:du|dich|dir|dein|deine|deinen|deinem|deiner|deines)\b", re.IGNORECASE),
}
HARD_CODED = re.compile(r'''(?:\bText\(\s*|contentDescription\s*=\s*|\b(?:label|title|text|placeholder)\s*=\s*)"([^"]*\p{L}[^"]*)"'''
                        .replace(r"\p{L}", r"[^\W\d_]"))
FORBIDDEN_AR = {"ستاريكيشن": "Arabic product name is ستاريوكيشن", "الأسرة": "use العائلة for family"}


def catalogue(path):
    root = ET.parse(path).getroot()
    out = {}
    for el in root:
        if el.get("translatable") == "false":
            continue
        name = f"{el.tag}:{el.get('name')}"
        if el.tag == "plurals":
            out[name] = {i.get("quantity"): i.text or "" for i in el}
        elif el.tag == "string-array":
            out[name] = [i.text or "" for i in el]
        else:
            out[name] = el.text or ""
    return out


def placeholders(text: str) -> list[str]:
    return sorted(PLACEHOLDER.findall(text))


def compare(en, tr, key: str, quantities: set[str]) -> list[str]:
    """What is wrong with one translated entry, compared with English."""
    out = []
    if key.startswith("plurals:"):
        if set(tr) != quantities:
            out.append("plural needs exactly " + ", ".join(sorted(quantities)))
        want = placeholders(en.get("other", ""))
        out += [f"plural '{q}' has placeholders {placeholders(t)}, English has {want}"
                for q, t in tr.items() if q != "zero" and q != "one" and q != "two" and placeholders(t) != want]
        out += [f"plural '{q}' is empty" for q, t in tr.items() if not t.strip()]
    elif key.startswith("string-array:"):
        if len(tr) != len(en):
            out.append("arrays differ in length")
        out += ["array has an empty item"] if any(not t.strip() for t in tr) else []
    else:
        if not tr.strip():
            out.append("empty translation")
        if placeholders(tr) != placeholders(en):
            out.append(f"placeholders {placeholders(tr)}, English has {placeholders(en)}")
    return out


def main() -> None:
    problems: list[str] = []
    en = catalogue(EN)
    for k, v in en.items():
        if k.startswith("plurals:") and set(v) != ENGLISH_QUANTITIES:
            problems.append(f"{k}: English plural needs one and other")
    for language, (path, quantities) in LANGUAGES.items():
        if not path.exists():
            problems.append(f"missing catalogue: {rel(path)}")
            continue
        tr = catalogue(path)
        for k in sorted(en.keys() - tr.keys()):
            problems.append(f"missing in {language}: {k}")
        for k in sorted(tr.keys() - en.keys()):
            problems.append(f"only in {language}, not in English: {k}")
        for k in sorted(en.keys() & tr.keys()):
            problems.extend(f"{language} {k}: {p}" for p in compare(en[k], tr[k], k, quantities))
            texts = list(tr[k].values()) if isinstance(tr[k], dict) else tr[k] if isinstance(tr[k], list) else [tr[k]]
            if language in INFORMAL and any(INFORMAL[language].search(t) for t in texts):
                problems.append(f"{language} {k}: informal 'you'; use the formal register")

    for path in tracked_files():
        r = rel(path)
        text = read_text(path)
        if text is None:
            continue
        if path.suffix == ".kt" and r.startswith("androidApp/src/main/"):
            for n, line in enumerate(text.splitlines(), 1):
                code = line.split("//")[0]
                if HARD_CODED.search(code):
                    problems.append(f"{r}:{n}: hard-coded user-facing text; use a string resource")
        if r.startswith(("androidApp/", "shared/", "iosApp/")):
            for word, why in FORBIDDEN_AR.items():
                if word in text:
                    problems.append(f"{r}: contains {word} ({why})")

    finish("Strings gate", problems)


if __name__ == "__main__":
    main()
