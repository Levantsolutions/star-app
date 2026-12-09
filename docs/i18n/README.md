# Glossaries

The key product terms in the app's four languages, kept here so the website and other STARUCATION products can use
the same words. The app's catalogues (`androidApp/src/main/res/values*/strings.xml`) follow them; the strings gate
checks the rules that can be checked mechanically.

| Language | File | Status |
|---|---|---|
| English | the source; no glossary file | Owner review of app-only strings |
| Arabic | [GLOSSARY-ar.md](GLOSSARY-ar.md) | Draft, needs native review |
| French | [GLOSSARY-fr.md](GLOSSARY-fr.md) | Draft, needs native review |
| German | [GLOSSARY-de.md](GLOSSARY-de.md) | Draft, needs native review |

The French and German catalogues and glossaries were drafted with an AI assistant (Claude) during development and
have not yet been read by a native speaker. They are complete, use the formal register, and are checked by the strings
gate (every key, plural forms, placeholders, no informal "you"), but a native review comes before any store release.

Rules for every language:

- STARUCATION and "Powered by LDS" stay in Latin script and are not translated in the interface.
- School data (names, titles, categories, messages) is shown as the school wrote it, never translated by the app.
- Digits are Western (0 to 9) in all four languages.
- Dates use the month as a word: "7 Dec 2026", "7 déc. 2026", "7. Dez. 2026", "7 ديسمبر 2026".
