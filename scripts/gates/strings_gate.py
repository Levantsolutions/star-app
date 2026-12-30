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
  never الأسرة for family (in its ordinary forms: marks, hamza, article and clitics read, D-270); Western digits only in Arabic (no ٠-٩); "download" is تحميل (never تنزيل) and "export"
  is تصدير wherever English says so.
- A translation identical to English (with words in it) must be listed in config/strings-same-as-english.txt with a
  reason (a cognate, the wordmark), so an untranslated copy cannot slip in; a stale entry fails too.
"""
import bisect
import re
import sys
import unicodedata
import xml.etree.ElementTree as ET

from child_safety_gate import code_only, strings_blanked
from common import android_text, shown_resources, ROOT, decoded, finish, read_bytes, read_text, rel, settings_modules, shipped_source, templates_joined, tracked_files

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
    "French": re.compile(r"\b(?:tu|toi|ton|ta|tes|te)\b|\bt['’]", re.IGNORECASE),
    "German": re.compile(r"\b(?:du|dich|dir|dein|deine|deinen|deinem|deiner|deines)\b", re.IGNORECASE),
}
HARD_CODED = re.compile(r'''(?:\bText\(\s*|contentDescription\s*=\s*|\b(?:label|title|text|placeholder)\s*=\s*)"([^"]*\p{L}[^"]*)"'''
                        .replace(r"\p{L}", r"[^\W\d_]"))
# D-243: the same openers read by the shared reader, so a `//` in a string, a raw string or a string on the next line
# no longer hides the text; the string must open in code.
HARD_CODED_OPEN = re.compile(r'''(?:\bText\(\s*|contentDescription\s*=\s*|\b(?:label|title|text|placeholder)\s*=\s*)("""|")''')
LETTER = re.compile(r"[^\W\d_]")
SAME_AS_ENGLISH = ROOT / "config/strings-same-as-english.txt"
EASTERN_DIGITS = re.compile(r"[\u0660-\u0669\u06F0-\u06F9]")
WORDS = re.compile(r"[A-Za-z]{3}")
# English word -> the Arabic glossary word it must be, and the words that must not stand for it.
AR_GLOSSARY = {r"\bdownload": ("تحميل", ("تنزيل",)), r"\bexport": ("تصدير", ())}
FORBIDDEN_AR = {"ستاريكيشن": "Arabic product name is ستاريوكيشن", "الأسرة": "use العائلة for family"}
# D-270 (F7): Arabic is read as a reader sees it: harakat, tanween, shadda, sukun, the dagger alif (U+064B to U+065F,
# U+0670) and the tatweel (U+0640) removed; أ إ آ ٱ read as ا; presentation forms folded (NFKC).
_AR_MARKS = re.compile("[\u064b-\u065f\u0670\u0640]")
_AR_LETTER = "\u0621-\u063a\u0641-\u064a\u0671-\u06d3"
# The retired word for family in its ordinary forms, as a whole word: with or without the article; after و or ف,
# then ب، ك or ل (لل for ل with the article); and with its ending, ة alone or ت with a possessive or the dual
# (أسرتي، أسرتهم، أسرتان). The bare plural (أسر، الأسر) is the glossary owner's call (D-270), so it is not here.
_RETIRED_FAMILY = re.compile(f"(?<![{_AR_LETTER}])[وف]?(?:[بكل]?ال|لل|[بكل])?اسر"
                             f"(?:ة|ت(?:ي|ك|كم|كما|كن|ه|ها|هم|هما|هن|نا|ان|ين|ا))(?![{_AR_LETTER}])")


def arabic_read(text: str) -> str:
    """[text] with its Arabic read as letters only (D-270, F7): see _AR_MARKS."""
    text = unicodedata.normalize("NFD", unicodedata.normalize("NFKC", text))
    return unicodedata.normalize("NFC", _AR_MARKS.sub("", text)).replace("\u0671", "\u0627")


def forbidden_arabic(text: str) -> list[tuple[str, str]]:
    """Each forbidden Arabic word in [text] (D-270, F7): the misspelt product name inside any word, and the retired word
    for family in any of its ordinary forms; read as written and with Arabic's marks removed."""
    read = arabic_read(text)
    out = [(w, why) for w, why in FORBIDDEN_AR.items() if w in text or arabic_read(w) in read]
    if "الأسرة" not in (w for w, _ in out) and _RETIRED_FAMILY.search(read):
        out.append(("الأسرة", FORBIDDEN_AR["الأسرة"]))
    return out


def catalogue(path):
    root = ET.fromstring(read_bytes(path))  # the index's copy (D-270)
    out = {}
    for el in root:
        if el.get("translatable") == "false":
            continue
        name = f"{el.tag}:{el.get('name')}"
        if el.tag == "plurals":
            out[name] = {i.get("quantity"): android_text(i) for i in el}
        elif el.tag == "string-array":
            out[name] = [android_text(i) for i in el]
        else:
            out[name] = android_text(el)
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


def texts_of(value) -> list[str]:
    return list(value.values()) if isinstance(value, dict) else value if isinstance(value, list) else [value]


def same_as_english(en: dict, tr: dict) -> set[str]:
    """Keys whose translation repeats English word for word (with words in it, not only placeholders or numbers)."""
    out = set()
    for k in en.keys() & tr.keys():
        a, b = en[k], tr[k]
        if isinstance(a, dict):
            pairs = [(a.get(q, a.get("other", "")), t) for q, t in b.items()]
        elif isinstance(a, list):
            pairs = list(zip(a, b))
        else:
            pairs = [(a, b)]
        if any(x == y and WORDS.search(y) for x, y in pairs):
            out.add(k.split(":", 1)[1])
    return out


def arabic_problems(en: dict, ar: dict) -> list[str]:
    out = []
    for k in sorted(en.keys() & ar.keys()):
        english = " ".join(texts_of(en[k]))
        arabic = " ".join(texts_of(ar[k]))
        if EASTERN_DIGITS.search(arabic):
            out.append(f"Arabic {k}: Eastern Arabic digits; the app writes Western digits")
        for pattern, (word, never) in AR_GLOSSARY.items():
            if re.search(pattern, english, re.IGNORECASE) and word not in arabic:
                out.append(f"Arabic {k}: English says {pattern[2:]}; the glossary word is {word}")
            out += [f"Arabic {k}: {bad} is not the glossary word; use {word}" for bad in never if bad in arabic]
    return out


def hard_coded_lines(text: str) -> list[int]:
    """The lines where Kotlin [text] gives UI text a string literal with letters in it (D-243): read by the shared
    reader, comments blanked and the literal found whole, also a raw string or one that opens on the next line. With the
    line rule kept beside it (a line cut at its first `//`), so the reader can only add lines."""
    code = code_only(text)
    plain = strings_blanked(code)
    lines = set()
    breaks = [i for i, ch in enumerate(code) if ch == "\n"]  # line starts found once (review A10: linear)
    if len(code) == len(text):
        for m in HARD_CODED_OPEN.finditer(plain):
            start, depth, k = m.end(), 0, m.end()
            close = m.group(1)
            while k < len(plain):
                if plain.startswith("${", k):  # an escaped `\$` is blanked in [plain], so this is a template
                    depth, k = depth + 1, k + 2
                    continue
                if depth and plain[k] == "}":
                    depth -= 1
                elif not depth and plain.startswith(close, k):
                    break
                k += 1
            if LETTER.search(code[start:k]):
                lines.add(bisect.bisect_left(breaks, m.start()) + 1)
    for n, line in enumerate(text.splitlines(), 1):
        if HARD_CODED.search(line.split("//")[0]):
            lines.add(n)
    return sorted(lines)


IOS_CATALOGUE_GENERATOR = ROOT / "scripts/strings/generate_ios_strings.py"


def ios_catalogue_problems() -> list[str]:
    """D-342: the generator's --check, so the iOS catalogue and the Android XML never disagree (a stale catalogue, a
    key in one only, an Arabic plural without its six forms or a stray % all fail)."""
    import subprocess
    run = subprocess.run([sys.executable, "-I", str(IOS_CATALOGUE_GENERATOR), "--check"], capture_output=True, text=True)
    if run.returncode != 0:
        why = run.stdout.strip() or (run.stderr.strip().splitlines() or ["the generator failed"])[-1]
        return [f"iOS wording catalogue: {why} (D-342)"]
    return []


def main() -> None:
    problems: list[str] = []
    allowed_same = {}
    for n, line in enumerate((read_text(SAME_AS_ENGLISH) or "").splitlines(), 1):
        if not line.strip() or line.startswith("#"):
            continue
        parts = line.split("|")
        if len(parts) != 3 or not parts[2].strip():
            problems.append(f"config/strings-same-as-english.txt:{n}: needs `language|key|reason`, with a reason")
            continue
        allowed_same[(parts[0].strip(), parts[1].strip())] = n
    en = catalogue(EN)
    for k, v in en.items():
        if k.startswith("plurals:") and set(v) != ENGLISH_QUANTITIES:
            problems.append(f"{k}: English plural needs one and other")
    for language, (path, quantities) in LANGUAGES.items():
        if not path.exists():
            problems.append(f"missing catalogue: {rel(path)}")
            continue
        tr = catalogue(path)
        same = same_as_english(en, tr)
        for key in sorted(same):
            if (language, key) not in allowed_same:
                problems.append(f"{language} {key}: the same as English; translate it, or list it in "
                                f"config/strings-same-as-english.txt with why")
        for (lang, key), n in allowed_same.items():
            if lang == language and key not in same:
                problems.append(f"config/strings-same-as-english.txt:{n}: stale, {language} {key} is no longer the same")
        if language == "Arabic":
            problems += arabic_problems(en, tr)
        for k in sorted(en.keys() - tr.keys()):
            problems.append(f"missing in {language}: {k}")
        for k in sorted(tr.keys() - en.keys()):
            problems.append(f"only in {language}, not in English: {k}")
        for k in sorted(en.keys() & tr.keys()):
            problems.extend(f"{language} {k}: {p}" for p in compare(en[k], tr[k], k, quantities))
            texts = list(tr[k].values()) if isinstance(tr[k], dict) else tr[k] if isinstance(tr[k], list) else [tr[k]]
            if language in INFORMAL and any(INFORMAL[language].search(t) for t in texts):
                problems.append(f"{language} {k}: informal 'you'; use the formal register")

    modules = settings_modules() | {"androidApp", "shared"}  # D-270: every module settings includes, read
    code_roots = tuple(m + "/" for m in sorted(modules)) + ("iosApp/",)
    for path in tracked_files():
        r = rel(path)
        text = read_text(path)
        if text is None:
            continue
        if path.suffix == ".kt" and r.startswith("androidApp/") and shipped_source(r, modules):  # src/debug too (D-270)
            for n in hard_coded_lines(text):
                problems.append(f"{r}:{n}: hard-coded user-facing text; use a string resource")
        if r.startswith(code_roots):
            # What ships is read as the build reads it too (D-243); a test may spell a forbidden word in escapes to
            # check it is absent (DemoDatasetTest).
            shown = decoded(text) if shipped_source(r, modules) else text
            if path.suffix == ".xml" and "/res/values" in r:
                shown += "\n" + shown_resources(text)  # inline markup and aapt2's escapes read (review A8b)
            joined = templates_joined(text)  # templates' constants put in (D-270, F14)
            if joined:
                shown += "\n" + joined + "\n" + decoded(joined)
            for word, why in forbidden_arabic(text if shown == text else text + "\n" + shown):
                problems.append(f"{r}: contains {word} ({why})")

    # D-342: the iOS wording catalogue is the generator's output from these XML files, byte for byte.
    problems += ios_catalogue_problems()
    finish("Strings gate", problems)


if __name__ == "__main__":
    main()
