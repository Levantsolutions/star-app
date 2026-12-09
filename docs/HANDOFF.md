# Handoff

Updated 2026-12-04 (fourth session). Start every session here (docs/PROMPT.md 22). The demo list below takes it past 80 lines, at the owner's request.

## Current work

- PR #1 (M0 foundations, M1 Android shell, demo mode) merged into `main` on 2026-12-04 (squash).
- Since then, one PR at a time with CI green: #5 Dev APK takes the Dev host as a run input (D-048); #6 documents to sign (journey 14.1); #7 fees and receipt (14.2); #8 approvals inbox (14.6). All three journeys work in demo mode; real mode answers "not available" until the platform opens those routes to the app (APIS-NEEDED #1, #9).
- PR #2 (fonts from google/fonts, pinned by commit and SHA-256, no token; D-047) merged. Import fonts run 1 pushed `fonts/import-1`; its PR #3 merged, so the app now ships the three fonts.
- No direct commits to `main` (D-036). Nothing runs on the owner's computer (D-041), and Claude does all GitHub work (D-047): PRs one at a time, CI green before each merge.
- star-app is public (D-045). Its docs name platform features, not platform internals; details of the platform and of planned work are kept with the platform team.
- Fonts: only Plus Jakarta Sans, Nunito and Noto Sans Arabic are bundled, original files from google/fonts, all OFL 1.1 without a Reserved Font Name. Playfair Display (reserved name) and Cinzel are not bundled (D-043).

## Blockers

- **App-config keys are not published yet.** The platform does not publish the public verification keys for the signed app config yet (APIS-NEEDED #15). Until it does, the nightly update stays off in every build and release builds cannot be made (the build refuses an empty `STARUCATION_CONFIG_KEYS`). This is not an owner step.
- **Dev is closed to the app at its edge, on purpose.** Dev has login protection at its edge, so every real-mode call from a Dev build is refused there; the app shows "Can't reach the school service. Try again later." Testing against Dev waits for APIS-NEEDED #18; the protection stays on. Demo mode is the way to test until then.
- **Native sign-in is available only on Dev.** Release builds cannot sign in until the platform switches it on for those environments (APIS-NEEDED #4).

## Checks

| Check | Result |
|---|---|
| Shared core tests (78) via `scripts/local-core/run-core-tests.sh` | Executed, all pass |
| Gates: name, palette, strings, no-AI, privacy, CI | Executed, all pass |
| Gradle build, detekt, Android lint, unit tests, merged-manifest permissions | PR #1 CI |
| Import fonts workflow | Executed on `main` (run 1): both jobs passed; its fonts PR #3 passed CI and is merged |
| Dev APK workflow | Executed on `main` with the Dev host as input (run of 2026-12-04): built, host checked inside the APK and masked in the log; artifact kept 1 day |
| Device runs, Compose UI tests, accessibility, Arabic and 200% text | Not executed |

## Waiting on others

- Platform: APIS-NEEDED #4, #15 and #18 first, then the rest of the list.
- Owner: when native sign-in opens beyond Dev, students on the app, session renewal.

## Known limits of this session's GitHub access

Not owner steps; the work is arranged so nothing depends on them (D-047, D-048).

| Action | GitHub's answer |
|---|---|
| Repository secrets and variables (create, read, delete) | "Access to this GitHub Actions path is not permitted through this proxy." (HTTP 403) |
| Actions permissions (read or change) | "Access to this GitHub Actions path is not permitted through this proxy." (HTTP 403) |
| Deleting a branch through the API | "Write access to this GitHub API path is not permitted through this proxy." (HTTP 403). Merged branches stay; they are harmless |
| GraphQL (used by `gh pr create`) | "GitHub GraphQL is not available from Claude Code sessions". PRs are opened through the REST API instead |

## Demo data: the platform's set and what the app adds

The copy in `shared/demo/platform/` is the platform's demo generator output from platform `main` at c6d4e99, anchor day 2026-12-07; re-checked on 2026-12-04. Taken as is (the demo teacher's classes and pupils too, for the attendance register): the three schools (Starucation River School, CAD, English; Starucation Lycée, EUR, French; مدرسة ستاريوكيشن العربية, QAR, Arabic), principal, office, teachers, families, pupils, classes, subjects, timetable, announcements, messages and invoices. The guardian is the platform's third family, the student its first child, the teacher that child's class teacher.

Added by the app only (`scripts/demo/build_demo_dataset.py`, `EXTRA`), per school in its data language (English / French / Arabic):

| Record | For | Values |
|---|---|---|
| Vice principal persona | `{school}-vice` | Ms Laila Brennan / Mme Claire Vasseur / أ. سامر الحداد |
| Board member persona | `{school}-board` | Mr Owen Hartley / M. Henri Lacombe / د. منى العطار |
| Guardian and student persona ids | `{school}-guardian`, `{school}-student` | Names from the platform family; ids are the app's |
| Homework, 3 per child of the guardian (due in days, subject) | each child | Reading log, chapter 4 (1, English); Fractions practice sheet (2, Mathematics); Plant cell diagram (4, Science) / Exercices 4 à 9, page 52 (1, Mathématiques); Lecture du chapitre 3 (3, Français); Préparer un exposé de deux minutes sur les volcans (5, Sciences) / حل تمارين الكسور، صفحة 22 (1, الرياضيات); كتابة فقرة عن فصل الشتاء (2, اللغة العربية); رسم دورة الماء في الطبيعة (6, العلوم). Each subject is one the child has on the timetable (the builder checks) |
| Signature request, due in 3 days | first child | Museum trip consent / Autorisation de sortie au musée / إذن رحلة إلى المتحف |
| Form, due in 10 days | guardian | Dietary needs update / Fiche d'urgence / تحديث بيانات التواصل مع العائلة |
| Signature request, due in 5 days | teacher, office | Cleaning services agreement / Contrat d'entretien des locaux / عقد صيانة المختبر |
| Expense claims (minor units, category, days ago) | teacher, office | Science club materials 4250 submitted, Classroom materials, 3; Train fare, teacher training 1890 approved, Travel, 12 / Matériel de laboratoire 12990 submitted, Matériel pédagogique, 4 / مستلزمات نادي العلوم 35750 submitted, مستلزمات صفية, 2 |
| Expense categories, 5 per school | every staff role | the platform's five: Classroom materials, Travel, Training, Events, Equipment / Matériel pédagogique, Déplacements, Formation, Événements, Équipement / مستلزمات صفية، سفر وتنقل، تدريب، فعاليات، معدات |
| Leave (starts in days, length, status) | teacher, office | Training day +9, 1, approved; Personal leave +21, 2, pending / Formation +12, 2, pending / إجازة تدريب +7, 1, approved |
| Approvals, 3 each | principal, vice principal, board, office | the first expense claim, from the teacher; leave "Personal leave, 2 days" / "Formation, 2 jours" / "إجازة تدريب، يوم واحد", from the office; the staff signature request, from the office |

Derived from platform records, not new: lesson times (periods 1 to 5: 08:30, 09:25, 10:30, 11:25, 13:00, 45 minutes each); announcements as notifications for every persona, the newest two unread; messages to their addressees, unread if under 120 hours old; the guardian's invoice as its outstanding amount; themes (River and the Arabic school Classic navy, Lycée Ocean).

## Next items, in order

0. Owner steps after Step A (four languages, D-068): Step B layout and polish, Step C colour refresh, Step D artwork, one PR each. Device test for the language switch: on Android 13 or later, More > Language changes the app at once and the phone's Settings > Apps > STARUCATION > Language shows the same choice; "Same as phone" follows the phone again. On Android 12 or earlier, the choice survives closing the app. Native review of the Arabic, French and German catalogues before the store release (docs/i18n).
1. Every demo journey is built. 14.7 raise a safeguarding concern (D-065) has had two independent reviews and two re-checks, recorded in PR #22. On the owner's device test list before the store release: hardware Ctrl+C, Ctrl+X and Shift+Delete with a Bluetooth keyboard, TalkBack copy and cut, and, on an Android 14 phone, that locking the phone while the app is in the background clears an unsent concern, once with nothing playing and once with music playing (the known limit in D-065) (the unit-test setup can't exercise these); its real mode waits for the platform's concern route (CONCERN-INTAKE-1, then the mobile contract). Done in demo: 14.4 attendance, 14.3 homework with a photo (D-062, D-063), 14.5 expense claim with a receipt photo (D-064); their real mode waits for the platform's routes. 14.8 is removed from the plan (D-049).
2. Settings, About: an "Open-source licences" page showing the bundled font licences (they ship in the app's assets today).
3. Contract test comparing `ContractV1.routes` with the platform's machine-readable contract.
4. Capability-driven screens as the platform ships them.
5. The next security controls from the brief (sections 11 and 18), as the screens that need them arrive.
