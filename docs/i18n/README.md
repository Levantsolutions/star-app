# The app's glossaries

These are the STARUCATION mobile app's glossaries: the key terms the app's catalogues
(`androidApp/src/main/res/values*/strings.xml`) use in its four languages. They are not the website's or the platform's
glossaries. The strings gate checks the rules that can be checked mechanically.

**Arabic has one source:** the platform repository's `docs/i18n/GLOSSARY-ar.md`. This repo's
[GLOSSARY-ar.md](GLOSSARY-ar.md) only lists the terms the app uses and points there. Where the two differ, the
platform's file wins and the app follows it in the next pull request. A new Arabic term is proposed in the platform's
file first, never added here alone.

| Language | File | Status |
|---|---|---|
| English | the source; no glossary file | Owner review of app-only strings |
| Arabic | [GLOSSARY-ar.md](GLOSSARY-ar.md), the app's terms; source: the platform repository's `docs/i18n/GLOSSARY-ar.md` | Draft, needs native review |
| French | [GLOSSARY-fr.md](GLOSSARY-fr.md) | Draft, needs native review |
| German | [GLOSSARY-de.md](GLOSSARY-de.md) | Draft, needs native review |

The French and German catalogues and glossaries were drafted with an AI assistant (Claude) during development and
have not yet been read by a native speaker. They are complete, use the formal register, and are checked by the strings
gate (every key, plural forms, placeholders, no informal "you").

**Nothing ships to a store until a native speaker has reviewed Arabic, French and German.** That review is on the
owner's list before release signing.

## Native-review list

Points a native reviewer should settle, on top of reading every string:

| Language | Key | Now | Note |
|---|---|---|---|
| French | `tab_timetable` (bottom-bar tab) | Horaires | Emploi du temps is the usual school term; check a shorter fit with a native reviewer. "Emploi du temps" did not fit one tab label (the clipped-label test). The screen title stays "Emploi du temps". |
| French | role names | Enseignant, Responsable légal, Chef d'établissement | Masculine generic for now; inclusive forms to decide. |
| German | `role_student` | Schüler/in | Slash form for now; "Schülerin oder Schüler" or another form to decide. |
| Arabic | all | | Against the platform's `docs/i18n/GLOSSARY-ar.md`, the single source. |

Rules for every language:

- STARUCATION and "Powered by LDS" stay in Latin script and are not translated in the interface.
- School data (names, titles, categories, messages) is shown as the school wrote it, never translated by the app.
- Digits are Western (0 to 9) in all four languages.
- Dates use the month as a word: "7 Dec 2026", "7 déc. 2026", "7. Dez. 2026", "7 ديسمبر 2026".
