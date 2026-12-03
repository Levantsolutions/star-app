# Translation plan

Languages at launch: English and Arabic (docs/PROMPT.md section 12). French joins when the
platform's French catalogue exists. Untranslated strings stay in English; nothing is
machine-translated silently.

## Status

| Catalogue | State | Next step |
|---|---|---|
| English, `androidApp/src/main/res/values/strings.xml` | Written for M1 screens. Provisional | Align every key with the platform's `messages/en.json` |
| Arabic, `androidApp/src/main/res/values-ar/strings.xml` | Written for M1 screens, all six plural forms. Provisional | Align with `messages/ar.json` and `docs/i18n/GLOSSARY-ar.md`; native-speaker review |
| French | Not started | Waits for the platform catalogue |

## Glossary rules applied

- Product name: ستاريوكيشن (never the misspelt form). The Latin lockup is never translated or mirrored.
- Family: العائلة, never الأسرة. Download: تحميل. Export: تصدير.
- One person of unknown gender is addressed with plural forms.
- The strings gate checks key parity, Arabic plural forms and the two forbidden words.

## Strings that stay in English on purpose

- `app_name` (STARUCATION) and `badge_overflow` (99+): marked `translatable="false"`.
- "Powered by LDS": brand endorsement, kept as artwork text in both languages.

## Open questions for the glossary owner

- Role names: ولي الأمر for guardian, عضو مجلس الإدارة for board member.
- Theme names: كلاسيكي، محيطي، برقوقي، رمادي داكن.
- Safeguarding wording: "الإبلاغ عن مخاوف" for "Raise a concern".
