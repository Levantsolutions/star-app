"""Child-safety gate (G1): no pupil's or person's data can leak through logs, notifications, file names, URLs,
exception messages or a model's printed form.

Scans the app's own main source (androidApp/src/main, shared/src/*Main; Kotlin), and rule 5 in the app's Swift
(iosApp/ but iosApp/StarAppTests/; D-319, swift_message_problems). Fails when the code:
  1. logs: android.util.Log, Log.x(, println(, print(, printStackTrace(, System.out / System.err, Timber;
  2. gives a notification's title, text, ticker, sub-text or channel name anything but a fixed string resource
     (getString(R.string.x)), a quantity string (getQuantityString(R.plurals.x, count[, count])) or a literal (also
     a style's lines, a messaging style's messages and a Person's setName; D-247, D-271);
  3. builds a file name (java.io.File(parent, name), File.createTempFile(prefix, ...), an upload part's file name)
     from anything but a fixed pattern: literals, UPPER_CASE constants, a random UUID, a stable hash, the clock, or
     the name of a file already built that way (also java.nio's Files.createTempFile, a one-argument File(path) whose
     every value is a fixed pattern or a folder's, resolve and resolveSibling, D-247; kotlin.io.path's Path, a
     context's openFileOutput, openFileInput, getFileStreamPath, deleteFile, getDatabasePath, getDir and
     getSharedPreferences, and the import of kotlin.io.path.div, which a path's `/` needs, D-271);
  4. puts anything but an id, a cursor, a fixed code (`.wire`), a date (`.iso()`) or a number into a URL query or
     path (query = ..., pathId = ...), or opens a browser at anything but a fixed path on the school's own origin;
  5. puts a value into an exception's message: the first argument (or `message =`) of any ...Exception(...),
     Throwable(...), Error(...), AssertionError(...) or NotImplementedError(...), thrown or not, any other argument
     written as text, error(...) and TODO(...), and the message lambda of require, check, requireNotNull and
     checkNotNull, read across lines. Only fixed text may stand there, except that a JSON reader (JsonShapeException)
     may name the field or code it could not read: name or wire, or $it directly inside `wire?.let { }`. The
     allowance goes by the variable's name, so it trusts those names to hold a field or a code. A throwable class of
     the app's own that takes a string must be named ...Exception (so its calls are checked) and take one string at
     most, and its supertype call (or a secondary constructor's super/this call) may pass a parameter on but not
     build text from it. This reads source text, not
     types: a throwable that extends another of the app's own, or a message from a function reference, is left to
     review (D-170);
  6. declares a data class with a property (val or var; String, a list, set or map of strings) that holds a person's
     name or free text (name, childName, teacher, teachers, child, collector, note, body, reason, message, feedback,
     requestedBy, ...) without its own toString: Kotlin's would print it wherever the object is printed. An allowance
     is keyed on the whole declaration, so it ends when a property is added, renamed or retyped. The rule sees that a
     toString exists, not what it prints: a reviewer checks that (D-170).
A sink called with a package before it, cut over lines or not (`android.app.NotificationChannel(`), is the same
sink (D-271). A call whose arguments run over lines is judged whole, keyed on the whole call; an import alias, static import,
typealias or callable reference of a checked call is a finding of its own, as its calls are made by another name; and
URL text is read over lines where a template, a value or a format runs on (D-247).
A use that is proven safe is listed in config/child-safety-allow.txt as `path|exact source line text|reason` (for
rule 5 the whole call and for rule 6 the whole declaration, whitespace collapsed); every
entry needs a reason and must still match a line, so a stale entry fails too. The gate tests its own rules on every
run against planted violations (self_test), so a rule that stops catching them fails the build.
Standard library only.
"""
import bisect
import functools
import itertools
import re
import sys
import unicodedata

from common import ROOT, finish, read_text, rel, settings_modules, shipped_source, swift_code_text, tracked_files

# D-270: every source set of every module settings includes that is not a test set (src/release, src/debug, a
# flavour, iosArm64Main, baselineprofile/src/main), read from settings; these two always.
KNOWN_MODULES = {"androidApp", "shared"}
ALLOW_FILE = ROOT / "config" / "child-safety-allow.txt"

# D-316: Kotlin/Native's log and standard-stream calls, by name (a reference too), read in all of the app's Kotlin:
# Foundation's NSLog and NSFileHandle's standard handles; os_log and its kin, the C macros' entry points too
# (`_os_log_impl`); the system log; platform.posix's C stream and descriptor calls, the wide and `_unlocked` ones too;
# and dlsym and dlopen, which reach any of them by a string. One list, privacy_gate reads it too.
NATIVE_LOG_NAMES = (
    r"NSLogv?", r"fileHandleWithStandard\w*", r"initWithFileDescriptor", r"CFShow\w*",
    r"_*os_log\w*", r"_*os_signpost\w*", r"_*os_activity\w*", r"_*os_trace\w*", r"asl_\w*", r"syslog", r"vsyslog",
    r"printf", r"vprintf", r"fprintf", r"vfprintf", r"dprintf", r"vdprintf", r"wprintf", r"vwprintf", r"fwprintf", r"vfwprintf",
    r"puts", r"putchar", r"putc", r"fputc", r"fputs", r"fputws", r"putwchar", r"putwc", r"fputwc", r"\w*(?:put|write)\w*_unlocked",
    r"fwrite", r"fdopen", r"perror", r"stderr", r"stdout", r"__stderrp", r"__stdoutp", r"STDERR_FILENO", r"STDOUT_FILENO",
    r"dlsym", r"dlopen", r"CFBundleGet(?:Function|Data)Pointer\w*",
    # re-verify: the other writers to a descriptor or stderr, and the handle class itself
    r"NSFileHandle", r"psignal", r"psiginfo", r"herror", r"v?warnx", r"vwarn", r"v?errx", r"verr", r"pwritev", r"aio_write", r"syscall",
    # re-verify 2: a stream reopened or duplicated, a class or selector found by a string, and a file write reached
    # through a listed class's members (`...data?.writeToFile(...)`), which no import shows
    r"freopen", r"NSClassFromString", r"NSSelectorFromString", r"writeToFile", r"writeToURL", r"createFileAtPath",
    r"fileHandleFor\w*",
    # re-verify 4: Kotlin/Native's own unhandled-exception printers, which write the throwable to stderr
    r"processUnhandledException", r"terminateWithUnhandledException",
    # PR review (F1): Kotlin/Native's twin of Swift's @_silgen_name, a C or Objective-C symbol bound by a string
    # (kotlin.native.internal's and kotlinx.cinterop.internal's, behind InternalForKotlinNative), which needs only its
    # opt-in error suppressed; and the suppressions that open them
    r"GCUnsafeCall", r"SymbolName", r"CName", r"CCall", r"ObjCMethod", r"ObjCFactory", r"ObjCConstructor",
    r"ExternalObjCClass", r"InteropStubs", r"INVISIBLE_\w+", r"OPT_IN_USAGE_ERROR",
)
# `(?<!\w)`: a Kotlin template's `$stderr` is a reference too (re-verify N5).
NATIVE_LOG_FORM = (r"(?<!\w)(?:" + "|".join(NATIVE_LOG_NAMES) + r")(?![\w$])|/dev/(?:fd/|tty|stderr|stdout|console)|"
                   # a descriptor write: platform.posix's or platform.darwin's by its package, or to 1 or 2 by number;
                   # by a bare name it needs an import, which header_problems refuses (STATIC_LOG)
                   r"\bplatform\s*\.\s*(?:posix|darwin)\s*(?:\.|::)\s*(?:write|pwrite|writev|\*)|\bwrite\s*\(\s*[12]\s*,|"
                   r"\bNSFileHandle\b|\bkotlinx?\s*\.\s*(?:native|cinterop)\s*\.\s*internal\b")
LOGGING = re.compile(r"\b(android\.util\.Log\b|Log\.[dviwe]\s*\(|Log\.wtf\s*\(|println\s*\(|print\s*\(|printStackTrace\s*\(|"
                     r"System\.(out|err)\b|Timber\.)|" + NATIVE_LOG_FORM)

LOGGING_OVER_LINES = re.compile(r"\b(?:android\s*\.\s*util\s*\.\s*Log\b|Log\s*\.\s*(?:[dviwe]|wtf)\s*\(|"
                                r"Timber\s*\.\s*\w|System\s*\.\s*(?:out|err)\b|\.\s*printStackTrace\s*\()")
NOTIFY_SETTERS = ("setContentTitle", "setContentText", "setTicker", "setSubText", "setContentInfo")
# A notification's other text (D-247, item 12): a big-text or inbox style's lines and titles, a messaging style's
# title. A messaging style's lines and people are read by MESSAGE_SINKS (D-271; L3: this said they were read here).
NOTIFY_STYLE_SETTERS = ("bigText", "addLine", "setBigContentTitle", "setSummaryText", "setConversationTitle")
FIXED_TEXT = re.compile(r'^\s*(("[^"$]*")|((\w+\.)?getString\(R\.string\.\w+\))|'
                        r'((\w+\.)?getQuantityString\(R\.plurals\.\w+,\s*(?P<count>\w+)(,\s*(?P=count))?\))|(R\.string\.\w+))\s*$', re.ASCII)

# The safe patterns (FIXED_TEXT, SAFE_NAME_PART, SAFE_URL_VALUE, FIXED_WEB) judge ASCII only (re.ASCII): template names
# are read with Python's Unicode tables, which take more letters than Kotlin 2.0.21's, so a name holding a non-ASCII
# character is never judged safe (D-240 rounds 4 and 5). A plural's format argument must be its count (round 5), and
# only a name that is a file or target (`pdfFile`, `file`, `target`) is a file already built (round 5).
SAFE_NAME_PART = re.compile(
    r'^\s*(("[^"$]*")|([A-Z][A-Z0-9_]*)|(UUID\.randomUUID\(\)\.toString\(\))|((\w+\.)*stableHash\([^)]*\))|'
    r'(System\.currentTimeMillis\(\))|((\w+File|file|target)(\([^()]*\))?\.name)|(\w+\.type\.\w+(Name|name)))\s*$', re.ASCII)
# Kotlin's names: a letter (Unicode Lu, Ll, Lt, Lm, Lo) or `_`, then letters, `_` and decimal digits (Nd). Python's
# `\w` also takes other numbers (No, Nl: `²`, `Ⅻ`), which end a Kotlin name (Kotlin 2.0.21's lexer, D-240 review). Its
# letters still follow the running Python's Unicode tables, newer than Kotlin's: so the safe patterns judge ASCII only.
_NOT_IN_NAME = "".join(re.escape(chr(c)) for c in range(sys.maxunicode + 1)
                       if unicodedata.category(chr(c)) in ("No", "Nl") and re.match(r"\w", chr(c)))
NAME = r"[^\W\d%s][^\W%s]*" % (_NOT_IN_NAME, _NOT_IN_NAME)
# A template: `${...}`, or a short one, `$name`, `$`a name`` or a name in any script (`$élève`), as Kotlin reads them
# (D-240 review). Read with `templates`, which gives a backtick name without its backticks.
TEMPLATE = re.compile(r"\$\{([^}]*)\}|\$(`[^`\n]+`|" + NAME + ")")


# A short template only: after a text's last `}` no `${...}` closes, so none is tried there (D-273: each unclosed `${`
# read to the text's end, quadratic). Its first group is always empty, as TEMPLATE's is for a short one.
TEMPLATE_TAIL = re.compile(r"\$()(`[^`\n]+`|" + NAME + ")")
DOLLAR = re.compile(r"\$")


def template_matches(text: str, start: int = 0, overlapping: bool = False) -> list:
    """TEMPLATE's matches in [text] from [start], in linear time (D-273): as `finditer`, or, [overlapping], one at every
    `$` (as `matches_from`), where a `${` before the `}` of one already read is skipped: its value is the end of that
    one's, which holds `${` and so is never a safe value (judged with it, fail closed)."""
    cut = max(start, text.rfind("}") + 1)
    if not overlapping:
        return list(TEMPLATE.finditer(text, start, cut)) + list(TEMPLATE_TAIL.finditer(text, cut))
    out, read_to = [], -1  # read_to: the `}` that ends the last `${` read
    for k in (d.start() for d in DOLLAR.finditer(text, start)):
        if text.startswith("${", k):
            if k < read_to or k >= cut:
                continue
            read_to = text.find("}", k)
        m = TEMPLATE.match(text, k)
        if m:
            out.append(m)
    return out


def templates(text: str) -> list:
    """Each template's value in [text]: the code of `${...}`, or a short template's name. A backtick name is read
    without its backticks only when it is a plain name (`$`childId`` as `childId`, also as `${`childId`}`); any other
    backtick text (`$`stableHash($p)``, padded, an expression) stays as written, so no safe pattern takes it for code
    (D-240 round 4: an escaped dollar before backtick text is plain text, and the template inside it is real)."""
    return [v for m in template_matches(text) for v in template_values(m, text)]


def template_values(m, text: str) -> list:
    """The value of the template [m] found in [text] (see `templates`)."""
    def plain(value: str) -> str:
        inner = value.strip()
        named = len(inner) > 2 and inner[0] == inner[-1] == "`" and re.fullmatch(NAME, inner[1:-1])
        return inner[1:-1] if named else value
    a, b = (g or "" for g in m.groups())
    out = [plain(a) if a else plain(b)]
    k = m.start()
    while k > 0 and text[k - 1] == "\\":
        k -= 1
    if a and (m.start() - k) % 2:
        # An escaped dollar: in a one-quote string `\${...}` is plain text and a template inside it is real
        # (`"\${stableHash($p)}.pdf"` puts `p` in); in a raw string `\` is text and the template is real. The kind of
        # string is not known here, so both are read (D-247, item 6; fail closed).
        out += templates(a)
    return out


SAFE_URL_VALUE = re.compile(
    r"^\s*(MobileApi\.)?(encodeQuery\()?\s*(\w+\.)*(\w*[a-z0-9]I[dD]s?|\w*_ids?|[iI][dD]s?|\w*[uU]uids?|\w*UUIDs?|uuids?|\w*[gG]uids?|ref|cursor|before|page|limit|wire|PAGE_SIZE|"
    r"[A-Z][A-Z0-9_]*|\w+\.wire|\w+\.iso\(\)|iso\(\)|wire)\s*\)?\s*$", re.ASCII)
PERSONAL = re.compile(r"(?i)(name|email|phone|address|note|text|comment|reason|title|subject|body|search|collector|"
                      r"message|answer|password|dob|birth)")
PERSON_PROPERTY = (r"name|childName|studentName|pupilName|teacher|teachers|teacherName|requestedBy|decidedBy|child|"
                   r"collector|collectorName|author|authorName|sender|senderName|from|message|note|notes|body|reason|comment|"
                   r"feedback|answer|text|email|phone|displayName|fullName|firstName|lastName")
PERSON_TEXT = re.compile(r"\b(?:val|var)\s+(" + PERSON_PROPERTY + r")\s*:\s*"
                         r"(?:String|List<String\??>|Set<String\??>|Collection<String\??>|Map<String,\s*String\??>)\??")
DATA_CLASS = re.compile(r"\bdata\s+class\s+(\w+)\s*(?:<[^>]*>)?\s*(?:(?:private|internal|public|protected)\s+)?"
                        r"(?:constructor\s*)?\(")
# The throwable's name and its parenthesis; its qualifier is read back from there (`exception_calls`), so a chain of
# names is read once, not once per name in it (D-247 review, L1: a qualifier pattern before the name took 19 s on
# `a . a . a ...`).
THROWABLE_NAME = re.compile(r"(?<![\w`])(`[^`\n]*(?:Exception|Error)`|(?:[^\W\d]\w*)?(?:Exception|Error)|Throwable|error|"
                            r"TODO)\s*\(")
_QUALIFIER_PART = re.compile(r"(?:`[^`\n]+`|\w+)\Z")


class ThrowableCall:
    """A call of a throwable found by `exception_calls`: where it starts (its qualifier's first name), where its `(`
    ends, its name, and whether it has a qualifier."""
    def __init__(self, start: int, end: int, kind: str, qualified: bool):
        self.start_at, self.end_at, self.kind, self.qualified = start, end, kind, qualified

    def start(self) -> int:
        return self.start_at

    def end(self) -> int:
        return self.end_at


def exception_calls(code: str) -> list:
    """Each throwable call in [code], as the D-240 rules read them (rounds 7 and 8, D-247 item 16): any qualifier before
    a name ending in Exception (`java.io.IOException(`, `Outer.InnerException(`, bare `Exception(`); a package
    qualifier only (lower-case parts) before Throwable or a name ending in Error, so the app's own `Problem.Error(` is
    none; `error` and `TODO` bare or as `kotlin.error(` and `kotlin.TODO(` (a method `log.error(` is none). A qualifier
    may break its line at a dot, and any part may be a backtick name. A name starting lower-case (`handleException`,
    `onError`) is a function, not a throwable."""
    out = []
    for m in THROWABLE_NAME.finditer(code):
        kind = m.group(1).strip("`")
        if kind.endswith(("Exception", "Error")) and kind[:1].islower():
            continue
        parts, at = [], m.start()
        while True:
            k = at
            while k > 0 and code[k - 1] in KOTLIN_SPACE:
                k -= 1
            if k == 0 or code[k - 1] != ".":
                break
            k -= 1
            while k > 0 and code[k - 1] in KOTLIN_SPACE:
                k -= 1
            if k > 0 and code[k - 1] == "`":  # a backtick part, read back to its opening backtick however long (round 2)
                j = code.rfind("`", 0, k - 1)
                if j >= 0 and "\n" not in code[j:k]:
                    parts.insert(0, code[j + 1:k - 1])
                    at = j
                    continue
            part = _QUALIFIER_PART.search(code, max(0, k - 256), k)
            if not part:
                at = -1  # a call on a value (`x().Error(`, `a?.Error(`): no throwable
                break
            at = part.start()
            if at == max(0, k - 256):
                while at > 0 and (code[at - 1].isalnum() or code[at - 1] == "_"):
                    at -= 1  # a part longer than the window is read whole (re-verify, low 1)
            parts.insert(0, code[at:k].strip("`"))
        if at < 0 or (at > 0 and (code[at - 1].isalnum() or code[at - 1] in "_.`")):
            continue
        if kind in ("error", "TODO"):
            ok = parts in ([], ["kotlin"])
        elif kind.endswith("Exception"):
            ok = True
        else:
            ok = all(re.fullmatch(r"[a-z_]\w*", p) or (p[:1].islower() or p[:1] == "_") for p in parts)
        if ok:
            out.append(ThrowableCall(at, m.end(), kind, bool(parts)))
    return out


LAZY_CHECK = re.compile(r"\b(require|check|requireNotNull|checkNotNull)\s*\(")
FIXED_WEB = re.compile(r'^\s*(("https://[^"$]*")|("\$\{?\w*[oO]rigin\}?/[a-z/-]*")|(\w*[oO]rigin)|'
                       r'((\w+\.)?\w*[oO]rigin\s*\+\s*"/[a-z/-]*"))\s*$', re.ASCII)


def calls(line: str, name: str, plain: str):
    """Each call of [name] in [line] (not a method of another object, not a class declaration): its top-level args.
    [plain] is the same line with string text blanked (`strings_blanked`, D-216): a call is found only in code, and its
    arguments are split on code only, their text taken from [line] (D-222: the only reading)."""
    yield from _calls_by_reader(line, name, plain)


# A declaration of a sink's name, not a call: `class File(`, `fun setContentText(`, and an extension's,
# `fun Builder.setContentText(` or `fun <T> File.resolve(` (re-verify, low 3; a method's dot reads as a blank here).
DECLARED = r"\b(?:class|interface|object|fun(?:\s*<[^>]*>)?(?:\s+[\w.<>?]+)?)[.\s]*$"
# What may stand before a keyword that is not one: a class literal's `::class` (`C::class`, `C :: class`, also cut
# over lines), a member's dot on the same line, or a backtick right against it (`` `fun` `` is a name). The window
# crosses lines, so a declaration cut over lines (`fun\n    File(`) is still one, and a line ending in `C::class` is
# no declaration of the next line's call (D-247, liaison's replay MH1); a line ending in a backtick name or a dot lends
# nothing to a keyword on the next line (D-271, L1: `val k = `my value`` then `class File(\n...` was a finding).
NOT_A_KEYWORD = re.compile(r"(?:::\s*|\.[ \t]*|`)\Z")  # \Z: `$` also matches before a last newline


def declared(plain: str, pos: int) -> bool:
    """Whether the name at [pos] in [plain] (string text blanked) is declared there, not called: a keyword before it,
    over lines too, that is no class literal's, member's or backtick name's (`DECLARED`, `NOT_A_KEYWORD`)."""
    window = before(plain, pos)
    m = re.search(DECLARED, window)
    return bool(m) and not NOT_A_KEYWORD.search(window, 0, m.start())


def before(plain: str, pos: int) -> str:
    """Up to 128 characters of [plain] before [pos]; a name cut at the window's start is marked as one (`x`), so its
    end is never read as a keyword's (re-verify round 2: `myfun` cut to `fun`)."""
    start = max(0, pos - 128)
    cut = start > 0 and (plain[start - 1].isalnum() or plain[start - 1] == "_")
    return ("x" if cut else "") + plain[start:pos]


def package_start(plain: str, pos: int) -> int | None:
    """Where the call whose name starts at [pos] in [plain] starts: at [pos], or at its package qualifier's first part
    (`android.app.NotificationChannel(`, `java.io\n    .File(`: lower-case parts, a blank or a line break allowed at
    each dot), read back by hand, so a long chain is read once (linear). None when a dot comes before it and what
    stands before that dot is no package part (`x().File(`, `Outer.File(`): no call of the sink. D-271: a qualifier
    cut before a sink, and any package not written out in CALL_SINKS, were missed; a lower-case value before it
    (`x.File(`) is read as a package (fail closed)."""
    at = pos
    while True:
        k = at
        while k > 0 and plain[k - 1] in KOTLIN_SPACE:
            k -= 1
        if k == 0 or plain[k - 1] != ".":
            return at
        k -= 1
        while k > 0 and plain[k - 1] in KOTLIN_SPACE:
            k -= 1
        j = k
        while j > 0 and (plain[j - 1].isascii() and (plain[j - 1].isalnum() or plain[j - 1] == "_")):
            j -= 1
        if j == k or not (plain[j].islower() or plain[j] == "_") or (j > 0 and (plain[j - 1].isalnum() or plain[j - 1] in "_`")):
            return None
        at = j


def spaced(pattern: str) -> str:
    """[pattern] with a blank or a line break allowed at each of its dots (`Files\n    .createTempFile(`, D-271)."""
    return pattern.replace(r"\.", r"\s*\.\s*")


def _calls_by_reader(line: str, name: str, plain: str):
    for m in re.finditer(r"(?<!\w)" + spaced(name) + r"\s*\(", plain):
        start = package_start(plain, m.start())
        if start is None or declared(plain, start):
            continue
        # Read at most CUT_CALL_MAX characters, sliced, not built one by one: nested calls on one line are linear
        # (D-271 re-verifier: `s.addMessage(` 20,000 times over took 15 s). A longer call is a finding of its own.
        close = paren_closes(plain).get(m.end() - 1)  # one pass per line, cached
        if close is not None and close - start > CUT_CALL_MAX:
            yield Args([TOO_LONG], too_long=True)  # one unsafe value, so every reader of it fails (re-verifier 2, H1)
            continue
        if close is not None:
            # D-277 (item 4): its arguments split at the commas found for it in one pass over [plain] (`paren_commas`):
            # nested calls on a line had each been read to its close, a character at a time.
            cuts = paren_commas(plain).get(m.end() - 1, ())
            args = [line[a:b] for a, b in zip([m.end()] + [k + 1 for k in cuts], list(cuts) + [close - 1])]
            if len(args) > 1 and not args[-1].strip():
                args.pop()  # a trailing comma adds no argument (D-247: `File(dir, name,)` has two)
            yield Args(a.strip() for a in args)
            continue
        # An unclosed call (it goes on past the line) is read for 256 characters at most: the line checks leave it
        # to `cut_call_problems`, and the URL readers judge its first argument, marked never complete.
        args, depth, last = [], 0, m.end()
        stop = close if close is not None else min(len(plain), m.end() + 256)
        for k in range(m.end(), stop):
            c = plain[k]
            if c in "([{":
                depth += 1
            elif c in ")]}":
                if depth == 0:
                    cur = line[last:k]
                    if cur.strip() or not args:
                        args.append(cur)  # a trailing comma adds no argument (D-247: `File(dir, name,)` has two)
                    break
                depth -= 1
            elif c == "," and depth == 0:
                args.append(line[last:k])
                last = k + 1
        else:
            cur = line[last:stop]
            args.append(cur + " \u2026" if cur.strip() else cur)  # the call goes on past this line: never complete
            if stop < len(plain):
                args.append(TOO_LONG)  # read no further: what follows is unread, so it fails (re-verifier 2, H2)
            yield Args((a.strip() for a in args), cut=True)
            continue
        yield Args(a.strip() for a in args)


TOO_LONG = "\u2026 a call too long to read"


@functools.lru_cache(maxsize=8)
def paren_commas(plain: str) -> dict:
    """For each opening bracket in [plain] (string text blanked), the commas directly inside it, found in one pass."""
    out, stack = {}, []
    for m in COMMA_MARKS.finditer(plain):
        c = m.group()
        if c in "([{":
            stack.append(m.start())
        elif c == ",":
            if stack:
                out.setdefault(stack[-1], []).append(m.start())
        elif stack:
            stack.pop()
    return out


COMMA_MARKS = re.compile(r"[()\[\]{},]")


class Args(list):
    """A call's top-level arguments; [cut] when the call goes on past the text read (its line), so the line checks
    leave it to the whole call's reading (`cut_call_problems`, D-247)."""
    def __init__(self, items=(), cut=False, too_long=False):
        super().__init__(items)
        self.cut, self.too_long = cut, too_long


def methods(line: str, name: str, plain: str):
    """Each call of the method [name] (after a dot): its top-level args."""
    dotted = re.compile(r"\." + name + r"(?=\s*\()")  # `.name(` or `.name (`: the dot becomes a space, same length
    blank_dot = lambda m: " " + m.group()[1:]  # D-277: [name] may be a pattern (`format<T>`), so the text is kept
    plain = dotted.sub(blank_dot, plain)
    for args in calls(dotted.sub(blank_dot, line), name, plain):
        yield args


def _exponent(plain: str, i: int) -> bool:
    """Whether the `+` at [i] is a number's exponent sign (`1e+5`, `2.5E+3`): read back over the number only."""
    if i < 2 or plain[i - 1] not in "eE":
        return False
    k = i - 1
    while k > 0 and (plain[k - 1].isdigit() or plain[k - 1] in "._"):
        k -= 1
    return k < i - 1 and plain[k].isdigit() and (k == 0 or not (plain[k - 1].isalnum() or plain[k - 1] == "_"))


def plus_parts(expr: str) -> list:
    """[expr] split on its top-level `+`, read on code only (`strings_blanked`), spaced or not: `"r-"+pupil.name+".pdf"`
    is three parts (D-247, item 10: a spaced `+` alone was split, so that was one literal and passed)."""
    plain = strings_blanked(expr)
    parts, depth, last, seen = [], 0, 0, False  # [seen]: code before (D-275: `plain[:i].strip()` per `+` was quadratic)
    for i, c in enumerate(plain):
        if c in "([{":
            depth += 1
        elif c in ")]}":
            depth -= 1
        elif c == "+" and depth == 0 and not plain.startswith("+=", i) and seen and not _exponent(plain, i):
            parts.append(expr[last:i])
            last = i + 1
        seen = seen or not c.isspace()
    parts.append(expr[last:])
    return [p.strip() for p in parts]


# Words that name a person: a file or a target named with one (`pupilFile`, `childTarget`), or a file built by a call
# given one (`file(child)`), is not trusted to be a file built from a fixed pattern (D-247, item 5).
PERSON_WORD = re.compile(r"(?i)(pupil|child|kid|student|teacher|guardian|parent|person|people|family|collector|"
                         r"author|sender|user|member|staff)")


# D-288 (item 2): `feedback`, `requestedBy`, `decidedBy`, `child` and `from` (in `PERSON_PROPERTY`) judged by their word
# too. `child` and `from` only as a property, never a call (`family(t).child("t", it)` in a test) or a named argument.
PERSON_PROPERTY_WORD = re.compile(r"(?:[tT]eacher|[aA]uthor|[sS]ender)s?(?![a-z])"  # not `Authorization`
                                  r"|[fF]eedback(?![a-z])|(?:requested|decided)By(?![a-z])"
                                  r"|[cC]hild(?:ren)?(?![a-z])(?!\s*\()|(?<![\w$])from(?![\w$])(?!\s*[(=])")


def person_value(value: str) -> bool:
    """D-282 (item 2): a value named with a person's word, `PERSONAL`'s (`c.name`) or a person property outside it
    (`c.teacher`, `c.author`, `c.sender`), for the readers that judge a value by its word (a `query =` value given
    whole, an alternative after URL text). Not `PERSON_WORD` whole: `family(t).child("t", it)` in a test is no person's
    value. `PERSONAL` itself is unchanged: `bad_url_value` reads it, so `c.teacherId` stays an id."""
    return bool(PERSONAL.search(value) or PERSON_PROPERTY_WORD.search(value))


BUILT_FILE = re.compile(r"^\s*(\w+?)?(File|file|target)(\(([^()]*)\))?\.name\s*$")


def safe_name(expr: str) -> bool:
    expr = expr.strip()
    if not expr:
        return False
    for part in plus_parts(expr):
        if part.startswith('"') and part.endswith('"') and len(part) > 1:
            if not all(_safe_name_part(v) for v in templates(part)):
                return False
        elif not _safe_name_part(part):
            return False
    return True


def _safe_name_part(part: str) -> bool:
    if not SAFE_NAME_PART.match(part):
        return False
    built = BUILT_FILE.match(part)
    return not (built and PERSON_WORD.search((built.group(1) or "") + " " + (built.group(4) or "")))


# A folder's value in a path's text: a folder's name (FOLDER, or `base`), or its path (`dir.path`, `base.absolutePath`),
# with no person's word in it (D-271).
FOLDER_VALUE = re.compile(r"^\s*(?:[\w.]*\.)?(?:dir|directory|root|folder|base|\w*Dir|\w*Directory)(?:\([^()]*\))?"
                          r"(?:\.(?:path|absolutePath|canonicalPath)|\.toPath\(\))?\s*$", re.ASCII)


def safe_path(expr: str) -> bool:
    """A one-argument file's path: one string literal whose last part (after its last `/` written as the string's own
    text, never one in a template's code) holds fixed patterns only, and whose folder part holds fixed patterns or a
    folder's values (`FOLDER_VALUE`): a value there names a folder (D-271; D-247 let the folder part hold any value,
    and a `/` in a template's code, `${if (a) "/" else ""}`, ended it; review H1: a folder-named value is never the
    file's name). Anything else is judged as a name (D-247, item 5)."""
    expr = expr.strip()
    if len(plus_parts(expr)) == 1 and expr.startswith('"') and expr.endswith('"') and len(expr) > 1:
        plain = strings_blanked(expr)
        found = list(TEMPLATE.finditer(expr))
        in_template = bytearray(len(expr))
        for m in found:
            in_template[m.start():m.end()] = b"\x01" * (m.end() - m.start())
        slashes = [i for i, c in enumerate(expr) if c == "/" and plain[i] == " " and not in_template[i]]
        # A trailing `/` or `/.` names no file: the part before it is the name (re-verifier, H1: `File("/data/$base/")`
        # is the file `$base`); `..` names a folder above, read fail closed.
        # The text after each slash, the closing quotes (a raw string's extra ones too) taken off (re-verifier 2:
        # `"$base//"`, `"""$base/"""`, `"$base/./"`).
        # Each part read by its text (D-272): `\u002E`, `${""}`, `${"."}` are `.` and empty parts too.
        raw = expr.startswith('"""') and len(expr) >= 6
        closing = len(expr) - len(expr.rstrip('"'))  # the closing quotes, a raw string's extra ones too (as before)

        def part(start: int, stop: int) -> str:
            seg = expr[start:stop - closing if stop == len(expr) else stop]
            return literal_text('"""%s"""' % seg if raw else '"%s"' % seg)
        # A part's text may hold `/` itself (`\\u002F`, `${"/."}`; review 1): its pieces are read.
        end = len(expr)
        while slashes and all(p in ("", ".") for p in part(slashes[-1] + 1, end).split("/")):
            end = slashes.pop()
        if ".." in (part(slashes[-1] + 1, end) if slashes else part(1 if not raw else 3, end)).split("/"):
            return False
        # Re-verifier 1: a last part that may be `..` (`"$dir/..$EXT"`) fails. One that may name nothing
        # (`"$dir/$EXT"`) leaves a folder's value as the name, which FOLDER_VALUE takes only with no person's word.
        last = part(slashes[-1] + 1, end) if slashes else part(3 if raw else 1, end)  # re-verifier 2: `"..$EXT"` too
        if any(_part_kind(x) == "above" for x in last.split("/")):
            return False
        cut = slashes[-1] if slashes else -1
        return all(_safe_name_part(v) or (m.end() <= cut and FOLDER_VALUE.match(v) and not PERSON_WORD.search(v))
                   for m in found for v in template_values(m, expr))
    return safe_name(expr)


def bad_url_value(value: str) -> bool:
    plain = value.replace("encodeQuery(", "")
    return not SAFE_URL_VALUE.match(value) or bool(PERSONAL.search(plain))  # the anchored match first (D-274: cost)


# A URL key: a name, or one with brackets, dashes, dots or escapes (`filter[name]`, `who-is`, `w.ho`, `a%5Bb%5D`), or
# a template (`$KEY`, `${KEY}`): every key is judged, not only `\w+` ones (D-247, items 2 and 11), and one holding any
# other character a query key may hold (`a:b`, `a~b`, `a+b`, `a@b`; D-271). D-272: a key of any of these pieces mixed
# (`na\$me`, an escaped `$`; `a${x}b`; `${"$"}name`): each piece starts at a character no other piece starts at, so
# a run of them is read once, never split two ways.
KEY_CHARS = "[\\w\\[\\].%:~+!*'(),;@/-]"
# D-273: a key read by its spelling as well as its text: any escape (`\u006e`, `\$`), and a key cut by a join of two
# literals (`"?na" + "me="`, `"?na".plus("me=")`); a template's code holds no `${`, so each `?` reads at most to the
# next one (an unclosed `${` had read to the line's end from each `?`: quadratic).
_KEY_PIECE = KEY_CHARS + r"|\\.|\$(?!\{)|\$\{(?:[^}$\n]|\$(?!\{))*\}"
URL_KEY = r"(?:" + _KEY_PIECE + r"|\"[\s(]*(?:\+|\.\s*plus\s*\()[\s(]*\")+"
# A key within one literal: APPENDED reads from every quote, so a key run through joins from each was quadratic; a
# key cut by a join is read there from its second literal (`"me=" + c.name`), once URL_PAIR has found the text.
LITERAL_KEY = r"(?:" + _KEY_PIECE + r")+"
# `?`, `&` and `=` in a URL, also as their escapes (D-273: `\u003Fname=`, `&name\u003D`).
URL_SEP = r"(?:[?&]|\\u003[fF]|\\u0026|\$\{\s*[\"'](?:[?&]|\\u003[fF]|\\u0026)[\"']\s*\})"  # `${"?"}` too
URL_EQ = r"(?:=|\\u003[dD]|\$\{\s*[\"'](?:=|\\u003[dD])[\"']\s*\})"  # `${"="}` too (review 1)
# A value appended by `+` or by `.plus(` (D-271, M2: `"...?name=".plus(c.name)`).
APPENDED = re.compile(r'"(?:[^"]*' + URL_SEP + ')?(?:' + LITERAL_KEY + ')?' + URL_EQ + r'"+\s*(?:\)\s*)*(?:\+|\.\s*plus\s*\()\s*')  # `("name=") +` (D-272)


def operand(expr: str, plain: str, start: int) -> str:
    """The operand of [expr] that begins at [start]: up to its first top-level `+`, `,` or closing bracket, read on code
    only ([plain]), so each value appended is read to its own end, not to the line's (D-247, item 7: the line's rest
    was read once per value, so time grew with the cube of the values on a line)."""
    depth = 0
    for m in OPERAND_MARKS.finditer(plain, start):  # D-274: only the characters that matter are visited (cost)
        c, i = m.group(), m.start()
        if c in "([{":
            depth += 1
        elif c in ")]}":
            if depth == 0:
                return expr[start:i].strip()
            depth -= 1
        elif depth == 0 and plain[start:i].strip():
            return expr[start:i].strip()
    return expr[start:].strip()


OPERAND_MARKS = re.compile(r"[()\[\]{}+,]")
BRACKETS = re.compile(r"[()\[\]{}]")


def unsafe_url_values(expr: str, plain: str) -> list:
    """Values interpolated into, or appended to, a URL query or path in [expr] that are not safe. [plain] is [expr]
    with string text blanked, so a value appended is split from what follows on code only."""
    bad = [v for v in templates(expr) if bad_url_value(v)]
    # Text ending in `name=` with a value appended: an ordinary string's close, or a raw string's, also one ending in
    # extra quotes (D-222).
    for m in appended_finditer(expr):
        rest = operand(expr, plain, m.end())
        if bad_url_value(rest):
            bad.append(rest)
    return bad


def code_only(text: str) -> str:
    """[text] with comments blanked out (newlines kept, so line numbers hold); strings are kept as they are. Reads
    strings, raw strings, templates and char literals as `strings_blanked` does, so a `'"'` or a `"//"` in text is never
    taken for the start of a string or a comment (D-183)."""
    return _read(text)[0]


# A line of import or package headers and nothing else, judged on the blanked view (the lead, a mark, blanked): a
# header is names only (dotted, `.*`, an alias), and one line may hold several, joined by `;`. Round 5
# took any text up to whitespace or `;` as the name, so as `import` is a soft keyword, `import\t(File(...))`,
# `/* c */ import (...)` or `import/* c */(...)` was skipped (round 6, BYP5-1). Linear: each `\s*` is followed by
# `;` or the end.
_HEADER = r"(import|package)\s+\w[\w.]*(\.\*)?(\s+as\s+\w+)?"  # names only, a name first: `import .x` is none (item 4)
HEADER_LINE = re.compile(rf"\s*{_HEADER}(\s*;\s*{_HEADER})*\s*(;\s*)?")
# A file annotation (`@file:JvmName("X")`, `@file:Suppress(...)`) may stand before the headers.
FILE_ANNOTATION = re.compile(r"(?:\s*@file\s*:\s*(?:\w+(?:\.\w+)*(?:\((?:[^()]|\([^()]*\))*\))?|\[[^\]]*\]))+\s*")


# What the line checks find by name: an alias or a reference of one hides its calls from them (D-247, item 3), so an
# import alias, a typealias or a callable reference of one is a finding.
SINK_NAMES = (r"println|print|printStackTrace|Log|Timber|System|File|Files|createTempFile|Multipart|singleFile|FilePart|"
              r"Paths|openInBrowser|NotificationChannel|NotificationChannelCompat|NotificationCompat|Notification|Action|"
              r"error|TODO|require|check|requireNotNull|checkNotNull|Throwable|\w*Exception|\w*Error|"
              + "|".join(NOTIFY_SETTERS + NOTIFY_STYLE_SETTERS) + "|addAction|resolve|resolveSibling|"
              # D-271: the sinks added with it
              r"openFileOutput|openFileInput|getFileStreamPath|deleteFile|getDatabasePath|getDir|getSharedPreferences|"
              r"addMessage|setName|MessagingStyle")
IMPORT = re.compile(r"\bimport\s+([\w`]+(?:\.[\w`]+)*(?:\.\*)?)(?:\s+as\s+(\w+))?")
# A static import that brings a log call in by a bare name (`import java.lang.System.out`, then `out.println(x)`;
# `import android.util.Log.d`; `import timber.log.Timber.Forest.d`): item 15.
STATIC_LOG = re.compile(r"(?:^|\.)System\.(?:out|err|\*)$|^android\.util\.Log\.|(?:^|\.)Timber\.|"
                        # D-316: Kotlin/Native's by name, a descriptor write, and platform.posix's or platform.darwin's
                        # whole package (which would bring `write` in by its bare name)
                        r"(?:^|\.)(?:" + "|".join(NATIVE_LOG_NAMES) + r")$|^platform\.\w+\.(?:write|pwrite|writev)$|"
                        r"^platform\.(?:posix|darwin)\.\*$|^kotlinx?\.(?:native|cinterop)\.internal\.")
# A static import of a checked call by its bare name (`import java.io.File.createTempFile`, `java.nio.file.Files.*`,
# `kotlin.io.path.*`): review M3.
# `Path.of` and `Path.*` only as java.nio.file's, as the alias check reads `Path` (D-271, L2: Compose's
# `androidx.compose.ui.graphics.Path.*` is no sink). `kotlin.io.path.div` is the import a path's `/` needs
# (`dir / name`, an operator no call check sees), so it is a finding of its own, reviewed by hand (D-271).
STATIC_CALL = re.compile(r"(?:^|\.)Files?\.(?:createTempFile|\*)$|(?:^|\.)Paths\.(?:get|\*)$|^java\.nio\.file\.Path\.(?:of|\*)$|^kotlin\.io\.path\.(?:createTempFile|div|\*)$|"
                         r"(?:^|\.)MessagingStyle\.(?:Message|\*)$")
# `Path` only as java.nio.file's: Compose's and Android's graphics `Path` is no sink (D-247 replay review, low).
ALIASED = re.compile(r"(?:^|\.)`?(?:" + SINK_NAMES + r")`?$|^java\.nio\.file\.Path$|(?:^|\.)(?:Action|NotificationChannelCompat)\.Builder$|"
                     r"(?:^|\.)MessagingStyle\.Message$")  # a typealias of the nested Message too (D-271 re-verifier)
TYPEALIAS = re.compile(r"\btypealias\s+(?:\w+|`[^`\n]+`)\s*(?:<[^=]*>)?\s*=\s*([\w.`]+)")  # a backtick name too (D-271)
# D-271 (the rest of M4): an import, a typealias or a reference cut over lines (Kotlin lets a name break its line at a
# dot, and `::` take its name on the next line), read on the whole blanked text; one on one line is the line checks'.
IMPORT_OVER_LINES = re.compile(r"\bimport\s+([\w`]+(?:\s*\.\s*[\w`]+)*(?:\s*\.\s*\*)?)(?:\s+as\s+(\w+))?")
TYPEALIAS_OVER_LINES = re.compile(r"\btypealias\s+(?:\w+|`[^`\n]+`)\s*(?:<[^=]*>)?\s*=\s*([\w`]+(?:\s*\.\s*[\w`]+)*)")
REFERENCE = re.compile(r"(?:\b(?:Log|Timber|System\s*\.\s*(?:out|err))\s*::)|\b(?:Paths\s*::\s*get|Path\s*::\s*of)\b|::\s*`?(?:" + SINK_NAMES +
                       r")`?(?![\w$])")  # after any receiver too: `builder::setContentText`, `dir::resolve` (review M2)


# A backtick keyword stays a name (`` x `fun` File(...) `` is an infix call): Kotlin's hard keywords (re-verify round 2).
HARD_KEYWORDS = frozenset("as break class continue do else false for fun if in interface is null object package "
                          "return super this throw true try typealias typeof val var when while".split())


def _word_char(c):
    return c.isalnum() or c in "_$"


def unwrap_names(code: str) -> tuple:
    """[code] (comments blanked) and its blanked view, with the backticks of every backtick name in code that is a plain
    name removed from both (newlines kept, so line numbers hold). Imports, calls, references and log calls written with
    backtick names are then read as written plain (D-247 review M1, re-verify)."""
    plain = strings_blanked(code)
    if "`" not in code:
        return code, plain
    keep, shown = [True] * len(code), list(plain)
    # Code's backticks only (a string's are blanked, round 2), paired within each line, so a lone one (no Kotlin that
    # compiles) shifts no later pair (round 3).
    pairs, line_ticks = [], []
    for i, c in enumerate(plain):
        if c == "`":
            line_ticks.append(i)
        elif c == "\n":
            pairs += zip(line_ticks[::2], line_ticks[1::2])
            line_ticks = []
    pairs += zip(line_ticks[::2], line_ticks[1::2])
    for a, b in pairs:
        inner = code[a + 1:b]
        if "\n" not in inner and re.fullmatch(NAME, inner) and inner not in HARD_KEYWORDS:
            keep[a] = keep[b] = False
            shown[a + 1:b] = inner  # the blanked view had blanked the name
    # A run of removed backticks between two name characters (``return`x` ``, ``A`package``, ``n`to``println` ``, two
    # names back to back) ends a token: it reads as one space. Decided on [code] alone, so both views stay in step.
    space_before, last, run = set(), "", False
    for i, (c, k) in enumerate(zip(code, keep)):
        if not k:
            run = True
            continue
        if run and _word_char(last) and _word_char(c):
            space_before.add(i)
        run, last = False, c

    def joined(chars):
        return "".join((" " if i in space_before else "") + c for i, (c, k) in enumerate(zip(chars, keep)) if k)
    return joined(code), joined(shown)


def header_problems(plain: str, pattern=IMPORT) -> list:
    """Imports on a header line that hide a checked call from the line checks: a static import of a log call, or an
    alias of a checked call or throwable (D-247, items 3, 15). Read on the blanked view, as headers are."""
    out = []
    for m in pattern.finditer(plain):
        target = "".join(m.group(1).replace("`", "").split())
        if STATIC_LOG.search(target):
            out.append(f"a static import of a log call, so its calls are never seen: {target} (logging)")
        elif STATIC_CALL.search(target):
            out.append(f"a static import of a checked call hides its calls: {target}")
        elif m.group(2) and ALIASED.search(target):
            out.append(f"an import alias of a checked call or throwable hides its calls: {target} as {m.group(2)}")
    return out


def alias_problems(plain: str, pattern=TYPEALIAS) -> list:
    """A typealias of a checked class or throwable, or a callable reference to a checked call, on a code line: its
    calls are made by another name, so no check sees them (D-247, items 3 and 16)."""
    out = []
    for m in pattern.finditer(plain):
        target = "".join(m.group(1).replace("`", "").split())
        # A bare `Path` may be java.nio.file's (imported by name or by `*`): judged as one (fail closed; re-verify).
        if ALIASED.search(target) or target == "Path":
            out.append(f"a typealias of a checked class or throwable hides its calls: {m.group(1)}")
    for m in REFERENCE.finditer(plain):
        out.append(f"a reference to a checked call hides its arguments: {' '.join(m.group(0).split())}")
    return out


def reading_faults(text: str) -> list:
    """Where [text] reaches a state that Kotlin that compiles never reaches (D-240 review): a line break inside a
    one-quote string's text, or the file's end inside a string, a raw string, a template or a block comment. Each is
    (line, what): the line where that string, template or comment began. The reader is then out of step with Kotlin,
    so the gate fails the file rather than trust its reading (fail closed)."""
    return list(_read(text)[1])  # a copy: the reading is cached (round 5)


# What Kotlin skips at a file's start: a byte-order mark, then a first-line shebang (`#!/usr/bin/env kotlin`). Kotlin
# strips the mark and reads the shebang as a comment, so `#!/*` or `#!"` opens nothing (D-240 review).
LEAD = re.compile(r"\ufeff?(?:#![^\n]*)?")
SHORT_TEMPLATE = re.compile(r"\$(?:`[^`\n]+`|[A-Za-z_][A-Za-z0-9_]*)")


@functools.lru_cache(maxsize=8)
def _read(text: str) -> tuple:
    """The reading behind `code_only` and `reading_faults`: the text with comments blanked, and the faults."""
    out, i, n = [], 0, len(text)
    faults: list = []
    stack: list = []  # the open contexts: ["str", start] or ["raw", start] for text, ["tpl", depth, start] for a template

    def line(at: int) -> int:
        return text.count("\n", 0, at) + 1

    i = LEAD.match(text).end()  # a byte-order mark and a shebang: blanked, the same length
    out.append(" " * i)
    while i < n:
        top = stack[-1][0] if stack else "code"
        ctx = top if top in ("str", "raw") else "code"
        c = text[i]
        if ctx in ("str", "raw"):
            if ctx == "str" and c == "\\" and i + 1 < n:
                if text[i + 1] == "\n":
                    # An escape cannot hold a line break: Kotlin ends the string there, so the reader is out of step.
                    faults.append((line(stack[-1][1]), "a line break inside a one-quote string"))
                pair = text[i:i + 2]
                out.append(pair)
                i += 2
            elif text.startswith("${", i):
                stack.append(["tpl", 0, i])
                out.append("${")
                i += 2
            elif c == "$" and SHORT_TEMPLATE.match(text, i):
                # A short template, `$name` or `$`a name``: one token, so a quote, `${` or `"""` inside a backtick
                # name is the name's, never the string's (D-240 review).
                m = SHORT_TEMPLATE.match(text, i)
                out.append(m.group(0))
                i = m.end()
            elif ctx == "raw" and text.startswith('"""', i):
                j = i + 3
                while j < n and text[j] == '"':
                    j += 1  # a raw string may end in extra quotes: the last three close it
                stack.pop()
                out.append(text[i:j])
                i = j
            elif ctx == "str" and c == '"':
                stack.pop()
                out.append(c)
                i += 1
            else:
                if c == "\n" and ctx == "str":
                    faults.append((line(stack[-1][1]), "a line break inside a one-quote string"))
                out.append(c)
                i += 1
            continue
        # code (top level or inside a template)
        if text.startswith('"""', i):
            stack.append(["raw", i])
            out.append('"""')
            i += 3
        elif c == '"':
            stack.append(["str", i])
            out.append(c)
            i += 1
        elif c == "'" and CHAR_LITERAL.match(text, i):
            m = CHAR_LITERAL.match(text, i)
            out.append(m.group(0))
            i = m.end()
        elif c == "`" and BACKTICK_NAME.match(text, i):
            # A backtick name (a test's name) may hold a quote: kept whole, so it never opens a string (D-202).
            m = BACKTICK_NAME.match(text, i)
            out.append(m.group(0))
            i = m.end()
        elif text.startswith("//", i):
            j = text.find("\n", i)
            j = n if j < 0 else j
            out.append(" " * (j - i))
            i = j
        elif text.startswith("/*", i):
            # Kotlin's block comments nest: `/* a /* b */ c */` is one comment.
            j, depth = i + 2, 1
            while j < n and depth:
                if text.startswith("/*", j):
                    depth, j = depth + 1, j + 2
                elif text.startswith("*/", j):
                    depth, j = depth - 1, j + 2
                else:
                    j += 1
            if depth:
                faults.append((line(i), "the file ends inside a block comment"))
            out.append(re.sub(r"[^\n]", " ", text[i:j]))
            i = j
        else:
            if stack and stack[-1][0] == "tpl":
                if c == "{":
                    stack[-1][1] += 1
                elif c == "}":
                    if stack[-1][1] == 0:
                        stack.pop()
                    else:
                        stack[-1][1] -= 1
            out.append(c)
            i += 1
    if stack:
        kind = {"str": "a string", "raw": "a raw string"}[stack[0][0]]  # the outermost context is always text
        faults.append((line(stack[0][-1]), f"the file ends inside {kind}"))
    return "".join(out), faults


def balanced(text: str, start: int, open_c: str, close_c: str) -> int:
    """The index just past the [close_c] that closes the [open_c] at [start] (text in strings skipped), or len(text)."""
    plain = strings_blanked(text)
    depth = 0
    for i in range(start, len(plain)):
        c = plain[i]
        if c == open_c:
            depth += 1
        elif c == close_c:
            depth -= 1
            if depth == 0:
                return i + 1
    return len(plain)


def top_level_args(inner: str) -> list:
    args, depth, cur, in_str = [], 0, "", False
    for i, c in enumerate(inner):
        if in_str:
            if c == '"' and inner[i - 1] != "\\":
                in_str = False
        elif c == '"':
            in_str = True
        elif c in "([{":
            depth += 1
        elif c in ")]}":
            depth -= 1
        elif c == "," and depth == 0:
            args.append(cur.strip())
            cur = ""
            continue
        cur += c
    if cur.strip():
        args.append(cur.strip())
    return args


def message_values(kind: str, expr: str, in_wire_let: bool) -> list:
    """What [expr], an exception's message, puts in beyond fixed text: each value, or the expression if it is not text."""
    out = []
    for part in plus_parts(expr.strip()):  # spaced or not (D-247, item 10; liaison's replay M1)
        if not (part.startswith('"') and part.endswith('"')):
            if not (kind == "JsonShapeException" and part in ("name", "wire")):
                out.append(part)
            continue
        for value in templates(part):
            value = value.strip()
            safe = kind == "JsonShapeException" and (
                value in ("name", "wire") or (value == "it" and in_wire_let))
            if not safe:
                out.append(value)
    return out


CHAR_LITERAL = re.compile(r"'(\\u[0-9a-fA-F]{4}|\\.|[^'\\])'")
BACKTICK_NAME = re.compile(r"`[^`\n]+`")


@functools.lru_cache(maxsize=8)
def strings_blanked(code: str) -> str:
    """[code] with the text of every string, raw string and char literal blanked (same length, newlines kept), so
    braces, parentheses and words in text are not read as code. Code inside a template, "${...}", stays code."""
    out = list(code)
    n, i = len(code), 0
    stack = []  # open contexts: ("str"|"raw", None) for text, ("tpl", depth) for a template's code

    def blank(j):
        if out[j] != "\n":
            out[j] = " "

    # A byte-order mark and a shebang, read as `_read` reads them (`code_only` has already blanked them).
    for k in range(LEAD.match(code).end()):
        blank(k)
    i = LEAD.match(code).end()
    while i < n:
        ctx = stack[-1][0] if stack else "code"
        c = code[i]
        if ctx in ("str", "raw"):
            if ctx == "str" and c == "\\":
                blank(i)
                if i + 1 < n:
                    blank(i + 1)
                i += 2
                continue
            if code.startswith("${", i):
                stack.append(["tpl", 0])
                i += 2
                continue
            if c == "$" and SHORT_TEMPLATE.match(code, i):
                # `$name` or `$`a name``: one token of text, so a quote, `${` or `"""` in a backtick name never ends
                # or opens anything (D-240 review), as `_read` reads it.
                end = SHORT_TEMPLATE.match(code, i).end()
                for k in range(i, end):
                    blank(k)
                i = end
                continue
            if ctx == "raw" and code.startswith('"""', i):
                j = i + 3
                while j < n and code[j] == '"':
                    j += 1  # a raw string may end in extra quotes: they are its text, the last three close it
                for k in range(i, j - 3):
                    blank(k)
                stack.pop()
                i = j
                continue
            if ctx == "str" and c == '"':
                stack.pop()
                i += 1
                continue
            blank(i)
            i += 1
            continue
        # code (top level or inside a template)
        if code.startswith('"""', i):
            stack.append(["raw", None])
            i += 3
            continue
        if c == '"':
            stack.append(["str", None])
            i += 1
            continue
        if c == "'":
            m = CHAR_LITERAL.match(code, i)
            if m:
                for j in range(i + 1, m.end() - 1):
                    blank(j)
                i = m.end()
                continue
        if c == "`":
            # A backtick name (a test's name) may hold a quote: skipped whole, as `code_only` does (D-202, D-203).
            m = BACKTICK_NAME.match(code, i)
            if m:
                for j in range(i + 1, m.end() - 1):
                    blank(j)  # its brackets are a name's, not code's: they never close a call early
                i = m.end()
                continue
        if ctx == "tpl":
            if c == "{":
                stack[-1][1] += 1
            elif c == "}":
                if stack[-1][1] == 0:
                    stack.pop()
                    i += 1
                    continue
                stack[-1][1] -= 1
        i += 1
    return "".join(out)


WIRE_LET = "wire?.let"
WIRE_LET_MAX_GAP = 64  # whitespace between `let` and `{`: a line break and its indentation, never more
KOTLIN_SPACE = " \t\r\n\f"
# In the wire lambda's own code before the message: what could bring another `it` into scope.
OTHER_IT = re.compile(r"->|(?<![\w$])(fun|for|val|var)(?![\w$])")


def opens_wire_let(plain: str, brace: int) -> bool:
    """True when the `{` at [brace] opens `wire?.let { }`: at most WIRE_LET_MAX_GAP whitespace characters back to
    `wire?.let`, and `wire` a whole name (`x.wire` is, `rewire` and the label in `this@wire` are not)."""
    end, stop = brace, max(0, brace - WIRE_LET_MAX_GAP)
    while end > stop and plain[end - 1] in KOTLIN_SPACE:
        end -= 1  # past the bound, `wire?.let` cannot end here: more whitespace is not taken as the wire's braces
    start = end - len(WIRE_LET)
    return start >= 0 and plain[start:end] == WIRE_LET and not (start > 0 and (plain[start - 1].isalnum() or plain[start - 1] in "_@"))


def inside_wire_let(code: str, pos: int) -> bool:
    """True when the innermost braces around [pos] are those of `wire?.let { }` and nothing in them before [pos], at
    their own level, could make `$it` mean anything but the wire code. Erring toward refusing, the allowance goes when
    that code has an arrow (the lambda names its parameter, in any form: plain, in parentheses or backticks, annotated,
    with a trailing comma) or binds a name (`val`, `var`, `for`, a local or anonymous `fun`), so another `it` could be
    in scope."""
    plain = strings_blanked(code)  # cached; read left to right, so its first [pos] characters are the prefix's
    depth, i, own = 0, pos - 1, []
    while i >= 0:
        c = plain[i]
        if c == "}":
            depth += 1
        elif c == "{":
            if depth == 0:
                level = "".join(reversed(own))
                return opens_wire_let(plain, i) and not OTHER_IT.search(level)
            depth -= 1
        elif depth == 0:
            own.append(c)
        i -= 1
    return False


def message_of(args: list) -> str | None:
    """The message among a throwable's arguments: the first one, or the one named message."""
    for arg in args:
        named = re.match(r"^message\s*=\s*(.*)$", arg, re.S)
        if named:
            return named.group(1)
    if args and not re.match(r"^\w+\s*=", args[0]):
        return args[0]
    return None


def exception_problems(text: str) -> list:
    """Values put into an exception's message anywhere in [text] (rule 5), and throwables of the app's own not named
    ...Exception: (line, key, problem). The key is the whole call, whitespace collapsed, so an allowance ends when the
    message changes."""
    # Backtick names read plain, as the line checks read them: `` `error`("$x") ``, `` throw `Throwable`("$x") ``
    # (liaison's replay M4).
    code, plain = unwrap_names(code_only(text))
    out = []

    def report(start: int, end: int, kind: str, values: list) -> None:
        n = code.count("\n", 0, start) + 1
        key = " ".join(code[start:end].split())
        for value in values:
            out.append((n, key, f"exception message with a value in it ({kind}): {value}"))

    for m in exception_calls(code):
        kind = m.kind
        line_start = code.rfind("\n", 0, m.start()) + 1
        before = plain[line_start:m.start()]
        # A class's own supertype call passes its parameter on: `class X(m: String) : IllegalStateException(m)`, or
        # the same with the supertype on the next line, `) : IllegalStateException(m)`.
        # A named class's or object's header (its parameters may hold `?` and `=`, but not a body's `{`), or the
        # header's last line; an anonymous `object : X(...)` is a call like any other.
        supertype = re.search(r"(\b(class|object)\s+\w+(\s*<[^>]*>)?([^{]*?\))?|^\s*\))\s*(?<!\?):\s*$", before)
        if re.search(r"\bclass\s+$", before):
            continue  # the declaration of a class with that name
        end = balanced(code, m.end() - 1, "(", ")")
        args = top_level_args(code[m.end():end - 1])
        if supertype:
            # A class's own supertype call: passing one parameter on as it is, `: IllegalStateException(m)`, is fine
            # (its callers are checked); building the message from parameters, `: Exception("$code $detail")`, is not.
            if len(args) >= 1 and not re.match(r"^\w+$", args[0].strip()):
                report(m.start(), end, kind, message_values(kind, args[0], False))
            continue
        opened = code.rfind("semantics", 0, m.start())
        if kind == "error" and not m.qualified and opened >= 0 and balanced(code, code.find("{", opened), "{", "}") > m.start():
            continue  # Compose's semantics error(...): a field's error text for TalkBack, not an exception
        message = message_of(args)
        values = message_values(kind, message, inside_wire_let(code, m.start())) if message is not None else []
        # Any other argument written as text with a value in it carries that value too.
        for arg in args:
            text = re.sub(r"^\w+\s*=\s*", "", arg, count=1)
            if text is not message and text != message and text.startswith('"'):
                values += message_values(kind, text, False)
        report(m.start(), end, kind, values)
    for m in re.finditer(r"\bconstructor\s*\(", code):
        params_end = balanced(code, m.end() - 1, "(", ")")
        call = re.match(r"\s*:\s*(super|this)\s*\(", code[params_end:])
        if call:
            start = params_end + call.start(1)
            end = balanced(code, params_end + call.end() - 1, "(", ")")
            # A value built here from the parameters ("$m", m + note, m.toString()) would become a throwable's message
            # (super) or reach the primary constructor (this); a parameter passed on as it is, or a number, is fine.
            for arg in top_level_args(code[params_end + call.end():end - 1]):
                arg = re.sub(r"^\w+\s*=\s*", "", arg.strip(), count=1)
                if re.match(r"^(\w+|-?\d[\w.]*)$", arg):
                    continue
                if call.group(1) == "super" or '"' in arg:
                    report(start, end, call.group(1), message_values(call.group(1), arg, False))
    for m in LAZY_CHECK.finditer(code):
        end = balanced(code, m.end() - 1, "(", ")")
        bodies = []
        for arg in top_level_args(code[m.end():end - 1])[1:]:
            lam = re.match(r"^(?:lazyMessage\s*=\s*)?\{(.*)\}$", arg, re.S)
            if lam:
                bodies.append(lam.group(1))
        rest = re.match(r"\s*\{", code[end:])
        stop = end
        if rest:
            open_at = end + rest.end() - 1
            stop = balanced(code, open_at, "{", "}")
            bodies.append(code[open_at + 1:stop - 1])
        for body in bodies:
            report(m.start(), stop, m.group(1), message_values(m.group(1), body, False))
    for m in re.finditer(r"\bclass\s+(\w+)[^(:{\n]*\(", code):
        params_end = balanced(code, m.end() - 1, "(", ")")
        params = code[m.end():params_end - 1]
        parent = re.match(r"\s*:\s*(?:[\w.]*\.)?(\w*Exception|Throwable|Error|\w+Error)\s*\(", code[params_end:])
        if not parent:
            continue
        strings = len(re.findall(r":\s*String\??", params))
        n = code.count("\n", 0, m.start()) + 1
        key = " ".join(code[m.start():params_end].split())
        if strings and not m.group(1).endswith("Exception"):
            out.append((n, key, f"a throwable of the app's own not named ...Exception: {m.group(1)}"))
        if strings > 1:
            out.append((n, key, f"a throwable of the app's own with more than one string, so more than its message: {m.group(1)}"))
    return out


def declaration(text: str, m) -> tuple:
    """The whole parameter list of the data class at [m], whitespace collapsed (its allow-list key), and its end."""
    end = balanced(text, m.end() - 1, "(", ")")
    return " ".join(text[m.start():end].split()), end


def data_class_problems(text: str) -> list:
    """Data classes holding a person's name or free text with no toString of their own (rule 6): (line, key, problem).
    The key is the whole declaration, so an allowance ends when a parameter is added, renamed or retyped. A backtick
    name that is a plain name is read as that name (`` val `name`: String ``, D-271)."""
    code = unwrap_names(code_only(text))[0]
    out = []
    for m in DATA_CLASS.finditer(code):
        key, end = declaration(code, m)
        held = sorted(set(x.group(1) for x in PERSON_TEXT.finditer(code[m.end():end - 1])))
        if not held:
            continue
        body = ""
        header = re.match(r"[^{}]*?\{", code[end:])
        if header and not re.search(r"\n\s*\n|\b(class|fun|val|var|object|interface)\b", header.group(0)):
            open_at = end + header.end() - 1
            body = code[open_at:balanced(code, open_at, "{", "}")]
        if not re.search(r"\boverride\s+fun\s+toString\(", body):
            n = code.count("\n", 0, m.start()) + 1
            out.append((n, key, f"data class {m.group(1)} holds {', '.join(held)} but has no toString of its own"))
    return out


def _fixed_text(at: int, what: str):
    def judge(args):
        if len(args) > at and not FIXED_TEXT.match(args[at]):
            return [f"{what}: {args[at]}"]
        return []
    return judge


def _file_name(at: int, what: str, arity: int | None = None):
    def judge(args):
        if (arity is None or len(args) == arity) and len(args) > at and not safe_name(args[at]):
            return [f"{what}: {args[at]}"]
        return []
    return judge


UNKNOWN = "\x00"  # a piece of a child's text that `literal_text` cannot work out


def _outer_parens(expr: str) -> int:
    """How many parentheses wrap all of [expr] (`(("." + ""))` is two), in one scan (review 1: one scan per level was
    quadratic in the nesting)."""
    lead = len(expr) - len(expr.lstrip("("))
    if not lead or not expr.endswith(")"):
        return 0
    plain, depth = strings_blanked(expr), 0
    trail = len(plain) - len(plain.rstrip(")"))
    low = min(lead, trail)
    for i, c in enumerate(plain):
        depth += {"(": 1, ")": -1}.get(c, 0)
        if lead <= i < len(plain) - trail:  # the depth inside, between the leading and the trailing parentheses
            low = min(low, depth)
    return low if depth == 0 else 0


def literal_text(expr: str, depth: int = 0) -> str:
    """The text of [expr] when it is string literals joined by `+` (`"." + ""`, a raw string, `"\\u002E"`,
    `"${"."}"`): escapes decoded, a template whose code is such a literal put in. A piece it cannot work out (a value,
    `$name`, `${if (a) "." else ""}`, an unknown escape) is `UNKNOWN`; an expression that is not such a literal at all
    is `UNKNOWN` (D-272)."""
    expr = expr.strip()
    if depth > 50:  # re-verifier 1: nested joins recurse; a sink call is bounded long before this
        return UNKNOWN
    k = _outer_parens(expr)
    expr = expr[k:len(expr) - k].strip() if k else expr
    if not expr:
        return UNKNOWN
    parts = plus_parts(expr)
    if len(parts) > 1:
        return "".join(literal_text(p, depth + 1) for p in parts)
    raw = expr.startswith('"""') and expr.endswith('"""') and len(expr) >= 6
    if raw:
        body = expr[3:-3]
    elif expr.startswith('"') and expr.endswith('"') and len(expr) >= 2:
        body = expr[1:-1]
    else:
        return UNKNOWN
    out, i = [], 0
    while i < len(body):
        c = body[i]
        if c == "\\" and not raw:
            u = re.match(r"\\u([0-9a-fA-F]{4})", body[i:])
            if u:
                out.append(chr(int(u.group(1), 16)))
                i += 6
            elif i + 1 < len(body) and body[i + 1] in 'tbnr"\'\\$':
                out.append({"t": "\t", "b": "\b", "n": "\n", "r": "\r"}.get(body[i + 1], body[i + 1]))
                i += 2
            else:
                out.append(UNKNOWN)
                i += 1
            continue
        if c == "$":
            m = TEMPLATE.match(body, i)
            if m:
                out.append(literal_text(m.group(1), depth + 1) if m.group(1) is not None else UNKNOWN)
                i = m.end()
                continue
        out.append(c)
        i += 1
    return "".join(out)


def child_parts(child: str):
    """The parts of a path's child [child] that name something: its literal text split on `/`, with `""` and `"."`
    dropped. None when a part is `..` (a folder above), or a quote is in it (a raw string holding quotes, read fail
    closed); a part holding `UNKNOWN` may be anything."""
    text = literal_text(child)
    parts = [p for p in text.split("/") if p not in ("", ".")]
    if any(p == ".." or '"' in p for p in parts):
        return None
    return parts


def _part_kind(part: str) -> str:
    """A child's part: "name" when it holds a fixed name, "empty" when it may name nothing (only unknown pieces, or
    them and one `.`: `"$EXT"`, `".$EXT"`), "above" when it may be `..` (`"..$EXT"`; review 1)."""
    if UNKNOWN not in part:
        return "name"
    fixed = part.replace(UNKNOWN, "")
    if fixed in ("", "."):
        return "empty"
    return "above" if set(fixed) == {"."} else "name"


def _may_name_nothing(child: str, parts: list) -> bool:
    """[child], written as text, holds no part sure to name something (review 1: `"." + EXT`, `"$EXT."`)."""
    # Text anywhere in it (re-verifier 1: `EXT + "."` too); a value alone (`NAME`) is judged as a name.
    return (any(p.lstrip("(").startswith('"') for p in plus_parts(child))
            and all(_part_kind(p) == "empty" for p in parts))


def _child_problems(parent: str, children: list) -> list | None:
    """The children of a path built from [parent] (`File(parent, child)`, `Paths.get(parent, more...)`), read for
    what the path names (D-272): a child that resolves to the parent itself (`"."`, `"././"`, `"//"`, `"\\u002E"`,
    `"${"."}"`, `"." + ""`) adds no name, so the path names [parent], judged as a one-argument path. A `..` is a
    finding. A child that may resolve to the parent (only templates or values: `"$x"`) is safe only when both it and
    the parent are (fail closed). None: every child names something, so each is judged as a name."""
    read = [child_parts(c) for c in children]
    read = [None if r is not None and any(_part_kind(p) == "above" for p in r) else r for r in read]
    if any(r is None for r in read):
        return [f"path child that names a folder above or cannot be read: {c}" for c, r in zip(children, read) if r is None]
    if all(not r for r in read):
        return _one_path([parent])
    if all(_may_name_nothing(c, r) for c, r in zip(children, read)):
        # Written as text, but no child holds a fixed name (`"$x"`, `"${a}/${b}"`): each may be empty, and then the
        # path names the parent. A child that is a value (`name`) is judged as a name, as before.
        named = [f"file name not from a fixed pattern: {c}" for c in children if not safe_name(c)]
        return named + (_one_path([parent]) if not named else [])
    return None


def _two_part_file(args):
    """`File(parent, name)`: the name; a name that resolves to the parent (`File(parent, "")`, `"."`, `"././"`,
    `"\\u002E"`, ...) is the parent itself, judged as a path (re-verifier 2 and 3; D-272: by its text, not by its
    spelling)."""
    if len(args) != 2:
        return []
    read = _child_problems(args[0], [args[1]])
    if read is not None:
        return read
    return _file_name(1, "file name not from a fixed pattern", arity=2)(args)


def _resolved(args):
    """`base.resolve(name)`, `base.resolveSibling(name)`: the name; one that names no file (`"."`, `""`, `"\\u002E"`)
    or a folder above (`".."`) leaves the receiver, which a call's arguments do not show, as the name: a finding
    (D-272, fail closed)."""
    parts = child_parts(args[0]) if args else []
    if args and (not parts or any(_part_kind(p) == "above" for p in parts) or _may_name_nothing(args[0], parts)):
        return [f"file name that names no file, so the receiver is the name: {args[0]}"]
    return _file_name(0, "file name not from a fixed pattern")(args)


def _div(args):
    """`base.div(name)` (kotlin.io.path's `/`): a literal name that names no file or may be `..` leaves the receiver
    as the name, a finding (re-verifier 1); any other argument is left as it is (a number's `div`). The operator form,
    `base / name`, needs the `div` import, itself a finding."""
    if len(args) == 1:  # a value alone (`n`) reads as one unknown part, written as no text: never a finding here
        value = re.sub(r"^\s*other\s*=(?!=)", "", args[0])  # its named form (re-verifier 2)
        parts = child_parts(value)
        if not parts or any(_part_kind(p) == "above" for p in parts) or _may_name_nothing(value, parts):
            return [f"path part that names no file, so the receiver is the name: {args[0]}"]
    return []


def _one_path(args):
    """`File(path)` with one argument: the name is the path's last part (D-247, item 5)."""
    if len(args) != 1 or not args[0].strip():
        return []
    return [] if safe_path(args[0]) else [f"file name not from a fixed pattern: {args[0]}"]


# A folder argument: `dir`, `directory`, `root`, `folder`, or a name ending in Dir or Directory (`cacheDir`), with no
# person's word in it (`childDir`, `parentName` are no folders: re-verify round 2).
FOLDER = re.compile(r"^\s*(?:[\w.]*\.)?(?:dir|directory|root|folder|\w*Dir|\w*Directory)(?:\(\))?(?:\.toPath\(\))?\s*$")


def _temp_parts(args, folder_first: bool | None = False) -> list:
    """The parts of a temporary file's name among [args] that are not fixed (D-247, item 5; re-verify rounds 1 to 5):
    every argument but a folder or the attributes, wherever it stands. A folder is one labelled `directory =` or
    `dir =`; for the io form ([folder_first] None: `File.createTempFile(prefix, suffix, directory)`) the third
    unlabelled one; for the path forms (`Files.createTempFile([dir,] prefix, suffix, attrs...)`) and the bare form, a
    first unlabelled one named as a folder with no person's word (`dir`, `cacheDir`, `cacheDir.toPath()`). Attributes
    are labelled `attributes =` or are upper-case constants, which pass; any other value fails closed. `null` passes."""
    parts = []
    for i, a in enumerate(args):
        m = re.match(r"^\s*(\w+)\s*=(?!=)\s*", a)
        label, v = (m.group(1), a[m.end():]) if m else (None, a)
        if label in ("directory", "dir", "attributes"):
            continue
        if label is None and folder_first is None and i == 2:
            continue  # the io form's directory
        if (label is None and folder_first is not None and i == 0 and not v.lstrip().startswith('"')
                and FOLDER.match(v) and not PERSON_WORD.search(v)):
            continue
        parts.append(v)
    return [p for p in parts if p.strip() != "null" and not safe_name(p)]


def _io_temp(args):
    """`File.createTempFile(prefix, suffix[, dir])`, `kotlin.io.createTempFile(prefix, suffix, directory)`: the first
    two arguments, never a folder (re-verify round 2)."""
    return [f"temporary file name part (prefix or suffix) not fixed: {p}" for p in _temp_parts(args, folder_first=None)]


def _bare_temp(args):
    """A bare `createTempFile(...)`: Kotlin's io form by default, or the path form after an import (itself a finding):
    a first argument is a folder only when named as one."""
    return [f"temporary file name part (prefix or suffix) not fixed: {p}" for p in _temp_parts(args)]


def _nio_temp(args):
    """`java.nio.file.Files.createTempFile([dir,] prefix, suffix, ...)` and `kotlin.io.path.createTempFile`."""
    return [f"temporary file name part (prefix or suffix) not fixed: {p}" for p in _temp_parts(args, folder_first=True)]


def _last_part(args):
    """`Paths.get(dir, more...)`, `Path.of(dir, more...)`, `kotlin.io.path.Path(base, more...)`: every part after the
    first (re-verify, low 2); with one argument, the path's last part, as a one-argument `File(path)` (D-271)."""
    if len(args) == 1:
        return _one_path(args)
    read = _child_problems(args[0], args[1:])  # `Paths.get(p, ".")`, `Path(p, "")` name p (D-272)
    if read is not None:
        return read
    return [f"file name not from a fixed pattern: {a}" for a in args[1:] if not safe_name(a)]


def _message(args):
    """A messaging style's line: `addMessage(text, timestamp, person)` and `MessagingStyle.Message(text, ...)`; a lone
    argument (`addMessage(message)`) is a Message built elsewhere, judged where it is built (D-271)."""
    return _fixed_text(0, NOTIFY_TEXT.format("message"))(args) if len(args) > 1 else []


def _messaging_style(args):
    """`MessagingStyle(user)`: a Person, its name judged where it is built (`setName`); the deprecated
    `MessagingStyle(CharSequence)` takes the user's name as text, judged as a notification's text (D-272). A value
    passes as a Person when it is one of the app's own side's plain names (`me`, `you`, `self`, `person`, `myPerson`,
    `selfPerson`, `mePerson`) or a Person built in place (`Person.Builder()...build()`); anything else is text
    (fail closed)."""
    if len(args) != 1 or FIXED_TEXT.match(args[0]):
        return []
    value = args[0].strip()
    # Review 1 and re-verifier 1: a Person by its name only (`me`, `you`, `self`, `chatPerson`) with no word that
    # names a person's text (`namePerson`, `childPerson`, `user` may be a String), or one built in place.
    # Re-verifier 2: the value must start as a Person's builder, and only the plain names of the app's own side.
    if (value.endswith(".build()") and re.match(r"(?:[a-z]\w*\.)*Person\s*\.\s*Builder\s*\(", value)) or (
            re.fullmatch(r"(?:[A-Za-z_]\w*\.)*(?:me|you|self|person|myPerson|selfPerson|mePerson)", value)):
        return []
    return [f"{NOTIFY_TEXT.format('MessagingStyle')}: {value}"]


def _browser(args):
    if len(args) > 1 and not FIXED_WEB.match(args[1]):
        return [f"browser opened at a URL that is not a fixed path on the school's origin: {args[1]}"]
    return []


NOTIFY_TEXT = "notification {} with text that is not a fixed string resource or a count"
# The call sinks: (pattern, a method after a dot, judge of its top-level arguments). A call cut at its line's end is
# judged whole, joined over its lines (`cut_call_problems`), never by the piece on one line (D-247, items 1, 14, 17).
CALL_SINKS = (
    [(setter, True, _fixed_text(0, NOTIFY_TEXT.format(setter))) for setter in NOTIFY_SETTERS]
    # Notification text outside the five setters (D-247, item 12): a style's text and an action's title.
    + [(setter, True, _fixed_text(0, NOTIFY_TEXT.format(setter))) for setter in NOTIFY_STYLE_SETTERS]
    + [("addAction", True, _fixed_text(1, NOTIFY_TEXT.format("addAction")))]
    + [(re.escape(name), False, _fixed_text(1, NOTIFY_TEXT.format(name.rsplit(".", 1)[-1])))
       for name in ("Action.Builder", "NotificationCompat.Action.Builder", "Notification.Action.Builder")]
    + [(re.escape(name), False, _fixed_text(1, "notification channel name that is not a fixed string resource"))
       for name in ("NotificationChannel", "NotificationChannelCompat.Builder")]
    + [(name, False, _two_part_file) for name in ("File", r"java\.io\.File")]
    + [(name, False, _one_path) for name in ("File", r"java\.io\.File")]
    + [("resolve", True, _resolved), ("resolveSibling", True, _resolved), ("div", True, _div)]
    + [(name, False, _io_temp) for name in (r"File\.createTempFile", r"java\.io\.File\.createTempFile",
                                           r"kotlin\.io\.createTempFile")]
    + [("createTempFile", False, _bare_temp)]
    + [(name, False, _nio_temp) for name in (r"Files\.createTempFile", r"java\.nio\.file\.Files\.createTempFile",
                                            r"kotlin\.io\.path\.createTempFile")]
    # A path's last part (review M3): `Paths.get(dir, name)`, `Path.of(dir, name)`.
    + [(name, False, _last_part) for name in (r"Paths\.get", r"Path\.of", r"java\.nio\.file\.Paths\.get", r"java\.nio\.file\.Path\.of")]
    + [(re.escape(name), False, _fixed_text(1, NOTIFY_TEXT.format("Action")))
       for name in ("NotificationCompat.Action", "Notification.Action")]
    # D-271: a path from kotlin.io.path (`Path(base, name)`, bare after its import; fail closed: a graphics `Path(src)`
    # copy is read as one too), a context's own files by name, and a messaging style's lines and people.
    + [(name, False, _last_part) for name in (r"kotlin\.io\.path\.Path", "Path")]
    + [(name, True, _file_name(0, "file name not from a fixed pattern"))
       for name in ("openFileOutput", "openFileInput", "getFileStreamPath", "deleteFile", "getDatabasePath", "getDir",
                    "getSharedPreferences")]
    + [("addMessage", True, _message)]
    # Each qualifier written out, as `package_start` reads only lower-case parts (review M1: a pattern with any
    # qualifier in it was quadratic).
    + [(name, False, _message) for name in (r"MessagingStyle\.Message", r"NotificationCompat\.MessagingStyle\.Message",
                                            r"Notification\.MessagingStyle\.Message")]
    + [(name, False, _messaging_style) for name in ("MessagingStyle", r"NotificationCompat\.MessagingStyle",
                                                    r"Notification\.MessagingStyle")]
    + [("setName", True, _fixed_text(0, NOTIFY_TEXT.format("person setName")))]  # Person.Builder's; any setName, fail closed
    + [(r"Multipart\.singleFile", False, _file_name(1, "upload file name not fixed")),
       ("FilePart", False, _file_name(0, "upload file name not fixed")),
       ("openInBrowser", False, _browser)]
)


# Each sink's last name, as a cheap test before its pattern runs (a line or file without it holds no call of it), and
# its compiled finder for a whole file.
SINK_NEEDLES = [pattern.replace("\\", "").rsplit(".", 1)[-1] for pattern, _, _ in CALL_SINKS]
ANY_NEEDLE = re.compile("|".join(sorted(map(re.escape, set(SINK_NEEDLES)), key=len, reverse=True)))  # D-275: one search a line
SINK_FINDERS = [re.compile((r"(?:\.|(?<![\w.]))" if method else r"(?<!\w)") + spaced(pattern) + r"(?=\s*\()")
                for pattern, method, _ in CALL_SINKS]


def _sink_args(line: str, pattern: str, method: bool, plain: str):
    return methods(line, pattern, plain) if method else calls(line, pattern, plain)


# Compiled once (D-274: a pattern looked up, or built, on every line was a constant factor on every file).
QUERY_EQ = re.compile(r"(?<![!=<>])\bquery\s*=(?!=)\s*")
PATH_ID = re.compile(r"\bpathId\s*=(?!=)\s*([^,)]+)")


def argument(expr: str, plain: str, start: int) -> str:
    """The argument of [expr] that begins at [start]: up to its first top-level `,` or closing bracket, joins and all."""
    depth = 0
    for m in ARGUMENT_MARKS.finditer(plain, start):
        c = m.group()
        if c in "([{":
            depth += 1
        elif depth == 0:
            return expr[start:m.start()].strip()
        elif c != ",":
            depth -= 1
    return expr[start:].strip()


ARGUMENT_MARKS = re.compile(r"[()\[\]{},]")


def copy_args(plain: str):
    """A test of whether a place on [plain] is an argument of a `copy(` call: the last parenthesis before it opens
    one. Each line's parentheses found once (review 1: a search from the line's start per `query =` was quadratic)."""
    if "copy" not in plain:
        return lambda at: False
    parens = [m.start() for m in PARENS.finditer(plain)]
    opens = {m.end() - 1 for m in COPY_CALL.finditer(plain)}

    def named(at: int) -> bool:
        """D-281 (the re-verifier, medium): a named argument follows its call's `(` or a `,`; any other `query =` in
        the argument (`b.copy(query = a + query = x.copy(query = c.name))`'s second) is a value, judged (fail closed).
        Each walk is over the blanks around its own `query =` (linear)."""
        i = at
        while i > 0 and plain[i - 1].isspace():
            i -= 1
        if not plain.endswith("=", 0, i):
            return False
        i -= 1
        while i > 0 and plain[i - 1].isspace():
            i -= 1
        if not plain.endswith("query", 0, i):
            return False
        i -= 5
        while i > 0 and plain[i - 1].isspace():
            i -= 1
        return i > 0 and plain[i - 1] in "(,"
    return lambda at: (lambda k: k > 0 and parens[k - 1] in opens and named(at))(bisect.bisect_left(parens, at))


PARENS = re.compile(r"[()]")
COPY_CALL = re.compile(r"(?<![\w`])copy\s*\(")


def query_rest_values(line: str, plain: str, start: int) -> list:
    """`unsafe_url_values` of [line] from [start], read once for every `query =` on it: each template from [start], each
    value appended after a literal ending in `=` at every quote (`matches_from`), each operand read once (one that
    starts inside one read before holds that one's quote, so it is judged with it)."""
    bad = [v for m in template_matches(line, start, True) for v in template_values(m, line) if bad_url_value(v)]
    read_to = -1
    # The liaison's re-verifier (M1): a quote inside the last match (an escaped one) ends at its join, skipped.
    for m in appended_at_quotes(line, start, skip_inside=True):
        if m.end() < read_to:
            continue
        rest = operand(line, plain, m.end())
        read_to = m.end() + len(rest)
        if bad_url_value(rest):
            bad.append(rest)
    return bad


def query_value(line: str, plain: str, at: int, in_copy=None) -> list:
    """D-275 (3): a `query =` value given whole (no literal), holding a person's word (`query = c.name`), is a URL
    query of its own: judged. A value without one is read where it is built (`val query = "..."`), and a data class's
    `copy(query = ...)` names a field, not a URL. Not every value: main's `query = query(cursor, before)`,
    `query = if (...) "contacts=1" else null` and the like hold none."""
    in_copy = copy_args(plain) if in_copy is None else in_copy
    value = argument(line, plain, at)
    if not value or in_copy(at):
        return []
    # Review 1: each part joined, a literal's too (`query = "" + c.name`); a literal alone is read by its text.
    parts = [x for x in plus_parts(value) if not WHOLE_LITERAL.fullmatch(x)]
    return [x for x in parts if person_value(x) and bad_url_value(x)]


def check_line(line: str, plain: str, starts: list | None = None) -> list:
    """Problems on one source line: [line] with comments blanked (`code_only`), [plain] the same line with string text
    blanked too (`strings_blanked`), so the reader tells code from text (D-216, D-222). A call cut at the line's end is
    left to `cut_call_problems`, which reads it whole. [starts]: the line's `url_text_starts`, when read already."""
    out = []
    if LOGGING.search(line):
        out.append("logging (no logs, so no pupil data can reach one)")
    for (pattern, method, judge), needle in zip(CALL_SINKS, SINK_NEEDLES) if ANY_NEEDLE.search(plain) else ():
        if needle not in plain:
            continue
        for args in _sink_args(line, pattern, method, plain):
            if args.too_long:
                out.append(f"a sink call longer than {CUT_CALL_MAX} characters, too long to read (fail closed)")
            elif not args.cut:
                out += judge(args)
    out += url_query_problems(line, plain, starts)
    for m in PATH_ID.finditer(line) if "pathId" in line else ():
        if bad_url_value(m.group(1).strip()):
            out.append(f"URL path value that is not an id: {m.group(1).strip()}")
    return sorted(set(out))


def url_query_problems(line: str, plain: str, starts: list | None = None) -> list:
    """`check_line`'s URL query readers alone (D-280: a joined line is read by these, not by the sink readers, which
    read each line and each cut call already: the cold review, a `query =` joined over 17,700 `File(` lines)."""
    out = []
    in_copy, read_to, first = copy_args(plain), -1, None
    for m in QUERY_EQ.finditer(line) if "query" in line else ():  # D-278 (item 2): each pattern needs its word
        bad = []
        if first is None:  # D-276 (item 1): the rest of the line read once, from the first `query =` (each match's
            first = m.end()  # own rest had been read: quadratic); every later one's rest is part of it
            bad += query_rest_values(line, plain, first)
        # One inside an argument judged before is judged with it (re-verifier 1: quadratic); one inside a `copy(`'s
        # argument, which is not judged, is read on its own (re-verifier 2: `copy(query = Q(query = c.name))`).
        if m.end() >= read_to and not in_copy(m.end()):
            read_to = m.end() + len(argument(line, plain, m.end()))
            bad += query_value(line, plain, m.end(), in_copy)
        if bad:
            out.append(f"URL query value that is not an id, a code, a date or a number: {', '.join(bad)}")
    for value in url_text_values(line, plain, starts):
        out.append(f"URL query value that is not an id, a code, a date or a number: {value}")
    return out


def next_break(breaks: list, pos: int) -> int:
    """`plain.find("\\n", pos)` by bisection over the line breaks [breaks] (D-279, item 4: each call on one long line had
    searched to its end, so calls nested many times on a line grew faster than the line)."""
    i = bisect.bisect_left(breaks, pos)
    return breaks[i] if i < len(breaks) else -1


def cut_call_problems(code: str) -> list:
    """Each sink call in [code] (comments blanked) whose arguments go on past its first line, judged whole: its lines
    joined (a line break read as a blank, the same length), so a call wrapped after its parenthesis, in leading-comma
    style or with an operator leading the next line is read as one (D-247, items 1, 14). (line, key, problem): the
    line where the call begins, and the whole call, whitespace collapsed, as its allow key, so an entry ends when any
    of its lines changes (item 17: a cut line's text no longer allows every call cut there)."""
    plain = strings_blanked(code)
    closes = paren_closes(plain)
    breaks = [k for k, c in enumerate(plain) if c == "\n"]  # a call's line by bisection, not a count per call (linear)
    out = []
    # A method is found as `methods` finds it: after a dot, or bare (`setContentText(` inside `apply { }` or
    # `with(b) { }`), so no cut call the line checks leave is left unjudged (D-247 review, H1).
    for (pattern, method, judge), needle, finder in zip(CALL_SINKS, SINK_NEEDLES, SINK_FINDERS):
        if needle not in plain:
            continue
        for m in finder.finditer(plain):
            s = m.start() if method else package_start(plain, m.start())
            if s is None or declared(plain, s):
                continue  # a call on a value (no package before it), or a declaration of that name, not a call
            opened = plain.index("(", m.end())
            line_end = next_break(breaks, s)
            end = closes.get(opened)
            if line_end < 0 or (end is not None and end <= line_end):
                continue  # one line: the line checks read it
            if end is None:
                end = line_end  # it never closes (no Kotlin that compiles): judged by its first line, as never complete
            if end - s > CUT_CALL_MAX:
                # Nested cut calls read each call to its close: bounded, so the reading stays linear, and a sink call
                # longer than the bound is a finding of its own (D-271, fail closed).
                n = bisect.bisect_right(breaks, s) + 1
                out.append((n, " ".join(code[s:min(line_end, s + CUT_CALL_MAX)].split()),  # bounded: linear
                            f"a sink call longer than {CUT_CALL_MAX} characters, too long to read (fail closed)"))
                continue
            joined, joined_plain = code[s:end].replace("\n", " "), plain[s:end].replace("\n", " ")
            args = next(iter(_sink_args(joined, pattern, method, joined_plain)), None)
            if args is None:
                continue
            # Its lines' indentation is no part of an argument: `getString(\n    R.string.x)` is `getString(R.string.x)`.
            args = Args((re.sub(r"\s*([()])\s*", r"\1", " ".join(a.split())) if '"' not in a else " ".join(a.split())
                         for a in args), cut=args.cut)
            n = bisect.bisect_right(breaks, s) + 1
            key = " ".join(code[s:end].split())
            out += [(n, key, p) for p in judge(args)]
    return out


# The longest sink call read whole (D-271): no sink call in the app comes near it.
CUT_CALL_MAX = 1500  # review L2: the cost of nested cut calls grows with it (4,000 took 6 s on 47 KB)


@functools.lru_cache(maxsize=8)
def paren_closes(plain: str, opener: str = "(") -> dict:
    """For each [opener] (`(` or `{`) in [plain] (string text blanked), the index just past its closer, found in one
    pass; an unclosed one is missing (D-247 review, L1: one search to the file's end per unclosed call was quadratic)."""
    out, stack, closer = {}, [], ")" if opener == "(" else "}"
    for i, c in enumerate(plain):
        if c in "([{":
            stack.append((c, i))
        elif c in ")]}":
            if stack:
                o, at = stack.pop()
                if o == opener and c == closer:
                    out[at] = i + 1
    return out


URL_PAIR = re.compile(URL_SEP + URL_KEY + URL_EQ)
# URL text: a pair, or (re-verifier 1, fail closed) a key at a literal's end joined on by `+` or `.plus(`, whatever
# follows (`"?name" + '=' + c.name`, `"?" + KEY + "="`): every value joined on is then judged (`url_text_values`).
URL_TEXT = re.compile(URL_SEP + "(?:" + URL_KEY + URL_EQ + "|(?:" + LITERAL_KEY + r')?("+\s*(?:\+|\.\s*plus\s*\()))')
# Text ending in `?` or `&`, joined by `+` to a string that starts with a key (D-271, M2).
# D-272: in parentheses or through `.plus(`, `"...?" + ("name=" + c.name)`.
URL_JOIN = re.compile(URL_SEP + r'"+\s*(?:\+|\.\s*plus\s*\()\s*(?:\(\s*)*"(?=' + URL_KEY + URL_EQ + ")")
# The same join cut over lines: text ending in `?` or `&` at its line's end (a `+` after it, or leading the next line).
URL_JOIN_AT_END = re.compile(URL_SEP + "(?:" + LITERAL_KEY + r')?"+\s*(?:\+|\.\s*plus\s*\()?\s*$')
URL_DOT_AT_END = re.compile(URL_SEP + "(?:" + LITERAL_KEY + r')?"+\s*\.\s*$')
# A lone piece of a key on its own line, joined on (review 1: `"?" +`, `"na" +`, `"me=..."` over three lines).
KEY_LINE = re.compile(r'\s*(?:\+|\.\s*plus\s*\()?\s*(?:\(\s*)*["\']' + LITERAL_KEY + r'["\']\s*\)*\s*(?:\+|\.\s*plus\s*\()\s*$')  # a key cut too (D-273)
QUERY_AT_END = re.compile(r"(?<![!=<>])\bquery\s*=(?!=)\s*$")
QUERY_GOES_ON = re.compile(r"\s*(?:\??\.|!!|\+|\?:|as\b)")  # a line going on with the expression before it (D-277)


# A separator a key may run over (D-278, item 2): an escaped `?` or `&` (`\\?`, inside a `\\.` piece), one that starts a
# piece (`\\u003f`, `\\u0026`), and a template piece with a `?`, `&` or `\\` in it (`${"?"}`, `${a?.b}`). Each `${` is read
# to the next `$` at most (linear).
CROSSABLE = re.compile(r"\\[?&]|\\u003[fF]|\\u0026|\$\{(?:[^}$\n?&\\]|\$(?!\{))*[?&\\]")
SEP_AT = re.compile(URL_SEP)
KEY_PIECE = re.compile(_KEY_PIECE)


def sep_led(pattern, text: str, start: int = 0):
    """`pattern.finditer(text, start)` for a [pattern] that starts with URL_SEP and then a key's pieces: linear on a run of
    separators in one literal (D-277, item 4: a run of `\\?` or `${"?"}` had each separator read a key to the line's end;
    a key joined on over literals, `"\\u003fa" + "\\u003fa" + ...`, is still read on from each, as on main: D-278). Once a
    separator's match fails, every place its key could go on to in that run (each piece's end) is a key start that fails
    too: a key from there would be the end of the failed one's key, so that one would have matched. A separator whose
    key starts at such a place is not tried; each place is marked once."""
    first = SEP_AT.search(text, start)  # D-278 (item 2): none on most lines, found at C speed
    if not first:
        return iter(())
    if not CROSSABLE.search(text, first.start()):
        # D-278 (item 2): with no separator a key may run over (`CROSSABLE`), every separator is a bare `?` or `&`, no
        # key piece (`?` and `&` are no key characters, nor in a join), so each separator's key run ends before the next:
        # the scan is linear, at C speed.
        return pattern.finditer(text, first.start())
    return _sep_led(pattern, text, first.start())


def _sep_led(pattern, text: str, start: int):
    """`sep_led`'s reading of a [text] whose key pieces may hold a separator, from its first one at [start]. Each of
    [pattern]'s ways after the separator (`SEP_LED_WAYS`) is tried as its own pattern, with its own dead key starts, its
    pieces those its key is made of (D-278, item 3: a key of URL_KEY goes on over joined literals, `"\\u003fa" + ...`,
    so its dead starts are marked over the joins too; it had been read on to the line's end from each separator)."""
    ways = SEP_LED_WAYS.get(pattern, ((pattern, KEY_PIECE),))
    dead = [set() for _ in ways]
    k = start
    # Separators found in one scan (D-278, item 2): one inside a template's (`${"?"}`) is not found, and none could
    # start a match: a quote and the template's `}` follow it.
    for sep in SEP_AT.finditer(text, start):
        p = sep.start()
        if p < k:
            continue
        b, m = sep.end(), None
        for (way, pieces), gone in zip(ways, dead):  # in the pattern's order: its match is the first way's that matches
            if b in gone:
                continue
            m = way.match(text, p)
            if m:
                break
            d = b
            while d not in gone:
                gone.add(d)
                piece = pieces.match(text, d)
                if not piece:
                    break
                d = piece.end()
        if m:
            yield m
            k = max(m.end(), p + 1)


def sep_search(pattern, text: str, start: int = 0):
    """The first of `sep_led`, or None (`pattern.search(text, start)`)."""
    return next(sep_led(pattern, text, start), None)


def url_text_starts(line: str, plain: str) -> list:
    """Where each piece of URL query text on [line] starts, with its [plain] (D-222): for each `?name=` or `&name=` that
    the reader reads as string text (its `?` or `&` and its `=` in [line] but blanked in [plain]), the last string quote
    before it (the string's opening quote, or one closing a string in a template's code inside it), or -1 when no
    quote comes before it on the line (the string opened on a line before: a raw string, or a template's code over
    lines), read as one quote standing for the string's opening before the line. Its values are read from there to the
    line's end."""
    if not SEP_AT.search(line):
        return []  # D-278 (item 2): both patterns start with a separator; a line with none is passed at C speed
    starts, last, k = set(), -1, 0  # [last]: the last quote in [plain] before [k], found in one pass over the line
    for m in sep_led(URL_TEXT, line):
        # The `?` or `&` and the `=` are string text; a key may be a template, whose code is not (D-247, item 2).
        # D-273: but not the `?` given by a template of a literal (`${"?"}`), whose `$` is code, nor the `=` given so
        # (review 1: `${"="}`), whose `}` is code; a key that ends its literal before a join has no `=` read here.
        ends = (m.start(), m.end() - 1)[line.startswith("${", m.start()):2 - (line[m.end() - 1] == "}" or bool(m.group(1)))]
        if all(plain[j] == " " and line[j] != " " for j in ends):
            found = plain.rfind('"', k, m.start())
            last, k = (found if found >= 0 else last), m.start()
            starts.add(last)  # each start taken once
    # D-271 (M2): URL text joined from two literals, `"...?" + "name=${c.name}"`: the second string starts URL text.
    for m in URL_JOIN.finditer(line):
        if plain[m.start()] == " " and line[m.start()] != " " and plain[m.end() - 1] == '"':
            starts.add(m.end() - 1)
    return sorted(starts)


def url_texts(line: str, plain: str) -> list:
    """Each piece of URL query text on [line] (`url_text_starts`), as (text, plain) to the line's end."""
    return [(line[s:], plain[s:]) if s >= 0 else ('"' + line, '"' + plain) for s in url_text_starts(line, plain)]


_FIRSTS = {'"': re.compile('"')}


def matches_from(pattern, first: str, text: str, start: int) -> list:
    """Every match of [pattern] in [text] that starts at or after [start], at each place its [first] character stands
    (overlapping ones too). Each match of a scan of text[s:] for any piece's start s is among them (the patterns here
    look at nothing before their match), so reading them once reads every piece of a line once, not once per piece:
    a line of many URL strings costs about one pass (D-247, item 7). It may read more than the pieces' scans do, never
    less (fail closed)."""
    found = (pattern.match(text, k.start()) for k in _FIRSTS[first].finditer(text, start))
    return [m for m in found if m]


APPENDED_SHORT = 64  # a literal this short read by the pattern itself (`appended_match`)
ESCAPE_OR_TEMPLATE = re.compile(r"[\\$]")
SEP_FIRST = re.compile(r"[?&]|\\u003[fF]|\\u0026|\$\{")  # where a URL_SEP may start
APPENDED_TAIL = re.compile(URL_EQ + r'"+\s*(?:\)\s*)*(?:\+|\.\s*plus\s*\()\s*')  # APPENDED from its `=` on


class Span:
    """A match's place: `start()` and `end()`, as a `re.Match` gives them."""
    __slots__ = ("_start", "_end")

    def __init__(self, start: int, end: int):
        self._start, self._end = start, end

    def start(self) -> int:
        return self._start

    def end(self) -> int:
        return self._end


def appended_match(text: str, i: int, memo: dict):
    """`APPENDED.match(text, i)`, in time linear over every quote of [text] read with one [memo] (D-279, item 4: a
    literal of escaped separators, `\\u003fa\\u003d` repeated, or `\\?a` repeated then `="`, had its key read from each
    separator to the run's end: quadratic). APPENDED's way, in its order: the last separator before the next quote
    (`[^"]*` greedy) whose key reaches a tail (`=" +`), then the one before it, and last none; the key the longest
    that reaches one. A key is read piece by piece, each piece one way only, so the key runs from two places merge
    where one reaches the other's start: each place's furthest tail is found once ([memo])."""
    if not text.startswith('"', i):
        return None
    q = text.find('"', i + 1)
    q = len(text) if q < 0 else q
    if q - i <= APPENDED_SHORT and not ESCAPE_OR_TEMPLATE.search(text, i + 1, q):
        # A short literal with no escape or template (the most of them): every key run from it ends at its quote, so
        # the pattern reads at most the literal over for each place in it (bounded), at C speed (the liaison: the
        # pattern's reading by hand had made a line of many short literals slower than main).
        return APPENDED.match(text, i)
    # Each separator that starts before the next quote (a `${"?"}` may run past it), each place read once.
    seps = [m.end() for m in (SEP_AT.match(text, k.start()) for k in SEP_FIRST.finditer(text, i + 1, q)) if m]
    # The separators first, the last first, then none (D-280, item 6: APPENDED's order; none had been tried first)
    for j in [*reversed(seps), None]:
        b = _furthest_tail(text, i + 1 if j is None else j, memo)
        if b is not None:
            return Span(i, APPENDED_TAIL.match(text, b).end())
    return None


def appended_finditer(text: str):
    """`APPENDED.finditer(text)`, linear (`appended_match`): each match from the first quote at or after the last's end."""
    if "+" not in text and "plus" not in text:
        return  # D-281 (item 10): every match ends with `+` or `.plus(`
    if "\\" not in text and "$" not in text:
        yield from APPENDED.finditer(text)  # no escape or template: the pattern is linear itself (`appended_match`)
        return
    memo, pos = {}, 0
    for q in _FIRSTS['"'].finditer(text):
        if q.start() < pos:
            continue
        m = appended_match(text, q.start(), memo)
        if m:
            pos = m.end()
            yield m


def _furthest_tail(text: str, j: int, memo: dict):
    """The furthest place in the key run from [j] (after no piece, or after any) where APPENDED's tail matches, or None."""
    path = []
    b = j
    while b not in memo:
        path.append(b)
        piece = KEY_PIECE.match(text, b)
        if not piece:
            break
        b = piece.end()
    best = memo.get(b) if b in memo else None
    for b in reversed(path):
        if best is None and APPENDED_TAIL.match(text, b):
            best = b
        memo[b] = best
    return memo[j]


def appended_at_quotes(text: str, start: int, skip_inside: bool = False):
    """`matches_from(APPENDED, '"', text, start)`, in linear time (D-277, item 4: a run of `\\"` had a match tried at each
    quote, each reading the run on to its end). A quote's key runs on over escaped quotes (`\\"` pieces) to one end, where
    any match from them must have its `=" +` too: so each of those quotes but the last (whose `[^"]*` may run past that
    end) is not tried, as its match, if any, is this quote's, or none. [skip_inside]: a quote inside the last match is
    not tried (`query_rest_values`)."""
    if text.find("+", start) < 0 and text.find("plus", start) < 0:
        return  # D-281 (item 10): every match ends with `+` or `.plus(`: a long value with neither is read at C speed
    skip, matched_to, memo = set(), -1, {}
    backslash = text.find("\\", start) >= 0
    escaped = backslash and text.find('\\"', start) >= 0  # D-278 (item 2): with no `\"`, no quote is skipped: no key run is walked
    # D-279: with no escape or template, every key run ends at the next separator or quote, so the pattern reads each
    # literal over once from each of its quotes: linear, at C speed.
    plain_text = not backslash and text.find("$", start) < 0
    for q in _FIRSTS['"'].finditer(text, start):
        i = q.start()
        if skip_inside and i < matched_to or escaped and i in skip:
            continue
        if not escaped:
            m = APPENDED.match(text, i) if plain_text else appended_match(text, i, memo)
            if m:
                matched_to = m.end()
                yield m
            continue
        b, inner = i + 1, []
        while True:  # this quote's key run (each run read once: its escaped quotes are skipped, its last read to its end)
            piece = KEY_PIECE.match(text, b)
            if not piece:
                break
            if piece.group() == '\\"':
                inner.append(b + 1)
            b = piece.end()
        skip.update(inner[:-1])
        m = APPENDED.match(text, i) if plain_text else appended_match(text, i, memo)
        if m:
            matched_to = m.end()
            yield m


def url_text_values(line: str, plain: str, starts: list | None = None) -> list:
    """The values in every piece of URL query text on [line] that are not safe: as `unsafe_url_values` over each piece,
    each match read once (`matches_from`)."""
    starts = url_text_starts(line, plain) if starts is None else starts
    text, text_plain = '"' + line, '"' + plain  # index 0 stands for a quote opened before the line (start -1)
    starts = [s + 1 for s in starts]
    return values_from(text, text_plain, min(starts)) if starts else []


def values_from(text: str, text_plain: str, start: int) -> list:
    """The values in [text] from [start] that are not safe, read as URL text (`url_text_values`): every template,
    every value after a key's `=`, every value joined on."""
    bad = [v for m in template_matches(text, start, True) for v in template_values(m, text) if bad_url_value(v)] \
        if "$" in text else []  # a template holds a `$` (D-275: cost)
    # Re-verifier 4 (F3): a match whose value starts inside one read before is read with it: that operand holds the match's
    # quote and join, so it is judged bad already (fail closed), and each operand is read once (an unclosed bracket
    # had been read to the line's end from each match: quadratic).
    read_to = 0
    for m in appended_at_quotes(text, start):
        if m.end() < read_to:
            continue
        rest = operand(text, text_plain, m.end())
        read_to = m.end() + len(rest)
        if bad_url_value(rest):
            bad.append(rest)
    # Re-verifier 1 (fail closed): every value joined on after URL text on its line is judged, whatever the key's
    # spelling (`'='`, `("name")`, `"$EQ"`, `k + "="`, a raw `"""="""`); a literal is judged by its templates, above.
    # A join inside an operand already read is read with it (linear).
    # Re-verifier 2: a bracketed operand is judged by what it holds, unless that holds a join of its own (read one by
    # one; `"?" + ("id=" + c.id)`); a literal is skipped only when it is the whole operand (`'='.plus(c.name)`,
    # `"%s".format(c.name)` are judged whole).
    covered, closes = 0, None
    for j in URL_VALUE_JOIN.finditer(text_plain, start):
        if j.start() < covered:
            continue
        if text_plain.startswith("(", j.end()):
            closes = paren_closes(text_plain) if closes is None else closes
            end = closes.get(j.end(), len(text))
            if end - j.end() > CUT_CALL_MAX:
                bad.append(TOO_LONG)  # judged before the text is cut out (re-verifier 1: a cut per `+(`, quadratic)
                continue
            inner = text[j.end():end]
            if not URL_VALUE_JOIN.search(text_plain, j.end() + 1, end) and not WHOLE_LITERAL.fullmatch(
                    inner.strip("() ")) and bad_url_value(inner.strip("() ")):
                bad.append(inner)
            continue
        lit = LITERAL_THEN_PLUS.match(text, j.end())
        if lit:
            continue  # `"me".plus(...)`: its own join is read next (checked before the operand is read: linear)
        rest = operand(text, text_plain, j.end())
        covered = j.end() + len(rest)
        if rest and not WHOLE_LITERAL.fullmatch(rest) and bad_url_value(rest):
            bad.append(rest)
    return bad


# One-line literals only (re-verifier 3: a raw string's lazy scan from every join was quadratic); a raw string before
# `.plus(` is judged whole, fail closed.
LITERAL_THEN_PLUS = re.compile(r'(?:"(?:[^"\\\n]|\\.)*"|\'(?:[^\'\\\n]|\\.)*\')\s*\.\s*plus\s*\(')
# Re-verifier 4 (F1, F2): one raw string only, closed by its first run of three or more quotes; a greedy `"""[\s\S]*"""` took
# `"""=x""".plus(c.name) ?: """"""` for one literal, so the value joined between was never judged.
WHOLE_LITERAL = re.compile(r'"""(?:[^"]|"(?!""))*"{3,}|"(?:[^"\\]|\\.)*"|\'(?:[^\'\\]|\\.)*\'')


URL_VALUE_JOIN = re.compile(r"(?<!\+)\+(?![+=])\s*|\.\s*plus\s*\(\s*")


URL_PROBLEM = "URL query value that is not an id, a code, a date or a number: {}"
# A URL key with no value in its text, at its line's end: the value is what the next line brings (item 2).


def key_at_end(text: str) -> bool:
    """[text] ends with a key and its `=`, then only closing quotes and blanks (`..."?name="`). Read from the end, so
    linear (D-272: a search for a key run before a last `=` was quadratic, 7 s on 40k characters of `.format(c.id)`).
    A key's last piece is a key character, `$` (an escaped one too) or a template's `}`."""
    t = text.rstrip().rstrip('"')
    t = t[:-6] + "=" if re.search(r"\\u003[dD]\Z", t) else t  # an escaped `=` (D-273)
    return t.endswith("=") and len(t) > 1 and (re.fullmatch(KEY_CHARS, t[-2]) is not None or t[-2] in "$}")

# D-277 (item 1): a `%` as Kotlin may write it in a literal: `\u0025` is `%` to Kotlin, and so is `${"%"}` (fail closed).
URL_PCT = r"(?:%|\\u0025|\$\{\s*[\"'](?:%|\\u0025)[\"']\s*\})"
FORMAT_SLOT = re.compile(URL_SEP + URL_KEY + URL_EQ + URL_PCT)
PCT_ANY = re.compile(URL_PCT)
# D-278 (item 5, on main, fail open): a template before a key, its `=` and a `%` (`${Q}name=%s`), in a format call cut
# over lines: the template may give the separator, so it is read as a slot (fail closed). Its key holds no `$`, and a
# template's code no `$`, so each `$` is read on to the next at most; the template is atomic, so a name's letters are
# not split between it and the key (the cold review: `$` then 1,400 letters was quadratic, 5 s at 230 KB).
TEMPLATE_SLOT = re.compile(r"\$(?>\{[^}$\n]*\}|" + NAME + ")(?:" + KEY_CHARS + r'|"[\s(]*(?:\+|\.\s*plus\s*\()[\s(]*")*'
                           + URL_EQ + URL_PCT)
EQ_PCT = re.compile(URL_EQ + URL_PCT)


def template_slot(text: str, start: int = 0, end: int | None = None):
    """`TEMPLATE_SLOT.search(text, start, end)`, found from each `=` and `%` (`EQ_PCT`) back to the last `$` before it
    (D-281, item 9: a search from every `$` of a long run of templates was the slowest part of a cut format call). A
    match's key and template hold no `$` (`KEY_CHARS` has none, a template's code none), and its key no `=`, `\\` or
    `$` that starts an `EQ_PCT`, so only the last `$` before the `EQ_PCT` it ends at can start it: the same match."""
    end = len(text) if end is None else end
    dollars, last, tried = DOLLAR.finditer(text, start, end), -1, -1
    nxt = next(dollars, None)
    e = EQ_PCT.search(text, start, end)
    while e:
        while nxt is not None and nxt.start() < e.start():
            last, nxt = nxt.start(), next(dollars, None)
        if last > tried:
            tried = last
            m = TEMPLATE_SLOT.match(text, last, end)
            if m:
                return m
        e = EQ_PCT.search(text, e.start() + 1, end)
    return None
# D-278 (item 3): each separator-led pattern's ways after its separator, in its order, each with the pieces its key is
# made of: a key's dead starts (`_sep_led`) are marked over those pieces. A way of URL_TEXT ending `()` gives an empty
# group 1, as URL_TEXT's match by that way gives none (`url_text_starts` reads it as false either way).
URL_KEY_PIECE = re.compile(r"(?:" + _KEY_PIECE + r'|"[\s(]*(?:\+|\.\s*plus\s*\()[\s(]*")')
SEP_LED_WAYS = {
    URL_TEXT: ((re.compile(URL_SEP + URL_KEY + URL_EQ + "()"), URL_KEY_PIECE),
               (re.compile(URL_SEP + "(?:" + LITERAL_KEY + r')?("+\s*(?:\+|\.\s*plus\s*\())'), KEY_PIECE)),
    FORMAT_SLOT: ((FORMAT_SLOT, URL_KEY_PIECE),),
}


JOIN_ENDS_LINE = re.compile(r"(?:\+|\.\s*plus\s*\()\s*$")
JOIN_LEADS_LINE = re.compile(r"\s*(?:\+|\.\s*plus\s*\()")
# (g) The chain of lines URL text goes on over: a join (`?.plus(` too), a dot cut from `plus(` (`"...?n".` then
# `plus(...)`), or closing brackets leading a line before a join or alone (`"="` then `) + c.name`) (cold review of
# re-verifier 4's fix). Not any call (`.toUri()`, `.map { a + b }`, `) { a + b }`): re-verifier 1 of that fix.
CHAIN_ENDS_LINE = re.compile(r"(?:\+|\.\s*plus\s*\(|\.)\s*$")
# Re-verifier 2: closing brackets, `!!`, `as T` and calls with no arguments lead a line on the chain when a join
# follows them or nothing does (`"...&name="` then `.trim().plus(c.name)`, `)!! + c.name`, `) as String + c.name`).
# Each piece atomic and starting at no blank, so a run of them is read one way only (re-verifier 3: `\s+as` after `\s*`
# backtracked, quadratic on blanks and exponential on `as T` runs).
_POSTFIX = r"(?>\)|!!|as\??\s+[\w.?]+|\??\.\s*\w+\s*\(\s*\))"
CHAIN_LEADS_LINE = re.compile(r"\s*(?:\+|\??\.\s*plus\s*\(|plus\s*\(|(?:" + _POSTFIX + r"\s*)+(?:\+|\??\.\s*plus\s*\(|$))")


_NOT_CALLS = {"if", "when", "while", "for", "return", "else", "in", "is", "as", "throw", "catch", "try", "do", "format"}


def bracket_kind(plain: str, i: int) -> str:
    """"call" for a `(` or `[` right after a name or a backtick (`load(`, `f<T>(`, `a[`), "group" for any other: after a
    blank, a keyword, `->`, an operator, and every `{` (a block or lambda may return the URL text) and `format(` (it
    returns its text): those read on, fail closed (re-verifier 4: `return (`, `to (`, `.let {`, `String.format(`)."""
    c, j = plain[i], i - 1
    if c == "{" or j < 0:
        return "group"
    b = plain[j]
    if b == ">" and j > 0 and plain[j - 1] == "-":
        return "group"
    if b in ">`":
        return "call"
    if not (b.isalnum() or b == "_"):
        return "group"
    k = j
    while k > 0 and (plain[k - 1].isalnum() or plain[k - 1] == "_") and j - k < 16:
        k -= 1  # a name's last 16 characters at most: a keyword is shorter (linear)
    return "group" if plain[k:j + 1] in _NOT_CALLS else "call"


def opener_kinds(plain: str, start: int, end: int, stack=None):
    """[stack] (the brackets open before [start], innermost first, as linked pairs (kind, rest), so a copy costs
    nothing) after the brackets of [plain] from [start] to [end], each of its `bracket_kind`."""
    for m in BRACKETS.finditer(plain, start, end):  # D-274: brackets only are visited (cost)
        if m.group() in "([{":
            stack = (bracket_kind(plain, m.start()), stack)
        elif stack:
            stack = stack[1]
    return stack


def url_scope(plain: str, start: int, state: tuple):
    """Read [plain] from [start] on the bracket [state] (the brackets open before the URL text, and those opened since):
    where the URL text's expression ends (a bracket closing a call that holds it, `load("...?page=$page")`; a group's
    goes on, `("...?name=" +` then `) + c.name`), or None, and the state after (re-verifier 3)."""
    outer, inner = state
    for m in BRACKETS.finditer(plain, start):  # D-274: brackets only are visited (cost)
        c, i = m.group(), m.start()
        if c in "([{":
            inner += 1
        else:
            if inner:
                inner -= 1
            elif outer:
                kind, outer = outer
                if kind == "call":
                    return i, (outer, inner)
            # a bracket opened on a line before the URL text: read on (fail closed)
    return None, (outer, inner)


TEMPLATE_OPEN = re.compile(r"\$\{")
NEWLINE = re.compile(r"\n")
PLUS_CALL = re.compile(r"\.\s*plus\s*\(")
LEAD_JOIN = re.compile(r"\s*(?:\+|\.\s*plus\s*\()?\s*")
# D-278 (item 4): a generic call too (`.format<String>(`), on the next line or after a dot ending the line.
# D-279 (item 3): a type argument may hold one nested (`format<Map<String, Int>>(`); `?.format(` leads too.
FORMAT_TYPE = r"(?:\s*<(?:[^<>()\n]|<[^<>()\n]*>)*>)?"
FORMAT_LEADS = re.compile(r"\s*\??\.\s*format" + FORMAT_TYPE + r"\s*\(")
FORMAT_WORD_LEADS = re.compile(r"\s*format" + FORMAT_TYPE + r"\s*\(")
KEY_LEADS = re.compile(r'\s*(?:\+|\.\s*plus\s*\()?\s*(?:\(\s*)*(?="(?:' + URL_KEY + ")?" + URL_EQ + ")")


def read_on(plain: str, ended: int | None, state: tuple, goes_on: bool):
    """`url_scope` read on past each close of the call holding the URL text that a join follows, on [plain] or over its
    end ([goes_on]): None when the URL text goes on to the line's end (D-274, item 2, fail closed). Linear: [plain] is
    read on from each close, once. Also whether a close was read past: URL text on a later line of the chain then
    starts a chain of its own, as on main (D-274 cold review, low: its finding had moved to the chain's first line)."""
    last, passed = -1, False
    if ended is not None and not goes_on:
        last = max((m.start() for m in URL_VALUE_JOIN.finditer(plain, ended)), default=-1)
    while ended is not None and (goes_on or ended < last):
        ended, state = url_scope(plain, ended + 1, state)
        passed = True
    return ended, state, passed


def next_code_line(code_lines: list, n: int) -> int | None:
    """The index of the first line after line [n] (1-based) with code on it, or None."""
    for k in range(n, len(code_lines)):
        if code_lines[k].strip():
            return k
    return None


def format_values(given: list) -> list:
    """The values given to a format: a literal by its templates, and one that starts with a literal and goes on
    (`"$x" + c.name`) whole as well (D-276, item 2); any other value as it is."""
    out = []
    for a in given:
        named = NAMED_ARGUMENT.match(a)  # D-277 (item 6): a named argument's value (`args = c.id`), not its name
        a = a[named.end():] if named else a
        if a.lstrip().startswith('"'):
            # D-277 (item 6): literals joined only to literals are text, judged by their templates alone.
            text = WHOLE_LITERAL.fullmatch(a.strip()) or all(WHOLE_LITERAL.fullmatch(x) for x in plus_parts(a.strip()))
            out += templates(a) + ([] if text else [a])
        else:
            out.append(a)
    return out


NAMED_ARGUMENT = re.compile(r"\s*[A-Za-z_]\w*\s*=(?!=)\s*")


# D-288 (item 3): a locale first in `String.format(` (`locale`, `Locale.US`, `Locale.getDefault()`).
LOCALE_VALUE = re.compile(r"\s*(?:(?:java\.util\.)?Locale\s*\.\s*(?:[A-Z][A-Z_]*|getDefault\s*\(\s*\))|locale)\s*")


def string_format_given(args: list) -> list:
    """What a `String.format(` call gives its format, read by `format_values`: after a literal first (the format), or
    after a locale and the format. D-278 (item 1, on main, fail open): a named first argument (`format = "...?name=%s"`)
    is neither, so every argument is given: the format's own text is judged by its templates (fail closed). D-288
    (item 3): so is a first argument that is no locale (`String.format(` then `c.name, "...?n=%s")`)."""
    if args and (NAMED_ARGUMENT.match(args[0]) or not args[0].lstrip().startswith('"')
                 and not LOCALE_VALUE.fullmatch(args[0])):
        return list(args)
    return args[1:] if args and args[0].lstrip().startswith('"') else args[2:]


def string_format_locales(line: str, plain: str) -> dict:
    """D-288 (item 3): the locale given first to a one-line `String.format(` (`String.format(locale, "...", c.id)`),
    which `methods` reads as a `.format(` call's argument: no URL value. D-294 (L2): as a count of each such call's
    `locale_key`, so that only the `.format(` call `methods` reads it as drops its locale (the liaison's re-verifier: a
    `locale` given to another `.format(` on the line had been dropped too)."""
    keys = {}
    for args in calls(line, r"String\.format", plain) if "String" in plain else ():
        if len(args) > 2 and LOCALE_VALUE.fullmatch(args[0]):
            keys[locale_key(args)] = keys.get(locale_key(args), 0) + 1
    return keys


def locale_key(args) -> tuple:
    """D-294 (L2): a call's argument count and its first two arguments' first 64 characters without blanks or dots, the
    same for `String.format(` read by `calls` and by `methods` (which reads each `.format` in the line as ` format`).
    Bounded, so a call's key costs the same at any depth (round 2, medium: whole arguments keyed at each level of a
    nest of `String.format(locale, ...)` were quadratic in its depth)."""
    return (len(args),) + tuple(re.sub(r"[\s.]", "", a[:64]) for a in args[:2])


# D-277 (item 7): a generic call too (`format<String>(`).
FORMAT_NAME = r"format" + FORMAT_TYPE
FORMAT_CALL = re.compile(r"(?:\.\s*)?(?<![\w`])" + FORMAT_NAME + r"\s*\(")  # bare too (the liaison's re-verifier, M1)


def format_cut_over_lines(code: str, closes: dict, offset: int, line_plain: str, plain: str, state: dict) -> list | None:
    """The arguments of each `format(` call on the line (bare or after a dot: every one `methods` reads, review 1 and
    the liaison's re-verifier, M1) whose call goes on past the line, read whole (D-275, item 2), or None when one has no
    close or is longer than `CUT_CALL_MAX` (its cut arguments are judged then). [state] holds where the last call read
    whole ends, over lines: a call opened inside it is judged with it (re-verifier 1; the liaison's re-verifier, M2: a
    call opened on each line inside one still open was read whole again on each)."""
    out = []
    for m in FORMAT_CALL.finditer(line_plain):
        opened = offset + m.end() - 1
        if opened < state["read_to"] or declared(plain, offset + m.start() + m.group().index("format")):
            continue  # inside a call read whole: judged with it; or a declaration (`fun format(`, D-277 item 7)
        end = closes.get(opened)
        if end is not None and end <= offset + len(line_plain):
            continue  # closed on its line: read there
        if end is None or end - opened > CUT_CALL_MAX:
            return None
        # From the word (review 1: `.format (` had been cut to `rmat (`; re-verifier 4: from the dot, `x. format(` was
        # not read and its first nested call was read in its place), so the call read is the one matched.
        at = offset + m.start() + m.group().index("format")
        text, text_plain = code[at:end].replace("\n", " "), plain[at:end].replace("\n", " ")
        args = next(iter(calls(text, FORMAT_NAME, text_plain)), None)
        if not args:
            return None  # not read: the cut arguments are judged
        out += args
        state["read_to"] = end
    return out


def url_over_lines(code: str, code_lines: list, plain_lines: list, line_starts: list | None = None,
                   plain: str | None = None) -> list:
    """URL values the line checks cannot see on one line (D-247, item 2): (line, problem) for
    (a) a template opened in URL text that closes on a later line (`?who=${` and `}` apart), read whole;
    (b) URL text, or a `query =` text, that ends its line with a key and no value (`"...?name="`), whose next line
        brings the value: an operand after `+`, a `.plus(` argument, or a template that starts it (a raw string);
    (c) URL text with a format slot (`?name=%s`) and `.format(...)` or `String.format(...)` on its line: every value
        given to the format.
    [line_starts]: each line's `url_text_starts`, when read already (D-274: each line read for them once)."""
    plain = strings_blanked(code) if plain is None else plain  # D-275: the caller's, when it is the same reading
    out, offset, braces, key_lines_end = [], 0, paren_closes(plain, "{"), {}
    open_before = None  # the brackets open before the line (`opener_kinds`)
    # D-274 cold review (high): each line's next code line found in one pass from the end (a scan per line over a run of
    # blank or comment lines was quadratic).
    nexts = [None] * (len(code_lines) + 1)
    for i in range(len(code_lines) - 1, -1, -1):
        nexts[i] = i if code_lines[i].strip() else nexts[i + 1]
    format_read = {"read_to": -1}  # where the last `format(` call read whole over lines ends
    closes_all = None  # the file's parenthesis closes, found once when a cut `.format(` needs them
    continued = {}  # re-verifier 4 (F4): a line that goes on URL text -> (the line it starts on, the line before)
    for n, (line, line_plain) in enumerate(zip(code_lines, plain_lines), 1):
        if not line.strip():  # D-278 (item 2): a blank line (or a comment's) holds nothing read here, and no chain goes
            offset += len(line) + 1  # on to it (`continued` keys only code lines), so it is passed at once
            continue
        # Every piece runs to the line's end, so the first start holds them all: each line is read once.
        starts = [max(0, s) for s in (url_text_starts(line, line_plain) if line_starts is None else line_starts[n - 1])]
        has_query = "query" in line  # D-278 (item 2): each `query =` pattern needs the word
        starts += [m.end() for m in QUERY_EQ.finditer(line)] if has_query else []
        origin, before, scope, passed = continued.get(n - 1, (None, None, None, False))
        # D-271 (M2): (d) a join cut over lines, `"...?" +` then `"name=${c.name}"`; (e) `query =` at the line's end.
        # D-278 (item 2): each pattern searched only where the line ends as its match must (a quote, `+` or `(`; a dot).
        ends_with = line.rstrip()[-1:]
        join_m = join = sep_search(URL_JOIN_AT_END, line) if ends_with in ('"', "+", "(") and ends_with else None
        join = join and (line_plain[join.start()] == " " and line[join.start()] != " " or line.startswith("${", join.start()))
        dot_m = dot = sep_search(URL_DOT_AT_END, line) if ends_with == "." else None  # `"...?n".` then `plus(...)`
        dot = dot and line_plain[dot.start()] == " " and line[dot.start()] != " "
        heads = starts + [m.start() for m, ok in ((join_m, join), (dot_m, dot)) if ok]
        k_next = nexts[n]
        # D-274 (item 2, fail closed): a value joined on after the call holding the URL text closes is URL text still,
        # on its line or over its end (`requireNotNull("...&name=")` then `+ SEP + c.name`), as on one line.
        goes_on = k_next is not None and bool(CHAIN_ENDS_LINE.search(line_plain) or CHAIN_LEADS_LINE.match(plain_lines[k_next]))
        ended, fresh, after_close = None, None, False
        if origin is not None:
            ended, scope = url_scope(line_plain, 0, scope)
            # D-274 (item 1): URL text that starts again after that call closes is a chain of its own, from this line.
            fresh = min((h for h in heads if h > ended), default=None) if ended is not None else None
            after_close = fresh is not None  # main had no chain from here (D-275, 1)
            fresh = min(heads) if fresh is None and passed and heads else fresh
            if fresh is None:
                ended, scope, passed = read_on(line_plain, ended, scope, goes_on) if ended is not None else (ended, scope, passed)
            # (g) Fail closed: a line joined on to URL text over lines is read as URL text whole, from its start
            # (`"?name" +` then `"=x" + c.name`, or `.plus("=x")` then `.plus(c.name)`), its first operand too when
            # the join ends the line before. Each line is read once.
            ends_join = CHAIN_ENDS_LINE.search(plain_lines[before - 1])
            lead_join = JOIN_LEADS_LINE.match(line_plain)
            lead = len(line) - len(line.lstrip())
            end = len(line)
            if starts and min(starts) <= lead:
                # URL text from the line's start: the line checks read it all but the operand a join before it joins
                # on (each line read once, not twice).
                end = lead + len(operand(line, line_plain, lead)) if ends_join and not lead_join else lead
            cut = ended if fresh is None else fresh
            end = end if cut is None else min(end, cut)  # what follows the URL text's call is not URL text
            join_text = "." if ends_join and ends_join.group(0).strip() == "." else "+ "  # a dot cut from `plus(`
            text, text_plain = (join_text + line[:end], join_text + line_plain[:end]) if ends_join and not lead_join \
                else (line[:end], line_plain[:end])
            first = line[lead:end].strip()
            joined_on = ends_join and not lead_join
            no_value = not joined_on and not any(c in first for c in ("+", "plus", "$", "=", "\\u003"))  # `)`, `.build()`
            if end > lead and not no_value and not (WHOLE_LITERAL.fullmatch(first) and "$" not in first):  # a plain literal
                # Found at the line the URL text starts on, as (b) and (d) find theirs.
                out += [(origin, URL_PROBLEM.format(v)) for v in values_from(text, text_plain, 0)]
        # D-279 (item 3): a line with no URL text but a template slot (`"${Q}name=%s".format(c.name)`) is read from its
        # start, as a cut call's text is (fail closed).
        slot_line = not starts and ("%" in line or "u0025" in line) and template_slot(line)
        for start in sorted(starts)[:1] or ([0] if slot_line else []):
            for i in (m.start() for m in TEMPLATE_OPEN.finditer(line_plain, start)):
                # Each brace's close found once (D-273: a scan to the file's end per unclosed `${` was quadratic); an
                # unclosed one, or one longer than a cut call's bound, is a finding unread (fail closed).
                end = braces.get(offset + i + 1)
                if end is None or end - offset - i > CUT_CALL_MAX:
                    out.append((n, URL_PROBLEM.format("a template not closed, or too long to read")))
                elif end > offset + len(line):  # (a)
                    value = " ".join(code[offset + i + 2:end - 1].split())
                    if bad_url_value(value):
                        out.append((n, URL_PROBLEM.format(value)))
            k = k_next if key_at_end(line[start:]) else None
            if k is not None:  # (b)
                nxt, nxt_plain = code_lines[k], plain_lines[k]
                at = len(nxt) - len(nxt.lstrip())
                while at < len(nxt) and nxt[at] == '"':
                    at += 1  # a raw string closing at the next line's start
                at += len(nxt[at:]) - len(nxt[at:].lstrip())
                values = []
                if nxt.startswith("+", at):
                    values.append(operand(nxt, nxt_plain, at + 1))
                elif PLUS_CALL.match(nxt, at):
                    values += list(next(methods(nxt[at:], "plus", nxt_plain[at:]), [])[:1])
                elif nxt.startswith("$", at):
                    values += templates(nxt[at:])[:1]
                out += [(n, URL_PROBLEM.format(v)) for v in values if bad_url_value(v)]
            # Re-verifier 2: a value joined on from the next line, after URL text (`... + '=' +` then `c.name`, or the
            # next line starting `+ x` or `.plus(x)`): judged unless a whole literal (fail closed).
            k = k_next
            if k is not None and (JOIN_ENDS_LINE.search(line_plain)
                                  or JOIN_LEADS_LINE.match(plain_lines[k])):
                lead = LEAD_JOIN.match(plain_lines[k]).end()
                value = operand(code_lines[k], plain_lines[k], lead)
                inner = value.strip("() ")
                joined = value.startswith("(") and URL_VALUE_JOIN.search(inner)  # read by (d) below, as on one line
                if inner and not joined and not WHOLE_LITERAL.fullmatch(inner) and not LITERAL_THEN_PLUS.match(inner) \
                        and bad_url_value(inner):
                    out.append((n, URL_PROBLEM.format(inner)))
            # D-278 (item 2): searched once a line, and only where a `%` may be written (`%`, `\u0025`, `${"%"}`).
            # D-279 (item 3): or a template before a key and a `%` (`"${Q}name=%s"`), as a cut call reads one.
            slot = ("%" in line or "u0025" in line) and (sep_search(FORMAT_SLOT, line, start) or template_slot(line, start))
            k = k_next if slot else None
            dot_cut = k is not None and line_plain.rstrip().endswith(".") and FORMAT_WORD_LEADS.match(code_lines[k])
            if k is not None and (FORMAT_LEADS.match(code_lines[k]) or dot_cut):  # (c) `.format(` on the next line (D-271)
                # D-276: or the dot ending this line (`"...?name=%s".` then `format(c.name)`).
                nxt, nxt_plain = ("." + code_lines[k].lstrip(), "." + plain_lines[k].lstrip()) if dot_cut else (code_lines[k], plain_lines[k])
                given = [a for args in methods(nxt, FORMAT_NAME, nxt_plain) for a in args]
                values = format_values(given)
                out += [(n, URL_PROBLEM.format(v)) for v in values if bad_url_value(v)]
            if slot:  # (c)
                # D-275 (2): a `.format(` cut over lines is read whole, its lines joined, when it closes within a cut
                # call's bound; one that cannot be read keeps its cut arguments (fail closed).
                closes_all = paren_closes(plain) if closes_all is None else closes_all  # once (re-verifier 1)
                whole = format_cut_over_lines(code, closes_all, offset, line_plain, plain, format_read)
                locales, given = string_format_locales(line, line_plain), []
                for args in methods(line, FORMAT_NAME, line_plain):
                    kept = list(args if not args.cut or not whole else [])
                    if kept and locales and LOCALE_VALUE.fullmatch(kept[0]) and locales.get(locale_key(args)):  # D-294 (L2): this call's locale only
                        locales[locale_key(args)] -= 1
                        kept = kept[1:]
                    given += kept
                given += whole or []
                for args in calls(line, r"String\.format", line_plain):
                    if args.too_long or TOO_LONG in args:
                        given += list(args)
                        continue
                    given += string_format_given(args)
                # Text given (the format itself, or a literal) is judged by its templates; any other value as it is.
                values = format_values(given)
                out += [(n, URL_PROBLEM.format(v)) for v in values if bad_url_value(v)]
        # (g): the next line goes on the URL text when a join links them, unless the call holding the URL text (a
        # `query =` argument too) closes first: `load("...?page=$page")` then `.orEmpty() + cached` joins on to the
        # call's result (re-verifier 3).
        if fresh is not None:
            origin = None
        if origin is None and heads:
            first_at = min(heads) if fresh is None else fresh
            ended, scope = url_scope(line_plain, first_at, (opener_kinds(line_plain, 0, first_at, open_before), 0))
            ended, scope, passed = read_on(line_plain, ended, scope, goes_on)
            # D-275 (1): main had no chain on a fresh chain's line, so URL text on a later line starts its own, as on
            # main (a finding had moved to the fresh chain's line).
            passed = passed or (fresh is not None and after_close)
        if (heads or origin is not None) and ended is None and goes_on:
            continued[k_next] = (n if origin is None else origin, n, scope, passed)
        if join:
            k = k_next
            # Lone key pieces joined on over lines are passed, each line once (memo: linear).
            path = []
            while k is not None and k not in key_lines_end and KEY_LINE.match(code_lines[k]):
                path.append(k)
                k = nexts[k + 1]
            k = key_lines_end.get(k, k)
            key_lines_end.update(dict.fromkeys(path, k))
            if k is not None:
                lead = KEY_LEADS.match(code_lines[k])
                if lead:
                    q = lead.end()
                    out += [(n, URL_PROBLEM.format(v)) for v in unsafe_url_values(code_lines[k][q:], plain_lines[k][q:])]
        last_query = last_code = in_text_at = None
        for last_query in QUERY_EQ.finditer(line) if has_query else ():
            if line_plain[last_query.start()] != " ":
                last_code = last_query
        if last_code is not None and last_query is not last_code and \
                last_code.end() + len(argument(line, line_plain, last_code.end())) > last_query.start() and \
                not copy_args(line_plain)(last_code.end()):
            # D-278 (item 6): a `query =` in string text inside the last code `query =`'s argument (`query = "where
            # query = title"`) is part of that argument, judged with it; any other is read as main reads it (the cold
            # review, medium: `"https://x/p?query=" + c.id` then `?: c.name`), and so is one inside a `copy(`'s
            # `query =`, which is not judged (re-verifier 1, medium: `s.copy(query = load("...?query=" + c.id`).
            last_query, in_text_at = last_code, last_query.end()
        if last_query is not None and k_next is not None and QUERY_GOES_ON.match(code_lines[k_next]):
            # D-277 (item 3): a `query =` argument running to its line's end, the next line going on with it (`query = c`
            # then `.name`): read with the next line joined, as one line (fail closed).
            # One the line closes reads the same joined (judged there already); `query_value` skips a `copy(`'s.
            q = last_query.end()
            if line[q:].strip():
                nxt, nxt_plain = code_lines[k_next], plain_lines[k_next]
                lead = len(nxt) - len(nxt.lstrip())
                joined, joined_plain = line + " " + nxt[lead:], line_plain + " " + nxt_plain[lead:]
                out += [(n, URL_PROBLEM.format(v)) for v in query_value(joined, joined_plain, q)]
                if in_text_at is not None:
                    # The liaison's re-verifier (medium): the code `query =`'s literal may be a raw string going on over
                    # the line break (`query = """where query = x` then `.a=${c.name}"""`), judged whole as a literal;
                    # main read on from the text `query =`, whose values are its templates: judged here as main did.
                    out += [(n, URL_PROBLEM.format(v)) for m in template_matches(joined, in_text_at, True)
                            for v in template_values(m, joined) if bad_url_value(v)]
        if has_query and QUERY_AT_END.search(line):
            k = k_next
            if k is not None:
                q = len(code_lines[k]) - len(code_lines[k].lstrip())
                values = unsafe_url_values(code_lines[k][q:], plain_lines[k][q:])
                values += [] if copy_args(line_plain)(len(line_plain)) else query_value(code_lines[k], plain_lines[k], q)
                out += [(n, URL_PROBLEM.format(v)) for v in values]
        open_before = opener_kinds(line_plain, 0, len(line_plain), open_before)
        offset += len(line) + 1
    out += joined_line_values(code_lines, plain_lines, line_starts, nexts)
    # (f) `String.format(` cut over lines with a format slot in it: judged whole, its lines joined (D-271, M2).
    closes, read_to = paren_closes(plain), -1
    line_starts_at = [0] + [m.end() for m in NEWLINE.finditer(plain)]
    breaks = [k - 1 for k in line_starts_at[1:]]
    for m in re.finditer(r"(?<!\w)String\s*\.\s*format\s*\(", plain):
        s = package_start(plain, m.start())  # `java.lang.String.format(` too (review L3)
        if s is None or m.start() < read_to:
            continue  # a call on a value, or one nested in a call already read whole (review M2: quadratic)
        opened = m.end() - 1
        end, line_end = closes.get(opened), next_break(breaks, m.start())
        if line_end < 0 or end is None or end <= line_end or end - m.start() > CUT_CALL_MAX:
            continue  # one line: (c) reads it; unclosed or too long: no Kotlin that compiles, or a sink's bound
        joined, joined_plain = code[s:end].replace("\n", " "), plain[s:end].replace("\n", " ")
        read_to = end
        if not sep_search(FORMAT_SLOT, joined) and not template_slot(joined):
            continue
        args = next(iter(calls(joined, r"String\.format", joined_plain)), None) or []  # the outer call only
        values = format_values(string_format_given(args))
        n = bisect.bisect_right(line_starts_at, s)  # D-276: found by bisection (a count from the start per call)
        out += [(n, URL_PROBLEM.format(v)) for v in values if v.strip() and bad_url_value(v)]
    # (h) D-276 (item 2): any other `format(` call, bare or after a dot, cut over lines with a format slot anywhere in
    # it (`format(` then `"...?name=%s", c.name)`): each argument judged, the format's own text by its templates. A call
    # opened inside one read whole is judged with it; one unclosed or too long is left to (c)'s cut reading.
    read_to, sep_at, pct_at = -1, -1, -1
    for m in FORMAT_CALL.finditer(plain):
        word = m.start() + m.group().index("format")
        if STRING_BEFORE.search(plain, max(0, word - 64), word) or m.start() < read_to or declared(plain, word):
            continue  # `String.format(`: (f) reads it; a declaration (`fun format(`) is no call (D-277, item 7)
        opened = m.end() - 1
        end, line_end = closes.get(opened), next_break(breaks, word)
        if line_end < 0 or end is not None and end <= line_end:
            continue
        if end is None or end - word > CUT_CALL_MAX:
            # The cold review (pre-existing, fail open): one unclosed or too long, with a format slot within a cut
            # call's bound, is a finding unread. Fail closed, a simple rule (re-verifier 2: a slot's key read on from
            # every separator was quadratic): a URL separator within the bound, then a `%` anywhere after it.
            # [sep_at], [pct_at]: the first after the last search's start, at or before [word] (calls come in text
            # order), so each stretch is searched once (re-verifier 1: no slot is cut by a window's end).
            # D-277 (item 2): a separator anywhere in the call (to its close, or the file's end when it has none), not
            # only within the bound: one past it had left the call unread (fail open). A separator in string text only
            # (item 6: `x?.y` is code); any `%` as Kotlin may write it (item 1). Still one search per stretch (linear).
            if sep_at < word:
                sep_at = next((f.start() for f in URL_SEP_ANY.finditer(code, word) if in_text(code, plain, f)), NEVER)
            if sep_at < (NEVER if end is None else end) and pct_at < sep_at:
                found = PCT_ANY.search(code, sep_at)
                pct_at = found.start() if found else NEVER
            if sep_at < (NEVER if end is None else end) and pct_at < NEVER:  # re-verifier 3: any `%` after it
                out.append((bisect.bisect_right(line_starts_at, word), URL_PROBLEM.format(TOO_LONG)))
            continue
        read_to = end
        joined, joined_plain = code[word:end].replace("\n", " "), plain[word:end].replace("\n", " ")
        # D-278 (item 5): a dot call's receiver on its line before the dot holds the format (`"${Q}name=%s".format(`).
        receiver = m.group().startswith(".") and template_slot(
            code, max(line_starts_at[bisect.bisect_right(line_starts_at, word) - 1], word - CUT_CALL_MAX), m.start())
        if not sep_search(FORMAT_SLOT, joined) and not template_slot(joined) and not receiver:
            continue
        args = next(iter(calls(joined, FORMAT_NAME, joined_plain)), None) or [TOO_LONG]
        n = bisect.bisect_right(line_starts_at, word)
        if "<" in m.group() and args != [TOO_LONG]:
            # D-278 (item 4): a `format<T>(` call, no call to main before D-277 (item 7 reads it): a bare `format(` call
            # given to it on a later line is judged at that call's line too, as it was then (one level: the cost of one
            # more split of the call's text). Its argument is still judged whole at the outer call's line (the cold
            # review, high: a value joined after the inner call, `format(F, id) + c.name`, had been dropped).
            opened_at = m.end() - 1 - word
            at_args = [opened_at + 1] + [k + 1 for k in paren_commas(joined_plain).get(opened_at, ())]
            for a, at in zip(args, at_args):
                at += len(joined[at:]) - len(joined[at:].lstrip())
                inner = FORMAT_CALL.match(joined_plain, at) if joined.startswith("format", at) else None
                if inner and "\n" in plain[word:word + at]:
                    given = next(iter(calls(joined[at:at + len(a)], FORMAT_NAME, joined_plain[at:at + len(a)])), None)
                    k = bisect.bisect_right(line_starts_at, word + at)
                    out += [(k, URL_PROBLEM.format(v)) for v in format_values(list(given or [a]))
                            if v.strip() and bad_url_value(v)]
        out += [(n, URL_PROBLEM.format(v)) for v in format_values(list(args)) if v.strip() and bad_url_value(v)]
    # (i) D-288 (item 3): a `.format(` whose receiver opened on an earlier line (`listOf(` then `"...?n=%s"` then
    # `).first().format(c.name)`, or `listOf("...?n=%s").` then `first().format(c.name)`): with a format slot in the
    # receiver, its arguments judged.
    opens, read_to = None, -1
    for m in RECEIVER_CUT_FORMAT.finditer(plain) if ")" in plain and "format" in plain else ():
        opens = {c: o for o, c in closes.items()} if opens is None else opens
        opener, word = opens.get(m.start() + 1), m.end() - 1  # [closes]: an opener to past its close
        end, at = closes.get(word), m.start() + m.group().rindex("format")
        if opener is None or opener >= line_starts_at[bisect.bisect_right(line_starts_at, at) - 1] \
                or end is None or end - opener > CUT_CALL_MAX or opener < read_to:
            continue  # the receiver opened on the format's line (read as on main), unclosed or too long (as on main),
            # or inside one read already: judged in its arguments, whole (round 1, medium: nested ones read again)
        receiver = code[opener:m.start()]
        if not sep_search(FORMAT_SLOT, receiver) and not template_slot(receiver):
            continue
        read_to = end
        args = next(iter(calls(code[at:end].replace("\n", " "), FORMAT_NAME, plain[at:end].replace("\n", " "))), None) or []
        n = bisect.bisect_right(line_starts_at, at)
        out += [(n, URL_PROBLEM.format(v)) for v in format_values(list(args)) if v.strip() and bad_url_value(v)]
    return out


# Round 1 (high): at most two links between the receiver's close and `.format(` (`.first()`, `!!`): a chain of any
# length was tried again from each `)` (quadratic); a longer chain is not read, as on main.
RECEIVER_CUT_FORMAT = re.compile(r"\)(?:\s*!!|\s*\??\.\s*\w+\s*\(\s*\)){0,2}\s*\??\.\s*" + FORMAT_NAME + r"\s*\(")


# D-279 (items 1, 2): a line going on to the next one: the next code line leads with `?:`, `?.`, a dot, `!!`, `+` or
# `as`, or this one ends with `?:`, a dot or a join; or a string (a raw string) is open at its end.
GOES_ON_LEADS = QUERY_GOES_ON
GOES_ON_ENDS = re.compile(r"(?:\?:|\.|\+|\.\s*plus\s*\()\s*$")
# D-280 (items 1, 4): a lambda or an index opened at the line's end (`.let {`, `?.let {`, `.also {`, `?: run {`,
# `?: c[`): its body or key, on the next line, is read with it. Each piece starts after no name character or dot, so a
# search is linear.
# D-281 (items 5, 6): a lambda's parameters typed or destructured (`.let { x: C ->`, `?.let { (a, b) ->`), or its body
# begun (`.also { log(`); `?: with(c) {`; a call opened (`?.get(`). Each lambda piece reads at most to the next brace.
OPENS_AT_END = re.compile(r"(?:\??\.\s*\w+|\?:\s*\w*(?:\s*\([^(){}\n]*\))?)\s*\{[^{}\n]*$|(?:\?:\s*)?(?<![\w.`])[\w.`]+\s*\[\s*$"
                          r"|\??\.\s*\w+\s*\(\s*$")
# D-281 (item 6): a lambda opened on the next line (`?: run` then `{ c.name }`).
OPENS_NEXT = re.compile(r"(?:\??\.\s*\w+|\?:\s*\w+)\s*$")
BRACE_LEADS = re.compile(r"\s*\{")
# D-280 (item 5): an alternative (`?:`) after a value still open (a name ends it) stands in for that value, as the one-line
# rule reads `+ c.id ?: c.label`: judged as a URL value (fail closed), not only for a person's word.
def name_ends(plain: str) -> bool:
    """[plain] ends with a name (a value still open), a `?:` after it or not."""
    end = plain.rstrip()
    end = end[:-2].rstrip() if end.endswith("?:") else end
    return end[-1:].isalnum() or end[-1:] in "_`"
# D-280 (items 2, 3, 4): a `query =` ending its line (or `query` with `=` leading the next) is read joined to the lines
# its argument goes on over: a line ending with `(`, `[`, `=`, a join, a dot or `?:`, or the next leading with one of these.
QUERY_WORD_AT_END = re.compile(r"(?<![!=<>])\bquery\s*$")
EQ_LEADS = re.compile(r"\s*=(?![=>])")
# Not `{`: a lambda's body is statements, each read on its own. `=` too: a nested `query =` (the cold review, high).
# D-281 (item 3): `,` too (`f(1,` then the raw string); (item 4) the next line leading with a call's `(` (`trimmed` then
# `("""...""")`).
CONT_ENDS = re.compile(r"(?:[(\[+.=,]|\?:)\s*$")
CONT_LEADS = re.compile(QUERY_GOES_ON.pattern + r"|\s*\(")


def ends_closed(plain: str, starts: list) -> bool:
    """D-281 (item 7): [plain] ends with the close of the literal its last URL text is in (`load("...?id=${c.id}"`):
    the URL value is closed, so an alternative on the lines after it is none of the URL's (as on one line)."""
    end = plain.rstrip()
    return end.endswith('"') and bool(starts) and max(starts) >= end.rstrip('"').rfind('"')


def joined_line_values(code_lines: list, plain_lines: list, line_starts: list | None, nexts: list) -> list:
    """D-279 (items 1, 2; fail closed, simple rules) for a line with URL text or a `query =`:
    (1) each line that goes on from it (the next code line leads with `?:`, `?.`, a dot, `!!`, `+` or `as`, or the line
        ends with `?:`, a dot or a join), line after line, brings a value in place of or on to the URL text's: a finding
        when it holds a person's word, as a `query =` value is (`load("...?name=" + c.id` then `?: c.name)`, `.let {
        c.name }`; `c.id` there is no finding);
    (2) a string open at its end (an odd count of quotes in the blanked view, which keeps only the quotes that open and
        close one) is read joined with the lines up to the one it closes on, as one line, by the one-line URL readers
        (`check_line`): a raw string's template on a later line (`query = \"\"\"where x` then `.a=${c.name}\"\"\"`).
    Each is reported at the first line. Each line is read in one chain and one join at most (linear)."""
    out, total = [], len(code_lines)
    open_at_end = [q % 2 == 1 for q in itertools.accumulate(p.count('"') for p in plain_lines)]
    chained = joined_to = opened_to = sep_to = -1
    for n, (line, line_plain) in enumerate(zip(code_lines, plain_lines)):
        if n <= chained and "query" not in line and (n <= joined_to or not open_at_end[n]):
            continue  # read in a chain already, and no join starts here: passed at once (the liaison: a timing margin)
        if not line.strip():
            continue
        starts = url_text_starts(line, line_plain) if line_starts is None else line_starts[n]
        in_copy = copy_args(line_plain) if "query" in line else None  # a `copy(`'s `query =` names a field
        k = nexts[n + 1] if n + 1 < total else None
        # D-280 (item 4): `query` ending the line, `=` leading the next: read by the join (2) alone.
        query_word = k is not None and in_copy and QUERY_WORD_AT_END.search(line) and EQ_LEADS.match(plain_lines[k])
        chains = starts or in_copy and any(not in_copy(q.end()) for q in QUERY_EQ.finditer(line))
        # D-281 (item 5): a join (2) starts on a string open at the line's end with a URL separator on the line and no
        # `=` after it (`load("""https://x/p?a` then `=$name"""`). Not on a `copy(`'s `query =` alone, as on main (the
        # liaison's re-verifier, high: `b.copy(query =` then `x.copy(` then `query =` then `y.copy(query =` then
        # `c.name)))` dropped main's line 4; item 2's `copy(` part taken back to main's reading).
        open_sep = open_at_end[n] and SEP_AT.search(line)
        if not (chains or query_word or open_sep):
            continue
        m, m_at = n, None
        # D-281 (item 7): whether the value line [m] ends is a URL value still open: not after the close of the literal
        # its URL text is in (`"...?id=${c.id}"`) and the lines that go on from it with no join (`?: c.id`).
        closed = ends_closed(plain_lines[n], starts)
        while chains and m > chained:  # (1)
            k = nexts[m + 1] if m + 1 < total else None
            if k is None:
                break
            last = plain_lines[m].rstrip()[-1:]  # each `*_ENDS` pattern ends with one of these (searched only then)
            if last == "+":  # a join ending the line: passed over at once (the liaison: a timing margin)
                m, m_at, closed = k, None, False
                continue
            ends = last in ".:(" and GOES_ON_ENDS.search(plain_lines[m])
            opened = last in "{[>(" and not ends and OPENS_AT_END.search(plain_lines[m]) or \
                BRACE_LEADS.match(plain_lines[k]) and OPENS_NEXT.search(plain_lines[m])
            # D-281 (item 1): whether the value before the opener is a URL value still open (it ends with a name).
            value_open = opened and starts and not closed and \
                name_ends(plain_lines[m][:opened.start()] if m_at is None else plain_lines[m_prev])
            if last == "(" and not value_open:
                opened = None  # a call opened on a closed value (`"...".format(`): no value of the URL's (a timing margin)
            lead = GOES_ON_LEADS.match(plain_lines[k]) or ends or opened
            if not lead:
                break
            # A join (`+`, `.plus(`) is read by (b), (d) and (g): passed over, not judged again here.
            join = JOIN_LEADS_LINE.match(plain_lines[k]) or last == "(" and JOIN_ENDS_LINE.search(plain_lines[m])
            lead_k = len(code_lines[k]) - len(code_lines[k].lstrip())
            at = lead.end() if lead.re is GOES_ON_LEADS else lead_k
            text, text_plain, alt = code_lines[k], plain_lines[k], None
            if lead is opened and lead.re is not GOES_ON_LEADS:
                # D-280 (items 1, 4): the body or key on the next line read with its opener (`.let {` then `c.name })`,
                # `?: c[` then `"name"])`), from where this line's value began.
                o = opened.start() if m_at is None else m_at
                text = code_lines[m][o:].rstrip() + " " + code_lines[k][lead_k:]
                text_plain = plain_lines[m][o:].rstrip() + " " + plain_lines[k][lead_k:]
                # D-281 (item 6): a body going on over lines (`c` then `.name }`) read on with it, each line once.
                # Not past a body line with URL text of its own: it starts its own chain, as on main.
                more, more_plain = [], []
                j, own = k, (url_text_starts(code_lines[k], plain_lines[k]) if line_starts is None else line_starts[k])
                while k > opened_to and not own and j + 1 < total and nexts[j + 1] is not None and \
                        GOES_ON_LEADS.match(plain_lines[nexts[j + 1]]):
                    j = nexts[j + 1]
                    lead_j = len(code_lines[j]) - len(code_lines[j].lstrip())
                    more.append(code_lines[j][lead_j:])
                    more_plain.append(plain_lines[j][lead_j:])
                if more:  # joined once (the cold review, high: a copy per line was quadratic)
                    text, text_plain = " ".join([text] + more), " ".join([text_plain] + more_plain)
                opened_to = max(opened_to, j)
                at = 0  # after `?:`, this line's own value (`run {`, `c[`) was judged already (an alternative)
                # D-281 (item 1): a URL value still open is judged as the one-line rule judges it (`.let {` then
                # `it + c.label }`, as `c.id.let { it + c.label }`): its value before the opener ends with a name.
                alt = value_open
            elif not join and starts and not closed:  # a `query =` value is judged by a person's word, on one line too
                alt = (plain_lines[k].lstrip().startswith("?:") and name_ends(plain_lines[m])) or \
                    (lead is ends and plain_lines[m].rstrip().endswith("?:") and name_ends(plain_lines[m]))
            value = "" if join else argument(text, text_plain, at) or text.strip()
            # Its text too: a key written as text (`?: c["name"]`) names a person's value (the cold review, fail closed).
            # D-280 (item 5): an alternative for a value still open is judged as the one-line rule judges it.
            if value and (alt or person_value(value)) and bad_url_value(value):
                out.append((n + 1, URL_PROBLEM.format(value)))
            if value and starts and not alt and lead is opened and lead.re is not GOES_ON_LEADS:
                # D-281 (item 1): a value joined on inside a body read on the next line (`.let {` then `it + c.label }`)
                # is judged as the one-line rule judges a value joined on after URL text (fail closed); each operand
                # read once (linear). Not on a line going on (D-273: `.let { label + it }` stays clean, as on main).
                read_to = -1
                for j in URL_VALUE_JOIN.finditer(text_plain, at):
                    if j.start() >= read_to:
                        joined_value = operand(text, text_plain, j.end())
                        read_to = j.end() + len(joined_value)
                        if joined_value and bad_url_value(joined_value):
                            out.append((n + 1, URL_PROBLEM.format(joined_value)))
            if lead is opened and lead.re is not GOES_ON_LEADS:
                break  # the chain ends at the body's or key's line, which starts its own, as on main
            # The final review (medium): a going-on line with a literal or a join of its own (`.replace("x", "&b=" +
            # c.id`) opens a URL value again, so an alternative after it is judged (fail closed).
            closed = closed and not join and '"' not in plain_lines[k] and "+" not in plain_lines[k] and \
                "plus" not in plain_lines[k]
            m_prev, m, m_at = m, k, (None if join else at if lead.re is GOES_ON_LEADS else lead_k)
        chained = max(chained, m)
        k = nexts[n + 1] if n + 1 < total else None
        # The cold review: `query =` ending the line, its raw string opened on the next (`api.call(query =` then
        # `\"\"\"where x`), is read from this line. D-280 (items 2, 3, 4): and the lines its argument goes on over
        # (`trimmed(` then a raw string; `"where x " +` then `"a=${c.name}"`); `query` then `= c.name` too. D-281
        # (items 2, 4): a `query =` whose line goes on (`query = trimmed(`, `query = trimmed` then `(`).
        query_end = k is not None and "query" in line and (
            QUERY_AT_END.search(line) or query_word or QUERY_EQ.search(line) and (
                CONT_ENDS.search(line_plain) or CONT_LEADS.match(plain_lines[k])))
        own = n <= joined_to and query_word or n == joined_to and query_end
        if own and k <= joined_to:
            # D-281 (the re-verifier, medium): `query` ending a line inside an earlier join, `=` leading the next
            # (`api.call(query = trimmed(` then `query` then `= c.name))`): these two lines read on their own, as on main
            # (two lines only: linear).
            out += [(n + 1, p) for p in url_query_problems(line + " " + code_lines[k], line_plain + " " + plain_lines[k])]
            continue
        # D-281 (the second re-verifier, medium): the line that ends an earlier join, if a join starts on it, starts
        # its own, as on main (`query` then `= x.copy(query =` then `c.name))`; `"""x?a` then `x""" + query =` then
        # `x.copy(query =` then `c.name))`): only this line is read twice (linear).
        # D-281 (the third re-verifier, medium): a join begun only on a string open at the line's end (no `query =`
        # going on) does not cover its lines: one inside it starts its own join, as on main (`load("""x?a` then
        # `query = f(a,` then `note""" + c.label)`; `b.copy(query = """` then `?query=` then `"""+` then
        # `c.name)`); no second such join starts inside it (`sep_to`), so each line is read twice at most.
        sep_only = not query_end
        if not ((chains or in_copy) and open_at_end[n] or open_sep or query_end) or n <= joined_to and not own or \
                sep_only and n <= sep_to:
            continue
        m = n
        parts, parts_plain = [[line]], [[line_plain]]  # each part's pieces, joined once (the cold review, medium)
        while m + 1 < total:  # (2)
            if open_at_end[m]:
                # D-281 (item 5): a string open over the break, cut before its `=`, joined with no space, as one line
                # holds it (`?a` then `=$name`); any other break with a space, as main joins it (the whole-diff
                # review, medium: the break is a character of the string, and `$label` then `Id` is no `$labelId`).
                m += 1
                lead_m = len(code_lines[m]) - len(code_lines[m].lstrip())
                if code_lines[m].startswith("=", lead_m) and not parts[-1][-1].rstrip().endswith("="):
                    parts[-1].append(code_lines[m][lead_m:])
                    parts_plain[-1].append(plain_lines[m][lead_m:])
                else:
                    parts.append([code_lines[m]])
                    parts_plain.append([plain_lines[m]])
                continue
            k = nexts[m + 1] if query_end or open_sep else None
            if k is None or not (m == n or CONT_ENDS.search(plain_lines[m]) or CONT_LEADS.match(plain_lines[k])):
                break
            m = k
            parts.append([code_lines[m]])
            parts_plain.append([plain_lines[m]])
        if sep_only:
            sep_to = m
        else:
            joined_to = m
        joined, joined_plain = " ".join(map("".join, parts)), " ".join(map("".join, parts_plain))
        out += [(n + 1, p) for p in url_query_problems(joined, joined_plain)]
    return out


URL_SEP_ANY = re.compile(URL_SEP)


def in_text(code: str, plain: str, m) -> bool:
    """A match in [code] with some character string text ([plain] blanks it): a separator a literal gives, not code's
    `x?.y` or `a & b` (D-277, item 6)."""
    return any(plain[j] == " " and code[j] != " " for j in range(m.start(), m.end()))
NEVER = 1 << 62  # past any text
STRING_BEFORE = re.compile(r"(?<![\w`])String\s*\.\s*\Z")


FAULT = "the reader cannot read this as Kotlin that compiles"


def fault_problem(what: str) -> str:
    return f"{FAULT} ({what}), so no check of this file can be trusted: fix the source, or the reader"


TEMPLATE_RUN_MARKS = re.compile(r"\$\{|[{}]")
URL_FINDING = URL_PROBLEM.split(":")[0]
TEMPLATE_RUNS_MAX = 20 * CUT_CALL_MAX  # D-288 (item 1): the characters a file's template runs are read for, at most
TEMPLATE_RUN_TOO_LONG = ("a template open over lines (`${{` at a line's end) too long to read: {}"
                         " (fail closed: join the template on one line)")


def template_runs(plain_lines: list) -> list:
    """D-288 (item 1): the runs of lines over which a template's `${` stays open at a line's end, as (first, last) line
    indexes; one never closed is no run (`reading_faults` reports it). Each character read once."""
    runs, stack, held, first = [], [], 0, None  # held: the `${` entries on the stack (a `{` is a body's)
    for i, plain in enumerate(plain_lines):
        for m in TEMPLATE_RUN_MARKS.finditer(plain) if "{" in plain or "}" in plain else ():
            if m.group() == "}":
                if stack:
                    held -= stack.pop()
            else:
                stack.append(m.group() == "${")
                held += m.group() == "${"
        if held and first is None:
            first = i
        elif not held and first is not None:
            runs.append((first, i))
            first = None
    return runs


# D-294 (L1): a mark of URL text in a run's string text (a separator, a key's `=`, a slot's `%`, a path's `/`, an escape),
# or `query` in its code: a run with neither is not read, nor reported past a bound (no URL text to read).
RUN_URL_MARK = re.compile(r"[?&=%/\\]")


def run_has_url_mark(code_lines: list, plain_lines: list, first: int, last: int) -> bool:
    """D-294 (L1, fail closed): whether lines [first] to [last] hold a `RUN_URL_MARK` in string text, or `query`
    anywhere. Each character looked at once, the run's lines in order; it stops at the first found."""
    for line, plain in zip(code_lines[first:last + 1], plain_lines[first:last + 1]):
        if "query" in line or any(plain[m.start()] == " " for m in RUN_URL_MARK.finditer(line)):
            return True
    return False


def template_run_problems(code_lines: list, plain_lines: list, found: set, faults: frozenset = frozenset()) -> list:
    """D-288 (item 1, fail closed): a run over which a template stays open at a line's end (`template_runs`), with no URL
    finding on its lines, is read as its one-line form (the lines and the file's own blanked view joined with a space) by
    the URL readers, reported at its first line. A run longer than `CUT_CALL_MAX`, or past `TEMPLATE_RUNS_MAX` read in
    the file, is reported unread, naming its joined text's start. Each run read once (linear). D-294 (L1): a run with
    no URL mark (`run_has_url_mark`) is neither read nor reported, unless the reader faults on one of its lines
    (`faults`, line numbers): there the file's blanked view is out of step, so its marks cannot be trusted (GEN)."""
    out, budget = [], TEMPLATE_RUNS_MAX
    for first, last in template_runs(plain_lines):
        if any(n in found for n in range(first + 1, last + 2)) or not (
                any(n in faults for n in range(first + 1, last + 2)) or run_has_url_mark(code_lines, plain_lines, first, last)):
            continue  # D-294 (L1): a run with no URL mark, read in step, has no URL text to read: not read, not reported
        size = sum(len(line) + 1 for line in code_lines[first:last + 1])
        text = " ".join(code_lines[first:last + 1]) if size <= CUT_CALL_MAX else ""
        if not text or size > budget:
            shown = " ".join(" ".join(code_lines[first:min(last + 1, first + 3)]).split())[:120]
            out.append((first + 1, TEMPLATE_RUN_TOO_LONG.format(shown)))
            continue
        budget -= size
        plain = " ".join(plain_lines[first:last + 1])
        problems = url_query_problems(text, plain) + [p for _, p in url_over_lines(text, [text], [plain], None, plain)]
        out += [(first + 1, p) for p in sorted(set(problems))]
    return out


# D-300 (D-281's builders): a URL builder's call (`appendQueryParameter("name", c.name)`, OkHttp's `addQueryParameter(`),
# and `append(` in a file that appends URL text (a `?`, `&`, `=` or `/` in it) (`buildString {` then `append("https://x/p?n=")` then `append(c.name)`):
# each argument that is not a plain literal is judged by its word (`person_value`), over the lines the call goes on
# over, a named argument's name not counted. One unclosed, or longer than `CUT_CALL_MAX`, is a finding (fail closed).
URL_BUILDER = re.compile(r"(?<![\w$])(append|appendLine|appendQueryParameter|appendPath|appendEncodedPath|encodedQuery|"
                         r"encodedPath|encodedFragment|fragment|addQueryParameter|addEncodedQueryParameter|"
                         r"setQueryParameter|setEncodedQueryParameter|addPathSegments?|addEncodedPathSegments?|"
                         r"setPathSegment|query|path|parameter|appendPathSegments|appendEncodedPathSegments|"
                         r"withAppendedPath|fromParts)\s*\(")  # liaison M2: Uri's and Ktor's too
# Liaison M2: Ktor's `parameters.append("n", c.name)` (and `encodedParameters.`), read in any file.
PARAMETERS_APPEND = re.compile(r"(?<![\w$])(?:encodedP|p)arameters\s*\??\.\s*$")
# Round 2: any `?`, `&`, `=` or `/` in the literal (fail closed: path text, `append("?")`), and one given to
# `StringBuilder(`; one character class after the text, so a search is linear (`?..=` backtracked over each `?`).
URL_APPEND = re.compile(r'(?<![\w$])(?:append(?:Line)?|StringBuilder)\s*\(\s*"(?:"")?[^"\n]*[?&=/]')
# Round 8 (medium, on main too): also any literal after the `(` on its line, not only the first argument
# (`append(BASE + "?n=")`, `append(if (x) "?n=" else "&n=")`); each line searched once (`appends_url_text`). Round 9
# (medium): with `URL_APPEND` kept, so a first literal on the next line (`append(` then `"?n="`) still counts.
APPEND_OPEN = re.compile(r'(?<![\w$])(?:append(?:Line)?|StringBuilder)\s*\(')
APPEND_URL_TEXT = re.compile(r'"[^"\n]*[?&=/]')
PLAIN_LITERAL = re.compile(r'\s*"[^"$\\]*"\s*')
BUILDER_NAMED = re.compile(r"\s*\w+\s*=(?!=)")  # round 3 (low): main's NAMED_ARGUMENT kept as it is
BUILDER_PROBLEM = "URL builder call the gate cannot read whole (unclosed or too long): {}"


def appends_url_text(code: str) -> bool:
    """Whether [code] gives URL text to an `append(`, `appendLine(` or `StringBuilder(`: as its first literal
    (`URL_APPEND`, over lines), or in a literal after it on its line (`APPEND_URL_TEXT`; fail closed: a literal after
    the call's close counts too)."""
    if URL_APPEND.search(code):
        return True
    for line in code.split("\n"):
        m = APPEND_OPEN.search(line)
        if m and APPEND_URL_TEXT.search(line, m.end()):
            return True
    return False


def maybe_declared(plain: str, pos: int) -> bool:
    """Whether a keyword `DECLARED` needs is in the window `declared()` reads (each of its matches holds one)."""
    window = plain[max(0, pos - 128):pos]
    return "fun" in window or "class" in window or "object" in window or "interface" in window


def builder_problems(code: str, plain: str) -> list:
    """D-300: the person values given to a URL builder call, as (line, problem), at the call's line. Each call's
    arguments are found by one scan from its `(` (string text blanked), bounded by `CUT_CALL_MAX`; a call opened inside
    one read is judged in its arguments already, whole (round 1, high: each level judged again was quadratic). A
    declaration (`fun appendPath(`) is not read."""
    if "(" not in plain or not URL_BUILDER.search(plain):
        return []
    url_append, out, read_to, starts = appends_url_text(code), [], -1, None

    def line_of(pos: int) -> int:
        nonlocal starts
        starts = [0] + [m.end() for m in NEWLINE.finditer(plain)] if starts is None else starts
        return bisect.bisect_right(starts, pos)  # round 1 (high): counted from the file's start per call, quadratic
    for m in URL_BUILDER.finditer(plain):
        if m.start() < read_to or (m.group(1) in ("append", "appendLine") and not url_append
                                       and not PARAMETERS_APPEND.search(plain, max(0, m.start() - 40), m.start())) or (
                maybe_declared(plain, m.start()) and declared(plain, m.start())):
            continue  # round 2 (low): a declaration sets no `read_to`, so calls in its defaults are read
        depth, cuts, end, stop = 0, [m.end() - 1], None, min(len(plain), m.end() + CUT_CALL_MAX)
        for k in ARGUMENT_MARKS.finditer(plain, m.end(), stop):
            c = k.group()
            if c in "([{":
                depth += 1
            elif c == ",":
                if depth == 0:
                    cuts.append(k.start())
            elif depth:
                depth -= 1
            else:  # its close, or a `]` or `}` that closes what holds it: unclosed
                end, stop = (k.start() if c == ")" else None), k.start()
                break
        if end is None:
            read_to = stop
            out.append((line_of(m.start()), BUILDER_PROBLEM.format(code[m.start():m.start() + 80].split("\n")[0].strip())))
            continue
        read_to, bad = end, []
        for a, b in zip(cuts, cuts[1:] + [end]):
            value = code[a + 1:b]
            named = BUILDER_NAMED.match(value)
            value = value[named.end():] if named else value
            if not PLAIN_LITERAL.fullmatch(value) and person_value(value):
                bad.append(" ".join(value.split()))
        if bad:
            out += [(line_of(m.start()), URL_PROBLEM.format(v)) for v in bad]
    return out


# D-301 (limits 13, 14 and 15): read in a pass of its own after `builder_problems`, which is main's as it is; a
# finding it gives that main's pass gave too is not added again. Limit 13: OkHttp's and Uri's other setters; limit 15:
# Ktor's `URLBuilder(`; limits 14 and 15: `append(`, `appendAll(` and `set(` after `parameters.` (`!!` and a blanked
# comment between allowed, `parameters_before`) or anywhere in a file with a scope block on parameters.
D301_BUILDER = re.compile(r"(?<![\w$])(setEncodedPathSegment|username|encodedUsername|password|encodedPassword|"
                          r"opaquePart|encodedOpaquePart|authority|encodedAuthority|URLBuilder|append|appendAll|set)\s*\(")
D301_NAMES = re.compile(r"(?<![\w$])(setEncodedPathSegment|username|encodedUsername|password|encodedPassword|"
                        r"opaquePart|encodedOpaquePart|authority|encodedAuthority|URLBuilder)\s*\(")  # no `parameters`
D301_GATED = ("append", "appendAll", "set")
# Limit 14 (fail closed): `with(parameters) {`, `parameters.apply {`, `.also {`, `.run {`, `.let {` (and `?.`, `!!.`,
# `encodedParameters`): every `append(`, `appendAll(` and `set(` in the file is read.
PARAMETERS_SCOPE = re.compile(r"(?<![\w$])(?:encodedP|p)arameters\s*(?:(?:\?|!!)\s*)?(?:\)|\.\s*(?:apply|also|run|let))\s*\{")
PARAMETERS_WORD = re.compile(r"(?<![\w$])(?:encodedP|p)arameters$")
# Limit 15 (fail closed): Ktor's assignments, `parameters["n"] = c.name`, `encodedPath = ...`, `fragment = ...`,
# `encodedPathSegments = listOf(c.name)`: the value up to the line's end (or the next one) is judged; an empty value
# or one with an unclosed bracket is a finding.
# Round 1 (low-medium): the index may hold `=` (`[key(a = 1)]`), up to 200 characters; an index left open at the
# line's end (`parameters[` then `"n"] = c.name`) is a finding.
KTOR_ASSIGN = re.compile(r"(?<![\w$])(?:(?:encodedP|p)arameters\s*(?:(?:\?|!!)\s*)?\[[^\n]{0,200}?\]|encodedPath|fragment|"
                         r"encodedFragment|encodedPathSegments|pathSegments)\s*\+?=(?!=)")
KTOR_INDEX_OPEN = re.compile(r"(?<![\w$])(?:encodedP|p)arameters\s*(?:(?:\?|!!)\s*)?\[[^\]\n]*$")
# Round 2 (high): an index `KTOR_ASSIGN` cannot read (over 200 characters, nested) before a later `] =` on its line is
# a finding; each `parameters[` matched once, bounded (linear).
KTOR_INDEX = re.compile(r"(?<![\w$])(?:encodedP|p)arameters\s*(?:(?:\?|!!)\s*)?\[")
INDEX_SET = re.compile(r"\]\s*\+?=(?!=)")
# Round 2 (medium): a value that is an `if` with no `else` on its line, or a raw string left open, goes on over lines.
VALUE_IF_OPEN = re.compile(r"\s*if(?![\w$])(?!.*(?<![\w$])else(?![\w$]))")
# Round 1 (medium): a value that goes on over lines (`encodedPath = "/p/" +` then `c.name`; `fragment = c.id` then
# `?: c.name`) is a finding: one ending in an operator, or followed by a line that starts with one.
VALUE_GOES_ON = re.compile(r"(?:[-+*/%?:.,=&|<>!]|(?<![\w$])(?:to|as|in|is|else|and|or))\s*$")
LINE_GOES_ON = re.compile(r"\s*(?:[-+*/%?:.&|<>=]|(?:as|is|in|to|else|and|or)(?![\w$]))")


# Tree (D-301): a bare call of a function the file declares (the app's own `private suspend fun password(`) is that
# function, not a builder's setter: not read. One with a receiver (`b.password(`) is read, and every call is read in a
# file that names a builder (`Builder`, `buildUpon`: round 2, high, `HttpUrl.Builder().apply {` then `password(c.name)`).
D301_DECLARED = re.compile(r"(?<![\w$])fun\s+(?:<[^>\n]{0,200}>\s*)?(?:[\w$.]+\s*\.\s*)?(\w+)\s*\(")


def _blanks_back(plain: str, pos: int) -> int:
    while pos > 0 and plain[pos - 1].isspace():
        pos -= 1
    return pos


# Round 3 (medium): nor in a file with a scope call (`with(b) {` then `password(c.name)`).
SCOPE_CALL = re.compile(r"(?<![\w$])with\s*\(|\.\s*(?:apply|run)\s*\{")


def parameters_before(plain: str, pos: int) -> bool:
    """Whether `parameters.` (`?.`, `!!.`) ends right before [pos], blanks (a blanked comment) before and after the
    dot and the `!!` not counted (round 1, medium). Linear: each call walks back over its own blanks only."""
    pos = _blanks_back(plain, pos)
    if not pos or plain[pos - 1] != ".":
        return False
    pos = _blanks_back(plain, pos - 1)
    pos = pos - 2 if plain.endswith("!!", 0, pos) else pos - 1 if pos and plain[pos - 1] == "?" else pos
    pos = _blanks_back(plain, pos)
    return PARAMETERS_WORD.search(plain, max(0, pos - 30), pos) is not None


def ktor_assign_problems(code: str, plain: str) -> list:
    """D-301 (limit 15): a person value assigned to Ktor's parameters or URL parts (`KTOR_ASSIGN`), at its line."""
    out, plain_lines = [], plain.split("\n")
    for n, (line, plain_line) in enumerate(zip(code.split("\n"), plain_lines), 1):
        cut = None  # the liaison (medium): the line's text built once, when first reported, not per assignment
        if "arameters" in plain_line:  # round 2 (high): searched after the line's last `]` only, linear
            sets = [k.start() for k in INDEX_SET.finditer(plain_line)]
            if KTOR_INDEX_OPEN.search(plain_line, plain_line.rfind("]") + 1) or any(
                    sets[-1] > k.end() and not KTOR_ASSIGN.match(plain_line, k.start())
                    for k in KTOR_INDEX.finditer(plain_line) if sets):
                cut = cut or BUILDER_PROBLEM.format(line.strip()[:80])
                out.append((n, cut))
        found = list(KTOR_ASSIGN.finditer(plain_line)) if "=" in plain_line else []
        for m, after in zip(found, found[1:] + [None]):  # each value read up to the next assignment: linear
            stop = after.start() if after else len(line)
            rest, plain_rest = line[m.end():stop], plain_line[m.end():stop]
            goes_on = (VALUE_GOES_ON.search(plain_rest) is not None or plain_rest.count('"""') % 2 == 1
                       or VALUE_IF_OPEN.match(plain_rest) is not None)
            if not after and not goes_on:  # the next line that is not blank (a run of blank lines walked once)
                k = n
                while k < len(plain_lines) and not plain_lines[k].strip():
                    k += 1
                goes_on = k < len(plain_lines) and LINE_GOES_ON.match(plain_lines[k]) is not None
            if not plain_rest.strip() or goes_on or (
                    sum(map(plain_rest.count, "([{")) > sum(map(plain_rest.count, ")]}"))):
                cut = cut or BUILDER_PROBLEM.format(line.strip()[:80])
                out.append((n, cut))
            elif person_value(rest):
                out.append((n, URL_PROBLEM.format(" ".join(rest.split()))))
            if "[" in m.group():  # round 3 (medium): the key too (`parameters[c.name] = "1"`)
                key = line[plain_line.index("[", m.start()) + 1:m.start() + m.group().rindex("]")]
                if not PLAIN_LITERAL.fullmatch(key) and person_value(key):
                    out.append((n, URL_PROBLEM.format(" ".join(key.split()))))
    return out


def d301_problems(code: str, plain: str, before: list) -> list:
    """D-301: the findings of limits 13 to 15, as (line, problem), that [before] (main's builder pass) lacks. Each
    call is read as `builder_problems` reads one: one bounded scan from its `(`, nested calls skipped (linear)."""
    out = ktor_assign_problems(code, plain) if "=" in plain and ("arameters" in plain or KTOR_ASSIGN.search(plain)) else []
    scope, read_to, starts, own = None, -1, None, None
    for m in (D301_BUILDER if "arameters" in plain else D301_NAMES).finditer(plain) if "(" in plain else ():
        if m.start() < read_to:
            continue
        own = (set() if "Builder" in plain or "buildUpon" in plain or SCOPE_CALL.search(plain)
               else {d.group(1) for d in D301_DECLARED.finditer(plain)}) if own is None else own
        if m.group(1) in own and plain[_blanks_back(plain, m.start()) - 1:m.start()][:1] != ".":  # round 3: any blanks
            continue
        if m.group(1) in D301_GATED:
            scope = PARAMETERS_SCOPE.search(plain) is not None if scope is None else scope
            if not scope and not parameters_before(plain, m.start()):
                continue
        if maybe_declared(plain, m.start()) and declared(plain, m.start()):
            continue
        depth, cuts, end, stop = 0, [m.end() - 1], None, min(len(plain), m.end() + CUT_CALL_MAX)
        for k in ARGUMENT_MARKS.finditer(plain, m.end(), stop):
            c = k.group()
            if c in "([{":
                depth += 1
            elif c == ",":
                if depth == 0:
                    cuts.append(k.start())
            elif depth:
                depth -= 1
            else:
                end, stop = (k.start() if c == ")" else None), k.start()
                break
        starts = [0] + [s.end() for s in NEWLINE.finditer(plain)] if starts is None else starts
        n = bisect.bisect_right(starts, m.start())
        if end is None:
            read_to = stop
            out.append((n, BUILDER_PROBLEM.format(code[m.start():m.start() + 80].split("\n")[0].strip())))
            continue
        read_to = end
        for a, b in zip(cuts, cuts[1:] + [end]):
            value = code[a + 1:b]
            named = BUILDER_NAMED.match(value)
            value = value[named.end():] if named else value
            if not PLAIN_LITERAL.fullmatch(value) and person_value(value):
                out.append((n, URL_PROBLEM.format(" ".join(value.split()))))
    seen = set(before)
    return [f for f in out if f not in seen and not seen.add(f)]


def check_source(text: str) -> list:
    """The line checks over [text], read by the reader alone (D-216, D-222): over `code_only` (comments blanked), with
    `strings_blanked` of it giving where text is, so a call in text is never taken for code and a quote, a bracket or
    a comma in text never ends or splits one, and URL text is read wherever its string began. Findings keep the line as
    written, so the allow-list's keys hold. Where the reader reaches a state that compiling Kotlin never reaches
    (`reading_faults`), the file fails at the line where it began: the reader is out of step there, so no check of the
    file can be trusted (fail closed, D-240 review)."""
    raw_lines = text.split("\n")
    stripped = {}  # D-274: each line stripped once, its text shared by every finding on it (a copy per finding was quadratic)

    def shown(n: int) -> str:
        if n not in stripped:
            stripped[n] = raw_lines[n - 1].strip()
        return stripped[n]
    # A backtick name that is a plain name is that name (`` `Log`.d( ``, `` b.`setContentText`( ``, `` ::`println` ``):
    # read without its backticks, in the code and its blanked view alike, so they stay aligned (D-247 re-verify).
    code, plain_code = unwrap_names(code_only(text))
    code_lines, plain_lines = code.split("\n"), plain_code.split("\n")
    out = [(n, shown(n), fault_problem(what)) for n, what in reading_faults(text)]
    line_starts = [url_text_starts(line, plain) for line, plain in zip(code_lines, plain_lines)]
    headers = True  # Kotlin's headers come first: a header line after code is read as code (D-247, item 4)
    for n, (raw, line, plain) in enumerate(zip(raw_lines, code_lines, plain_lines), 1):
        if not line.strip():
            continue
        names = plain
        # Every import is read for aliases and static imports, header or not, in any place (D-247 review, M1).
        out += [(n, shown(n), p) for p in header_problems(names)]
        if headers and HEADER_LINE.fullmatch(names):  # judged on the blanked view, backtick names unwrapped (round 5)
            continue
        if headers and not FILE_ANNOTATION.fullmatch(plain):
            headers = False
        out += [(n, shown(n), p) for p in check_line(line, plain, line_starts[n - 1]) + alias_problems(plain)]
    out += cut_call_problems(code)  # the unwrapped code, so a cut call's key holds no backticks
    # A log call cut at its dot over lines (`Log\n    .d(`, `Timber.\n    d(`): read on the whole blanked text, reported
    # where it begins (D-247 review, M4); one on a line is the line checks'.
    whole_plain = "\n".join(plain_lines)
    # Re-verify 5: a blank or a block comment at a dot on one line (`Log .d(`, `Log/**/.d(`, `import kotlin .io.println`)
    # is no line check's either, so the whole-text reading takes every match with any blank in it, not only a newline.
    for m in LOGGING_OVER_LINES.finditer(whole_plain):
        if any(ch.isspace() for ch in m.group(0)):
            n = whole_plain.count("\n", 0, m.start()) + 1
            out.append((n, shown(n), "logging (no logs, so no pupil data can reach one)"))
    out += [(n, shown(n), p) for n, p in url_over_lines(code, code_lines, plain_lines, line_starts,
                                                                  plain_code if "`" not in text else None)]
    if "${" in plain_code:  # D-288 (item 1): a template open at a line's end read as its one-line form
        found = {n for n, _, p in out if p.startswith(URL_FINDING)}
        faults = frozenset(n for n, _, p in out if p.startswith(FAULT))  # D-294 (L1, GEN): the lines the reader faults on
        out += [(n, shown(n), p) for n, p in template_run_problems(code_lines, plain_lines, found, faults)]
    builders = builder_problems(code, plain_code)
    out += [(n, shown(n), p) for n, p in builders]  # D-300: after the runs (their skip unchanged)
    out += [(n, shown(n), p) for n, p in d301_problems(code, plain_code, builders)]  # D-301: only adds findings
    for pattern, read in ((IMPORT_OVER_LINES, header_problems), (TYPEALIAS_OVER_LINES, alias_problems), (REFERENCE, None)):
        for m in pattern.finditer(whole_plain):
            if any(ch.isspace() for ch in m.group(0)):  # re-verify 5, as above
                n = whole_plain.count("\n", 0, m.start()) + 1
                found = read(m.group(0), pattern) if read else alias_problems(" ".join(m.group(0).split()))
                out += [(n, shown(n), p) for p in found]
    return sorted(set(out), key=lambda f: (f[0], f[2]))


# An existing file the gate cannot read as text: not UTF-8, or a folder in a file's place (D-246).
UNREADABLE = "the gate cannot read it as UTF-8 text"


def allowances() -> tuple[dict, list]:
    allowed: dict = {}
    problems = []
    text = read_text(ALLOW_FILE)
    if text is None and ALLOW_FILE.exists():
        return {}, [f"config/child-safety-allow.txt: {UNREADABLE}; save it as UTF-8 (fail closed)"]
    text = text or ""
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
    # URL text read by the reader (D-222): in a string, on a line inside a raw string, after a template over lines.
    'val u = "https://x/y?name=${child.name}"': "URL query",
    'val u = """\n    https://x/y?name=${child.name}\n"""': "URL query",
    'val u = "https://x?id=${\n    id}&name=${child.name}"': "URL query",
    'val u = """\n  &name=""" + typed': "URL query",
    'throw IllegalStateException("no slip for ${child.name}")': "exception",
    'error("bad note $note")': "exception",
    'require(ok) { "refused $reason" }': "exception",
    'throw JsonShapeException("unknown pupil ${pupil.name}")': "exception",
    'error("bad note " + note)': "exception",
    "require(ok) { child.name }": "exception",
    'private fun bad(n: String): Nothing = error("x $n")': "exception",
    "throw IllegalArgumentException(message = note)": "exception",
    'throw Error("x $note")': "exception",
    "openInBrowser(context, o + target.path) } }": "browser",
    # `wire?.let` only when `wire` is a whole name: the old 64-character window cut `rewire` to `wire` here.
    "rewire?.let" + " " * 55 + "{ throw JsonShapeException(\"unknown '$it'\") }": "exception",
    # More whitespace than WIRE_LET_MAX_GAP between `let` and `{`: not the wire's braces.
    "wire?.let" + " " * 65 + "{ throw JsonShapeException(\"unknown '$it'\") }": "exception",
    "_wire?.let { throw JsonShapeException(\"unknown '$it'\") }": "exception",
    # A named parameter: `$it` is then an outer `it` (a list element, say), not the wire code.
    "items.forEach { wire?.let { code -> throw JsonShapeException(\"unknown '$it'\") } }": "exception",
    "wire?.let { (a, b): Pair<String, String> -> throw JsonShapeException(\"unknown '$it'\") }": "exception",
    "wire?.let { `the code` -> throw JsonShapeException(\"unknown '$it'\") }": "exception",
    "wire?.let { @Suppress(\"UNUSED_PARAMETER\") code -> throw JsonShapeException(\"unknown '$it'\") }": "exception",
    "wire?.let { code, -> throw JsonShapeException(\"unknown '$it'\") }": "exception",
    "wire?.let { éx -> throw JsonShapeException(\"unknown '$it'\") }": "exception",
    "this@wire?.let { throw JsonShapeException(\"unknown '$it'\") }": "exception",
    # Other ways another `it` comes into scope inside the wire lambda.
    "wire?.let { for (it in notes) throw JsonShapeException(\"unknown '$it'\") }": "exception",
    "wire?.let { val it = note; throw JsonShapeException(\"unknown '$it'\") }": "exception",
    "wire?.let { fun g(it: String): Nothing = throw JsonShapeException(\"unknown '$it'\"); g(note) }": "exception",
    "wire?.let { notes.forEach(fun(it: String) = throw JsonShapeException(\"unknown '$it'\")) }": "exception",
    # A char literal `'"'` must not put the comment reader out of step: here the `//` is inside a string.
    "val q = '\"'\nval u = \"https://x\"; throw IllegalStateException(\"bad $note\")": "exception",
    'val t = """a"//"""; throw IllegalStateException("bad $note")': "exception",
    # A raw string ending in extra quotes (its text), and nested block comments, keep both readers in step.
    'val t = """a""""\nval u = "https://x"; throw IllegalStateException("bad $note")': "exception",
    "wire?.let { a(\"\"\"x\"\"\"\"); notes.forEach { b('\"'); throw JsonShapeException(\"unknown '$it'\") } }": "exception",
    '/* a /* b */ c " d */\nval u = "https://x"; throw IllegalStateException("bad $note")': "exception",
    # D-247: a call cut over lines, read whole; an alias, a reference, a static import; the reach of rules 2 to 5.
    "val f = File(\n    dir, child.name)": "file name",
    "val f = File(dir\n    , child.name)": "file name",
    "import java.io.File as Doc": "import alias",
    "val say = ::println": "reference",
    "import java.lang.System.out": "static import",
    'File(dir, "r-"+pupil.name+".pdf")': "file name",
    'File(dir, "\\${stableHash($p)}.pdf")': "file name",
    "dir.resolve(child.name)": "file name",
    'val u = "https://x?who=${\n    child.name}"': "URL query",
    'val u = "https://x?w.ho=$kid"': "URL query",
    "s.bigText(child.name)": "notification",
    'throw java.lang.InternalError("x $note")': "exception",
    # D-271: the sinks and forms added with it.
    "s.addMessage(child.name, t, p)": "notification",
    "val o = openFileOutput(child.name, 0)": "file name",
    'val f = File("/data/${child.name}/r.pdf")': "file name",
    'val u = "https://x?" +\n    "name=${child.name}"': "URL query",
    'val u = "https://x?name=".plus(child.name)': "URL query",
    "import kotlin.io.path.div": "static import",
    "import java.io\n    .File as Doc": "import alias",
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
    'val s = "${child.name}" + "?id=$id"',
    'val b = a&&b==c; val s = "${child.name}"',
    "api.call(X, token, pathId = id)",
    'openInBrowser(context, "$origin/privacy")',
    "openInBrowser(context, webOrigin) })",
    'File(dir, file(name).name + ".tmp")',
    "FilePart(it.type.attachmentName, it.type.mime, it.bytes)",
    "require(pathId == null || isPathId(pathId))",
    'openInBrowser(context, "https://play.google.com/store/apps/details?id=com.starucation.app")',
    'this[name] as? JsonObject ?: throw JsonShapeException("missing object \'$name\'")',
    'wire?.let { EventResponse.of(it) ?: throw JsonShapeException("unknown response \'$it\'") }',
    # An arrow in a lambda nested inside is not the wire lambda's parameter.
    'wire?.let { Kind.of(it.filter { c -> c.isLetter() }) ?: throw JsonShapeException("unknown \'$it\'") }',
    # A line break and indentation before `{`, exactly WIRE_LET_MAX_GAP; and `x.wire` is a whole name.
    "body.wire?.let\n" + " " * 63 + "{ throw JsonShapeException(\"unknown '$it'\") }",
    'require(Regex("^[A-Z]{3}$").matches(currency)) { "not an ISO 4217 code" }',
    'error("no store")',
]

PLANTED_MODEL = "data class Pupil(val id: String, val name: String)\n"
PLANTED_SWIFT = ('fatalError("no \\(name)")\n', 'precondition(ok, "for " + name)\n', 'let v = try! f()\n',
                 'let e = NSException(name: .genericException, reason: name, userInfo: nil)\n')
SAFE_SWIFT = ('fatalError("unreachable")\n', 'precondition(ok, #"fixed"#)\n', 'assert(ok)\n')
SAFE_MODEL = ('data class Pupil(val id: String, val name: String) {\n    override fun toString() = "Pupil(id=$id)"\n}\n'
              "data class Range(val from: Int, val to: Int)\n")


# D-319 (I4c): rule 5 in the app's Swift (all of iosApp/ but iosApp/StarAppTests/). A message the app writes when it
# stops or raises, which a crash report or the console shows, takes only fixed text: a string literal with no
# interpolation, or none. By position: fatalError, preconditionFailure and assertionFailure's first argument,
# precondition and assert's second; by label: NSException's name:, reason: and userInfo:, NSError's domain: and
# userInfo:, and a raise's format: (and nothing after a format); a name: may also be a constant (`.genericException`).
# `try!` fails: when it fails it prints the error's description (#257 delta review T1). Each name, written anywhere but as such a call (a reference, `let f =
# fatalError`), is a finding of its own. Read with comments and strings' text blanked, so an interpolation's code shows.
# The allowlist (privacy_gate, D-319) refuses the names until a decision adds them; this rule is what they meet then.
# No allowance: a Swift finding is reworded.
SWIFT_MESSAGE_FIRST = ("fatalError", "preconditionFailure", "assertionFailure")
SWIFT_MESSAGE_SECOND = ("precondition", "assert")
SWIFT_MESSAGE_LABELS = {"NSException": ("name", "reason", "userInfo"), "NSError": ("domain", "userInfo"), "raise": ("format",)}
SWIFT_MESSAGE_MEMBER_OK = ("name",)  # #257 delta review (T1): an exception's name may also be a named constant
# #257 delta review (V1): a closed list of the system's own constants, not any member (an app's `static var leak`)
SWIFT_EXCEPTION_NAMES = ("genericException",)
SWIFT_MESSAGE_NAME = re.compile(r"(?<![\w$])`?(" + "|".join(SWIFT_MESSAGE_FIRST + SWIFT_MESSAGE_SECOND + tuple(SWIFT_MESSAGE_LABELS)) + r")`?(?!\w)")
SWIFT_FIXED_TEXT = re.compile(r"(#*)(\x22\x22\x22|\x22)\s*\2\1")  # a literal whose text the reader blanked: no \( left in it


def swift_args(code: str, open_at: int) -> list | None:
    """The top-level arguments of the call whose `(` is at [open_at] in [code] (strings blanked), as (start, end)
    spans, or None if it is not closed."""
    depth, start, out = 0, open_at + 1, []
    for i in range(open_at, len(code)):
        c = code[i]
        if c in "([{":
            depth += 1
        elif c in ")]}":
            depth -= 1
            if depth == 0:
                out.append((start, i))
                return [a for a in out if code[a[0]:a[1]].strip()]
        elif c == "," and depth == 1:
            out.append((start, i))
            start = i + 1
    return None


def swift_message_problems(text: str) -> list:
    """Rule 5's findings in an app Swift file's [text], as (line, call, problem)."""
    code = swift_code_text(text)
    out = []

    def line(at: int) -> int:
        return code.count("\n", 0, at) + 1

    for m in re.finditer(r"(?<![\w$])try\s*!", code):
        out.append((line(m.start()), "try!", "try! prints the error's description when it fails, which a crash report "
                                             "shows; use try? or do and catch (#257 delta review T1, D-319)"))
    for m in re.finditer(r"(?<![\w$])uniqueKeysWithValues(?!\w)", code):  # #257 delta review (V2)
        out.append((line(m.start()), "uniqueKeysWithValues", "Dictionary(uniqueKeysWithValues:) traps on a duplicate "
                                                             "key and prints it, which a crash report shows; build the "
                                                             "dictionary another way (D-319)"))
    for m in SWIFT_MESSAGE_NAME.finditer(code):
        name = m.group(1)
        call = re.compile(r"\s*\(").match(code, m.end())
        if name == "raise" and not re.search(r"\.\s*$", code[:m.start()]):
            continue  # a raise is NSException's member (`.raise(` or `NSException.raise(`); a name of the app's own is not
        if not call:
            out.append((line(m.start()), name, f"{name} written but not called, so the rule 5 check cannot read its message; "
                                                f"call it with fixed text (D-319)"))
            continue
        args = swift_args(code, call.end() - 1)
        if args is None:
            out.append((line(m.start()), name, f"{name}( is not closed, so its message cannot be read (D-319)"))
            continue
        judged = []
        spans = [(a, b, code[a:b]) for a, b in args]
        if name in SWIFT_MESSAGE_FIRST:
            judged = [(a, b, False) for a, b, t in spans[:1] if not re.match(r"\s*\w+\s*:", t)]
        elif name in SWIFT_MESSAGE_SECOND:
            judged = [(a, b, False) for a, b, t in spans[1:2] if not re.match(r"\s*\w+\s*:", t)]
        labels = SWIFT_MESSAGE_LABELS.get(name, ())
        seen_format = False
        for a, b, t in spans:
            lm = re.match(r"\s*(\w+)\s*:(?!:)", t)
            if seen_format:
                judged.append((a, b, False))  # a format's arguments are the values it prints
            elif lm and lm.group(1) in labels:
                judged.append((a + lm.end(), b, lm.group(1) in SWIFT_MESSAGE_MEMBER_OK))
                seen_format = lm.group(1) == "format"
        for a, b, member_ok in judged:
            value = code[a:b].strip()
            constant = re.fullmatch(r"(?:NSExceptionName\s*)?\.\s*([A-Za-z_]\w*)", value)
            if member_ok and constant and constant.group(1) in SWIFT_EXCEPTION_NAMES:
                continue
            if not (SWIFT_FIXED_TEXT.fullmatch(value) or value == "nil"):
                shown = " ".join(text[a:b].split())[:60]
                out.append((line(m.start()), name, f"a value in the message of {name}: {shown}; only fixed text may "
                                                    f"stand there, so no pupil's data reaches a crash report (D-319)"))
    return out


def self_test() -> list:
    problems = []
    for line, kind in PLANTED.items():
        found = [p for _, _, p in check_source(line) + exception_problems(line)]
        if not any(kind.split()[0].lower() in p.lower() for p in found):
            problems.append(f"self-test: the planted {kind} violation was not caught: {line}")
    for line in SAFE:
        found = [p for _, _, p in check_source(line) + exception_problems(line)]
        if found:
            problems.append(f"self-test: a safe line was refused: {line} ({found})")
    if not data_class_problems(PLANTED_MODEL):
        problems.append("self-test: the planted data class without its own toString was not caught")
    if data_class_problems(SAFE_MODEL):
        problems.append(f"self-test: a safe data class was refused: {data_class_problems(SAFE_MODEL)}")
    for source in PLANTED_SWIFT:
        if not swift_message_problems(source):
            problems.append(f"self-test: the planted Swift message was not caught: {source.strip()}")
    for source in SAFE_SWIFT:
        if swift_message_problems(source):
            problems.append(f"self-test: a safe Swift message was refused: {source.strip()}")
    return problems


def main() -> None:
    problems = self_test()
    allowed, bad_allow = allowances()
    problems += bad_allow
    used = set()
    modules = settings_modules() | KNOWN_MODULES
    for path in tracked_files():
        r = rel(path)
        if r.startswith("iosApp/") and not r.startswith("iosApp/StarAppTests/") and path.suffix == ".swift":
            text = read_text(path)
            if text is None and path.exists():
                problems.append(f"{r}: {UNREADABLE}; save it as UTF-8 (fail closed)")
                continue
            for n, _, problem in swift_message_problems(text or ""):
                problems.append(f"{r}:{n}: {problem}")
            continue
        if not (shipped_source(r, modules) and path.suffix == ".kt"):
            continue
        text = read_text(path)
        if text is None and path.exists():
            # Not UTF-8: kotlinc may still compile it, so reading it as empty would let a leak ship (review R3).
            problems.append(f"{r}: {UNREADABLE}; save it as UTF-8 (fail closed)")
            continue
        text = text or ""  # tracked, but not in the worktree (a deletion not yet staged): nothing to read
        for n, line, problem in check_source(text) + exception_problems(text) + data_class_problems(text):
            key = (r, line)
            if key in allowed and not problem.startswith(FAULT):  # a fault is never allowed: no check holds (D-240 review)
                used.add(key)
                continue
            problems.append(f"{r}:{n}: {problem}")
    for key, n in allowed.items():
        if key not in used:
            problems.append(f"config/child-safety-allow.txt:{n}: stale entry, no such finding any more: {key[0]}")
    finish("Child-safety gate", problems)


if __name__ == "__main__":
    sys.exit(main())
