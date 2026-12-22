"""Child-safety gate (G1): no pupil's or person's data can leak through logs, notifications, file names or URLs.

Scans the app's own main source (androidApp/src/main, shared/src/*Main; Kotlin). Fails when the code:
  1. logs: android.util.Log, Log.x(, println(, print(, printStackTrace(, System.out / System.err, Timber;
  2. gives a notification's title, text, ticker, sub-text or channel name anything but a fixed string resource
     (getString(R.string.x)), a quantity string (getQuantityString(R.plurals.x, count[, count])) or a literal;
  3. builds a file name (java.io.File(parent, name), File.createTempFile(prefix, ...), an upload part's file name)
     from anything but a fixed pattern: literals, UPPER_CASE constants, a random UUID, a stable hash, the clock, or
     the name of a file already built that way;
  4. puts anything but an id, a cursor, a fixed code (`.wire`), a date (`.iso()`) or a number into a URL query or
     path (query = ..., pathId = ...), or opens a browser at anything but a fixed path on the school's own origin.
A use that is proven safe is listed in config/child-safety-allow.txt as `path|exact source line text|reason`; every
entry needs a reason and must still match a line, so a stale entry fails too. The gate tests its own rules on every
run against planted violations (self_test), so a rule that stops catching them fails the build.
Standard library only.
"""
import re
import sys

from common import ROOT, finish, read_text, rel, tracked_files

SCOPE = ("androidApp/src/main/", "shared/src/commonMain/", "shared/src/androidMain/", "shared/src/iosMain/")
ALLOW_FILE = ROOT / "config" / "child-safety-allow.txt"

LOGGING = re.compile(r"\b(android\.util\.Log\b|Log\.[dviwe]\(|Log\.wtf\(|println\(|print\(|printStackTrace\(|"
                     r"System\.(out|err)\b|Timber\.)")

NOTIFY_SETTERS = ("setContentTitle", "setContentText", "setTicker", "setSubText", "setContentInfo")
FIXED_TEXT = re.compile(r'^\s*(("[^"$]*")|((\w+\.)?getString\(R\.string\.\w+\))|'
                        r'((\w+\.)?getQuantityString\(R\.plurals\.\w+,\s*\w+(,\s*\w+)?\))|(R\.string\.\w+))\s*$')

SAFE_NAME_PART = re.compile(
    r'^\s*(("[^"$]*")|([A-Z][A-Z0-9_]*)|(UUID\.randomUUID\(\)\.toString\(\))|((\w+\.)*stableHash\([^)]*\))|'
    r'(System\.currentTimeMillis\(\))|(\w*([fF]ile|[tT]arget)\w*(\([^()]*\))?\.name)|(\w+\.type\.\w+(Name|name)))\s*$')
TEMPLATE = re.compile(r"\$\{([^}]*)\}|\$([A-Za-z_]\w*)")
SAFE_URL_VALUE = re.compile(
    r"^\s*(MobileApi\.)?(encodeQuery\()?\s*(\w+\.)*(\w*[iI]ds?|id|ref|cursor|before|page|limit|wire|PAGE_SIZE|"
    r"[A-Z][A-Z0-9_]*|\w+\.wire|\w+\.iso\(\)|iso\(\)|wire)\s*\)?\s*$")
PERSONAL = re.compile(r"(?i)(name|email|phone|address|note|text|comment|reason|title|subject|body|search|collector|"
                      r"message|answer|password|dob|birth)")
EXCEPTION_SAFE_VALUES = {"name", "wire", "it"}
LAZY_MESSAGE = re.compile(r'\b(require|check|requireNotNull|checkNotNull)\(.*?\)\s*\{\s*("[^"]*")\s*\}')
PERSON_TEXT = re.compile(
    r"\bval\s+(name|childName|studentName|pupilName|teacherName|requestedBy|decidedBy|collectorName|author|authorName|"
    r"sender|senderName|from|note|notes|body|reason|comment|feedback|answer|text|email|phone|displayName|fullName|firstName|"
    r"lastName)\s*:\s*String")
FIXED_WEB = re.compile(r'^\s*(("https://[^"$]*")|("\$\{?\w*[oO]rigin\}?/[a-z/-]*")|(\w*[oO]rigin)|'
                       r'((\w+\.)?\w*[oO]rigin\s*\+\s*"/[a-z/-]*"))\s*$')


def calls(line: str, name: str):
    """Each call of [name] in [line] (not a method of another object, not a class declaration): its top-level args."""
    for m in re.finditer(r"(?<![\w.])" + name + r"\(", line):
        before = line[:m.start()]
        if len(re.findall(r'(?<!\\)"', before)) % 2:
            continue  # inside a string literal
        if re.search(r"\b(class|fun|interface|object)\s+$", before):
            continue
        args, depth, cur, quote = [], 0, "", False
        for c in line[m.end():]:
            if c == '"' and not cur.endswith("\\"):
                quote = not quote
            if not quote and c in "([{":
                depth += 1
            elif not quote and c in ")]}":
                if depth == 0:
                    args.append(cur)
                    break
                depth -= 1
            elif not quote and c == "," and depth == 0:
                args.append(cur)
                cur = ""
                continue
            cur += c
        else:
            args.append(cur)  # the call goes on past this line: what is here
        yield [a.strip() for a in args]


def methods(line: str, name: str):
    """Each call of the method [name] (after a dot): its top-level args."""
    for args in calls(line.replace("." + name + "(", " " + name + "("), name):
        yield args


def safe_name(expr: str) -> bool:
    expr = expr.strip()
    if not expr:
        return False
    parts = re.split(r"\s\+\s", expr)
    for part in parts:
        part = part.strip()
        if part.startswith('"') and part.endswith('"'):
            if not all(SAFE_NAME_PART.match(a or b) for a, b in TEMPLATE.findall(part)):
                return False
        elif not SAFE_NAME_PART.match(part):
            return False
    return True


def bad_url_value(value: str) -> bool:
    plain = value.replace("encodeQuery(", "")
    return bool(PERSONAL.search(plain)) or not SAFE_URL_VALUE.match(value)


def unsafe_url_values(expr: str) -> list:
    """Values interpolated into, or appended to, a URL query or path in [expr] that are not safe."""
    bad = [a or b for a, b in TEMPLATE.findall(expr) if bad_url_value(a or b)]
    for m in re.finditer(r'"(?:[^"]*[?&])?\w+="\s*\+\s*', expr):
        rest = next(calls("x(" + expr[m.end():] + ")", "x"), [""])[0]
        rest = re.split(r"\s\+\s", rest)[0]
        if bad_url_value(rest):
            bad.append(rest)
    return bad


def exception_message_problems(line: str) -> list:
    """Values put into an exception's message on [line] (rule 5)."""
    messages = []
    for m in re.finditer(r"\bthrow\s+([\w.]*(?:Exception|Error))\(", line):
        args = next(calls(line[m.start(1):], re.escape(m.group(1).split(".")[-1])), [])
        if args and args[0].startswith('"'):
            messages.append((m.group(1).split(".")[-1], args[0]))
    for args in calls(line, "error"):
        if args and args[0].startswith('"'):
            messages.append(("error", args[0]))
    for m in LAZY_MESSAGE.finditer(line):
        messages.append((m.group(1), m.group(2)))
    out = []
    for kind, text in messages:
        for a, b in TEMPLATE.findall(text):
            value = (a or b).strip()
            if not (kind == "JsonShapeException" and value in EXCEPTION_SAFE_VALUES):
                out.append(f"exception message with a value in it ({kind}): {value}")
    return out


def data_class_problems(text: str) -> list:
    """Data classes holding a person's name or free text with no toString of their own (rule 6): (line, source, problem)."""
    out = []
    for m in re.finditer(r"\bdata class (\w+)\s*(<[^>]*>)?\s*\(", text):
        i, depth = m.end(), 1
        while depth and i < len(text):
            depth += {"(": 1, ")": -1}.get(text[i], 0)
            i += 1
        held = sorted(set(x.group(1) for x in PERSON_TEXT.finditer(text[m.end():i - 1])))
        if not held:
            continue
        body = ""
        header = re.match(r"[^{\n]*\{", text[i:])
        if header:
            j, depth = i + header.end(), 1
            k = j
            while depth and k < len(text):
                depth += {"{": 1, "}": -1}.get(text[k], 0)
                k += 1
            body = text[j:k]
        if not re.search(r"\boverride\s+fun\s+toString\(", body):
            n = text.count("\n", 0, m.start()) + 1
            source = text.splitlines()[n - 1].strip()
            out.append((n, source, f"data class {m.group(1)} holds {', '.join(held)} but has no toString of its own"))
    return out


def check_line(line: str) -> list:
    """Problems on one source line (comments are skipped by the caller)."""
    out = []
    if LOGGING.search(line):
        out.append("logging (no logs, so no pupil data can reach one)")
    for setter in NOTIFY_SETTERS:
        for args in methods(line, setter):
            if args and not FIXED_TEXT.match(args[0]):
                out.append(f"notification {setter} with text that is not a fixed string resource or a count: {args[0]}")
    for name in ("NotificationChannel", "NotificationChannelCompat.Builder"):
        for args in calls(line, re.escape(name)):
            if len(args) > 1 and not FIXED_TEXT.match(args[1]):
                out.append(f"notification channel name that is not a fixed string resource: {args[1]}")
    for name in ("File", r"java\.io\.File"):
        for args in calls(line, name):
            if len(args) == 2 and not safe_name(args[1]):
                out.append(f"file name not from a fixed pattern: {args[1]}")
    for args in calls(line, r"File\.createTempFile"):
        if args and not safe_name(args[0]):
            out.append(f"temporary file prefix not fixed: {args[0]}")
    for args in calls(line, r"Multipart\.singleFile"):
        if len(args) > 1 and not safe_name(args[1]):
            out.append(f"upload file name not fixed: {args[1]}")
    for args in calls(line, "FilePart"):
        if args and not safe_name(args[0]):
            out.append(f"upload file name not fixed: {args[0]}")
    for m in re.finditer(r"(?<![!=<>])\bquery\s*=(?!=)\s*", line):
        expr = line[m.end():]
        bad = unsafe_url_values(expr)
        if bad:
            out.append(f"URL query value that is not an id, a code, a date or a number: {', '.join(bad)}")
    for m in re.finditer(r'"[^"]*[?&]\w+=', line):
        expr = line[m.start():]
        for value in unsafe_url_values(expr):
            out.append(f"URL query value that is not an id, a code, a date or a number: {value}")
    for m in re.finditer(r"\bpathId\s*=(?!=)\s*([^,)]+)", line):
        if bad_url_value(m.group(1).strip()):
            out.append(f"URL path value that is not an id: {m.group(1).strip()}")
    for problem in exception_message_problems(line):
        out.append(problem)
    for args in calls(line, "openInBrowser"):
        if len(args) > 1 and not FIXED_WEB.match(args[1]):
            out.append(f"browser opened at a URL that is not a fixed path on the school's origin: {args[1]}")
    return sorted(set(out))


def check_source(text: str) -> list:
    out = []
    in_block = False
    for n, raw in enumerate(text.splitlines(), 1):
        line = raw.strip()
        if in_block:
            if "*/" in line:
                in_block = False
            continue
        if line.startswith("/*"):
            in_block = "*/" not in line
            continue
        if line.startswith(("//", "*", "import ", "package ")):
            continue
        code = re.sub(r"\s//.*$", "", raw)
        out += [(n, raw.strip(), p) for p in check_line(code)]
    return out


def allowances() -> tuple[dict, list]:
    allowed: dict = {}
    problems = []
    text = read_text(ALLOW_FILE) or ""
    for n, line in enumerate(text.splitlines(), 1):
        if not line.strip() or line.startswith("#"):
            continue
        parts = line.split("|")
        if len(parts) != 3 or not parts[2].strip():
            problems.append(f"config/child-safety-allow.txt:{n}: needs `path|source line|reason`, with a reason")
            continue
        allowed[(parts[0].strip(), parts[1].strip())] = n
    return allowed, problems


PLANTED = {
    'Log.d("tag", pupil.name)': "logging",
    'android.util.Log.i("x", "y")': "logging",
    "println(child)": "logging",
    "e.printStackTrace()": "logging",
    "System.out.write(1)": "logging",
    "builder.setContentTitle(child.name)": "notification",
    'builder.setContentText("Message from ${teacher.name}")': "notification",
    "builder.setTicker(message.body)": "notification",
    'NotificationChannel("c", pupil.className, importance)': "channel",
    "File(dir, child.name + \".pdf\")": "file name",
    'File(cacheDir, "report-${pupil.name}.pdf")': "file name",
    "File.createTempFile(child.name, \".jpg\", dir)": "temporary",
    "FilePart(file.originalName, mime, bytes)": "upload",
    'Multipart.singleFile("file", receipt.originalName, mime, bytes)': "upload",
    'api.call(X, token, query = "q=${child.name}")': "URL query",
    'api.call(X, token, query = "search=" + typed)': "URL query",
    "api.call(X, token, pathId = pupil.email)": "URL path",
    'openInBrowser(context, origin + "/pupil/" + child.name)': "browser",
    'throw IllegalStateException("no slip for ${child.name}")': "exception",
    'error("bad note $note")': "exception",
    'require(ok) { "refused $reason" }': "exception",
    'throw JsonShapeException("unknown pupil ${pupil.name}")': "exception",
    "openInBrowser(context, o + target.path) } }": "browser",
}

SAFE = [
    'builder.setContentTitle(context.getString(R.string.new_notifications))',
    'builder.setContentText(resources.getQuantityString(R.plurals.unread, count, count))',
    'File(context.noBackupFilesDir, "secure")',
    "File(dir, UUID.randomUUID().toString())",
    'File(root, "g" + System.currentTimeMillis())',
    'File(target.parentFile, target.name + ".tmp")',
    'File(dir, "$PREFIX-" + stableHash(name))',
    'File.createTempFile("capture-", ".jpg", dir)',
    'Multipart.singleFile("file", file.type.partName, file.type.mime, file.bytes)',
    'api.call(X, token, query = "classId=${MobileApi.encodeQuery(classId)}")',
    'api.call(X, token, query = "from=${from.iso()}&to=${to.iso()}")',
    'api.call(X, token, query = "scope=${scope.wire}")',
    'add("before=" + encodeQuery(before))',
    "api.call(X, token, pathId = id)",
    'openInBrowser(context, "$origin/privacy")',
    "openInBrowser(context, webOrigin) })",
    'File(dir, file(name).name + ".tmp")',
    "FilePart(it.type.attachmentName, it.type.mime, it.bytes)",
    "require(pathId == null || isPathId(pathId))",
    'openInBrowser(context, "https://play.google.com/store/apps/details?id=com.starucation.app")',
    'this[name] as? JsonObject ?: throw JsonShapeException("missing object \'$name\'")',
    'wire?.let { EventResponse.of(it) ?: throw JsonShapeException("unknown response \'$it\'") }',
    'require(Regex("^[A-Z]{3}$").matches(currency)) { "not an ISO 4217 code" }',
    'error("no store")',
]

PLANTED_MODEL = "data class Pupil(val id: String, val name: String)\n"
SAFE_MODEL = ('data class Pupil(val id: String, val name: String) {\n    override fun toString() = "Pupil(id=$id)"\n}\n'
              "data class Range(val from: Int, val to: Int)\n")


def self_test() -> list:
    problems = []
    for line, kind in PLANTED.items():
        found = check_line(line)
        if not any(kind.split()[0].lower() in p.lower() for p in found):
            problems.append(f"self-test: the planted {kind} violation was not caught: {line}")
    for line in SAFE:
        found = check_line(line)
        if found:
            problems.append(f"self-test: a safe line was refused: {line} ({found})")
    if not data_class_problems(PLANTED_MODEL):
        problems.append("self-test: the planted data class without its own toString was not caught")
    if data_class_problems(SAFE_MODEL):
        problems.append(f"self-test: a safe data class was refused: {data_class_problems(SAFE_MODEL)}")
    return problems


def main() -> None:
    problems = self_test()
    allowed, bad_allow = allowances()
    problems += bad_allow
    used = set()
    for path in tracked_files():
        r = rel(path)
        if not (r.startswith(SCOPE) and path.suffix == ".kt"):
            continue
        text = read_text(path) or ""
        for n, line, problem in check_source(text) + data_class_problems(text):
            key = (r, line)
            if key in allowed:
                used.add(key)
                continue
            problems.append(f"{r}:{n}: {problem}")
    for key, n in allowed.items():
        if key not in used:
            problems.append(f"config/child-safety-allow.txt:{n}: stale entry, no such finding any more: {key[0]}")
    finish("Child-safety gate", problems)


if __name__ == "__main__":
    sys.exit(main())
