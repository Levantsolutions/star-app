#!/usr/bin/env python3
"""Generates the iOS app's wording catalogue from the Android one (D-342; docs/IOS.md section 1.4, "Wording").

Android's res/values*/strings.xml (English, Arabic, French and German, as docs/IOS.md 1.4 says) stay the one source.
This writes iosApp/StarApp/Localizable.xcstrings, Xcode's string catalogue, from them (do not edit it by hand):
  - a string is a key of the same name; a plural is a key with a plural variation, every quantity Android has kept
    (Arabic's six: zero, one, two, few, many, other); a string array is one key per item, `name.0`, `name.1`, ...;
  - Android's format arguments become Apple's, the position kept: `%s` and `%1$s` become `%@` and `%1$@`, `%d` and
    `%1$d` become `%lld` and `%1$lld`, `%f` stays, `%%` stays; the date templates `{d}`, `{m}`, `{y}` stay as they are;
  - an entry Android marks translatable="false" holds its English value in every language, marked not to translate
    (so no language shows the key);
Entries are read as aapt2 reads them (aapt_text): inline markup read through, Android's escapes read, an unescaped `"`
quoting a span and taken out, and outside quotes every run of white space one space and the ends trimmed, so `", "`
is a comma and a space, as the Android app shows it. --check reads the XML and the catalogue as the git index holds
them, as the gates do (D-270), so a catalogue staged out of step with the XML fails.

Usage:
  python3 -I scripts/strings/generate_ios_strings.py          # write the catalogue
  python3 -I scripts/strings/generate_ios_strings.py --check  # fail if it is out of date (the strings gate runs this)
"""
import json
import pathlib
import re
import sys
import xml.etree.ElementTree as ET

ROOT = pathlib.Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts/gates"))
from common import read_bytes  # noqa: E402  (the gates' reader of the index's copy, D-270)

RES = ROOT / "androidApp/src/main/res"
SOURCES = {"en": RES / "values/strings.xml", "ar": RES / "values-ar/strings.xml", "fr": RES / "values-fr/strings.xml",
           "de": RES / "values-de/strings.xml"}
CATALOGUE = ROOT / "iosApp/StarApp/Localizable.xcstrings"
ARABIC_FORMS = ("zero", "one", "two", "few", "many", "other")
_FORMAT = re.compile(r"%%|%(\d+\$)?([sdf])|%")


def ios_format(text: str) -> str:
    """[text] with Android's format arguments written as Apple's, each in its place (a `%` that is none fails)."""
    def one(m):
        if m.group(0) == "%%":
            return "%%"
        if not m.group(2):
            raise ValueError(f"a % that is no format argument in {text!r}")
        return "%" + (m.group(1) or "") + {"s": "@", "d": "lld", "f": "f"}[m.group(2)]
    return _FORMAT.sub(one, text)


_SPACE = " \t\n\r"


def aapt_text(el) -> str:
    """[el]'s text as aapt2 compiles it (H1 of the I7c review): inline markup read through; `\\uXXXX`, `\\n` and
    `\\t` read, and a backslash before any other character keeps that character (`\\'`, `\\"`, `\\@`); an unescaped `"`
    opens or closes a quoted span and is taken out; outside quotes, a run of white space is one space, and white space
    at either end is dropped. An escaped or quoted character is kept as it is."""
    raw = "".join(el.itertext())
    kept, quoted, i = [], False, 0  # kept: (character, protected)
    while i < len(raw):
        c = raw[i]
        if c == "\\" and i + 1 < len(raw):
            e = raw[i + 1]
            if e == "u" and re.fullmatch(r"[0-9A-Fa-f]{4}", raw[i + 2:i + 6]):
                kept.append((chr(int(raw[i + 2:i + 6], 16)), True))
                i += 6
                continue
            kept.append(({"n": "\n", "t": "\t"}.get(e, e), True))
            i += 2
            continue
        if c == '"':
            quoted = not quoted
        elif c in _SPACE and not quoted:
            if not kept or kept[-1] != (" ", False):
                kept.append((" ", False))
        else:
            kept.append((c, quoted))
        i += 1
    while kept and kept[0] == (" ", False):
        kept.pop(0)
    while kept and kept[-1] == (" ", False):
        kept.pop()
    return "".join(c for c, _ in kept)


def entries(path: pathlib.Path, data: bytes | None = None) -> dict:
    """Every entry of one strings.xml ([data], or the file on disk), as (kind, value, translatable): a string, a
    plural's quantities or an array."""
    out = {}
    for el in ET.fromstring(data if data is not None else path.read_bytes()):
        name = el.get("name")
        if name in out:
            raise ValueError(f"{path}: {name} twice")
        keep = el.get("translatable") != "false"
        if el.tag == "string":
            out[name] = ("string", aapt_text(el), keep)
        elif el.tag == "plurals":
            out[name] = ("plural", {i.get("quantity"): aapt_text(i) for i in el}, keep)
        elif el.tag == "string-array":
            out[name] = ("array", [aapt_text(i) for i in el], keep)
        else:
            raise ValueError(f"{path}: {el.tag} {name} is a kind the catalogue cannot hold")
    return out


def unit(text: str) -> dict:
    return {"stringUnit": {"state": "translated", "value": ios_format(text)}}


def render(sources: dict | None = None) -> str:
    """The catalogue's text from [sources] (language: entries), as Xcode writes it: keys sorted, two-space indent."""
    sources = sources if sources is not None else {lang: entries(path) for lang, path in SOURCES.items()}
    english = sources["en"]
    strings = {}

    def put(key, lang, value):
        if key in strings and lang in strings[key].get("localizations", {}):
            raise ValueError(f"{key} is two entries (an array's item and a string?)")
        strings.setdefault(key, {"extractionState": "manual", "localizations": {}})["localizations"][lang] = value

    for name, (kind, _, keep) in english.items():
        for lang, found in sources.items():
            if not keep:  # English's value in every language (M3 of the I7c review), marked not to translate
                found = english
            if name not in found:
                raise ValueError(f"{name} is in English but not in {lang}")
            got_kind, value, _ = found[name]
            if got_kind != kind:
                raise ValueError(f"{name} is a {kind} in English and a {got_kind} in {lang}")
            if kind == "string":
                put(name, lang, unit(value))
            elif kind == "plural":
                if lang == "ar" and tuple(q for q in ARABIC_FORMS if q in value) != ARABIC_FORMS:
                    raise ValueError(f"{name}: Arabic needs all six plural forms")
                put(name, lang, {"variations": {"plural": {q: unit(t) for q, t in value.items()}}})
            else:
                for i, item in enumerate(value):
                    put(f"{name}.{i}", lang, unit(item))
        if not keep:
            for key in [name] if kind != "array" else [f"{name}.{i}" for i in range(len(english[name][1]))]:
                strings[key]["shouldTranslate"] = False
    for lang, found in sources.items():
        extra = sorted(set(found) - set(english))
        if extra:
            raise ValueError(f"only in {lang}, not in English: {', '.join(extra)}")
    doc = {"sourceLanguage": "en", "strings": strings, "version": "1.0"}
    return json.dumps(doc, ensure_ascii=False, indent=2, sort_keys=True, separators=(",", " : ")) + "\n"


def main() -> int:
    if "--check" in sys.argv:
        # The index's copies (M1 of the I7c review): what a commit holds, as the gates read it.
        held = {lang: read_bytes(path) for lang, path in SOURCES.items()}
        if any(data is None for data in held.values()):
            print("A strings.xml the catalogue is made from is missing")
            return 1
        text = render({lang: entries(path, held[lang]) for lang, path in SOURCES.items()})
        catalogue = read_bytes(CATALOGUE)
        if catalogue is None or catalogue.decode("utf-8", "replace") != text:
            print(f"Out of date: {CATALOGUE.relative_to(ROOT)}. Run scripts/strings/generate_ios_strings.py")
            return 1
        return 0
    text = render()
    CATALOGUE.write_text(text, encoding="utf-8")
    print("Wording catalogue generated.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
