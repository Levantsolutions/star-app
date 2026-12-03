#!/usr/bin/env python3
"""Strings gate (docs/PROMPT.md 19.3).

- English and Arabic catalogues have exactly the same keys (strings, plurals, arrays),
  except keys marked translatable="false".
- Every Arabic plural has the six Arabic quantities; arrays have the same length.
- No hard-coded user-facing text in Kotlin UI code: Text("..."), contentDescription = "...",
  label/title/text = "..." with letters in them.
- Glossary rules that can be checked mechanically: never the misspelt Arabic product name,
  never الأسرة for family.
"""
import re
import xml.etree.ElementTree as ET

from common import ROOT, finish, read_text, rel, tracked_files

EN = ROOT / "androidApp/src/main/res/values/strings.xml"
AR = ROOT / "androidApp/src/main/res/values-ar/strings.xml"
ARABIC_QUANTITIES = {"zero", "one", "two", "few", "many", "other"}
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
            out[name] = {i.get("quantity") for i in el}
        elif el.tag == "string-array":
            out[name] = len(list(el))
        else:
            out[name] = el.text or ""
    return out


def main() -> None:
    problems: list[str] = []
    en, ar = catalogue(EN), catalogue(AR)
    for k in sorted(en.keys() - ar.keys()):
        problems.append(f"missing in Arabic: {k}")
    for k in sorted(ar.keys() - en.keys()):
        problems.append(f"missing in English: {k}")
    for k in en.keys() & ar.keys():
        if k.startswith("plurals:") and ar[k] != ARABIC_QUANTITIES:
            problems.append(f"{k}: Arabic plural needs zero, one, two, few, many and other")
        if k.startswith("string-array:") and en[k] != ar[k]:
            problems.append(f"{k}: arrays differ in length")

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
