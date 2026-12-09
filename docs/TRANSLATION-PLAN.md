# Translation plan

Languages: English, Arabic, French and German (owner decision of 2026-12-09, D-068). The app follows the
phone's language, with a choice under More > Language. Every key exists in all four catalogues: the strings gate
and Android lint fail on a missing one. The key terms per language are in `docs/i18n/`. The French and German
catalogues were drafted with an AI assistant and are marked as drafts until a native speaker has read them; when the
platform's own French or German catalogue exists, its words replace these.

## Status

| Catalogue | State | Next step |
|---|---|---|
| English, `androidApp/src/main/res/values/strings.xml` | Uses the platform's English wording catalogue where it has the same text (sign-in errors, notifications, themes, roles, menu labels) | Owner review of the app-only strings |
| Arabic, `androidApp/src/main/res/values-ar/strings.xml` | Checked string by string against the platform's Arabic glossary and catalogue on 2026-12-03, and the new strings on 2026-12-04; all six plural forms; glossary in `docs/i18n/GLOSSARY-ar.md` | **Draft, needs native review** |
| French, `androidApp/src/main/res/values-fr/strings.xml` | Complete; formal "vous"; plurals one, many and other; glossary in `docs/i18n/GLOSSARY-fr.md` | **Draft, needs native review** |
| German, `androidApp/src/main/res/values-de/strings.xml` | Complete; formal "Sie"; plurals one and other; long words checked for clipping; glossary in `docs/i18n/GLOSSARY-de.md` | **Draft, needs native review** |

## Glossary rules applied

- Modern Standard Arabic; buttons as verbal nouns (تسجيل الدخول، متابعة، إلغاء).
- Gender-free forms where they fit, otherwise the generic masculine, replacing the plural address of the first draft.
- Western digits 0 to 9 (platform rule); the demo dataset's Arabic room numbers use them too.
- Family is العائلة; the retired word is refused by the strings gate. Download تحميل; Export تصدير.
- Approved terms: مدير المدرسة، نائب مدير المدرسة، عضو مجلس الإدارة، موظف، المعلم، وليّ الأمر، الطالب; الإشعارات، الإعلانات، الجدول الدراسي، الرسوم، النماذج، المستندات، مستندات للتوقيع، فصولي، الحماية، تسجيل الدخول بخطوتين، رمز الاسترداد.
- Themes as the platform's catalogue: الكحلي الكلاسيكي، المحيط، البرقوقي، الجرافيت.
- STARUCATION and "Powered by LDS" stay in Latin script in the interface; the Arabic product name is ستاريوكيشن, as in the demo school مدرسة ستاريوكيشن العربية.

## Strings that stay untranslated on purpose

`app_name`, `powered_by`, `badge_overflow`, `two_parts` and the language names `language_en`, `language_ar`,
`language_fr`, `language_de` are `translatable="false"`: each language is named in itself on the Language screen.

## App-only terms for the glossary owner

- الاعتمادات for "Approvals" (from اعتماد).
- الإبلاغ عن مخاوف for "Raise a concern".
- ملفي الوظيفي for "My work profile".
- بخصوص %1$s for "For <child>" on a document a guardian signs for a child.
- Approvals: طلب إجازة ("Leave request"), لا يوجد ما ينتظر اعتمادك, رفض هذا الطلب؟ and يُبلَّغ مقدّم الطلب برفضه; the glossary's اعتماد، رفض، معتمد، مرفوض، مطالبة مصروفات and التوقيع are used as listed.
- Homework and photos: التسليم بصورة، تسليم، التقاط صورة، اختيار صورة، استخدام صورة أخرى، الصورة المراد إرسالها and the unreadable-photo message (verbal nouns for buttons); سُلّم and the empty line are the platform's.
- Fees: لا توجد رسوم مستحقة ("No fees are due."), the demo payment notice, and the receipt line, built from the platform's دُفع and إيصال.
