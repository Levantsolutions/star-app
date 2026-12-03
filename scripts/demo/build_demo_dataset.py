#!/usr/bin/env python3
"""Builds shared/demo/demo-v1.json, the bundled made-up dataset for demo mode.

Every name here is invented. Dates are offsets from "today" so the demo never goes stale.
This is a stand-in until the platform's browser demo dataset can be read and its demo
bundle (docs/APIS-NEEDED.md #15) is published; keep the same style when replacing it.

Usage: python3 -I scripts/demo/build_demo_dataset.py
"""
import json
import pathlib

ROOT = pathlib.Path(__file__).resolve().parents[2]
OUT = ROOT / "shared" / "demo" / "demo-v1.json"

ALL_MODULES = [
    "today", "notifications", "messages", "chat", "announcements", "calendar", "timetable",
    "homework", "attendance", "grades", "documents", "forms", "policies", "signatures",
    "send_for_signature", "fees", "expenses", "expense_approvals", "leave", "hr",
    "safeguarding_raise", "safeguarding_handle", "approvals", "reports", "classes",
]

SCHOOLS = [
    {
        "id": "river", "name": "Starucation River School", "language": "en", "rtl": False,
        "timeZone": "Europe/London", "currency": "GBP", "theme": "classic",
        "people": {
            "PRINCIPAL": "Dr Imogen Hartwell", "VICEPRINCIPAL": "Rowan Ashby", "BOARD": "Margaret Pell",
            "STAFF": "Tobias Wren", "TEACHER": "Clara Fenwick", "GUARDIAN": "Daniel Morrow", "STUDENT": "Ella Morrow",
        },
        "children": [("Ella Morrow", "Year 7 Kestrel"), ("Finn Morrow", "Year 4 Otter")],
        "subjects": ["Mathematics", "English", "Science", "History", "Art", "Physical Education"],
        "rooms": ["M12", "E3", "Lab 2", "H1", "Studio", "Sports Hall"],
        "homework": [("Mathematics", "Fractions worksheet, page 14", 1), ("English", "Read chapter 3 and write a summary", 2),
                     ("Science", "Label the parts of a plant cell", 4)],
        "notifications": [("New message from Clara Fenwick", 1), ("Trip consent form is ready to sign", 5),
                          ("Spring term fees are now due", 26), ("Sports day moved to Friday", 50)],
        "messages": [("Clara Fenwick", "Ella's reading this week", 2, True), ("School office", "Lost property reminder", 30, True),
                     ("Rowan Ashby", "Parents' evening times", 72, False)],
        "invoice": ("Spring term tuition", 245000),
        "sign": "Museum trip consent, 14 Feb", "form": "Dietary needs update",
        "expense": [("Science club materials", 4250, "submitted"), ("Train fare, teacher training", 1890, "approved")],
        "leave": [("Training day", 9, 1, "approved"), ("Personal leave", 21, 2, "pending")],
        "approvals": [("expense", "Science club materials", "Clara Fenwick", 4250), ("leave", "Personal leave, 2 days", "Tobias Wren", None),
                      ("signature", "Supplier agreement, cleaning", "Tobias Wren", None)],
    },
    {
        "id": "lycee", "name": "Starucation Lycée", "language": "fr", "rtl": False,
        "timeZone": "Europe/Paris", "currency": "EUR", "theme": "ocean",
        "people": {
            "PRINCIPAL": "Hélène Marchand", "VICEPRINCIPAL": "Julien Lefort", "BOARD": "Odile Garnier",
            "STAFF": "Bastien Roux", "TEACHER": "Camille Duret", "GUARDIAN": "Sophie Delaunay", "STUDENT": "Léo Delaunay",
        },
        "children": [("Léo Delaunay", "Seconde B"), ("Inès Delaunay", "Sixième A")],
        "subjects": ["Mathématiques", "Français", "Physique-chimie", "Histoire-géographie", "Anglais", "EPS"],
        "rooms": ["B204", "A101", "Labo 1", "C12", "A105", "Gymnase"],
        "homework": [("Mathématiques", "Exercices 4 à 9, page 52", 1), ("Français", "Commentaire de texte, Victor Hugo", 3),
                     ("Anglais", "Préparer un exposé de deux minutes", 5)],
        "notifications": [("Nouveau message de Camille Duret", 2), ("Autorisation de sortie à signer", 8),
                          ("Facture du deuxième trimestre", 30)],
        "messages": [("Camille Duret", "Conseil de classe", 3, True), ("Vie scolaire", "Absence du 2 décembre", 40, False)],
        "invoice": ("Frais de demi-pension, 2e trimestre", 31200),
        "sign": "Autorisation de sortie, musée d'Orsay", "form": "Fiche d'urgence 2026-2027",
        "expense": [("Matériel de laboratoire", 12990, "submitted")],
        "leave": [("Formation", 12, 2, "pending")],
        "approvals": [("expense", "Matériel de laboratoire", "Camille Duret", 12990), ("leave", "Formation, 2 jours", "Camille Duret", None)],
    },
    {
        "id": "arabic", "name": "مدرسة ستاريوكيشن العربية", "language": "ar", "rtl": True,
        "timeZone": "Asia/Amman", "currency": "JOD", "theme": "classic",
        "people": {
            "PRINCIPAL": "د. سلمى الخطيب", "VICEPRINCIPAL": "يوسف النجار", "BOARD": "ليلى حداد",
            "STAFF": "كريم العلي", "TEACHER": "رنا منصور", "GUARDIAN": "عمر الحسن", "STUDENT": "زينة الحسن",
        },
        "children": [("زينة الحسن", "الصف السابع أ"), ("آدم الحسن", "الصف الرابع ب")],
        "subjects": ["الرياضيات", "اللغة العربية", "العلوم", "اللغة الإنجليزية", "التربية الفنية", "التربية الرياضية"],
        "rooms": ["٢٠١", "١٠٤", "المختبر", "٢٠٣", "المرسم", "الملعب"],
        "homework": [("الرياضيات", "حل تمارين الكسور، صفحة ٢٢", 1), ("اللغة العربية", "كتابة فقرة عن فصل الشتاء", 2),
                     ("العلوم", "رسم دورة الماء في الطبيعة", 6)],
        "notifications": [("رسالة جديدة من رنا منصور", 1), ("نموذج إذن الرحلة جاهز للتوقيع", 6), ("رسوم الفصل الثاني مستحقة", 28)],
        "messages": [("رنا منصور", "تقدم زينة في القراءة", 2, True), ("إدارة المدرسة", "موعد اجتماع أولياء الأمور", 48, False)],
        "invoice": ("رسوم الفصل الثاني", 450500),
        "sign": "إذن رحلة إلى المتحف", "form": "تحديث بيانات التواصل مع العائلة",
        "expense": [("مستلزمات نادي العلوم", 35750, "submitted")],
        "leave": [("إجازة تدريب", 7, 1, "approved")],
        "approvals": [("expense", "مستلزمات نادي العلوم", "رنا منصور", 35750), ("signature", "عقد صيانة المختبر", "كريم العلي", None)],
    },
]

TIMES = [("08:30", "09:15"), ("09:20", "10:05"), ("10:25", "11:10"), ("11:15", "12:00"), ("13:00", "13:45"), ("13:50", "14:35")]
ROLES = ["PRINCIPAL", "VICEPRINCIPAL", "BOARD", "STAFF", "TEACHER", "GUARDIAN", "STUDENT"]


def build():
    data = {"schema": 1, "schools": [], "personas": [], "children": [], "lessons": [], "homework": [],
            "notifications": [], "messages": [], "invoices": [], "signRequests": [], "forms": [],
            "expenseClaims": [], "leave": [], "approvals": []}
    for s in SCHOOLS:
        sid = s["id"]
        data["schools"].append({k: s[k] for k in ("id", "name", "language", "rtl", "timeZone", "currency", "theme")}
                               | {"modules": ALL_MODULES})
        child_ids = []
        for i, (name, cls) in enumerate(s["children"]):
            cid = f"{sid}-child-{i + 1}"
            child_ids.append(cid)
            data["children"].append({"id": cid, "schoolId": sid, "name": name, "className": cls})
        pid = {r: f"{sid}-{r.lower()}" for r in ROLES}
        for r in ROLES:
            data["personas"].append({"id": pid[r], "schoolId": sid, "role": r, "name": s["people"][r],
                                     "children": child_ids if r == "GUARDIAN" else []})
        teacher = s["people"]["TEACHER"]
        # The student persona is the first child, seen as themself.
        for who in [child_ids[0], child_ids[1], pid["STUDENT"], pid["TEACHER"]]:
            offset = 0 if who != child_ids[1] else 2
            for n, (start, end) in enumerate(TIMES):
                k = (n + offset) % len(s["subjects"])
                data["lessons"].append({"for": who, "start": start, "end": end, "subject": s["subjects"][k],
                                        "room": s["rooms"][k], "teacher": None if who == pid["TEACHER"] else teacher})
        for who in [child_ids[0], pid["STUDENT"]]:
            for n, (subj, title, due) in enumerate(s["homework"]):
                data["homework"].append({"id": f"{who}-hw-{n + 1}", "for": who, "subject": subj, "title": title, "dueInDays": due})
        data["homework"].append({"id": f"{child_ids[1]}-hw-1", "for": child_ids[1], "subject": s["subjects"][1],
                                 "title": s["homework"][1][1], "dueInDays": 3})
        for r in ROLES:
            for n, (title, hours) in enumerate(s["notifications"]):
                data["notifications"].append({"id": f"{pid[r]}-n-{n + 1}", "for": pid[r], "title": title,
                                              "body": None, "hoursAgo": hours, "read": n >= 2})
            for n, (frm, subj, hours, unread) in enumerate(s["messages"]):
                data["messages"].append({"id": f"{pid[r]}-m-{n + 1}", "for": pid[r], "from": frm, "subject": subj,
                                         "hoursAgo": hours, "unread": unread})
        title, minor = s["invoice"]
        for n, cid in enumerate(child_ids):
            data["invoices"].append({"id": f"{cid}-inv-1", "for": cid, "title": title, "amountMinor": minor,
                                     "currency": s["currency"], "dueInDays": 6 + n, "paid": False})
        data["signRequests"].append({"id": f"{child_ids[0]}-sign-1", "for": child_ids[0], "title": s["sign"], "dueInDays": 3})
        data["forms"].append({"id": f"{pid['GUARDIAN']}-form-1", "for": pid["GUARDIAN"], "title": s["form"], "dueInDays": 10})
        for r in ("TEACHER", "STAFF"):
            data["signRequests"].append({"id": f"{pid[r]}-sign-1", "for": pid[r], "title": s["approvals"][-1][1], "dueInDays": 5})
            for n, (etitle, eminor, status) in enumerate(s["expense"]):
                data["expenseClaims"].append({"id": f"{pid[r]}-exp-{n + 1}", "for": pid[r], "title": etitle,
                                              "amountMinor": eminor, "currency": s["currency"], "status": status})
            for n, (ltype, start, days, status) in enumerate(s["leave"]):
                data["leave"].append({"id": f"{pid[r]}-leave-{n + 1}", "for": pid[r], "type": ltype,
                                      "startInDays": start, "days": days, "status": status})
        for r in ("PRINCIPAL", "VICEPRINCIPAL", "BOARD", "STAFF"):
            for n, (kind, atitle, by, aminor) in enumerate(s["approvals"]):
                item = {"id": f"{pid[r]}-appr-{n + 1}", "for": pid[r], "kind": kind, "title": atitle, "requestedBy": by}
                if aminor is not None:
                    item |= {"amountMinor": aminor, "currency": s["currency"]}
                data["approvals"].append(item)
    return data


if __name__ == "__main__":
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(build(), ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print(f"wrote {OUT.relative_to(ROOT)}")
