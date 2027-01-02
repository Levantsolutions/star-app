#!/usr/bin/env python3
"""Builds shared/demo/demo-v1.json, the app's demo file, from the platform's demo dataset.

Input: shared/demo/platform/<school>.json, copied unchanged from the platform's demo generator
(anchor day in SOURCE.txt; the copy step is kept with the platform team's private notes). Everything there comes from the
platform: school names, currencies, zones, people, classes, timetable, invoices, messages and
announcements. Dates become offsets from the anchor day, so the demo never goes stale.

The app shows more than the browser demo does, so this script adds made-up records in the same
style where the platform's dataset has none (docs/PROMPT.md 0.1.3): a vice principal and a board
member, homework, grades, documents to sign, forms, expense claims, leave and approvals. Every name is
invented; the name gate covers this file.

The output is never edited by hand: the demo gate (scripts/gates/demo_gate.py) fails if the committed
file differs by a byte from what this script builds (D-099).

Usage: python3 -I scripts/demo/build_demo_dataset.py
"""
import datetime as dt
import json
import pathlib

ROOT = pathlib.Path(__file__).resolve().parents[2]
SRC = ROOT / "shared" / "demo" / "platform"
OUT = ROOT / "shared" / "demo" / "demo-v1.json"

ALL_MODULES = [
    "today", "notifications", "messages", "announcements", "calendar", "events", "timetable",
    "homework", "attendance", "grades", "documents", "forms", "policies", "signatures",
    "send_for_signature", "fees", "expenses", "expense_approvals", "leave", "hr",
    "safeguarding_raise", "safeguarding_handle", "approvals", "reports", "classes",
]
# Period times for the platform's five-period day.
PERIODS = {1: ("08:30", "09:15"), 2: ("09:25", "10:10"), 3: ("10:30", "11:15"), 4: ("11:25", "12:10"), 5: ("13:00", "13:45")}
THEME = {"river": "classic", "lycee": "ocean", "arabic": "classic"}
# The platform's Lycée keeps English labels until the app has a French catalogue (PROMPT.md); the app has one now
# (values-fr), so the demo shows the Lycée in French. More > Language still changes it.
UI = {"lycee": "fr"}
# The platform's generator pairs some titles with names that do not fit; the app's copy uses a fitting title.
TITLE_FIX = {
    "Mr Amelia Lambert": "Ms Amelia Lambert", "Mr Nora Brooks": "Ms Nora Brooks", "Ms Leo Brooks": "Mr Leo Brooks",
    "Mme Hugo Dupont": "M. Hugo Dupont", "Mme Théo Moreau": "M. Théo Moreau",
}

# Made-up additions, in each school's data language.
EXTRA = {
    "en": {
        "vice": "Ms Laila Brennan", "board": "Mr Owen Hartley",
        "homework": [("Reading log, chapter 4", 1, "English"), ("Fractions practice sheet", 2, "Mathematics"), ("Plant cell diagram", 4, "Science")],
        "sign": "Museum trip consent", "form": "Dietary needs update", "staffSign": "Cleaning services agreement",
        "expense": [("Science club materials", 4250, "submitted", "MAT", 3), ("Train fare, teacher training", 1890, "approved", "TRV", 12)],
        "categories": [("MAT", "Classroom materials"), ("TRV", "Travel"), ("TRN", "Training"), ("EVT", "Events"), ("EQP", "Equipment")],
        "leave": [("Training day", 9, 1, "approved"), ("Personal leave", 21, 2, "pending")],
        "leaveApproval": "Personal leave, 2 days",
        # (task, mark, out of, feedback or None, days ago), for the student; the class is the student's own.
        "grades": [("Spelling test, week 6", 18, 20, "Careful work. Watch the double letters.", 1),
                   ("Times tables quiz", 27, 30, None, 4),
                   ("Weather diary", 8, 10, "Lovely drawings. Add the temperature each day.", 9)],
    },
    "fr": {
        "vice": "Mme Claire Vasseur", "board": "M. Henri Lacombe",
        "homework": [("Exercices 4 à 9, page 52", 1, "Mathématiques"), ("Lecture du chapitre 3", 3, "Français"),
                     ("Préparer un exposé de deux minutes sur les volcans", 5, "Sciences")],
        "sign": "Autorisation de sortie au musée", "form": "Fiche d'urgence", "staffSign": "Contrat d'entretien des locaux",
        "expense": [("Matériel de laboratoire", 12990, "submitted", "MAT", 4)],
        "categories": [("MAT", "Matériel pédagogique"), ("TRV", "Déplacements"), ("TRN", "Formation"), ("EVT", "Événements"), ("EQP", "Équipement")],
        "leave": [("Formation", 12, 2, "pending")],
        "leaveApproval": "Formation, 2 jours",
        "grades": [("Dictée n° 6", 16, 20, "Bon travail. Attention aux accords.", 2),
                   ("Problèmes de division", 14, 20, None, 6)],
    },
    "ar": {
        "vice": "أ. سامر الحداد", "board": "د. منى العطار",
        "homework": [("حل تمارين الكسور، صفحة 22", 1, "الرياضيات"), ("كتابة فقرة عن فصل الشتاء", 2, "اللغة العربية"),
                     ("رسم دورة الماء في الطبيعة", 6, "العلوم")],
        "sign": "إذن رحلة إلى المتحف", "form": "تحديث بيانات التواصل مع العائلة", "staffSign": "عقد صيانة المختبر",
        "expense": [("مستلزمات نادي العلوم", 35750, "submitted", "MAT", 2)],
        "categories": [("MAT", "مستلزمات صفية"), ("TRV", "سفر وتنقل"), ("TRN", "تدريب"), ("EVT", "فعاليات"), ("EQP", "معدات")],
        "leave": [("إجازة تدريب", 7, 1, "approved")],
        "leaveApproval": "إجازة تدريب، يوم واحد",
        "grades": [("إملاء الأسبوع السادس", 17, 20, "عمل متقن. انتبه للهمزة.", 1),
                   ("اختبار جدول الضرب", 26, 30, None, 5),
                   ("مذكرات الطقس", 9, 10, "رسوم جميلة. أضف درجة الحرارة كل يوم.", 8)],
    },
}


def day(s):
    return dt.date.fromisoformat(s[:10])


def build():
    data = {"schema": 1, "schools": [], "personas": [], "children": [], "classes": [], "pupils": [], "lessons": [], "homework": [], "grades": [],
            "notifications": [], "messages": [], "invoices": [], "signRequests": [], "forms": [],
            "expenseClaims": [], "expenseCategories": [], "leave": [], "approvals": [], "announcements": []}
    for key in ("river", "lycee", "arabic"):
        p = json.loads((SRC / f"{key}.json").read_text(encoding="utf-8"))
        for t in p["teachers"]:
            t["name"] = TITLE_FIX.get(t["name"], t["name"])
        meta, anchor = p["school"], day(p["today"])
        meta["ui"] = UI.get(key, meta["ui"])
        x = EXTRA[meta["data"]]
        data["schools"].append({"id": key, "name": meta["name"], "language": meta["ui"], "dataLanguage": meta["data"],
                                "rtl": meta["ui"] == "ar", "timeZone": meta["timeZone"], "locale": meta["locale"], "currency": meta["currency"],
                                "theme": THEME[key], "modules": ALL_MODULES})
        names = {t["id"]: t["name"] for t in p["teachers"]}
        names[p["principal"]["id"]] = p["principal"]["name"]
        names[p["office"]["id"]] = p["office"]["name"]
        subjects = {s["id"]: s["name"] for s in p["subjects"]}
        classes = {c["id"]: c for c in p["classes"]}

        # The guardian is the third family: two children and an unpaid invoice, so every Today card shows.
        family = p["families"][2]
        kids = [q for q in p["pupils"] if q["familyId"] == family["id"]]
        student = kids[0]
        teacher = next(t for t in p["teachers"] if t["id"] == classes[student["classId"]]["teacherId"])
        pid = {
            "PRINCIPAL": p["principal"]["id"], "STAFF": p["office"]["id"], "TEACHER": teacher["id"],
            "GUARDIAN": f"{key}-guardian", "STUDENT": f"{key}-student",
            "VICEPRINCIPAL": f"{key}-vice", "BOARD": f"{key}-board",
        }
        people = {
            "PRINCIPAL": p["principal"]["name"], "STAFF": p["office"]["name"], "TEACHER": teacher["name"],
            "GUARDIAN": family["guardian"], "STUDENT": student["name"], "VICEPRINCIPAL": x["vice"], "BOARD": x["board"],
        }
        for role in ("PRINCIPAL", "VICEPRINCIPAL", "BOARD", "STAFF", "TEACHER", "GUARDIAN", "STUDENT"):
            persona = {"id": pid[role], "schoolId": key, "role": role, "name": people[role],
                       "children": [k["id"] for k in kids] if role == "GUARDIAN" else []}
            if role == "STUDENT":
                persona["pupilId"] = student["id"]
            data["personas"].append(persona)
        for k in kids:
            data["children"].append({"id": k["id"], "schoolId": key, "name": k["name"], "className": classes[k["classId"]]["name"]})

        # Timetable: every weekday's lessons for each child and for the teacher.
        for k in kids:
            for s in (s for s in p["timetable"] if s["classId"] == k["classId"]):
                start, end = PERIODS[s["period"]]
                data["lessons"].append({"for": k["id"], "weekday": s["day"] + 1, "start": start, "end": end,
                                        "subject": subjects[s["subjectId"]], "room": classes[s["classId"]]["room"],
                                        "teacher": names[s["teacherId"]]})
        for s in (s for s in p["timetable"] if s["teacherId"] == teacher["id"]):
            start, end = PERIODS[s["period"]]
            data["lessons"].append({"for": teacher["id"], "weekday": s["day"] + 1, "start": start, "end": end,
                                    "subject": subjects[s["subjectId"]], "room": classes[s["classId"]]["room"],
                                    "teacher": None, "classId": s["classId"]})

        # The teacher's classes and their pupils, as the platform has them, for the attendance register.
        taught = sorted({s["classId"] for s in p["timetable"] if s["teacherId"] == teacher["id"]})
        for cid in taught:
            data["classes"].append({"id": cid, "schoolId": key, "name": classes[cid]["name"]})
            for q in (q for q in p["pupils"] if q["classId"] == cid):
                data["pupils"].append({"id": q["id"], "classId": cid, "name": q["name"]})

        # Homework (made up): due soon for each child.
        for k in kids:
            # Each piece of homework carries the subject it belongs to, and that subject must be on the child's
            # timetable, so a fractions sheet is never filed under Art.
            taught_here = {subjects[s["subjectId"]] for s in p["timetable"] if s["classId"] == k["classId"]}
            for n, (title, due, subject) in enumerate(x["homework"]):
                assert subject in taught_here, (key, subject)
                data["homework"].append({"id": f"{k['id']}-hw-{n + 1}", "for": k["id"], "subject": subject,
                                         "title": title, "dueInDays": due})

        # Grades (made up): recent marked work for the student.
        for n, (task, mark, total, feedback, ago) in enumerate(x["grades"]):
            grade = {"id": f"{student['id']}-gr-{n + 1}", "for": student["id"], "task": task,
                     "class": classes[student["classId"]]["name"],
                     "grade": mark, "total": total}
            if feedback is not None:
                grade["feedback"] = feedback
            grade["daysAgo"] = ago
            data["grades"].append(grade)

        # Messages from the platform's dataset, to whoever the platform addressed them.
        staff_roles = ("PRINCIPAL", "VICEPRINCIPAL", "BOARD", "STAFF", "TEACHER")
        for m in p["messages"]:
            hours = max(1, int((dt.datetime.combine(anchor, dt.time(17)) - dt.datetime.fromisoformat(m["at"].replace("Z", ""))).total_seconds() // 3600))
            if m["to"] == "families":
                to = ["GUARDIAN"]
            elif m["to"] == "staff":
                to = list(staff_roles)
            elif m["to"].startswith("class:"):
                cls = m["to"].split(":", 1)[1]
                to = (["GUARDIAN"] if any(k["classId"] == cls for k in kids) else []) + (["TEACHER"] if classes[cls]["teacherId"] == teacher["id"] else [])
            else:
                to = []
            for role in to:
                data["messages"].append({"id": f"{pid[role]}-{m['id']}", "for": pid[role], "from": names.get(m["fromId"], ""),
                                         "subject": m["subject"], "hoursAgo": hours, "unread": hours < 120})

        # Announcements become notifications for everyone; the newest two are unread.
        for role in pid:
            for n, a in enumerate(p["announcements"]):
                hours = max(1, int((dt.datetime.combine(anchor, dt.time(17)) - dt.datetime.fromisoformat(a["at"].replace("Z", ""))).total_seconds() // 3600))
                data["notifications"].append({"id": f"{pid[role]}-{a['id']}", "for": pid[role], "title": a["title"],
                                              "body": a["body"], "hoursAgo": hours, "read": n >= 2})

        # The school's announcements as the Announcements screen lists them, newest first; the newest is pinned.
        for n, a in enumerate(p["announcements"]):
            hours = max(1, int((dt.datetime.combine(anchor, dt.time(17)) - dt.datetime.fromisoformat(a["at"].replace("Z", ""))).total_seconds() // 3600))
            data["announcements"].append({"id": a["id"], "schoolId": key, "title": a["title"], "body": a["body"],
                                          "hoursAgo": hours, "pinned": n == 0})

        # The family's invoice, outstanding amount, from the platform's dataset.
        for inv in (i for i in p["invoices"] if i["familyId"] == family["id"]):
            data["invoices"].append({"id": inv["id"], "for": kids[0]["id"], "title": inv["label"],
                                     "amountMinor": inv["amountMinor"] - inv["paidMinor"], "currency": meta["currency"],
                                     "dueInDays": (day(inv["due"]) - anchor).days, "paid": inv["paidMinor"] >= inv["amountMinor"]})

        # Made-up records the browser demo does not have. Expense categories follow the platform's five.
        for code, name in x["categories"]:
            data["expenseCategories"].append({"id": f"{key}-{code}", "schoolId": key, "name": name})
        data["signRequests"].append({"id": f"{kids[0]['id']}-sign-1", "for": kids[0]["id"], "title": x["sign"], "dueInDays": 3})
        data["forms"].append({"id": f"{pid['GUARDIAN']}-form-1", "for": pid["GUARDIAN"], "title": x["form"], "dueInDays": 10})
        for role in ("TEACHER", "STAFF"):
            data["signRequests"].append({"id": f"{pid[role]}-sign-1", "for": pid[role], "title": x["staffSign"], "dueInDays": 5})
            for n, (title, minor, status, category, ago) in enumerate(x["expense"]):
                data["expenseClaims"].append({"id": f"{pid[role]}-exp-{n + 1}", "for": pid[role], "title": title,
                                              "amountMinor": minor, "currency": meta["currency"], "status": status,
                                              "category": f"{key}-{category}", "incurredDaysAgo": ago})
            for n, (ltype, start, days, status) in enumerate(x["leave"]):
                data["leave"].append({"id": f"{pid[role]}-leave-{n + 1}", "for": pid[role], "type": ltype,
                                      "startInDays": start, "days": days, "status": status})
        for role in ("PRINCIPAL", "VICEPRINCIPAL", "BOARD", "STAFF"):
            items = [("expense", x["expense"][0][0], teacher["name"], x["expense"][0][1]),
                     ("leave", x["leaveApproval"], p["office"]["name"], None),
                     ("signature", x["staffSign"], p["office"]["name"], None)]
            for n, (kind, title, by, minor) in enumerate(items):
                item = {"id": f"{pid[role]}-appr-{n + 1}", "for": pid[role], "kind": kind, "title": title, "requestedBy": by}
                if minor is not None:
                    item |= {"amountMinor": minor, "currency": meta["currency"]}
                data["approvals"].append(item)
    return data


def render():
    """The file's exact text. The demo gate compares it with the committed file."""
    return json.dumps(build(), ensure_ascii=False, indent=1) + "\n"


if __name__ == "__main__":
    OUT.write_bytes(render().encode("utf-8"))  # LF line ends on every system
    print(f"wrote {OUT.relative_to(ROOT)}")
