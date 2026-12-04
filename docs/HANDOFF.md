# Handoff

Updated 2026-12-04 (third session). Start every session here (docs/PROMPT.md 22). The demo list below takes it past 80 lines, at the owner's request.

## Current work

- PR #1, branch `feat/m0-m1-foundations`: M0 foundations, M1 Android shell, demo mode, owner review items of 2026-12-04.
- No direct commits to `main` (D-036). Nothing runs on the owner's computer (D-041): fonts and Dev builds are GitHub Actions jobs.
- star-app is private from 2026-12-04 (D-042): Actions minutes and artifact storage count against the plan; costs in docs/RUNBOOK.md.
- Fonts: only Plus Jakarta Sans, Nunito and Noto Sans Arabic are bundled, all OFL 1.1 without a Reserved Font Name. Playfair Display (reserved name) and Cinzel are not bundled (D-043).
- The earlier assumptions were replaced with the platform's contract, wording, glossary, fonts and demo data in the second session (D-033 to D-040).

## Blockers

- **App-config keys do not exist yet.** The platform's key export is part of MOBILE-API-2 (platform PR #770, not merged). Until it lands there are no public verification keys to pin, so the nightly update stays off in every build and release builds cannot be made (the build refuses an empty `STARUCATION_CONFIG_KEYS`). This is not an owner step.
- **Dev is closed to the app at the edge.** Dev sits behind Netlify team login protection on purpose, so every real-mode call from a Dev build (sign-in, `/api/v1/mobile/*`, app config) is refused at the edge with 401, which the app shows as the generic sign-in refusal. Real-mode Dev testing waits for the platform's answer to APIS-NEEDED #18; the protection stays on. Demo mode is the way to test until then.
- **Native sign-in exists only on Dev.** The platform has no setting for it today (APIS-NEEDED #4). Release builds cannot sign in until the requested Control Plane switch exists and is on.

## Checks

| Check | Result |
|---|---|
| Shared core tests (66) via `scripts/local-core/run-core-tests.sh` | Executed, all pass |
| Gates: name, palette, strings, no-AI, privacy, CI | Executed, all pass |
| Gradle build, detekt, Android lint, unit tests, merged-manifest permissions | PR #1 CI |
| Import fonts and Dev APK workflows | Not executed: manual, need the settings in docs/RUNBOOK.md and the workflows on `main` |
| Device runs, Compose UI tests, accessibility, Arabic and 200% text | Not executed |

## Waiting on others

- Platform: MOBILE-API-2 (PR #770) with the key export, feature key list, `sig` encoding, `brand` shape, `env` names, demo path (APIS-NEEDED #2, #15); the Control Plane switch (APIS-NEEDED #4); a Dev access path behind Netlify protection (APIS-NEEDED #18).
- Owner: GitHub settings in docs/RUNBOOK.md; Q0 (when native sign-in opens beyond Dev), Q4 (students), Q6 (renewal).

## Demo data: the platform's set and what the app adds

The copy in `shared/demo/platform/` is `buildDemoDataset` from platform `main` at c6d4e99 (PR #769 merged), anchor day 2026-12-07; re-checked 2026-12-04, identical to the PR #769 head it replaced. Taken as is: the three schools (Starucation River School, CAD, English; Starucation Lycée, EUR, French; مدرسة ستاريوكيشن العربية, QAR, Arabic), principal, office, teachers, families, pupils, classes, subjects, timetable, announcements, messages and invoices. The guardian is the platform's third family, the student its first child, the teacher that child's class teacher.

Added by the app only (`scripts/demo/build_demo_dataset.py`, `EXTRA`), per school in its data language (English / French / Arabic):

| Record | For | Values |
|---|---|---|
| Vice principal persona | `{school}-vice` | Ms Laila Brennan / Mme Claire Vasseur / أ. سامر الحداد |
| Board member persona | `{school}-board` | Mr Owen Hartley / M. Henri Lacombe / د. منى العطار |
| Guardian and student persona ids | `{school}-guardian`, `{school}-student` | Names from the platform family; ids are the app's |
| Homework, 3 per child of the guardian (due in days) | each child | Reading log, chapter 4 (1); Fractions practice sheet (2); Plant cell diagram (4) / Exercices 4 à 9, page 52 (1); Lecture du chapitre 3 (3); Préparer un exposé de deux minutes (5) / حل تمارين الكسور، صفحة 22 (1); كتابة فقرة عن فصل الشتاء (2); رسم دورة الماء في الطبيعة (6). Subject: the child's first, second and third timetable lessons |
| Signature request, due in 3 days | first child | Museum trip consent / Autorisation de sortie au musée / إذن رحلة إلى المتحف |
| Form, due in 10 days | guardian | Dietary needs update / Fiche d'urgence / تحديث بيانات التواصل مع العائلة |
| Signature request, due in 5 days | teacher, office | Cleaning services agreement / Contrat d'entretien des locaux / عقد صيانة المختبر |
| Expense claims (minor units) | teacher, office | Science club materials 4250 submitted, Train fare, teacher training 1890 approved / Matériel de laboratoire 12990 submitted / مستلزمات نادي العلوم 35750 submitted |
| Leave (starts in days, length, status) | teacher, office | Training day +9, 1, approved; Personal leave +21, 2, pending / Formation +12, 2, pending / إجازة تدريب +7, 1, approved |
| Approvals, 3 each | principal, vice principal, board, office | the first expense claim, from the teacher; leave "Personal leave, 2 days" / "Formation, 2 jours" / "إجازة تدريب، يوم واحد", from the office; the staff signature request, from the office |

Derived from platform records, not new: lesson times (periods 1 to 5: 08:30, 09:25, 10:30, 11:25, 13:00, 45 minutes each); announcements as notifications for every persona, the newest two unread; messages to their addressees, unread if under 120 hours old; the guardian's invoice as its outstanding amount; themes (River and the Arabic school Classic navy, Lycée Ocean).

## Next items, in order

1. Owner merges PR #1, sets the GitHub settings, runs "Import fonts", then marks its PR ready.
2. Contract test comparing `ContractV1.routes` with the platform's openapi.yaml.
3. Step 1.1 screens as the platform ships it: capabilities, step-up, notification routes.
4. Demo screens for the section 14 journeys on `DemoSource`.
5. Offline cache (section 18), rooted-device warning, FLAG_SECURE helper.
6. Settings, About: an "Open-source licences" page showing the bundled font licences (they ship in the app's assets today).
