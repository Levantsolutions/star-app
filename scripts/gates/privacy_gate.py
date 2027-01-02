#!/usr/bin/env python3
"""Privacy gate (docs/PROMPT.md 2.3, 2.4 and 19.3).

- Every library is on config/approved-dependencies.txt, each line naming the decision record that
  approved it. Libraries are read from gradle/libs.versions.toml (both `module =` and
  `group =, name =` forms) and from direct "group:artifact:version" coordinates in build scripts.
- Analytics, advertising, attribution and tracking SDKs always fail, approved or not.
- Android permissions are limited to config/allowed-permissions.txt. Manifests are parsed as XML.
  With --merged-manifest (CI, after a build) permissions added by libraries are checked too.
- Secret files are never tracked: keystores, google-services.json, GoogleService-Info.plist,
  local.properties, .env files, service-account files, signing certificates.
"""
import argparse
import bisect
import itertools
import pathlib
import json
import re
import tomllib
import unicodedata
import xml.etree.ElementTree as ET

from name_gate import BINARY_SUFFIXES
from palette_gate import swift_code_text, swift_comments_blanked, swift_string_text
from child_safety_gate import NATIVE_LOG_FORM, NATIVE_LOG_NAMES, code_only, unwrap_names
from common import ROOT, decoded, finish, properties_read, read_bytes, read_text, rel, settings_modules, shipped_source, tracked_files

TOML = ROOT / "gradle/libs.versions.toml"
APPROVED = ROOT / "config/approved-dependencies.txt"
PERMISSIONS = ROOT / "config/allowed-permissions.txt"
DENY = ["firebase-analytics", "firebase-crashlytics", "firebase-perf", "firebase-inappmessaging",
        "play-services-ads", "play-services-analytics", "com.facebook", "appsflyer", "adjust", "branch.io", "io.branch",
        "mixpanel", "amplitude", "segment", "braze", "onesignal", "newrelic", "datadog", "bugsnag",
        "sentry", "instabug", "flurry", "appcenter", "smartlook", "fullstory", "hotjar"]
# D-270 (F10): Branch's own group and packages are io.branch (io.branch.sdk.android:library, io.branch.referral);
# "branch.io" is only its web host.
# Child safety (owner instruction of 2026-12-05, D-061): no push service, no Firebase or Google project and no
# Google Play services library until the owner approves one near the store release.
NOT_YET = ["com.google.firebase", "com.google.gms", "com.google.android.gms", "google-services", "firebase-"]
# The one exception (owner decision of 2026-12-14, D-102; D-103): firebase-messaging for the silent config push.
# Only this exact library and its classes; the google-services plugin, Play services libraries and every other
# Firebase product stay blocked.
PUSH_LIBRARY = "com.google.firebase:firebase-messaging"
PUSH_REFERENCES = ('"com.google.firebase:firebase-messaging"', "import com.google.firebase.firebaseapp",
                   "import com.google.firebase.firebaseoptions", "import com.google.firebase.messaging.")
# With the push library in the build, the main manifest must keep every one of these (D-103): Firebase never starts
# by itself, no token at install, no analytics, no delivery metrics, and Play services never shows a notification.
PUSH_MANIFEST_FLAGS = {
    "firebase_messaging_auto_init_enabled": "false",
    "firebase_analytics_collection_enabled": "false",
    "firebase_analytics_collection_deactivated": "true",
    "delivery_metrics_exported_to_big_query_enabled": "false",
    "firebase_messaging_notification_delegation_enabled": "false",
}
# Permissions libraries add for their own internal use, reviewed and accepted (docs/DECISIONS.md D-023).
LIBRARY_INTERNAL = {
    "android.permission.WAKE_LOCK", "android.permission.RECEIVE_BOOT_COMPLETED",
    "android.permission.FOREGROUND_SERVICE", "com.google.android.c2dm.permission.RECEIVE",
    "com.starucation.app.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
    "com.starucation.app.debug.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
}
SECRET_NAMES = re.compile(r"(^|/)(google-services\.json|GoogleService-Info\.plist|local\.properties|\.env(\..*)?|"
                          r".*\.(jks|keystore|p12|p8|pem|mobileprovision|cer)|.*service-account.*\.json)$")
# TOML strings may be basic ("...") or literal ('...'), and an inline table's keys come in any order (D-243).
MODULE = re.compile(r'''\bmodule\s*=\s*(["'])([^"']+)\1''')
GROUP_NAME = re.compile(r'''\bgroup\s*=\s*(["'])([^"']+)\1\s*,\s*name\s*=\s*(["'])([^"']+)\3''')
NAME_GROUP = re.compile(r'''\bname\s*=\s*(["'])([^"']+)\1\s*,\s*group\s*=\s*(["'])([^"']+)\3''')
# A build script's named form: implementation(group = "g", name = "a", version = "v") (D-243).
KTS_GROUP_NAME = re.compile(r'\bgroup\s*=\s*"([^"$]+)"\s*,\s*name\s*=\s*"([^"$]+)"')
KTS_NAME_GROUP = re.compile(r'\bname\s*=\s*"([^"$]+)"\s*,\s*group\s*=\s*"([^"$]+)"')
# Groovy build scripts quote with ' too (re-verifier, D-243), and a settings script can declare a catalogue entry.
DIRECT_SINGLE = re.compile(r"'([A-Za-z0-9_.\-]+\.[A-Za-z0-9_.\-]+:[A-Za-z0-9_.\-]+)(?::[^']*)?'")
SETTINGS_LIBRARY = re.compile(r'''\blibrary\s*\(?\s*(["'])[^"']*\1\s*,\s*(["'])([^"'$]+)\2\s*,\s*(["'])([^"'$]+)\4''')
# Groovy's map notation, either order: implementation group: 'g', name: 'a' (re-verifier, D-243).
GROOVY_MAP = re.compile(r'''\bgroup\s*:\s*(["'])([^"']+)\1\s*,\s*name\s*:\s*(["'])([^"']+)\3''')
GROOVY_MAP_REVERSED = re.compile(r'''\bname\s*:\s*(["'])([^"']+)\1\s*,\s*group\s*:\s*(["'])([^"']+)\3''')
# A build script's positional call: implementation("g", "a", "v").
# A dependency configuration's positional call, two strings or more: implementation("g", "a"[, ...]) (round 3).
KTS_CONFIG_POSITIONAL = re.compile(r'\b(?:implementation|api|compileOnly|runtimeOnly|testImplementation|androidTestImplementation|'
                                   r'debugImplementation|releaseImplementation|kapt|ksp|coreLibraryDesugaring|testRuntimeOnly|'
                                   r'lintChecks|detektPlugins|annotationProcessor|classpath)\s*\(\s*"([^"$:]+)"\s*,\s*"([^"$:]+)"')
# Any other configuration's positional call, three strings, the first a dotted group: x("g.h", "a", "v") (round 3).
KTS_POSITIONAL = re.compile(r'\b\w+\s*\(\s*"([A-Za-z0-9_\-]+(?:\.[A-Za-z0-9_\-]+)+)"\s*,\s*"([^"$:]+)"\s*,\s*"[^"]*"\s*\)')
# A map or named form with other keys between group and name, on one line (round 3).
GROUP_KEY = re.compile(r'''\bgroup\s*[:=]\s*(["'])([^"']+)\1''')
NAME_KEY = re.compile(r'''\bname\s*[:=]\s*(["'])([^"']+)\1''')
BUILD_SCRIPT = re.compile(r"\.gradle(\.kts)?$")
# A library file in the repo is used without the catalogue; only Gradle's own wrapper may be tracked (D-243).
# D-316: an Apple static library and a framework (a folder, so any file in one) too.
LIBRARY_FILE = re.compile(r"\.(jar|aar|so|klib|dex|apk|aab|ipa|dylib|a|o|tbd|swiftinterface)$|"
                          r"\.((xc)?framework|swiftmodule|bundle)(/|$)", re.I)
# D-316: code no gate reads fails closed: Objective-C, C, C++, assembly, Metal, JavaScript and TypeScript anywhere, Swift
# outside iosApp/, and Java in the app's own source (a test set's Java is no app code).
# PR review: a cinterop .def file (it can carry C after `---`) fails closed until a decision gives it rules.
UNREAD_CODE = re.compile(r"\.(m|mm|c|cc|cpp|cxx|c\+\+|h|hh|hpp|hxx|s|metal|js|mjs|cjs|ts|def)$", re.I)
# D-316: no logging in the iOS app's own Swift (iosApp/ but its tests), read with comments blanked: every name that
# writes to the system log, the console or a standard stream, as a bare name, so a reference (`let say = print`) is
# read as a call is. `Swift.print` is read as `print`.
# Foundation brings Darwin's C calls with it, so the streams' and the system log's names are read too, and a write to
# descriptor 1 or 2 (round 1).
# Round 2: the C names are Kotlin/Native's list (child_safety_gate.NATIVE_LOG_NAMES), the same in Swift; a free call of
# `write`, `pwrite` or `writev` (any descriptor; a member call, `handle.write(d)`, is none) or Darwin's by its module; a
# FileHandle made on a descriptor. A declaration named `write` fails too, closed.
SWIFT_LOG_NAMES = (r"print", r"debugPrint", r"dump", r"NSLog", r"NSLogv", r"OSSignposter", r"Logger", r"OSLog",
                   r"standardError", r"standardOutput", r"dup2?") + NATIVE_LOG_NAMES  # dup: Android's ParcelFileDescriptor.dup is no stream
# Re-verify: `write` by any module's name, or as a bare reference (`let w = write`); `err` and `warn` as calls (both
# are common names otherwise); a handle made on a descriptor, `.init` too; a device path for a stream. Read with
# backticks removed, so `` `write` `` is `write`.
SWIFT_LOGGING = re.compile(r"(?<!\w)(" + "|".join(SWIFT_LOG_NAMES) + r")(?![\w$])|"
                           r"((?<![\w.$])(?:write|pwrite|writev|pwritev)(?![\w$])|"
                           r"\b(?:Swift|Darwin|Glibc|Foundation|UIKit|SwiftUI|StarCore)\s*\.\s*(?:write|pwrite|writev|pwritev)\b|"
                           r"(?<![\w.$])(?:err|warn)\s*\(|\bfileDescriptor\s*:|(?<![\w$])perform(?![\w$])|"
                           # an unapplied FileHandle initializer (`let mk: (Int32) -> FileHandle = FileHandle.init`)
                           r"\bFileHandle\s*(?:\.\s*self\s*)?\.\s*init\b(?!\s*\()|"
                           r"/dev/(?:fd/|tty|stderr|stdout|console))")
# D-318: Swift's open end (D-316), closed for files and run-time look-up: the app's Swift does no file I/O, keeps
# nothing by key and finds nothing by name until a decision (I5) gives its platform I/O one reviewed file. A path
# built at run time then reaches no API that writes it.
# Round 1 (5): the writes and reads by URL, the app's folders, downloads, the other stores by key, archiving and the
# pasteboard too; `open` by any module's name or as a value.
SWIFT_IO = re.compile(r"(?<!\w)(FileManager|FileHandle|NSFileManager|FileWrapper|OutputStream|InputStream|fopen|"
                      r"fileURLWithPath|filePath|contentsOfFile|contentsOf|toFile|atomically|createFile|"
                      r"documentsDirectory|cachesDirectory|temporaryDirectory|applicationSupportDirectory|"
                      r"forResource|preferredLocalizations|developmentLocalization|preferredLanguages|download|objc_\w+|class_\w+|method_\w+|sel_\w+|NSStringFromClass|Selector|"
                      r"unsafeBitCast|forKey|forKeys|forKeyPath|setValue|setValuesForKeys|UserDefaults|AppStorage|"
                      r"SceneStorage|SecItem\w*|CFPreferences\w*|NSUbiquitousKeyValueStore|NSKeyedArchiver|"
                      r"NSKeyedUnarchiver|URLCache|HTTPCookieStorage|UIPasteboard|NSHomeDirectory|NSTemporaryDirectory|"
                      r"NSSearchPathForDirectoriesInDomains|downloadTask|UIDocument\w*|fileExporter|fileImporter|"
                      r"NSExpression|creat|unlink|CFWriteStream\w*|CFReadStream\w*|mkstemp|tmpfile|ftruncate|"
                      r"mmap|symlink|classNamed|uploadTask|homeDirectory|fileSystemRepresentation|fileURLWithFileSystemRepresentation|"
                      r"ShareLink|UIActivityViewController|posix_spawn\w*|kSec[A-Z]\w*|"
                      # #256 review (K1, K2): the other file calls and look-ups by name, the ways out of the app, and the
                      # app's own networking (StarCore's transport is the app's only one)
                      r"copyfile|clonefile|openat|renameat|renameatx_np|unlinkat|mkdirat|linkat|symlinkat|fchmodat|"
                      r"fchownat|faccessat|fstatat|readlinkat|mkfifoat|utimensat|NSFileCoordinator|setResourceValues|"
                      r"loadAndReturnError|NSUserActivity|keyPath|WKWebView|SFSafariViewController|dlopen|dlsym|dlclose|"
                      r"dladdr|dlerror|openURL|getaddrinfo|gethostbyname\w*|gethostbyaddr|getnameinfo|sendto|sendmsg|"
                      r"recvfrom|recvmsg|CFURLCreateDataAndPropertiesFromResource|CFURLWriteDataAndPropertiesToResource|"
                      r"CFURLCreate\w*FromResource\w*|dataDetectorTypes|res_query|res_search|DNSServiceQueryRecord|DNSService\w*|AsyncImage|CFBundleCreate\w*|CFBundleLoadExecutable\w*|NSItemProvider|onDrag|"
                      r"UIDragInteraction|UIActivityItemsConfiguration|"
                      r"ASWebAuthenticationSession|CFStreamCreatePairWith\w*|CFNetwork\w*|"
                      r"NSPredicate|NSSortDescriptor|NSProtocolFromString|execv|execve|execvp|execvP|execl|execlp|execle|fexecve|UIImageWriteToSavedPhotosAlbum|"
                      r"UIDocumentPickerViewController|UIDocumentInteractionController|UIPrintInteractionController|"
                      r"draggable|URLSession|URLRequest|NSURLConnection|NWConnection|NWListener|CFSocket\w*|"
                      r"CFHTTPMessage\w*)(?![\w$])|(?<![\w$.])(socket|connect|connectx|send|sendfile|recv|bind|listen|accept)(?![\w$])|\b(?:Darwin|Glibc|Foundation)\s*\.\s*(socket|connect|send|recv|bind|listen|accept|sendto|sendmsg|recvfrom|recvmsg|getaddrinfo|gethostbyname\w*|res_query)\b|(?<![\w$])(Link)\b|\b(AttributedString|NSAttributedString)\s*\(\s*(markdown)\b|\.\s*(link)\b|(?<![\w$])(LinkAttribute|LocalizedStringKey|LocalizedStringResource|tableName)(?![\w$])|\b(Text)\s*\(\s*\.\s*init\b|\b(AttributedString|NSAttributedString)\s*\(\s*(localized)|\b(NSAttributedString|NSMutableAttributedString|AttributedString|NSData|Data)\s*\(\s*url\b|\b(Bundle)\s*\(|(?<![\w$])(Bundle)\b[^\n;]*?\.\s*(load)\b|"
                      # the C file calls: free (a call or a value) or by a module's name; a member (`s.truncate(to:)`) is none
                      r"(?<![\w.$])(link|system|truncate|mkdir|rmdir|chmod)(?![\w$])|"
                      r"\b(?:Swift|Darwin|Glibc|Foundation|UIKit|SwiftUI|StarCore)\s*\.\s*(link|system|truncate|mkdir|rmdir|"
                      r"chmod|remove|rename|unlink|creat)\b|\b(Bundle)\s*\(\s*path\b|"
                      # round 2: `write` in any place (a member reference, `let w = d.write`, too); the free remove and rename
                      # (`xs.remove(at:)` is a member and stays); an unapplied Data initializer
                      r"(?<![\w$])(write)(?![\w$])|(?<![\w.$])(remove|rename)(?![\w$])|"
                      r"\b(Data)\s*(?:\.\s*self\s*)?\.\s*init\b(?!\s*\()|(?<![\w$])(open)(?![\w$])(?!\s+(?:class|func|var|let|subscript|init|"
                      r"static|override|final|extension|protocol|struct|enum|actor|typealias)\b)|(#selector)\b")
SWIFT_LINK_TEXT = re.compile(r"\]\(|<[A-Za-z][\w+.-]*:")
SWIFT_ESCAPE = re.compile(r"\\#*u\{0*([0-9A-Fa-f]{1,6})\}")  # a raw string's `\#u{...}` too (re-verify at 696ae5fd)
# Round 2: a C symbol bound by name, outside every list (`@_silgen_name("NSLog")`, `@_cdecl`, `@_extern`).
SWIFT_BINDING = re.compile(r"@_silgen_name\b|@_cdecl\b|@_extern\b")
SWIFT_TESTS = "iosApp/StarAppTests/"  # the exact path, never a pattern (D-316)
# D-316: the Swift modules the app and its tests may import, a closed list: any other import fails (a library such as
# Sentry or Firebase, or `os` and `OSLog`, which log). Only the plain form; `@testable` before it in the tests.
SWIFT_IMPORTS = frozenset({"SwiftUI", "Foundation", "UIKit", "XCTest", "StarCore", "CryptoKit", "Security"})
# I5b (D-322, the liaison's decision, reversible): CryptoKit in one file only, the signature check, and there only the
# public key and its check (SWIFT_FILE_API); the tests may import the app itself, @testable (D-340's import rule).
SWIFT_SIGNATURE_FILE = "iosApp/StarApp/SignatureCheck.swift"
# I5d (D-324, the owner's approval of 2026-12-30): Security in the store alone, the one reviewed file for the Keychain.
SWIFT_STORE_FILE = "iosApp/StarApp/Platform/SecureStore.swift"
SWIFT_FILES_FILE = "iosApp/StarApp/Platform/EncryptedFiles.swift"  # I5e (D-330): the offline copy's files
SWIFT_COVER_WINDOW_FILE = "iosApp/StarApp/Platform/CoverWindow.swift"  # Z3 (D-327): the cover window's one file
# I5f1 (D-332, the liaison's ruling): the app lock's key, the Secure Enclave's alone, in one file; its software
# counterpart is the test target's (StarLockKeysTests.swift), which imports Security for it.
SWIFT_LOCK_FILE = "iosApp/StarApp/Platform/LockKeys.swift"
SWIFT_SESSION_FILE = "iosApp/StarApp/Platform/SessionEntries.swift"  # I8b1 (D-338): the session's Keychain seam
SWIFT_LOCK_TESTS = "iosApp/StarAppTests/StarLockKeysTests.swift"
SWIFT_IMPORT_FILES = {"CryptoKit": frozenset({SWIFT_SIGNATURE_FILE, SWIFT_FILES_FILE}),  # D-330: the files' AES-GCM
                      "Security": frozenset({SWIFT_STORE_FILE, SWIFT_LOCK_FILE, SWIFT_LOCK_TESTS})}
# The denylist's names (D-318) the store may use, there alone: the Keychain's item calls and keys, and the one file
# it writes, the set-up marker in Application Support. Every other refusal holds there too.
SWIFT_IO_ALLOWED = {
    # I5f1 (D-332): the lock key's one Keychain item, a Secure Enclave key found by its tag, made once and deleted
    SWIFT_LOCK_FILE: frozenset({
        "SecItemCopyMatching", "SecItemDelete", "kSecClass", "kSecClassKey", "kSecAttrApplicationTag", "kSecAttrKeyType",
        "kSecAttrKeyTypeECSECPrimeRandom", "kSecAttrKeySizeInBits", "kSecAttrTokenID", "kSecAttrTokenIDSecureEnclave",
        "kSecReturnRef", "kSecMatchLimit", "kSecMatchLimitOne", "kSecAttrAccessibleWhenPasscodeSetThisDeviceOnly",
        "kSecAttrIsPermanent", "kSecAttrAccessControl", "kSecPrivateKeyAttrs", "kSecRandomDefault"}),
    # I5e (D-330): the offline copy's one folder, its sealed files read and written whole, and their removal
    SWIFT_FILES_FILE: frozenset({"FileManager", "applicationSupportDirectory", "setResourceValues", "contentsOf",
                                 "write", "open", "fileExists"}),
    SWIFT_STORE_FILE: frozenset({
    "FileManager", "createFile", "applicationSupportDirectory", "setResourceValues", "SecItemAdd",
    "SecItemCopyMatching", "SecItemUpdate", "SecItemDelete", "kSecClass", "kSecClassGenericPassword",
    "kSecAttrService", "kSecAttrAccount", "kSecAttrAccessible", "kSecAttrAccessibleWhenUnlockedThisDeviceOnly",
    "kSecAttrSynchronizable", "kSecValueData", "kSecReturnData", "kSecMatchLimit", "kSecMatchLimitOne"})}
SWIFT_IMPORT = re.compile(r"\bimport\b")
SWIFT_IMPORT_PLAIN = re.compile(r"import[ \t]+(\w+)(?![\w.])")
# The app's Kotlin: Android's and Kotlin's log calls, read as written (as before), and Kotlin/Native's (D-316): NSLog,
# os_log and the C standard streams of platform.posix, by name, with or without their package, read with comments
# blanked (child_safety's reading), so a comment's "puts" is no call.
# As before, on the source as written (comments and strings too); and on the unwrapped view (comments blanked), with
# blanks or comments at a dot or before the parenthesis, and `Log.wtf` (re-verify 5), so a comment's "println (" is none.
KOTLIN_LOGGING_AS_WRITTEN = re.compile(r"\b(android\.util\.Log|Log\.[dviwe]\(|println\(|printStackTrace\(|Timber\.)")
KOTLIN_LOGGING = re.compile(r"\b(android\s*\.\s*util\s*\.\s*Log|Log\s*\.\s*(?:[dviwe]|wtf)\s*\(|println\s*\(|printStackTrace\s*\(|"
                            r"Timber\s*\.)")
NATIVE_LOGGING = re.compile(NATIVE_LOG_FORM)  # child_safety's reading, the same list (round 2)
WRAPPER = "gradle/wrapper/gradle-wrapper.jar"
DIRECT = re.compile(r'"([A-Za-z0-9_.\-]+\.[A-Za-z0-9_.\-]+:[A-Za-z0-9_.\-]+)(?::[^"]*)?"')
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
TOOLS_NS = "{http://schemas.android.com/tools}"


def listed(path):
    return {line.split()[0] for line in (read_text(path) or "").splitlines() if line.strip() and not line.startswith("#")}


def push_manifest_problems(path, label: str) -> list:
    """With the push library in the build (D-103): the flags in PUSH_MANIFEST_FLAGS, no Firebase start-up provider,
    and every messaging service private to the app."""
    root = ET.fromstring(read_bytes(path))  # the index's copy (D-270)
    app = root.find("application")
    found = {}
    problems = []
    if app is None:
        return [f"{label}: no application element"]
    for el in app.findall("meta-data"):
        found[el.get(ANDROID_NS + "name")] = el.get(ANDROID_NS + "value")
    for name, value in PUSH_MANIFEST_FLAGS.items():
        if found.get(name) != value:
            problems.append(f"{label}: push needs meta-data {name}={value} (D-103)")
    for el in app.findall("provider"):
        if el.get(ANDROID_NS + "name") == "com.google.firebase.provider.FirebaseInitProvider" and el.get(TOOLS_NS + "node") != "remove":
            problems.append(f"{label}: FirebaseInitProvider must be removed (Firebase starts only from ConfigPushSetup, D-103)")
    for el in app.findall("service"):
        if el.get(ANDROID_NS + "name") == "com.google.firebase.messaging.FirebaseMessagingService" and el.get(TOOLS_NS + "node") != "remove":
            problems.append(f"{label}: the library's FirebaseMessagingService must be removed (it displays notifications, D-103)")
        actions = [a.get(ANDROID_NS + "name") for a in el.iter("action")]
        if "com.google.firebase.MESSAGING_EVENT" in actions and el.get(ANDROID_NS + "exported") != "false":
            problems.append(f"{label}: messaging service {el.get(ANDROID_NS + 'name')} must not be exported")
        if "com.google.firebase.MESSAGING_EVENT" in actions and el.get(ANDROID_NS + "directBootAware") == "true":
            problems.append(f"{label}: messaging service {el.get(ANDROID_NS + 'name')} must not be direct-boot aware")
    return problems


def manifest_permissions(path):
    """Permissions a manifest requests, from the parsed XML, minus tools:node="remove"."""
    root = ET.fromstring(read_bytes(path))  # the index's copy (D-270)
    out = []
    for tag in ("uses-permission", "uses-permission-sdk-23"):
        for el in root.iter(tag):
            if el.get(TOOLS_NS + "node") != "remove":
                out.append(el.get(ANDROID_NS + "name"))
    return out


# Card numbers (owner rule for journey 14.5): demo data, the app's own words, the screenshot tests (which draw the
# made-up receipt) and the demo builder must never hold one. A run of 13 to 19 digits, spaces or dashes allowed between
# them, that passes the Luhn check counts as a card number.
# D-270 (F13, docs F8): every tracked text file, whatever its folder or suffix (the README, docs, the workflows, the
# gates and their tests, the app's other source sets were outside the old list). No folder is exempt: the gates' tests
# build their card-shaped fixtures from parts at run time, and the record describes them without a number.
# Between the digit groups: a space (also a no-break, figure, thin or narrow no-break space) or a dash (D-243).
CARD_SEP = "[ \t\u00a0\u2007\u2009\u202f\u2010\u2011\u2012\u2013\u2014\u2015\u2212/-]"  # not `_`: ids join numbers with it
# Up to three separators between digits (`4242 - 4242`, a doubled space), re-verifier (D-243).
# Read whole, as main reads a run: one space or dash (or its Unicode forms) between digits. Other separators (a tab,
# `/`, `_`, several in a row) count only in a card-shaped window below, so pairs of dates are not read as a card.
WHOLE_SEP = "[ \u00a0\u2007\u2009\u202f\u2010\u2011\u2012\u2013\u2014\u2015\u2212-]"
CARD_RUN = re.compile(r"(?<!\d)(?<!\d\.)\d(?:" + WHOLE_SEP + r"?\d){12,18}(?!\d)(?!\.\d)")
# A longer run, read for windows shaped as cards are written (re-verifier, round 3): digits before or after a card
# never hide it, and a run of small numbers (scores, dates) is not read as one.
LONG_RUN = re.compile(r"(?<!\d)(?<!\d\.)\d(?:" + CARD_SEP + r"{0,3}\d){12,}(?!\d)(?!\.\d)")
CARD_SHAPES = ((4, 6, 5), (4, 6, 4))
MAIN_CARD_RUN = re.compile(r"(?<![\d.])\d(?:[ -]?\d){12,18}(?![\d.])")  # main's own reading, kept as it was
YEAR = re.compile(r"(19|20)\d\d")
# IBANs (ISO 13616): each registered country code (upper case, as IBANs are written) and its IBAN length; the token as
# written (letters allowed after the check digits; grouped by a space, a no-break space or a dash, or not at all) is
# read for exactly that length and must end there, then pass its mod-97 check (rounds 6 to 9). A code missing here
# only means the card windows still apply (fail toward flagging).
IBAN_LENGTHS = dict((c[:2], int(c[2:])) for c in (
    "AD24 AE23 AL28 AT20 AZ28 BA20 BE16 BG22 BH22 BI27 BR29 BY28 CH21 CR22 CY28 CZ24 DE22 DJ27 DK18 DO28 EE20 EG29 "
    "ES24 FI18 FK18 FO18 FR27 GB22 GE22 GI23 GL18 GR27 GT28 HR21 HU28 IE22 IL23 IQ23 IS26 IT27 JO30 KW30 KZ20 LB28 "
    "LC32 LI21 LT20 LU20 LV21 LY25 MC27 MD24 ME22 MK19 MN20 MR27 MT31 MU30 NI28 NL18 NO15 OM23 PK24 PL28 PS29 PT25 "
    "QA29 RO24 RS22 RU33 SA24 SC31 SD18 SE24 SI19 SK24 SM27 SO23 ST25 SV28 TL23 TN24 TR26 UA29 VA22 VG24 XK20 YE30"
).split())
IBAN_START = re.compile(r"(?<![A-Za-z0-9])[A-Z]{2}(?=[ \u00a0-]?\d\d)")
IBAN_SEP = " \u00a0-"


def iban_spans(text: str) -> list:
    """Where valid IBANs stand in [text], in order: a registered country code, exactly its length, the check passing."""
    spans = []
    for m in IBAN_START.finditer(text):
        length = IBAN_LENGTHS.get(m.group(0))
        if length is None:
            continue
        i, chars = m.end() + (text[m.end()] in IBAN_SEP), []
        while i < len(text) and len(chars) < length - 2:
            if text[i].isascii() and text[i].isalnum():
                chars.append(text[i].upper())
            elif not (chars and text[i] in IBAN_SEP and text[i + 1:i + 2].isascii() and text[i + 1:i + 2].isalnum()):
                break
            i += 1
        if len(chars) != length - 2 or (i < len(text) and text[i].isascii() and text[i].isalnum()):
            continue
        rest = "".join(chars)
        if int("".join(str(int(c, 36)) for c in rest[2:] + m.group(0) + rest[:2])) % 97 == 1:
            spans.append((m.start(), i))
    return spans


def luhn(digits: str) -> bool:
    total = 0
    for i, ch in enumerate(reversed(digits)):
        d = int(ch)
        if i % 2:
            d = d * 2 - 9 if d > 4 else d * 2
        total += d
    return total % 10 == 0


def is_card(digits: str) -> bool:
    return 13 <= len(digits) <= 19 and luhn(digits) and len(set(digits)) > 1


def card_shaped(groups: list) -> bool:
    """Digit groups as a card is written: one group, groups of four (the last of 1 to 4), or 4-6-5 / 4-6-4."""
    sizes = tuple(len(g) for g in groups)
    return len(groups) == 1 or sizes in CARD_SHAPES or (all(n == 4 for n in sizes[:-1]) and 1 <= sizes[-1] <= 4)


def card_digits(number: str) -> str:
    """A finding's digits, each read as its ASCII digit: `\\d` takes any decimal digit (fullwidth `４`, math bold `𝟒`),
    which NFKC turns into ASCII in the decoded view, so the two readings of one card compare equal (D-247, R11-6)."""
    return "".join(str(unicodedata.decimal(c)) for c in number if c.isdecimal())


SAME_PLACE_RUN = 8


def same_place(d: str, w: str) -> bool:
    """A decoded finding [d] and a written one [w] stand in one place when either's digits hold the other's, or they
    share a run of at least SAME_PLACE_RUN digits: a reference or an escape inside a run (`...4038&#52;465`) lets the
    two readings take overlapping windows that neither holds (D-247, R11-6). Pairing only drops a decoded extra beside
    a written finding, which is reported, so the file still fails: the count, never the verdict, depends on it."""
    if d in w or w in d:
        return True
    return any(d[i:i + SAME_PLACE_RUN] in w for i in range(len(d) - SAME_PLACE_RUN + 1))


def card_numbers(text: str) -> list:
    """Card numbers in [text]: each run read whole, as main does (a 13 to 19-digit run); and, so digits before or
    after a card never hide it (re-verifier, D-243: a card then ` / 12`, or four digits before a card), each
    window of a longer run's digit groups shaped as a card is written."""
    ibans = iban_spans(text)
    starts, reach = [a for a, _ in ibans], list(itertools.accumulate((b for _, b in ibans), max))

    def in_iban(m) -> bool:
        k = bisect.bisect_right(starts, m.start()) - 1
        return k >= 0 and reach[k] >= m.end()

    # Main's reading stays exactly main's, with no skip, so nothing main flags can pass (re-verify H2). The new
    # readings skip a run inside a valid IBAN token (review A7: a full stop is no boundary for them, so an IBAN at a
    # sentence's end is read): a valid IBAN is no card for them (only the accepted coincidence of an upper-case code,
    # its exact length and mod 97 could hide one, and main's reading still reads it).
    found = [m for m in MAIN_CARD_RUN.finditer(text) if is_card(re.sub(r"[ -]", "", m.group(0)))]
    n_main = len(found)
    found += [m for m in CARD_RUN.finditer(text) if is_card(re.sub(CARD_SEP, "", m.group(0))) and not in_iban(m)]
    for m in LONG_RUN.finditer(text):
        if in_iban(m):
            continue  # inside a valid IBAN: not a card for this reading (rounds 6 to 8)
        groups = [g for g in re.split(CARD_SEP + "+", m.group(0)) if g]
        total, k = sum(len(g) for g in groups), len(groups)
        # Only windows at the run's start or end (a card with a little before or after it), with at most four digits
        # beside, and not a list of years: linear in the run's length (round 5).
        ends = [(0, j) for j in range(1, min(k, 5) + 1)] + [(i, k) for i in range(max(0, k - 5), k)]
        for i, j in ends:
            window = groups[i:j]
            digits = sum(len(g) for g in window)
            fours = [g for g in window if len(g) == 4]
            if (total - digits <= 4 and card_shaped(window) and not (fours and all(YEAR.fullmatch(g) for g in fours))
                    and is_card("".join(window))):
                found.append(m)
                break
    # One finding per place a card stands. Main's reading keeps every finding of its own, each its own place (two
    # numbers a new reading bridges stay two; re-check L-b); a new reading's finding that overlaps one of main's, or an
    # earlier kept one, is that place again (re-verify L11). The same card written twice, in two places, is two.
    mains = sorted(found[:n_main], key=lambda m: m.span())  # main's own matches never overlap
    main_starts = [m.start() for m in mains]  # its own name, not the IBANs' `starts` again (R11-14)

    def on_main(m) -> bool:
        k = bisect.bisect_left(main_starts, m.end()) - 1
        return k >= 0 and mains[k].end() > m.start()
    kept, end = list(mains), -1
    for m in sorted(found[n_main:], key=lambda m: m.span()):
        if on_main(m) or m.start() < end:
            end = max(end, m.end())
            continue
        kept.append(m)
        end = m.end()
    return [m.group(0) for m in sorted(kept, key=lambda m: m.span())]


def catalogue_modules(toml: str, tables: dict | None = None) -> list:
    """The libraries in the version catalogue: `module =`, or `group =` and `name =` in either order, with basic or
    literal TOML strings (D-243)."""
    out = [m[1] for m in MODULE.findall(toml)] + [f"{m[1]}:{m[3]}" for m in GROUP_NAME.findall(toml)]
    out += [f"{m[3]}:{m[1]}" for m in NAME_GROUP.findall(toml)]
    # And as TOML itself reads it (review, D-243): keys in any order and place, the short form "g:a:v", any string
    # form. [tables] is the file as main read it (toml_tables: a file TOML cannot read is a finding there). Kept beside
    # the patterns, so only more is read.
    libraries = (tomllib.loads(toml) if tables is None else tables).get("libraries", {})
    if not isinstance(libraries, dict):
        return out + [f"unreadable catalogue: libraries is not a table ({type(libraries).__name__})"]
    for entry in libraries.values():
        if isinstance(entry, str):
            out.append(":".join(entry.split(":")[:2]))
        elif isinstance(entry, dict):
            if isinstance(entry.get("module"), str):
                out.append(entry["module"])
            elif isinstance(entry.get("group"), str) and isinstance(entry.get("name"), str):
                out.append(f"{entry['group']}:{entry['name']}")
            else:
                out.append(f"unreadable catalogue entry: {sorted(entry)}")
        else:
            out.append(f"unreadable catalogue entry: {entry!r}")
    return list(dict.fromkeys(out))


def script_modules(kts: str) -> list:
    """The libraries a build script names directly: "group:artifact:version", or group = and name = (D-243)."""
    return list(dict.fromkeys(DIRECT.findall(kts) + DIRECT_SINGLE.findall(kts) + [f"{g}:{n}" for g, n in KTS_GROUP_NAME.findall(kts)]
            + [f"{g}:{n}" for n, g in KTS_NAME_GROUP.findall(kts)] + [f"{m[2]}:{m[4]}" for m in SETTINGS_LIBRARY.findall(kts)]
            + [f"{m[1]}:{m[3]}" for m in GROOVY_MAP.findall(kts)] + [f"{m[3]}:{m[1]}" for m in GROOVY_MAP_REVERSED.findall(kts)]
            + [f"{g}:{n}" for g, n in KTS_POSITIONAL.findall(kts)] + [f"{g}:{n}" for g, n in KTS_CONFIG_POSITIONAL.findall(kts)]
            + [f"{g[1]}:{n[1]}" for line in kts.splitlines() for g in GROUP_KEY.findall(line)[:1] for n in NAME_KEY.findall(line)[:1]]))


# Build plugins (D-270, #209 Part B, bypass F2's second half): a plugin runs in the build with the build's access, so
# each plugin id is on the approved list as a library is, and each approved id is a catalogue [plugins] entry.
PLUGIN_ID = re.compile(r"""\bid\s*\(?\s*["']([A-Za-z0-9_.\-]+)["']""")  # id("x"), id 'x', id "x"
APPLY_PLUGIN = re.compile(r"""\bapply\s*\(?\s*plugin\s*[:=]\s*["']([A-Za-z0-9_.\-]+)["']""")  # apply plugin: 'x', apply(plugin = "x")
# D-270 (review M4): a plugin applied by the handler (`pluginManager.apply("x")`, `project.plugins.apply("x")`) is read
# too; one applied by a value the gate cannot read (`apply(plugin = name)`, `id(name)`, `apply(Foo::class)`) is a finding.
HANDLER_APPLY = re.compile(r"""\b(?:pluginManager|plugins|getPlugins\s*\(\s*\))\s*\.\s*apply\s*\(\s*(?:["']([A-Za-z0-9_.\-]+)["']\s*\))?""")
# D-271: `apply(mapOf("plugin" to "x"))` is read; any other bare `apply(...)` (a map from elsewhere, `apply(m)`) is not.
MAP_PLUGIN = re.compile(r"""(?<!\w)apply\s*\(\s*mapOf\s*\(\s*"plugin"\s*to\s*"([A-Za-z0-9_.\-]+)"\s*\)\s*\)""")
UNREAD_PLUGIN = re.compile(r"""\bapply\s*\(?\s*plugin\s*[:=](?!\s*["'])|\bid\s*\((?!\s*["'])"""
                           # re-verifier 4: a template in an id or a plugin value (read where strings are kept)
                           r"""|\b(?:id\s*\(?|apply\s*\(?\s*plugin\s*[:=])\s*["'][^"'\n]*\$"""
                           # after a receiver too (`project.apply(mapOf(...))`, review M3); a lone literal is the
                           # handler's form, read by HANDLER_APPLY
                           r"""|(?<!\w)(?<!pluginManager\.)(?<!plugins\.)(?<!getPlugins\(\)\.)apply\s*\((?!\s*(?:plugin|from)\s*[:=]|\s*mapOf\s*\(\s*"plugin"\s*to\s*"[A-Za-z0-9_.\-]+"\s*\)\s*\)"""
                           r"""|\s*["'][A-Za-z0-9_.\-]+["']\s*\))""")
# Read on code with comments and string text blanked (round 2, item 7): `apply<T>()`, Project's `apply { plugin(x) }`
# (not a value's `.apply {`), the manager reached another way (`getPluginManager()`, `val pm = pluginManager`); its
# questions (`withPlugin`, `hasPlugin`, `findPlugin`) apply nothing.
UNREAD_PLUGIN_CODE = re.compile(r"""\bapply\s*<|(?<![\w.])apply\s*\{|\bgetPluginManager\b"""
                                r"""|\bpluginManager\b(?!\s*\.\s*(?:apply\s*\(|withPlugin\b|hasPlugin\b|findPlugin\b))"""
                                # D-271: the plugin container reached as a value (`val p = plugins; p.apply(...)`,
                                # `project.getPlugins()`), ObjectConfigurationAction's `plugin(...)` (`project.apply {
                                # plugin(x) }`), and the handlers or actions reached by type (`the<DependencyHandler>()`).
                                r"""|(?:(?<![\w.])|(?<=project\.)|(?<=Project\.)|(?<=this\.)|(?<=it\.))plugins\b"""
                                r"""(?!\s*\{|\s*\.\s*(?:apply\s*\(|withId\b|hasPlugin\b|findPlugin\b|getPlugin\b|withType\b))"""
                                r"""|\bgetPlugins\s*\(\s*\)(?!\s*\.\s*(?:apply\s*\(|withId\b|hasPlugin\b|findPlugin\b|getPlugin\b|withType\b))"""
                                r"""|(?<![\w.])plugin\s*\("""
                                r"""|\b(?:project|rootProject)\s*\.\s*apply\s*\{""")  # Project's apply { from(x) } (M3)
# D-271: a handler or an action reached by its type (`the<DependencyHandler>()`, `extensions.getByType(...)`, a helper
# `fun DependencyHandler.x()`): what it declares or applies is out of the gate's reading (fail closed).
BY_TYPE = re.compile(r"\b(?:DependencyHandler|DependencyHandlerScope|PluginManager|PluginContainer|ObjectConfigurationAction)\b")
PLUGIN_ALIAS = re.compile(r"\balias\s*\(\s*(\w+)\s*\.\s*plugins\s*\.\s*([\w.\s]+?)\s*\)")
KOTLIN_PLUGIN = re.compile(r"""\bkotlin\s*\(\s*["']([A-Za-z0-9_.\-]+)["']\s*\)""")
PLUGINS_BLOCK = re.compile(r"\bplugins\s*\{")


def plugin_key(key: str) -> str:
    """A catalogue key as its accessor reads it: `android-application`, `android_application` and `android.application`
    are one (`libs.plugins.android.application`)."""
    return re.sub(r"[-_.\s]+", ".", key.strip()).lower()


def catalogue_plugins(tables: dict) -> tuple:
    """A catalogue's [plugins] as {accessor key: id}, and findings for entries the gate cannot read (fail closed)."""
    plugins, problems = tables.get("plugins", {}), []
    if not isinstance(plugins, dict):
        return {}, [f"unreadable catalogue: plugins is not a table ({type(plugins).__name__})"]
    out = {}
    for key, entry in plugins.items():
        if isinstance(entry, str):
            out[plugin_key(key)] = entry.split(":")[0]
        elif isinstance(entry, dict) and isinstance(entry.get("id"), str):
            out[plugin_key(key)] = entry["id"]
        else:
            problems.append(f"unreadable catalogue plugin entry: {key}")
    return out, problems


def _blocks(text: str, opener) -> list:
    """The text of each `plugins { ... }` block (braces matched, string text not read for them)."""
    out, covered = [], 0
    for m in opener.finditer(text):
        if m.start() < covered:
            continue  # inside a block already read: its text is in that one (linear, round 2, item 10)
        depth, k = 1, m.end()
        while k < len(text) and depth:
            depth += {"{": 1, "}": -1}.get(text[k], 0)
            k += 1
        out.append(text[m.end():k])
        covered = k
    return out


def script_plugins(text: str, aliases: dict, lang: str = "kotlin") -> tuple:
    """The plugin ids a build or settings script applies: `id(...)` and `id '...'` anywhere, `apply plugin`, a
    `kotlin("x")` in a plugins block (org.jetbrains.kotlin.x), and an `alias(libs.plugins.x)` resolved through the
    catalogues' [plugins] ([aliases], accessor key to id). An alias no catalogue holds is a finding (fail closed)."""
    ids = PLUGIN_ID.findall(text) + APPLY_PLUGIN.findall(text) + MAP_PLUGIN.findall(text)
    ids += ["org.jetbrains.kotlin." + k for block in _blocks(text, PLUGINS_BLOCK) for k in KOTLIN_PLUGIN.findall(block)]
    problems = []
    for m in HANDLER_APPLY.finditer(text):
        if m.group(1):
            ids.append(m.group(1))
        else:
            problems.append(f"a plugin applied by a value the gate cannot read: {' '.join(text[m.start():m.end() + 40].split())[:80]}")
    code = script_code(text, lang)
    for m in UNREAD_PLUGIN.finditer(code):
        problems.append(f"a plugin applied by a value the gate cannot read: {' '.join(code[m.start():m.end() + 40].split())[:80]}")
    blank = strings_blank(code, lang)  # D-273: the one lexer, so a template's code is read as code
    for m in UNREAD_PLUGIN_CODE.finditer(blank):
        problems.append(f"a plugin applied by a value the gate cannot read: {' '.join(code[m.start():m.end() + 40].split())[:80]}")
    for m in BY_TYPE.finditer(blank):
        problems.append(f"a build handler reached by its type, which the gate cannot follow: {m.group(0)}")
    for _, key in PLUGIN_ALIAS.findall(text):
        found = aliases.get(plugin_key(key))
        if found is None:
            problems.append(f"plugin alias that no catalogue's [plugins] holds: {' '.join(key.split())}")
        else:
            ids.append(found)
    return list(dict.fromkeys(ids)), problems


# F9 (D-270): a coordinate the patterns cannot see (a variable, a template, a `+` join, a helper's value) is no
# library the gate reads, so inside every `dependencies { }` block each declaration must be one the gate reads whole:
# a catalogue accessor that resolves, `project(...)`, `platform(...)` or `enforcedPlatform(...)` of one, `kotlin("x")`,
# or a literal coordinate. Anything else is a finding (fail closed).
DEPENDENCIES_BLOCK = re.compile(r"(?<!\w)dependencies\s*\{")  # after any receiver: `a.b.dependencies {`, `x["m"].dependencies {` (review M3)
# A declaration made on the handler outside a block (`dependencies.add(...)`, `project.dependencies.implementation(...)`).
_CALL_HEAD = re.compile(r"\w+\s*\(")
OTHER_HANDLER = re.compile(r"(?<!\w)(?:dependencies(?!\s*\{|\s*\.\s*\w+\s*\()(?![\w\-])|getDependencies\b)")
DEPENDENCIES_CALL = re.compile(r"(?<!\w)dependencies\s*\.\s*(?=\w+\s*\()")
NOT_DECLARATIONS = {"constraints", "components", "modules"}


# Groovy's words after which a `/` opens a slashy string, as Groovy's own lexer reads it (any other word, a number, `)`,
# `]`, `}` or a string's close before it on its line: a division).
# Every reserved word, modifiers and primitive types included (review 1: `foo.static /a\/*/` was read as a division);
# only a plain name, `this`, `null`, `true` and `false` end an operand.
GROOVY_KEYWORDS = frozenset("abstract as assert boolean break byte case catch char class const continue def default do "
                            "double else enum extends final finally float for goto if implements import in instanceof "
                            "int interface long native new package private protected public "
                            "return short static strictfp super switch synchronized threadsafe throw throws "
                            "trait transient try var void volatile while".split())  # `record`, `yield`: names


def script_lang(name: str) -> str:
    """How a build-logic file's strings are read (D-273), by its name: "groovy" (`.gradle`, `.groovy`: a `\"\"\"` string
    takes escapes; slashy and dollar-slashy strings), "java" (a `\"\"\"` text block takes escapes; no templates) or
    "kotlin" (a raw `\"\"\"` string takes none)."""
    if name.endswith((".gradle", ".groovy")):
        return "groovy"
    return "java" if name.endswith(".java") else "kotlin"


def _build_kinds(text: str, lang: str = "kotlin", slashy: list | None = None) -> bytearray:
    """What each character of a build script is, in one pass: C code (also a template's code), Q a string's quote or
    a template's `${` and `}`, S string text, M a comment (D-272, re-verifier 5: `script_code` and `strings_blank` read
    strings two ways, so a template holding `"//"`, a raw string ending in four quotes or Groovy's `'\'\'\''` hid the
    next line). Kotlin's and Groovy's strings both: `"`, `'` (a char or a Groovy string; both end at their line),
    `\"\"\"` (ends at the last three of a run of quotes) and Groovy's `\'\'\'`; templates in `"` and `\"\"\"`, their code
    read as code, nested braces counted. By [lang] (`script_lang`, D-273): a `\"\"\"` string takes `\\` escapes in
    Groovy and Java, not in Kotlin; Java has no templates; in Groovy a `/` where Groovy's lexer starts a slashy string
    (after an operator, an opening bracket, `,`, `:`, a keyword, or with only blanks before it on its line) and a `$/`
    open slashy and dollar-slashy strings, read to their close (`/`, `/$`) over lines, templates in them. The gate does
    not read them as Groovy does in every case (a slashy string holding `/*`, a quote, `//`), so each one's place is
    added to [slashy], a finding (fail closed)."""
    kinds, i, n = bytearray(b"C" * len(text)), 0, len(text)
    stack = []  # open strings' quotes, and "{" for a template's code (or a brace inside it)
    groovy, templates = lang == "groovy", lang != "java"
    escaped = ('"', "'", "\'\'\'") if lang == "kotlin" else ('"', "'", "\'\'\'", '"""')
    # The last code character that is not blank, where the word it ends began, and the last slashy string's close.
    last, word, closed = -1, -1, -2
    while i < n:
        c = text[i]
        quote = stack[-1] if stack and stack[-1] not in ("{", "{{") else None
        if quote:
            if quote in ('"', "'") and c == "\n":
                stack.pop()  # a one-line string ends at its line (fail closed: the next line is code)
                i += 1
                continue
            if quote in ("/", "$/"):  # Groovy's slashy strings: `\/` in one, `$$` and `$/` in the other, are text
                if quote == "/" and text.startswith("\\/", i) or quote == "$/" and text.startswith(("$$", "$/"), i):
                    kinds[i:i + 2] = b"SS"
                    i += 2
                    continue
                if text.startswith(quote[::-1], i):
                    kinds[i:i + len(quote)] = b"Q" * len(quote)
                    stack.pop()
                    i += len(quote)
                    last = closed = i - 1  # a slashy string's close ends an operand, as a quote does
                    continue
            elif quote in escaped and c == "\\" and i + 1 < n:
                kinds[i] = ord("S")
                if text[i + 1] != "\n":
                    kinds[i + 1] = ord("S")
                i += 2
                continue
            elif text.startswith(quote, i):
                end = i + len(quote)
                if quote == '"""':
                    while end < n and text[end] == '"':
                        end += 1  # `"""a""""`: the string is `a"`
                    kinds[i:end - 3] = b"S" * (end - 3 - i)
                    kinds[end - 3:end] = b"QQQ"
                else:
                    kinds[i:end] = b"Q" * len(quote)
                stack.pop()
                i, last = end, end - 1
                continue
            if templates and quote in ('"', '"""', "/", "$/") and text.startswith("${", i):
                kinds[i:i + 2] = b"QQ"
                stack.append("{")
                i += 2
                last = i - 1  # a template's code starts as after `{`
                continue
            if c != "\n":
                kinds[i] = ord("S")
            i += 1
            continue
        if text.startswith("//", i):
            j = text.find("\n", i)
            j = n if j < 0 else j
            kinds[i:j] = b"M" * (j - i)
            i = j
            continue
        if text.startswith("/*", i):
            j = text.find("*/", i + 2)
            j = n if j < 0 else j + 2
            for k in range(i, j):
                if text[k] != "\n":
                    kinds[k] = ord("M")
            i = j
            continue
        if c == "`":  # a backtick name is code, whatever it holds (re-verifier 6: ``val `a\"\"\"` = 1``)
            j = text.find("`", i + 1, (text.find("\n", i) + 1 or n + 1) - 1)
            i = j + 1 if j > 0 else i + 1
            last, word = i - 1, i - 1
            continue
        if groovy and (c == "/" or c == "$" and text.startswith("$/", i) and not (last == i - 1 and _word_char(text[last]))):
            # Division only after an operand on the same line: a word that is no keyword, a number, `)`, `]`, `}` or
            # a string's close (the blanks between are visited once: each `/` starts from the last code character).
            operand = last >= 0 and text.find("\n", last + 1, i) < 0 and (
                text[last] in ")]}\"'`" or last == closed or _word_char(text[last]) and not (last - word < 16 and text[word:last + 1] in GROOVY_KEYWORDS))
            if c == "$" or not operand:
                if slashy is not None:
                    slashy.append(i)
                q = "/" if c == "/" else "$/"
                kinds[i:i + len(q)] = b"Q" * len(q)
                stack.append(q)
                i += len(q)
                continue
        for q in ('"""', "\'\'\'", '"', "'"):
            if text.startswith(q, i):
                kinds[i:i + len(q)] = b"Q" * len(q)
                stack.append(q)
                i += len(q)
                break
        else:
            if stack and c == "{":
                stack.append("{{")
            elif stack and c == "}":
                stack.pop()  # a template's close, or a brace in its code
            if not c.isspace():
                if not (_word_char(c) and last == i - 1 and _word_char(text[last])):
                    word = i
                last = i
            i += 1
    return kinds


def _word_char(c: str) -> bool:
    return c.isalnum() or c in "_$"


def slashy_strings(text: str) -> list:
    """Where [text], a Groovy script, opens a slashy or dollar-slashy string (`_build_kinds`), shown as written."""
    found = []
    _build_kinds(text, "groovy", found)
    return [" ".join(text[at:at + 120].split())[:80] for at in found]


def script_code(text: str, lang: str = "kotlin") -> str:
    """[text] with `//` and `/* */` comments blanked (string text kept, newlines kept), so a comment between
    arguments hides no coordinate and adds no statement (D-270); strings read as `_build_kinds` reads them."""
    kinds = _build_kinds(text, lang)
    return "".join(" " if k == 77 else ch for ch, k in zip(text, kinds))  # 77: M


def _balanced_end(text: str, start: int, opener: str, closer: str) -> int:
    """Just past the [closer] matching the [opener] at [start] (quotes skipped), or len(text)."""
    depth, k, quote = 0, start, None
    while k < len(text):
        c = text[k]
        if quote:
            if c == "\\":
                k += 2
                continue
            if c == quote:
                quote = None
        elif c in "\"'":
            quote = c
        elif c == opener:
            depth += 1
        elif c == closer:
            depth -= 1
            if depth == 0:
                return k + 1
        k += 1
    return len(text)


def _statements(body: str) -> list:
    """[body]'s top-level statements: split at line ends and `;` outside brackets and quotes."""
    out, cur, depth, quote, k = [], [], 0, None, 0
    while k < len(body):
        c = body[k]
        if quote:
            if c == "\\":
                cur.append(body[k:k + 2])
                k += 2
                continue
            if c == quote:
                quote = None
        elif c in "\"'":
            quote = c
        elif c in "([{":
            depth += 1
        elif c in ")]}":
            depth -= 1
        elif c in "\n;" and depth == 0:
            out.append("".join(cur))
            cur = []
            k += 1
            continue
        cur.append(c)
        k += 1
    out.append("".join(cur))
    return [" ".join(x.split()) for x in out if x.strip()]


def library_keys(tables: dict) -> set:
    """A catalogue's library and bundle accessors (`libs.x.y`, `libs.bundles.x`), keys normalised as Gradle does."""
    keys = set()
    for table, prefix in (("libraries", ""), ("bundles", "bundles.")):
        found = tables.get(table, {})
        if isinstance(found, dict):
            keys |= {prefix + plugin_key(k) for k in found}
    return keys


def readable_dependency(arg: str, keys: set) -> tuple:
    """Whether a declaration's argument is one the gate reads whole (`DEPENDENCIES_BLOCK`), and the module it names
    when it is `kotlin("x")` or a literal (so each is checked for approval)."""
    arg = arg.strip()
    wrapped = re.fullmatch(r"(?:platform|enforcedPlatform|testFixtures)\s*\((.*)\)", arg)
    if wrapped:
        return readable_dependency(wrapped.group(1), keys)
    if re.fullmatch(r"""project\s*\(\s*(?:path\s*=\s*)?["'][\w:.\-]*["']\s*\)|projects(?:\.\w+)+""", arg):
        return True, None
    kotlin = re.fullmatch(r"""kotlin\s*\(\s*["']([\w\-]+)["']\s*(?:,\s*["'][\w.\-]*["']\s*)?\)""", arg)
    if kotlin:
        return True, "org.jetbrains.kotlin:kotlin-" + kotlin.group(1)
    accessor = re.fullmatch(r"(\w+)((?:\s*\.\s*\w+)+)", arg)
    if accessor:  # its first part a catalogue's name (review M3), the rest one of the catalogues' keys
        return "\0" + accessor.group(1) in keys and plugin_key(accessor.group(2).lstrip(" .")) in keys, None
    literal = re.fullmatch(r"""(["'])([A-Za-z0-9_.\-]+):([A-Za-z0-9_.\-]+)(?::[A-Za-z0-9_.+\-\[\],()@]*)?\1""", arg)
    if literal:  # any group, dotted or not (`junit:junit`), read here for approval too
        return True, f"{literal.group(2)}:{literal.group(3)}"
    if re.fullmatch(r"""(?:\w+\s*[=:]\s*(["'])[A-Za-z0-9_.+\-\[\],()]*\1\s*,?\s*)+""", arg):
        values = dict(re.findall(r"""(\w+)\s*[=:]\s*["']([^"']*)["']""", arg))
        if "group" in values and "name" in values:
            return True, f"{values['group']}:{values['name']}"
    return False, None


def dependency_problems(text: str, keys: set, lang: str = "kotlin") -> tuple:
    """Findings for each declaration in [text]'s `dependencies { }` blocks the gate cannot read whole, and the modules
    `kotlin("x")` names (D-270, F9)."""
    code, problems, modules = script_code(text, lang), [], []
    pieces, covered = [], 0
    # Linear (re-verifier 2): a block or call inside one already read is read as its statement; an unclosed one runs
    # to the end once and ends the reading (a finding: what follows cannot be read).
    for m in DEPENDENCIES_BLOCK.finditer(code):
        if m.start() < covered:  # inside one already read (`constraints { dependencies { } }`): not read, a finding
            problems.append("a dependencies block inside another, which the gate does not read (fail closed)")
            continue
        end = _balanced_end(code, m.end() - 1, "{", "}")
        if end >= len(code) and not code.rstrip().endswith("}"):
            problems.append("a dependencies block that is not closed, so the gate cannot read it")
            break
        pieces += _statements(code[m.end():end - 1])
        covered = end
    covered = 0
    for m in DEPENDENCIES_CALL.finditer(code):  # each call made on the handler, read as a statement of a block
        if m.start() < covered:
            continue
        call = _CALL_HEAD.match(code, m.end())
        close = _balanced_end(code, call.end() - 1, "(", ")")
        if close >= len(code) and not code.rstrip().endswith(")"):
            problems.append("a call on the dependencies handler that is not closed, so the gate cannot read it")
            break
        pieces.append(" ".join(code[m.end():close].split()))
        covered = close
    # Any other use of the handler (`dependencies.apply { }`, `with(dependencies)`, `val d = dependencies`,
    # `getDependencies()`) hides what it declares: a finding (fail closed; re-verifier 3).
    for m in OTHER_HANDLER.finditer(strings_blank(code, lang)):  # a word in text is no use
        problems.append(f"the dependencies handler used in a way the gate cannot read: {' '.join(code[m.start():m.start() + 60].split())}")
    for statement in pieces:
        call = re.match(r"(\w+)\s*\(", statement)
        groovy = re.match(r"(\w+)\s+(?![=.({])(.+)$", statement)
        if call:
            name = call.group(1)
            if name in NOT_DECLARATIONS:
                continue
            close = _balanced_end(statement, call.end() - 1, "(", ")")
            args = statement[call.end():close - 1]
            if name == "add":  # dependencies.add("conf", x) / add("conf", x)
                parts = args.split(",", 1)
                args = parts[1] if len(parts) == 2 and re.fullmatch(r"""\s*["']\w+["']\s*""", parts[0]) else ""
            rest = statement[close:].strip()
            ok, module = readable_dependency(args, keys)
            if rest and not rest.startswith("{"):
                ok = False  # `implementation(x) + y`, `implementation(a).b`: more than one declaration reads
        elif groovy and groovy.group(1) not in NOT_DECLARATIONS:
            ok, module = readable_dependency(re.sub(r"\s*\{.*$", "", groovy.group(2)), keys)
        elif re.match(r"(\w+)\s*\{", statement) and re.match(r"\w+", statement).group(0) in NOT_DECLARATIONS:
            continue
        else:
            ok, module = False, None
        if module:
            modules.append(module)
        if not ok:
            problems.append(f"a dependency the gate cannot read (a variable, template, join or helper): {statement[:120]}")
    return problems, modules


def build_logic(r: str) -> bool:
    """A source of the build's own logic (buildSrc/, build-logic/, included anywhere): read as a build script (D-270)."""
    return r.endswith((".kt", ".kts", ".gradle", ".groovy", ".java")) and re.search(r"(?:^|/)(?:buildSrc|build-logic)/", r) is not None


# A script applied, and what it is applied from (D-270 F9; D-271; D-272). Each `apply` statement is read whole: its
# parentheses (`apply(from = x)`, `` `apply`(...) ``, `apply<T>(...)`, over lines, with `from` in any argument place, in
# a lambda or object given to it: `apply({ })`, `apply(Action { })`, `apply(object : Action<T> { ... a.from(x) })`, a
# map's `"from" to x` or `"from": x`), its block (`apply { from(x) }`, on any receiver), or Groovy's statement
# (`apply plugin: 'j', from: x`, to its line's end, and the next while a line ends with `,`). Every `from` in it, in code,
# is accepted as local in one exact form only (D-272, re-verifier 5: a finer reader found a new bypass each round, so
# the rule is simple and fails closed): on the line of `from`, a plain literal (no template, escape or `:`, so no
# scheme) or `file(...)` / `project.file(...)` / `rootProject.file(...)` of one, then `)`, `,`, `;`, `}` or the line's
# end; at a line's end, the next text (blank lines and comments passed) must close the brackets the value is in (`)`,
# `]`, `,`), or, outside parentheses, must not go on with an operator, `.`, `?`, `[`, `(` or `{`. Anything else (a value,
# `uri(...)`, a raw string, a template, a join, a call on it, a value on a later line) is a finding; a false positive on
# an unusual local form is accepted (fail closed). Any other `from(` (a copy's source, `from("src/x")`) is a finding
# only when its whole argument, escapes decoded and literal joins read, holds a scheme; one pass, nested calls inside a
# read argument not read again.
APPLY_WORD = re.compile(r"""(?<![\w$])(?:`apply`|apply)(?![\w$`])""")
FROM_WORD = re.compile(r"""(?<![\w$])from(?![\w$])""")
FROM_CALL = re.compile(r"""(?<![\w$])from\s*(\(|(?=["']))""")
LOCAL_LITERAL = r"""(?:"[^"$\\\n:]*"|'[^'$\\\n:]*')"""  # no `:`, so no scheme (`https:`, `jar:file:`)
_H = r"[ \t]*"  # blanks on one line only
LOCAL_SCRIPT = re.compile(_H + r"(?:" + LOCAL_LITERAL + r"|(?:(?:rootProject|project)" + _H + r"\." + _H + r")?file"
                          + _H + r"\(" + _H + LOCAL_LITERAL + _H + r"\))" + _H)
SCHEME = re.compile(r"""["']\s*[A-Za-z][\w+.\-]*\s*:|:\s*/\s*/""")
LITERAL_JOIN = re.compile(r"""["']\s*\+\s*["']""")
MAP_KEY = re.compile(r"""["']\s*(?:to(?![\w$])|:)""")  # after a map's `"from`: where its value starts
FROM_REST = re.compile(r"""\s*(\(|[:=](?!=)|(?=["'\w$(]))""")  # after `from` in code: how its value is given
# Groovy's `apply` statement takes named arguments only (`apply plugin: 'j'`, `apply from: x`), or is the plugins
# block's `apply false`; any other value given (`apply m`, `apply c`) is a finding (re-verifier 5).
GROOVY_NAMED = re.compile(r"""(?:[\w$]+|"\w+"|'[\w$]+')[ \t]*:|(?:true|false)(?![\w$])""")  # `"$k":` no name
# A later argument not given by a plain name (re-verifier 6): `(k): u`, `*:m`, `"$k": u`.
GROOVY_UNNAMED = re.compile(r""",\s*[(*"]""")
# A method called by a name the gate cannot read (re-verifier 5; D-273: `this."$m"(...)`, `"apply"(...)`,
# `invokeMethod('app' + 'ly', ...)`), read on code with string text blanked: a quoted member name, a string called, a
# subscript's value called (`this['apply'](...)`; on its own line: review 1), a member by an expression
# (`project.(m)(...)`, review 1), a method pointer (`this.&apply`), a reference to `apply`, Groovy's
# meta-object protocol and Kotlin's or Java's reflection by these names. Any one is a finding (fail closed).
DYNAMIC_CALL = re.compile(r"""\.\s*["'&(]|["'\]][ \t]*\(|::\s*(?:`apply`|apply(?![\w$]))|\b(?:invokeMethod|metaClass|getMetaClass|"""
                          r"""methodMissing|getMethods?|getDeclaredMethods?|getAt|members|declaredMembers|functions|"""
                          r"""memberFunctions|declaredFunctions|declaredMemberFunctions|methods|declaredMethods|"""
                          # A script run without `apply` (review 1: `evaluate(new URL(u).text)`), or a URL opened.
                          r"""evaluate|GroovyShell|GroovyClassLoader|Eval|ScriptEngineManager|URLClassLoader|URL|"""
                          r"""openStream|openConnection|toURL)(?![\w$])""")
GOES_ON = set("+-*/%.?:|&<>=!^~[({")  # a next line that starts so may go on with the value: a finding


def strings_blank(code: str, lang: str = "kotlin") -> str:
    """[code] with string text blanked (quotes kept, newlines kept), same length; a template's code (`${...}`, in a
    `"` or `\"\"\"` string) is kept as code, its own strings blanked, so a brace in either is counted rightly
    (re-verifier 1: `"${"}"}"`). Read as `_build_kinds` reads it, the same reading as `script_code` (re-verifier 5)."""
    kinds = _build_kinds(code, lang)
    return "".join(" " if k == 83 else ch for ch, k in zip(code, kinds))  # 83: S


def _pairs(blank: str) -> dict:
    """Each `(`, `[` or `{` in [blank] mapped to just past its closer, in one pass (re-verifier 2: a scan per
    `apply(` to the file's end was quadratic); an unclosed one maps to len(blank)."""
    out, stack = {}, []
    for i, c in enumerate(blank):
        if c in "([{":
            stack.append(i)
        elif c in ")]}" and stack:
            out[stack.pop()] = i + 1
    for i in stack:
        out[i] = len(blank)
    return out


def _close_at(blank: str, at: int, opener: str, closer: str, limit: int | None = None) -> int:
    """Just past the [closer] matching the [opener] at [at] in [blank], or [limit] (len(blank) by default); only the
    brackets are visited (re-verifier 5: a step per character was slow on many `apply<`)."""
    depth, limit = 0, len(blank) if limit is None else min(limit, len(blank))
    for m in re.compile(re.escape(opener) + "|" + re.escape(closer)).finditer(blank, at, limit):
        depth += 1 if m.group() == opener else -1
        if depth == 0:
            return m.end()
    return limit


def _argument(code: str, at: int, paren: bool, blank: str | None = None, pairs: dict | None = None) -> str:
    """The argument that starts at [at]: to its closing parenthesis or the next top-level `,` ([paren]: [at] is just
    past a `(`, or after a named argument's `=` or `:`), or to its line's end, a `;` or a block's `}` (Groovy's `from 'x'`).
    Quotes are skipped, so a `)` in a string ends nothing."""
    if blank is None:
        blank = strings_blank(code)
    pairs = _pairs(blank) if pairs is None else pairs
    i = at
    while i < len(blank):  # a nested bracket is jumped over whole, so each argument is read once
        c = blank[i]
        if c in "([{":
            i = pairs.get(i, len(blank))
            continue
        # An argument ends at its line too (round 4: Groovy's `apply from: 'a.gradle'` read on to the file's end);
        # a value cut over lines is then not a plain literal: a finding, fail closed.
        if c in ")]}\n" or c == "," and paren or c == ";" and not paren:
            return code[at:i]
        i += 1
    return code[at:]


def _apply_regions(code: str, blank: str, pairs: dict, given: list | None = None) -> list:
    """(start, end) of each `apply` statement in [code] (see APPLY_WORD), read on [blank]; a Groovy statement given a
    value, not named arguments, is added to [given]."""
    out, given = [], ([] if given is None else given)
    # Where each line's statement ends: its own end, or a later line's while it ends with `,`; worked out once, from
    # the last line back (re-verifier 3: a scan per `apply` over the lines after it was cubic).
    starts = [0] + [m.end() for m in re.finditer("\n", blank)]
    ends = [s - 1 for s in starts[1:]] + [len(blank)]
    continued = ends[:]
    for n in range(len(ends) - 2, -1, -1):
        text = blank[starts[n]:ends[n]].strip()
        # Round 4: a blank line (comments are blanked) passes on, so a `,` reaches through it.
        if text.endswith(",") or not text:
            continued[n] = continued[n + 1]

    def line_of(at: int) -> int:
        return bisect.bisect_right(starts, at) - 1
    # GROOVY_UNNAMED's matches found once, so each statement asks by bisection (liaison: a search per statement over
    # its region was quadratic).
    # Each match is short (`,` then `(`, `*` or `"`), so none hides another; a `"` key is one only if a `$` comes
    # before its closing quote or its line's end, read on an array built from the end in one pass.
    stop, after = [len(code)] * (len(code) + 1), len(code)
    for i in range(len(code) - 1, -1, -1):
        if code[i] in "\"\n$":
            after = i
        stop[i] = after
    # Every comma counts, in a string too (re-verifier 7: the string reader does not know Groovy's slashy strings, so a
    # comma it reads as text may be code): `k: "a, (b)"` is a false positive, accepted (fail closed).
    unnamed = [u.start() for u in GROOVY_UNNAMED.finditer(code)
               if u.group()[-1] != '"' or code[stop[u.end()]:stop[u.end()] + 1] == "$"]

    def unnamed_before(at: int, end: int) -> bool:
        i = bisect.bisect_left(unnamed, at)
        return i < len(unnamed) and unnamed[i] < end
    for m in APPLY_WORD.finditer(blank):
        k = m.end()
        while k < len(blank) and blank[k] in " \t\r\n":
            k += 1
        if k < len(blank) and blank[k] == "<":
            k = _close_at(blank, k, "<", ">", k + 200)  # a type argument, bounded (`<` is also less-than)
            while k < len(blank) and blank[k] in " \t\r\n":
                k += 1
        if k < len(blank) and blank[k] == "(":
            end = pairs[k]
            after = end
            while after < len(blank) and blank[after] in " \t\r\n":
                after += 1
            if after < len(blank) and blank[after] == "{":  # a trailing lambda
                end = pairs[after]
        elif k < len(blank) and blank[k] == "{":
            end = pairs[k]
        else:  # Groovy's statement: to its line's end, and on while a line ends with `,`
            end = continued[line_of(k)]
            if k < len(blank) and (blank[k].isalnum() or blank[k] in "_$\"'[*") and (
                    not GROOVY_NAMED.match(code, k) or unnamed_before(k, end)):
                given.append(m.start())  # `apply m`, `apply c`: a value given (re-verifier 5)
        out.append((m.start(), end))
    return out


def _innermost(blank: str) -> list:
    """For each place in [blank], the innermost bracket open there (`(`, `[`, `{`, or "" at the top), in one pass."""
    out, stack = [""] * (len(blank) + 1), []
    for i, c in enumerate(blank):
        out[i] = stack[-1] if stack else ""
        if c in "([{":
            stack.append(c)
        elif c in ")]}" and stack:
            stack.pop()
    out[len(blank)] = stack[-1] if stack else ""
    return out


def _local_value(code: str, blank: str, at: int, inner: list) -> bool:
    """Whether the `from` value that starts at [at] (on the line of its `from`) is one of the exact local forms (see
    APPLY_WORD), read on [blank] past the value."""
    m = LOCAL_SCRIPT.match(code, at)
    if not m:  # its blanks and literal are on one line (`_H`, LOCAL_LITERAL)
        return False
    end, n = m.end(), len(blank)
    if end == n or blank[end] in ",;)}":
        return True
    if blank[end] not in "\r\n":
        return False  # `"a" + x`, `"a".plus(x)`, `"a" as T`: a finding
    k = end
    while k < n and blank[k] in " \t\r\n":
        k += 1
    if k == n:
        return True
    if inner[at] in ("(", "["):  # newlines join lines inside brackets: only a close or the next argument may follow
        return blank[k] in ",)]"
    return blank[k] not in GOES_ON


def remote_script(code: str, lang: str = "kotlin") -> list:
    """What [code] (a build script, comments blanked: `script_code`) applies a script from, when the gate cannot read
    it (see APPLY_WORD): each such `from`, as written (its text on, blanks closed up)."""
    out, blank, applied = [], strings_blank(code, lang), set()
    pairs = _pairs(blank)
    inner = _innermost(blank)

    def shown(at: int) -> str:
        return " ".join(code[at:at + 360].split())[:120]
    # Whether each place is inside some `apply` statement, from the regions' starts and ends in one pass (regions nest;
    # re-verifier 2: a scan per region was quadratic).
    depth = [0] * (len(code) + 1)
    given = []
    for start, end in _apply_regions(code, blank, pairs, given):
        depth[start] += 1
        depth[end] -= 1
    inside = 0
    for i in range(len(code)):
        inside += depth[i]
        depth[i] = inside
    for f in FROM_WORD.finditer(code):
        if depth[f.start()] <= 0:
            continue
        applied.add(f.start())
        if blank[f.start()] == " ":  # string text: only a map's key, `"from" to x` or `"from": x`
            quote = code[f.start() - 1:f.start()]
            key = MAP_KEY.match(code, f.end())
            if not (quote in ("\"", "'") and key and code[f.end()] == quote):
                continue
            value_at, line = key.end(), code[f.start():key.end()]
        else:
            rest = FROM_REST.match(code, f.end())
            if not rest:
                out.append(shown(f.start()))  # a `from` the gate cannot read
                continue
            value_at, line = rest.end(), code[f.start():rest.end()]
        if "\n" in line or not _local_value(code, blank, value_at, inner):
            out.append(shown(f.start()))
    out += [shown(at) for at in given]
    # `apply` by another name (re-verifier 5; D-273: DYNAMIC_CALL); an import alias (`import ...apply as ap`) is a
    # Groovy statement given a value, above.
    out += [shown(h.start()) for h in DYNAMIC_CALL.finditer(blank)]
    covered = 0  # the end of the last argument read: a `from(` inside it is read with it (re-verifier 5: one pass)
    for f in FROM_CALL.finditer(code):
        if f.start() in applied or blank[f.start()] == " " or f.start() < covered:
            continue
        if f.group(1):  # its whole argument, to its closing parenthesis, over lines (re-verifier 5)
            covered = pairs.get(f.end() - 1, len(code))
            arg = code[f.end():covered]
        else:  # Groovy's `from 'x'`: to its line's end, a later `from` in it read with it (re-verifier 5: quadratic)
            arg = _argument(code, f.end(), False, blank, pairs)
            covered = f.end() + len(arg)
        if SCHEME.search(LITERAL_JOIN.sub("", decoded(arg))):
            out.append(shown(f.start()))
    return list(dict.fromkeys(out))


def library_file_problems(paths: list) -> list:
    """A library file tracked in the repo, other than Gradle's wrapper (D-243)."""
    return [f"library file in the repo, outside the approved catalogue: {r}" for r in paths
            if LIBRARY_FILE.search(r) and r != WRAPPER]


# Re-verify (N1): the app's Kotlin reaches a platform API only by a closed list. A Kotlin file in a `platform.*` package
# calls that package's functions with no import, so the app's own Kotlin must be in the app's package; and every
# `platform.<module>.<name>` it names (an import, aliased or not, a qualified call, a reference) must be one of these,
# the names iosMain uses today. A wildcard is never one. A name added here is a gate change, reviewed (D-316).
APP_PACKAGE = "com.starucation"
IOS_PLATFORM_NAMES = frozenset({
    "CoreCrypto.CC_SHA256", "CoreCrypto.CC_SHA256_DIGEST_LENGTH",
    "Foundation.NSDate", "Foundation.NSRecursiveLock", "Foundation.NSTimeZone", "Foundation.NSURLComponents",
    "Foundation.dateWithTimeIntervalSince1970", "Foundation.localTimeZone", "Foundation.timeIntervalSince1970",
    "Foundation.timeZoneWithName",
    # I10-0b (D-371): Foundation's exact-case list of zone names, so a case variant is refused as java.time refuses it
    "Foundation.knownTimeZoneNames",
    # I5c (D-323): the Darwin session that keeps nothing (no cache, cookie or credential)
    "Foundation.NSURLSessionConfiguration", "Foundation.NSURLRequestReloadIgnoringLocalCacheData",
    "Security.SecRandomCopyBytes", "Security.errSecSuccess", "Security.kSecRandomDefault",
})
# D-345 (I8a): names one Kotlin file alone may use. The bundled demo dataset is read from the app's own bundle in
# DemoBundle.kt, by its one fixed name: these Foundation names pass there and nowhere else, and that file's look-up
# must be exactly IOS_DEMO_LOOKUP, once, with exactly one read (IOS_DEMO_READ) of the path it gives.
IOS_DEMO_FILE = "shared/src/iosMain/kotlin/com/starucation/core/ios/DemoBundle.kt"
# I6 (D-325, the liaison's G8): the config store's home and its backup exclusion, in IosConfigStore.kt alone. The store
# keeps public config only (no school or personal data), as Android's does. Its one home is IOS_CONFIG_HOME, once, and
# every path it builds starts from that root (IOS_CONFIG_PATH_BASES), so it writes nowhere else.
IOS_CONFIG_STORE_FILE = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosConfigStore.kt"
# I10b (D-373, G13 attempt 2): the school's first weekday is the app's own CLDR 49 table, so Foundation's calendar and
# locale have no home in the app's Kotlin; SchoolWeek.ios.kt is gone, and WEEK_NAMES below fails any use.
IOS_WEEK_FILE = "shared/src/iosMain/kotlin/com/starucation/core/platform/SchoolWeek.ios.kt"
IOS_PLATFORM_FILE_NAMES = {IOS_DEMO_FILE: frozenset({
    "Foundation.NSBundle", "Foundation.NSString", "Foundation.NSUTF8StringEncoding", "Foundation.stringWithContentsOfFile"}),
    IOS_CONFIG_STORE_FILE: frozenset({"Foundation.NSHomeDirectory", "Foundation.NSURL", "Foundation.NSURLIsExcludedFromBackupKey",
                                      "Foundation.NSNumber", "posix.open", "posix.O_WRONLY", "posix.fsync", "posix.close"})}
# The #270 review (C-L1, C-L3): the whole store, as written (comments blanked, whitespace collapsed), as SecureStore.swift
# is pinned, so no path, write or name can be added anywhere in it; a change to the store is a change here, reviewed.
IOS_CONFIG_STORE_SOURCE = (
    'package com.starucation.core.ios import com.starucation.core.platform.platformLock import '
    'com.starucation.core.update.ConfigStore import com.starucation.core.update.ConfigVersion import '
    'com.starucation.core.update.StoredConfig import com.starucation.core.update.UpdaterState import '
    'kotlinx.cinterop.ExperimentalForeignApi import kotlinx.io.buffered import kotlinx.io.files.Path '
    'import kotlinx.io.files.SystemFileSystem import kotlinx.io.readString import kotlinx.io.writeString '
    'import platform.Foundation.NSHomeDirectory import platform.Foundation.NSNumber import '
    'platform.Foundation.NSURL import platform.Foundation.NSURLIsExcludedFromBackupKey import '
    'platform.posix.O_WRONLY import platform.posix.close import platform.posix.fsync import '
    'platform.posix.open class IosConfigStore internal constructor(private val root: Path) : ConfigStore '
    '{ private val pointer = Path(root, "current") private val previousPointer = Path(root, "previous") '
    'private val stateFile = Path(root, "state") private val lock = platformLock() private var '
    'currentRead = false private var currentKept: StoredConfig? = null private var stateKept: '
    'UpdaterState? = null init { SystemFileSystem.createDirectories(root) excludeFromBackup() } override '
    'fun current(): StoredConfig? = lock.withLock { if (!currentRead) { currentKept = '
    'read(generation(pointer)) currentRead = true } currentKept } override fun commit(config: '
    'StoredConfig) = lock.withLock { val old = generation(pointer) val next = freshGeneration() '
    'SystemFileSystem.createDirectories(next) write(Path(next, "config.json"), config.payloadText) '
    'config.demoText?.let { write(Path(next, "demo.json"), it) } write(Path(next, "meta"), '
    '"${config.version.epoch}\\n${config.version.seq}\\n") if (old != null) replace(previousPointer, '
    'old.name) replace(pointer, next.name) val keep = setOf(next.name, old?.name) '
    'SystemFileSystem.list(root).filter { isFolder(it) && it.name !in keep }.forEach(::deleteFolder) '
    'currentRead = false } override fun rollback(): ConfigVersion? = lock.withLock { val cur = '
    'generation(pointer) ?: return@withLock null val removed = read(cur)?.version val prev = '
    'generation(previousPointer) if (prev == null) { SystemFileSystem.delete(pointer, mustExist = false) '
    '} else { replace(pointer, prev.name) SystemFileSystem.delete(previousPointer, mustExist = false) } '
    'deleteFolder(cur) currentRead = false removed } override val state: UpdaterState get() = '
    'lock.withLock { stateKept ?: readState().also { stateKept = it } } override fun updateState(change: '
    '(UpdaterState) -> UpdaterState) = lock.withLock { val value = change(state) stateKept = null '
    'replace( stateFile, "${value.lastSuccessMillis ?: ""}\\n${value.etag.orEmpty().replace("\\n", '
    '"")}\\n${value.awaitingCleanStart}\\n" + '
    '"${value.failedStarts}\\n${value.blocked.joinToString(",")}\\n${value.highest ?: ""}\\n", synced = '
    'true, ) } @OptIn(ExperimentalForeignApi::class) internal fun excludedFromBackup(): Boolean = '
    '(NSURL.fileURLWithPath(root.toString()).resourceValuesForKeys(listOf(NSURLIsExcludedFromBackupKey), '
    'error = null) ?.get(NSURLIsExcludedFromBackupKey) as? NSNumber)?.boolValue == true '
    '@OptIn(ExperimentalForeignApi::class) private fun excludeFromBackup() { '
    'NSURL.fileURLWithPath(root.toString()).setResourceValue(true, forKey = NSURLIsExcludedFromBackupKey, '
    'error = null) } private fun generation(p: Path): Path? = try { if (!SystemFileSystem.exists(p)) null '
    'else slot(readText(p).trim()) } catch (ignored: Exception) { null } private fun slot(name: String): '
    'Path? = when (name) { "a" -> Path(root, "a") "b" -> Path(root, "b") "c" -> Path(root, "c") else -> '
    'null } private fun read(gen: Path?): StoredConfig? = try { if (gen == null) { null } else { val meta '
    '= readText(Path(gen, "meta")).lines() val demoFile = Path(gen, "demo.json") val demo = if '
    '(SystemFileSystem.exists(demoFile)) readText(demoFile) else null '
    'StoredConfig(ConfigVersion(meta[0].toLong(), meta[1].toLong()), readText(Path(gen, "config.json")), '
    'demo) } } catch (ignored: Exception) { null } private fun readState(): UpdaterState { val kept = try '
    '{ val l = readText(stateFile).lines() UpdaterState( lastSuccessMillis = l[0].toLongOrNull(), etag = '
    'l[1].ifEmpty { null }, awaitingCleanStart = l[2].toBoolean(), failedStarts = l[3].toInt(), blocked = '
    "l.getOrNull(4).orEmpty().split(',').filter { '.' in it }.map(::version).toSet(), highest = "
    "l.getOrNull(5)?.takeIf { '.' in it }?.let(::version), ) } catch (ignored: Exception) { "
    'UpdaterState() } val slots = listOf("a", "b", "c").mapNotNull { name -> read(slot(name))?.version } '
    'return kept.copy(highest = (slots + listOfNotNull(kept.highest)).maxOrNull()) } private fun '
    "version(text: String) = ConfigVersion(text.substringBefore('.').toLong(), "
    "text.substringAfter('.').toLong()) private fun freshGeneration(): Path { val held = "
    'setOf(generation(pointer)?.name, generation(previousPointer)?.name) val next = listOf("a", "b", '
    '"c").first { it !in held }.let { checkNotNull(slot(it)) } if (SystemFileSystem.exists(next)) '
    'deleteFolder(next) return next } private fun isFolder(p: Path) = '
    'SystemFileSystem.metadataOrNull(p)?.isDirectory == true private fun deleteFolder(folder: Path) { '
    'SystemFileSystem.list(folder).forEach { SystemFileSystem.delete(it, mustExist = false) } '
    'SystemFileSystem.delete(folder, mustExist = false) } private fun readText(p: Path): String { val '
    'source = SystemFileSystem.source(p).buffered() try { return source.readString() } finally { '
    'source.close() } } private fun write(target: Path, text: String) { val sink = '
    'SystemFileSystem.sink(target).buffered() try { sink.writeString(text) sink.flush() } finally { '
    'sink.close() } } @OptIn(ExperimentalForeignApi::class) private fun sync(file: Path) { val fd = '
    'open(file.toString(), O_WRONLY) if (fd < 0) return fsync(fd) close(fd) } private fun replace(target: '
    'Path, text: String, synced: Boolean = false) { val tmp = Path(root, target.name + ".tmp") write(tmp, '
    'text) if (synced) sync(tmp) SystemFileSystem.atomicMove(tmp, target) } companion object { fun '
    'inApplicationSupport(): IosConfigStore = IosConfigStore(Path(NSHomeDirectory(), "Library", '
    '"Application Support", "config")) } }'
)
IOS_CONFIG_HOME = 'IosConfigStore(Path(NSHomeDirectory(), "Library", "Application Support", "config"))'
IOS_CONFIG_PATH_BASES = frozenset({"root", "next", "gen"})
IOS_DEMO_LOOKUP = 'NSBundle.mainBundle.pathForResource("demo-v1", ofType = "json")'
IOS_DEMO_READ = "NSString.stringWithContentsOfFile(path, encoding = NSUTF8StringEncoding, error = null)"


def _kotlin_flat(code: str) -> str:
    return re.sub(r"\s+", " ", code).strip()


# The I8a review (M1, M2): DemoBundle.kt's code, comments blanked and spaces folded, is exactly this, so the path read
# is the look-up's and nothing else is declared there (no typealias carries a Foundation type to another file).
IOS_DEMO_CODE = _kotlin_flat(f"""
package com.starucation.core.ios
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSBundle
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.stringWithContentsOfFile
@OptIn(ExperimentalForeignApi::class)
fun bundledDemoText(): String? {{
    val path = {IOS_DEMO_LOOKUP} ?: return null
    return {IOS_DEMO_READ}
}}
""")
# In every other iOS or native Kotlin file of the app, the bundle and the file reads are not named at all.
IOS_BUNDLE_NAMES = re.compile(
    r"(?<![\w$])(NSBundle|CFBundle\w*|mainBundle|pathForResource|URLForResource|pathsForResources\w*|URLsForResources\w*|"
    r"resourcePath|resourceURL|bundlePath|bundleURL|bundleWithPath|bundleWithURL|bundleWithIdentifier|allBundles|"
    r"allFrameworks|\w*[Cc]ontentsOf\w*|NSFileManager|NSFileHandle|NSInputStream|fopen|bundledDemoText)(?![\w$])")


def kotlin_demo_read_problems(r: str, code: str) -> list:
    """D-345: DemoBundle.kt ([code]: comments blanked, strings kept) is exactly IOS_DEMO_CODE, so the bundle is read by
    its one fixed name and that path only; every other iOS or native Kotlin file of the app names no bundle and reads no
    file (`bundledDemoText` is called from Swift alone)."""
    if r == IOS_DEMO_FILE:
        if _kotlin_flat(code) != IOS_DEMO_CODE:
            return [f"{r}: the demo dataset is read only as {IOS_DEMO_LOOKUP} and {IOS_DEMO_READ}, in the file's one fixed "
                    f"text (D-345)"]
        return []
    if re.search(r"/src/(?:ios|apple|native|darwin|macos|watchos|tvos)\w*/", r):
        return [f"{r}:{code.count(chr(10), 0, m.start()) + 1}: the app's bundle or a file read outside DemoBundle.kt: "
                f"{m.group(1)} (D-345)" for m in IOS_BUNDLE_NAMES.finditer(code)]
    return []


# I6 (D-325): kotlinx-io's file API, by any name, in the shared and Apple main code only in the config store (the
# tests, which never ship, may use it); in the store, one home (IOS_CONFIG_HOME, the one NSHomeDirectory) and every
# Path from its root. Android's own Kotlin (Compose's drawing Path among it) is read by its own rules.
KOTLIN_FILE_API = re.compile(r"(?<![\w$])(SystemFileSystem|SystemTemporaryDirectory|FileSystem|Path)(?![\w$])|"
                             r"kotlinx\s*\.\s*io\s*\.\s*files")


def kotlin_config_store_problems(r: str, code: str) -> list:
    """D-325: [r]'s Kotlin ([code]: comments blanked, strings kept, backticks unwrapped)."""
    if r == IOS_CONFIG_STORE_FILE:
        out = []
        flat = _kotlin_flat(code)
        if flat != IOS_CONFIG_STORE_SOURCE:
            at = next((k for k, (x, y) in enumerate(zip(flat, IOS_CONFIG_STORE_SOURCE)) if x != y), min(len(flat), len(IOS_CONFIG_STORE_SOURCE)))
            out.append(f"{r}: the config store must be, as pinned, the whole file; it differs at: {flat[max(0, at - 30):at + 40]!r} (D-325)")
        body = re.sub(r"(?m)^\s*import\s.*$", "", code)
        if flat.count(IOS_CONFIG_HOME) != 1 or len(re.findall(r"(?<![\w$])NSHomeDirectory(?![\w$])", body)) != 1:
            out.append(f"{r}: the config store's one home is {IOS_CONFIG_HOME}, once (D-325)")
        if "SystemTemporaryDirectory" in code:
            out.append(f"{r}: the config store writes in its home alone, never the temporary folder (D-325)")
        for m in re.finditer(r"(?<![\w$.])Path\s*\(\s*([^,()]*(?:\(\))?)\s*[,)]", code):
            base = m.group(1).strip()
            if base not in IOS_CONFIG_PATH_BASES and base != "NSHomeDirectory()":
                out.append(f"{r}:{code.count(chr(10), 0, m.start()) + 1}: a path not from the store's root: Path({base}, ...) (D-325)")
        return out
    if re.search(r"/src/(?:common|ios|apple|native|darwin|macos|watchos|tvos)\w*Main/", r):  # shared and Apple code
        return [f"{r}:{code.count(chr(10), 0, m.start()) + 1}: a file API outside the config store: {m.group(0)} (D-325)"
                for m in KOTLIN_FILE_API.finditer(code)]
    return []


# `package` is a hard keyword, so every one in code (comments and strings blanked) is the header, wherever it stands:
# after a file annotation on its line too (`@file:Suppress("x") package platform.posix`, re-verify 2, F1).
KOTLIN_PACKAGE = re.compile(r"(?<![\w.$])package\s+(\w+(?:\s*\.\s*\w+)*)")
PLATFORM_REF = re.compile(r"(?<![\w.$])platform\s*\.\s*(\w+)\s*(?:\.|::)\s*(\w+|\*)")


# D-323 (#263 review M1b, M2; re-check N-M1, N-L1): the Darwin engine is reached only through the factory whose session
# keeps nothing, as written here (comments blanked, whitespace collapsed); the platform transport only through
# StarCoreBridge's transport(); and a Ktor client only through KtorTransport's own. In commonMain and in every Apple or
# native main set of every module (iosMain, appleMain, nativeMain, iosArm64Main, ...: any `<set>Main` but android and
# jvm), `Darwin`, `KtorTransport` and `HttpClient` as names (backticks unwrapped; `DarwinClientEngineConfig`,
# `HttpClientEngine` and `HttpClientConfig` are other names) stand only at these places: the bridge's two imports,
# `Darwin.create` in the pinned factory and `KtorTransport(` in transport(); KtorTransport.kt's import of HttpClient, its
# class header and its `HttpClient(engine)`. So no zero-argument `HttpClient()` (on iOS Ktor picks Darwin from its engine
# registry, with the default session) and no second `KtorTransport(` whose `configure` could turn redirects back on, in
# common code. An alias, a typealias, a reference, a second engine or a client of its own fails. (The bridge and
# KtorTransport.kt are read from the tree by D323DarwinSessionTest, so their loss fails there; the gate also runs on
# trees with no iOS code.) D-324 (the liaison's G8 on N-L1's Android side): Android's main sets too (a module's src/main
# and androidMain): there `KtorTransport` stands only at AppGraph's import and its `val transport = KtorTransport(OkHttp)`,
# as its whole line, so no `configure` turns redirects back on there either.
DARWIN_FILE = "shared/src/iosMain/kotlin/com/starucation/core/ios/StarCoreBridge.kt"
KTOR_FILE = "shared/src/commonMain/kotlin/com/starucation/core/net/ktor/KtorTransport.kt"
KEEP_NOTHING_DARWIN = (
    "internal object KeepNothingDarwin : HttpClientEngineFactory<DarwinClientEngineConfig> { "
    "override fun create(block: DarwinClientEngineConfig.() -> Unit): HttpClientEngine = Darwin.create { "
    "block() configureSession(keepNothing) } "
    "internal val keepNothing: platform.Foundation.NSURLSessionConfiguration.() -> Unit = { "
    "setURLCache(null) setRequestCachePolicy(platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData) "
    "setHTTPCookieStorage(null) setHTTPShouldSetCookies(false) setURLCredentialStorage(null) } }")
DARWIN_CREATE = "HttpClientEngine = Darwin.create {"
# D-339: the transport is the held one while requests are held; KtorTransport stands only inside this when
DARWIN_TRANSPORT = ("fun transport(): HttpTransport = when (IOS_REQUESTS_ALLOWED) { true -> KtorTransport(KeepNothingDarwin); "
                    "false -> HeldTransport }")
DARWIN_IMPORTS = frozenset({"import io.ktor.client.engine.darwin.Darwin", "import com.starucation.core.net.ktor.KtorTransport"})
KTOR_CLASS = "class KtorTransport(engine: HttpClientEngineFactory<*>, configure: HttpClientConfig<*>.() -> Unit = {}) : HttpTransport {"
KTOR_CLIENT = "private val client = HttpClient(engine) {"
ANDROID_GRAPH = "androidApp/src/main/java/com/starucation/app/AppGraph.kt"
ANDROID_TRANSPORT = "val transport = KtorTransport(OkHttp)"
# file: (the import lines it may hold, (pin, name) pairs: the one place each name may stand in that pin)
CONFINED_PLACES = {
    DARWIN_FILE: (DARWIN_IMPORTS, ((DARWIN_CREATE, "Darwin"), (DARWIN_TRANSPORT, "KtorTransport"))),
    KTOR_FILE: (frozenset({"import io.ktor.client.HttpClient"}), ((KTOR_CLASS, "KtorTransport"), (KTOR_CLIENT, "HttpClient"))),
    ANDROID_GRAPH: (frozenset({"import com.starucation.core.net.ktor.KtorTransport"}), ((ANDROID_TRANSPORT, "KtorTransport"),)),
}
# #263 re-check (P-L1): what may follow a pin that stands alone, an allowlist: the end of its object, or the start of the
# next declaration as the bridge has them (an annotation only `@Throws(...)` before `fun`), so no block, labelled
# (`x@{`) or annotated (`@Deprecated("x") {`), and no continuation can pass the transport its own `configure`.
# P-L2: the modifiers are soft keywords, so Kotlin takes them as labels too (`private@{`); each must be followed by blank.
PIN_NEXT = re.compile(r"\}|(?:fun|val|var|internal|private|public|override)(?=\s)"
                      r"|@Throws\(\s*\w+::class\s*\)\s*(?:fun|internal|private|public|override)(?=\s)")
DARWIN_NAME = re.compile(r"(?<![\w$])(?:Darwin|KtorTransport|HttpClient)(?![\w$])")
CONFINED_MAIN_SET = re.compile(r"^[^/]+/src/(?:main/|androidMain/|(?!(?:android|jvm)Main/)\w+Main/)")


def darwin_confinement_problems(files: list) -> list:
    """[files]: (path, text with comments and strings blanked, backticks unwrapped) of commonMain and every Apple or
    native main set."""
    out = []
    for r, plain in files:
        allowed = set()
        imports, pins = CONFINED_PLACES.get(r, (frozenset(), ()))
        if r == DARWIN_FILE and " ".join(plain.split()).count(KEEP_NOTHING_DARWIN) != 1:
            out.append(f"{r}: KeepNothingDarwin is not exactly the pinned factory, its session keeping nothing (D-323)")
        for pin, name in pins:
            if plain.count(pin) != 1:
                continue
            at = plain.index(pin)
            # the pin is its whole line, and the next code neither continues the expression nor passes a block: so no
            # `{ followRedirects = true }` after transport()'s KtorTransport(KeepNothingDarwin), on its line or the next
            line_start = plain.rfind("\n", 0, at) + 1
            line_end = plain.find("\n", at + len(pin))
            rest = plain[at + len(pin):len(plain) if line_end < 0 else line_end].strip()
            after = plain[at + len(pin):].lstrip()
            if not pin.endswith("{") and (plain[line_start:at].strip() or rest or after and not PIN_NEXT.match(after)):
                continue  # a pin that opens a block is part of a longer pinned body or the class's own; the others stand alone
            allowed.add(at + pin.index(name))
        for m in DARWIN_NAME.finditer(plain):
            line_start = plain.rfind("\n", 0, m.start()) + 1
            line_end = plain.find("\n", m.end())
            line_text = plain[line_start:len(plain) if line_end < 0 else line_end].strip()
            if m.start() in allowed or line_text in imports:
                continue
            line = plain.count("\n", 0, m.start()) + 1
            out.append(f"{r}:{line}: {m.group(0)} outside KeepNothingDarwin, transport(), AppGraph's transport and KtorTransport's own client: an "
                       f"engine or client that may keep answers, cookies or credentials, or follow redirects (D-323)")
    return out


# PR review (the liaison's closed lists): the suppressions the app's Kotlin may name, those the tree uses today. Any other
# fails, so an INVISIBLE_* or *_ERROR suppression (which opens kotlin.native.internal) never compiles in quietly; each
# argument must be one plain string from this list (a constant, a template or a join fails), and `Suppress` is only ever
# an annotation's name with its arguments (an import or typealias of it fails). `external` declarations fail.
ALLOWED_SUPPRESSIONS = frozenset({"CyclomaticComplexMethod", "DEPRECATION", "FunctionName", "LongParameterList",
                                  "NestedBlockDepth", "ReturnCount", "TooGenericExceptionCaught", "UNCHECKED_CAST",
                                  "UNUSED_VARIABLE"})
SUPPRESS = re.compile(r"(?<![\w$])Suppress(?![\w$])")
# `external`, a soft keyword: every one in code, read against the closed list of places it may be a name (D-318).
EXTERNAL_WORD = re.compile(r"(?<![\w.$])external(?![\w$])")


# D-318 (G2): where tracked Kotlin may stand: a module's src/, a build script at the root or a module's root, and the two
# local test-runner files (scripts/local-core, docs/RUNBOOK.md), which never ship. Anywhere else fails closed.
KOTLIN_TOOLING = frozenset({"scripts/local-core/TestRunner.kt", "scripts/local-core/kotlin-test-shim.kt"})


def kotlin_place_ok(r: str, modules) -> bool:
    if r in KOTLIN_TOOLING or r.endswith(".gradle.kts"):  # a build script, read by the build-file rules
        return True
    return any(r.startswith(m + "/src/") and r.endswith(".kt") or r == m + "/build.gradle.kts" for m in modules)


def suppression_problems(r: str, code: str, plain: str) -> list:
    """[code]: comments blanked, backticks unwrapped, strings kept; [plain]: the same with strings blanked."""
    code, plain = code.replace("\r\n", "\n").replace("\r", "\n"), plain.replace("\r\n", "\n").replace("\r", "\n")
    out = []
    for m in SUPPRESS.finditer(plain):
        line = plain.count("\n", 0, m.start()) + 1
        k = m.end()
        while k < len(plain) and plain[k].isspace():
            k += 1
        if k >= len(plain) or plain[k] != "(":
            out.append(f"{r}:{line}: Suppress named outside an annotation's arguments (D-316)")
            continue
        depth, end = 0, k
        while end < len(plain):
            depth += {"(": 1, ")": -1}.get(plain[end], 0)
            if depth == 0:
                break
            end += 1
        args = [a.strip() for a in code[k + 1:end].split(",")]
        for a in args:
            if not a:
                continue
            name = re.fullmatch(r'"(\w+)"', a)
            if not name or name.group(1) not in ALLOWED_SUPPRESSIONS:
                out.append(f"{r}:{line}: a suppression outside the closed list: {a} (D-316)")
    for m in EXTERNAL_WORD.finditer(plain):
        # D-318 (G1, by the stopping rule a closed list after the re-verify of round 2): every `external` in code fails,
        # whatever follows it, but where it can only be a name, read on its own line: after `=`, `return`, `throw`, `in`,
        # `is` or `as` (only an expression stands there), after a declaration's keyword (its name), or followed on the
        # line by `(`, `)`, `]`, `,`, `.`, `:`, `=`, `?`, `!`, `;` or `}` (no modifier is). A bare `return` at a line's
        # end lets a declaration follow on the next line, so each line is read alone. The tree has no `external` name.
        line_start = plain.rfind("\n", 0, m.start()) + 1
        line_end = plain.find("\n", m.end())
        before = plain[line_start:m.start()].rstrip()
        after = plain[m.end():len(plain) if line_end < 0 else line_end].lstrip()
        if before and (before[-1] in "=|&" or re.search(r"(?<![\w.$])(?:return|throw|in|is|as|fun|val|var|class|object|"
                                                     r"interface|typealias)$", before)) \
                or after[:1] and after[0] in "()],.:=?!;}|&" or after.startswith("->"):  # #256 review (K3): `||`, `&&`, `->`
            continue
        line = plain.count("\n", 0, m.start()) + 1
        out.append(f"{r}:{line}: an external declaration binds code no gate reads (D-316)")
    return out


def kotlin_platform_problems(r: str, plain: str) -> list:
    """The app's Kotlin file [r] ([plain]: comments and strings blanked, backticks removed): its package, and every
    platform name it uses against the closed list (D-316, re-verify N1)."""
    out = []
    # The default package reaches no platform API without writing its name, so it passes; any other package fails.
    for m in KOTLIN_PACKAGE.finditer(plain):
        package = "".join(m.group(1).split())
        if package != APP_PACKAGE and not package.startswith(APP_PACKAGE + "."):
            out.append(f"{r}: the app's Kotlin must be in the app's package ({APP_PACKAGE}), not {package} (D-316)")
    for m in PLATFORM_REF.finditer(plain):
        name = f"{m.group(1)}.{m.group(2)}"
        if name not in IOS_PLATFORM_NAMES and name not in IOS_PLATFORM_FILE_NAMES.get(r, ()):
            line = plain.count("\n", 0, m.start()) + 1
            out.append(f"{r}:{line}: platform API outside the closed list: platform.{name} (D-316)")
    return out


# D-319 (I4c's first commit; the liaison's G8): the app's Swift (not its tests) names only what this closed list holds:
# Swift's reserved words and two attributes, the SwiftUI and StarCore names the app uses today, and the names the
# app's own Swift declares. Any other name fails until a decision adds it with its review, so an API no denylist
# names stays out. The denylists above stay beside it. A test pins the API list to what the app uses.
SWIFT_KEYWORDS = frozenset("""
    associatedtype class deinit enum extension fileprivate func import init inout internal let operator private
    precedencegroup protocol public rethrows static struct subscript typealias var break case catch continue default
    defer do else fallthrough for guard if in repeat return throw switch where while as false is nil self Self super
    throws true try _
""".split())  # #257 (the denylist move): Swift's reserved words only; a contextual one (`open`, `get`, `some`, ...) can
# name a value (`let o = open`), so it is a name of the closed list below, added when the app uses it
# The app's enums declared CaseIterable, whose `allCases` Swift makes (R2's M1 on #276, D-348): a test holds the list
# to the tree's declarations.
SWIFT_CASE_ITERABLE = frozenset({"StarCountKey", "StarLanguage", "StarStoreEntry", "StarStoreName", "StarWordKey"})

SWIFT_ALLOWED_API = frozenset({
    # D-374: the calendar (I10c), the shared core's frame and the shell's readings
    "CalendarCard", "CalendarChildChip", "CalendarDayLine", "CalendarFrame", "CalendarMonthBar", "calendar", "canGoBack", "collector", "monthBar", "states",
    "canGoOn", "cardKey", "dateText", "dayKey", "days", "isToday", "kindWords", "leftToRight", "lineParts",
    "monthNameWords", "noteText", "partWords", "quiet", "refreshCalendar", "relationText", "separator", "showMonthStep",
    "showsFamilyCalendar", "stateWords", "tail", "titleWords", "truncated", "weekdayIndex", "whoseText",
    # D-373: the timetable (I10b), the shared core's frame, the shell's two readings and Kotlin's Int as Swift sees it
    "Int32", "asRefusal", "keptReading", "loadedTime", "mayRetry", "problemWords", "TimetableChildChip", "TimetableDayChip", "TimetableFrame", "TimetableFrameKt", "TimetableLessonLine",
    "TimetableSlot", "childChips", "childId", "chosenChild", "chosenDay", "classText", "dayChips", "endText", "isBreak",
    "barModules", "isPicked", "isoDay", "labelText", "nameIndex", "nameText", "noLessons", "periodHeading", "periodId", "published",
    "periodSlots", "refreshTimetable", "startText", "termText", "timetable",
    # D-357: set-up, the recovery codes and the new password (I8b2b)
    "CodesParts", "NSCoder", "PasswordParts", "SetupParts", "UIView", "backStartsAgain", "codes", "codesKept", "codesParts", "groupedKey", "override", "passwordParts", "rejected", "required", "setupCodeReady", "setupParts", "signInAgain",
    # D-372: Announcements (I10a), the shared core's frame and the shell's two readings
    "AnnouncementLine", "AnnouncementsFrame", "announcements", "byLine", "cards", "keptIsRefusal", "keptProblem",
    "keptRetries", "keptTime", "pinned", "refreshAnnouncements", "titleText",
    # D-356: Sign in and the two-step code wired, behind the hold (I8b2b)
    "OnboardingFrameKt", "TwoStepParts", "busy", "filledIn", "most", "offersSignIn", "twoStepParts", "typedUpTo", "withinCap", "wrongCode",
    # D-355: Sign in, drawn and inert (I8b2b)
    "SignInParts", "againNotice", "element", "errors", "signInParts",
    # D-354: the onboarding pages that send nothing (I8b2a)
    "OnboardingFrame", "OnboardingPage", "backToSignIn", "backToWelcome", "challengeEnded", "offersDemo", "onboarding", "page", "pageBody", "pageTitle", "startAgain", "translateBy", "version", "welcome",
    # D-353: the Appearance sheet (I9c2b)
    "AccountKeyHashes", "DisplaySizeLine", "DisplaySizesKt", "DynamicTypeSize", "EnvironmentKey", "EnvironmentValues", "PresentationDetent", "_looks", "accessibility1", "accessibility2", "accessibility3", "accessibility4", "accessibility5", "displaySizeKey", "displaySizeNameOf", "dynamicTypeSize", "keptLines", "keptText", "large", "light", "newValue", "parseDisplaySizes", "personKey", "pickedSize", "preferredColorScheme", "presentationDetents", "rewriteDisplaySizes", "sheet", "small", "writeDisplaySizes", "xLarge", "xSmall", "xxLarge", "xxxLarge",
    # D-352: the kit choices and the family tile (I9c2a)
    "Capsule", "ViewThatFits", "_twoLines", "ignore", "indices", "lineLimit", "minimumScaleFactor", "resizable", "scaledToFit", "strokeBorder", "topLeading",
    # D-351: More > Language (I9c1)
    "DemoSchoolRow", "LanguagePickKt", "LanguagePickOutcome", "LanguageRow", "ObservedObject", "_hold", "demoLanguageTag", "followPhoneInDemo", "inDemo", "keptLanguage", "keptTag", "languagePick", "languageRows", "languageSummaryKey", "pickTag", "schoolTag", "showingTag", "storedTag", "usedTag", "wordKey",
    # Swift's contextual keywords the app uses
    "some", "set", "weak",
    # the Swift standard library (D-340, D-341: the tokens' numbers, the components' values and the toast's wait)
    "Bool", "CGFloat", "Double", "Int", "String", "Task", "Void", "hasPrefix", "identifier", "isEmpty", "max", "min",
    "nanoseconds", "sleep", "toggle", "wrappedValue",
    # SwiftUI and UIKit (D-340: the tokens, the type scale and the shell; D-341: the components)
    "App", "Array", "AttributeName", "Binding", "Button", "ButtonStyle", "CGPoint", "CGRect", "Canvas", "Circle",
    "Color", "ColorScheme", "Configuration", "Content", "Context", "Environment", "FocusState", "Font", "ForEach",
    "GeneralCategory", "GraphicsContext", "Group", "HStack", "Identifier", "Image", "LayoutDirection", "Locale",
    "Module", "NSObject", "NSRange", "NSString", "Notification", "ObservableObject", "Path", "Published",
    "Rectangle", "RoundedRectangle", "ScaledMetric", "Scene", "ScrollView", "Spacer", "State", "StateObject",
    "StrokeStyle", "Text", "TextField", "TextStyle", "UIAccessibility", "UIColor", "UIFont", "UIFontDescriptor",
    "UIFontMetrics", "UIMenu", "UIMenuElement", "UITextContentType", "UITextField", "UITextFieldDelegate",
    "UIViewRepresentable", "Unicode", "VStack", "View", "ViewBuilder", "ViewModifier", "Weight", "WindowGroup",
    "ZStack", "_held", "_scale", "accessibilityAddTraits", "accessibilityElement", "accessibilityHidden",
    "accessibilityLabel", "active", "addLine", "addQuadCurve", "addingAttributes",
    "adjustsFontForContentSizeCategory", "alert", "alignment", "announcement", "append", "argument", "async",
    "autocapitalizationType", "autocorrectionDisabled", "autocorrectionType", "await", "background",
    "beginningOfDocument", "blue", "bold", "bottom", "buttonStyle", "callout", "cancel", "caption", "center",
    "closeSubpath", "color", "colorScheme", "combine", "contains", "contentShape", "control", "coordinator",
    "cornerRadius", "custom", "dark", "defaultLow", "delegate", "descriptor", "destructive", "disabled", "ellipseIn",
    "end", "enumerated", "environment", "escaping", "fill", "filter", "final", "first", "fixedSize", "focused",
    "font", "footnote", "forTextStyle", "foregroundColor", "frame", "from", "generalCategory", "green", "headline",
    "heavy", "height", "horizontal", "iOS", "ignoresSafeArea", "infinity", "insertText", "intValue", "isButton",
    "isEnabled", "isHeader", "isPresented", "isPressed", "isSecureTextEntry", "isSelected", "isStaticText", "label",
    "largeTitle", "layoutDirection", "leading", "leftToRight", "length", "lineCap", "lineHeight", "lineSpacing",
    "lineWidth", "locale", "location", "lowercaseLetter", "maxHeight", "maxWidth", "medium", "minHeight",
    "minLength", "minWidth", "modifier", "modifierLetter", "move", "multilineTextAlignment", "never", "newPassword",
    "no", "none", "notification", "offset", "oneTimeCode", "opacity", "otherLetter", "overlay", "padding",
    "password", "position", "post", "prefix", "properties", "radius", "rawValue", "red", "regular", "relativeTo",
    "removeAllActions", "replacingCharacters", "resignFirstResponder", "rightToLeft", "round", "roundedRect",
    "scaledFont", "scenePhase", "selectedTextRange", "semibold", "sentences",
    "setContentCompressionResistancePriority", "shadow", "showsIndicators", "size", "smartDashesType",
    "smartInsertDeleteType", "smartQuotesType", "spacing", "spellCheckingType", "standardEdit", "start", "stroke",
    "subheadline", "systemName", "task", "text", "textColor", "textContentType", "textDragInteraction",
    "textInputAutocapitalization", "textRange", "title2", "title3", "titlecaseLetter", "to", "top", "topTrailing",
    "tracking", "trailing", "undoManager", "unicodeScalars", "uppercaseLetter", "username", "value", "verbatim",
    "vertical", "weight", "width", "with", "writingToolsBehavior", "x", "y",
    # StarCore (the shared core, gated as Kotlin)
    "StarCoreBridge", "shared", "formatMoney", "minor", "currency", "IosApp", "DemoBundleKt", "bundledDemoText", "MemoryDemoProgressStore", "ScreenKind", "Watch", "watchScreen", "screenKind", "close", "demoText", "appVersion", "demoStore", "DemoRoleRow", "nameKey", "demoPicker", "demoRoles", "demoSchool", "demoSchools", "pickerSchoolId", "endDemo", "openDemo", "startDemo", "resetDemoProgress", "model", "schoolId", "personaId", "role", "name", "id", "languageTag", "Words", "stringName", "args", "count", "TodayFrameKt", "fillSlots", "catalogued", "TodayFrame", "TodayLine", "TodayPhase", "ChildChip", "greeting", "children", "todayPhase", "needs", "needsMore", "allClear", "comingUp", "lessons", "problem", "problemIsRefusal", "problemRetries", "lineWords", "lineDetail", "lineLabel", "itemId", "isChosen", "loading", "failed", "COMING_UP_SHOWN", "IosShell", "openDemoShell", "demoRoleRow", "demoSchoolNow", "isDemoShell", "today", "offlineParts", "selectChild", "refreshToday", "schoolName", "watchChanges", "familyFace", "months", "datePattern", "switchDemoRole", "notifications", "unread", "noticeLines", "bodyText", "moreRows", "target", "showsBell", "opens", "notificationsOfflineParts", "markRead", "markAllRead", "loadMoreNotifications", "refreshNotifications", "NotificationsFrame", "NotificationLine", "listPhase", "isEmpty", "marksAll", "readProblem", "moreProblem", "hasMore", "tappable", "opensModule", "showsAmber", "amberShown", "amberTarget", "typed",
})
# I5b (D-322): names one file alone may use. CryptoKit's Ed25519 public key and its check, nothing else from CryptoKit:
# no private key and no signing (the liaison's terms).
SWIFT_COUNT_FILE = "iosApp/StarApp/StarCounts.swift"  # D-344: the one count helper
SWIFT_WORDS_FILE = "iosApp/StarApp/StarWords.swift"  # D-346: the one catalogue reader
# D-334: an SDK call's argument label that the app also declares as a name of its own (StarLook.of), so it cannot join
# the SDK's list (S1): passed only in this exact text, the Scene's onChange on the app's phase, in that one file.
SWIFT_SDK_LABELS = {"iosApp/StarApp/StarApp.swift": frozenset({(".onChange(", "of", ": phase)")})}
SWIFT_FILE_API = {
    # D-357 (the liaison's capture ruling): the one capture reader's UIKit names, in StarCapture.swift alone (pinned whole
    # by manifest_gate's IOS_CAPTURE_SOURCE): the scene's capture state on iOS 17, the window's own screen on iOS 16 with
    # no UIScreen.main, and the one capture notification the cover window's file also names
    "iosApp/StarApp/StarCapture.swift": frozenset({
        "NotificationCenter", "addObserver", "removeObserver", "forName", "object", "queue", "OperationQueue", "main",
        "windowScene", "isCaptured", "capturedDidChangeNotification", "UIScreen", "sceneCaptureState", "UISceneCaptureState",
        "UITraitSceneCaptureState", "registerForTraitChanges", "traitCollection", "UITraitCollection",
        "NSObjectProtocol", "isUserInteractionEnabled", "isAccessibilityElement"}),
    # I6b (D-334): the config run at the process start and at each return to the foreground, by the app's aggregate phase
    # (the iOS 14 Scene onChange, read in Apple's documentation): the core's one IosConfig, in StarApp.swift alone.
    "iosApp/StarApp/StarApp.swift": frozenset({"IosConfig", "refresh", "onChange"}),
    # I5f1 (D-332, the liaison's Q-rulings): the Secure Enclave key, its access control (the passcode, then biometry or
    # the passcode), and the one ECIES algorithm, checked before each use. The algorithm's name is read in Apple's
    # documentation; its semantics are Unverified until the SDK header is read on the macOS job.
    SWIFT_LOCK_FILE: frozenset({
        "SecItemCopyMatching", "SecItemDelete", "kSecClass", "kSecClassKey", "kSecAttrApplicationTag", "kSecAttrKeyType",
        "kSecAttrKeyTypeECSECPrimeRandom", "kSecAttrKeySizeInBits", "kSecAttrTokenID", "kSecAttrTokenIDSecureEnclave",
        "kSecReturnRef", "kSecMatchLimit", "kSecMatchLimitOne", "kSecAttrAccessibleWhenPasscodeSetThisDeviceOnly",
        "kSecAttrIsPermanent", "kSecAttrAccessControl", "kSecPrivateKeyAttrs", "SecAccessControlCreateWithFlags",
        "privateKeyUsage", "userPresence", "SecKey", "SecKeyAlgorithm", "SecKeyCreateRandomKey", "SecKeyCopyPublicKey",
        "SecKeyCreateEncryptedData", "SecKeyCreateDecryptedData", "SecKeyIsAlgorithmSupported", "SecKeyGetTypeID",
        "CFGetTypeID", "encrypt", "decrypt", "eciesEncryptionCofactorVariableIVX963SHA256AESGCM", "errSecSuccess",
        "errSecItemNotFound", "CFData", "CFDictionary", "CFString", "CFTypeRef", "Any", "Data", "utf8", "flatMap",
        # the liaison's ruling b: making and opening refuse the main thread
        "Thread", "isMainThread",
        # R3's M1 on #282: the Keychain's status read three ways
        "OSStatus",
        # D-333: the data-key layer: the one random call, best-effort zeroing, the seam it implements, and its wrapped
        # key kept as base64
        "LockLayerSeam", "SecRandomCopyBytes", "kSecRandomDefault", "withUnsafeMutableBytes", "baseAddress",
        "resetBytes", "base64Encoded", "base64EncodedString"}),  # `NSObject`: every file's
    # I8b1 (D-338, the liaison's terms): the shared core's Keychain seam over StarSecureStore's own API only (no Security
    # name here), refusing the main thread as the lock key does; the store kept only for a store it may use
    SWIFT_SESSION_FILE: frozenset({"IosSecureStore", "Thread", "isMainThread",
                                # D-400 (ruling d): the three-way read, as the offline files' seam reads
                                "EntryRead", "EntryOutcome", "outcome", "entryText", "present", "missing", "unreadable"}),
    # D-338: the app hands the Keychain's session entries to IosApp's constructor, once, where its state is made
    "iosApp/StarApp/StarAppState.swift": frozenset({"keychain"}),
    SWIFT_SIGNATURE_FILE: frozenset({
    "Curve25519", "Signing", "PublicKey", "rawRepresentation", "isValidSignature",
    # the class and its bytes: Kotlin's array read into Foundation's Data
    "SignatureVerifier", "KotlinByteArray", "Data", "UInt8", "bitPattern", "map", "get",
    "index"}),  # `Bool` and `size`: every file's since D-340; `final` and `NSObject` since D-341 (the field keeper)
    # D-344 (I9a): the counts' one file formats a plural with a count, in the screen's language with Western digits
    SWIFT_COUNT_FILE: frozenset({"format", "language", "languageCode", "CaseIterable", "flatMap", "map"}),  # D-347: shown
    # I5d (D-324): the Keychain's generic-password items, one accessibility class (this device, while unlocked), never
    # synchronised, no access group; and the set-up marker's file, excluded from backup
    SWIFT_STORE_FILE: frozenset({
        "SecItemAdd", "SecItemCopyMatching", "SecItemUpdate", "SecItemDelete", "kSecClass", "kSecClassGenericPassword",
        "kSecAttrService", "kSecAttrAccount", "kSecAttrAccessible", "kSecAttrAccessibleWhenUnlockedThisDeviceOnly",
        "kSecAttrSynchronizable", "kCFBooleanFalse", "kSecValueData", "kSecReturnData", "kSecMatchLimit",
        "kSecMatchLimitOne", "errSecSuccess", "errSecItemNotFound", "errSecDuplicateItem", "OSStatus", "CFString",
        "CFDictionary", "CFTypeRef", "Any", "Data", "utf8", "encoding", "CaseIterable",
        "allCases", "discardableResult", "FileManager", "url", "applicationSupportDirectory",
        "userDomainMask", "appropriateFor", "create", "URL", "appendingPathComponent", "fileExists", "atPath", "path",
        "createFile", "contents", "URLResourceValues", "isExcludedFromBackup", "setResourceValues", "Equatable"}),  # `Bool`, `String`, `final`: every file's
    # D-346: the catalogue reader's closed enums and its optional look-up
    SWIFT_WORDS_FILE: frozenset({"CaseIterable", "flatMap"}),
    # Z3 (D-327): the cover as a window of its own above the alert level, one per scene, shown on the scene's
    # will-deactivate and hidden on its did-activate, dropped when it closes; its root hosts ShellCover alone. Never
    # made key, and no look-up of the app's windows: manifest_gate pins the file whole (IOS_COVER_WINDOW).
    # I5e (D-330, the liaison's Q2): AES-GCM on a closed list (seal and open with the entry's name as the authenticated
    # data, a sealed box from and to its combined bytes, a 256-bit key and one from its bytes), SHA-256 for a file's
    # name, and the one folder's file calls. Never a nonce (CryptoKit chooses it), no HMAC, no private key, no
    # agreement: manifest_gate pins the file whole (IOS_FILES_SOURCE) and refuses those names in it.
    SWIFT_FILES_FILE: frozenset({
        "AES", "GCM", "seal", "open", "using", "authenticating", "SealedBox", "combined", "SymmetricKey",
        "bits256", "withUnsafeBytes", "SHA256", "hash", "EncryptedEntries", "Data", "utf8", "encoding",
        "base64EncodedString", "base64Encoded", "FileManager", "url", "applicationSupportDirectory", "userDomainMask",
        "appropriateFor", "create", "URL", "appendingPathComponent", "isDirectory", "createDirectory",
        "withIntermediateDirectories", "URLResourceValues", "isExcludedFromBackup", "setResourceValues", "contentsOf",
        "write", "options", "atomic", "completeFileProtection", "removeItem", "contentsOfDirectory", "atPath",
        "path", "reduce", "into",  # `append`, `Array`, `count`: every file's since D-348
        # R3's E-M1 and E-L2 on #278: the core's three-way read, a missing file told apart, a key that is 32 bytes
        "EntryRead", "EntryOutcome", "outcome", "entryText", "present", "missing", "unreadable", "fileExists", "flatMap",
        # D-333: the lock's values, "L1:" split off before the base64
        "components", "separatedBy",
        "WritingOptions"}),  # `Int`, `size`, `to`, `hasPrefix`, `NSObject`: every file's
    SWIFT_COVER_WINDOW_FILE: frozenset({
        "UIScene", "willDeactivateNotification", "didActivateNotification", "didDisconnectNotification",
        "UIWindowScene", "UIWindow", "windowScene", "windowLevel", "Level", "rootViewController", "isHidden",
        "UIHostingController", "rootView", "NotificationCenter", "addObserver", "forName", "object", "queue",
        "OperationQueue", "main", "MainActor", "assumeIsolated", "ObjectIdentifier", "accessibilityElementsHidden"})}


# D-340 (I7a): the one place the app reads its own bundle. StarFonts.swift registers the three fonts the Xcode project
# copies from androidApp/src/main/assets/fonts (manifest_gate's XCODE_SHARED_RESOURCES), each by the one exact form
# `Bundle.main.url(forResource: "<file>", withExtension: "ttf")` with <file> one of the three, and CoreText's
# registration call for this process. In that file alone, each such form is blanked before every reading (so
# `Bundle`, `main` and `forResource` are never names the app may use) and these names, CoreText's import among them,
# are allowed; anywhere else they fail as before. Any other form, file name or extension stays as written and fails.
SWIFT_FONT_FILE = "iosApp/StarApp/StarFonts.swift"
SWIFT_FONT_RESOURCES = ("plus_jakarta_sans", "nunito", "noto_sans_arabic")
SWIFT_FONT_URL = re.compile(r'Bundle\.main\.url\(forResource: "(\w+)", withExtension: "ttf"\)')
SWIFT_FONT_API = frozenset({"CoreText", "CTFontManagerRegisterFontsForURL", "CFURL", "process",
                            "kCTFontVariationAttribute"})  # D-341: a UIKit face at its weight on the axis


# #259 review (M1, M2, L5): names one file alone may use. The token file alone builds a colour from numbers (the
# `Color(red:green:blue:)` labels and its `rgb` helper, fileprivate there), so `.red` or `rgb(0xFF0000)` fails in any
# other file; the type scale alone names a font by name (`Font.custom`), so a face outside StarFonts' three fails.
SWIFT_FILE_ONLY = {
    "iosApp/StarApp/StarTokens.swift": frozenset({"red", "green", "blue", "rgb"}),
    # R2 L1: a font, a system text style or a weight is named in the type scale alone, so no screen draws `.headline`
    # or `.caption.bold()` beside it
    "iosApp/StarApp/StarType.swift": frozenset({"custom", "Font", "TextStyle", "Weight", "title2", "title3", "callout",
                                                "headline", "subheadline", "footnote", "caption", "regular", "medium",
                                                "semibold", "bold", "heavy", "largeTitle", "caption2",
                                                "light", "thin", "ultraLight", "black"}),
}
# D-353: three names the type scale keeps for its weights are another SDK type's cases: a text size, a sheet's height
# and a colour scheme. Each passes only after its own type's name, written exactly, in the one file that needs it.
SWIFT_STYLE_NAMES_ELSEWHERE = {
    ("iosApp/StarApp/StarAppearance.swift", "DynamicTypeSize", "medium"),
    ("iosApp/StarApp/StarAppearance.swift", "ColorScheme", "light"),
    ("iosApp/StarApp/StarDemoShell.swift", "PresentationDetent", "medium"),
}
# D-353 (R2's L4 on #287): a name allowed as one exact text in one file alone: the one environment value's accessor.
# The name passes only where that text starts; any other use of it, in that file or another, fails.
SWIFT_EXACT_TEXT_NAMES = {
    ("iosApp/StarApp/StarAppearance.swift", "get", "get { self[StarThemeKey.self] }"),
    # D-356: the root's three model calls, each in its one exact text (manifest_gate's IOS_ONBOARDING_ROOT_SENDS)
    ("iosApp/StarApp/ShellView.swift", "chooseSignIn", "chooseSignIn()"),
    ("iosApp/StarApp/ShellView.swift", "signIn", "signIn(id: entered, password: word)"),
    ("iosApp/StarApp/ShellView.swift", "submitCode", "submitCode(code: digits)"),
    # D-357: set-up's key (shown or replaced) and its code, and the new password
    ("iosApp/StarApp/ShellView.swift", "setUpTwoStep", "setUpTwoStep(code: nil)"),
    ("iosApp/StarApp/ShellView.swift", "setUpTwoStep", "setUpTwoStep(code: code)"),
    ("iosApp/StarApp/ShellView.swift", "submitNewPassword", "submitNewPassword(password: fresh)"),
    # D-357: the window's own screen on iOS 16, a name StarAppState declares for its own (the screen showing)
    ("iosApp/StarApp/StarCapture.swift", "screen", "screen.isCaptured ?? false)"),
}
SWIFT_TOKEN_FILE = "iosApp/StarApp/StarTokens.swift"
# D-321's cover, pinned whole in ShellView.swift (manifest_gate.IOS_COVER), draws the wordmark in the system's large
# bold title, so those two names stay allowed there too; any other system style or weight stays the type scale's.
SWIFT_COVER_FILE = "iosApp/StarApp/ShellView.swift"
SWIFT_COVER_STYLE = frozenset({"largeTitle", "bold"})
# R2 L1: a colour is made (`Color(...)`, `Color.init`, `Color.x`) in the token file alone, so no colour is looked up by
# name in an asset catalogue (`Color("Brand")`) or built elsewhere; `Color` as a type stays allowed in every file.
SWIFT_COLOR_MADE = re.compile(r"`?\s*(?:\(|\.|(?:\)\s*)+[(.])")  # R2 L5, N1: `Color`(, `Color`.init, ((Color))( too


def _swift_in_cover(code: str, at: int) -> bool:
    """R2 N2: whether [at] is inside the body of `struct ShellCover`, the cover manifest_gate pins whole (IOS_COVER), so
    its system large bold title is allowed there and nowhere else in ShellView.swift."""
    head = re.search(r"(?<![\w.])struct\s+ShellCover\b[^{]*\{", code)
    if not head:
        return False
    depth, j = 1, head.end()
    while j < len(code) and depth:
        depth += {"{": 1, "}": -1}.get(code[j], 0)
        j += 1
    return head.end() <= at < j


# R2 on #262 (N1, children first): the private field allows only Paste and Select All, as Android's PrivateTextInput.
# Its override names two actions by selector, which the denylist refuses everywhere (`Selector`, `#selector`): in
# StarKit.swift alone, this exact override is blanked before every reading, once; any other form, a second copy, or
# the same text in another file stays as written and fails.
SWIFT_PRIVATE_MENU_FILE = "iosApp/StarApp/StarKit.swift"
SWIFT_PRIVATE_MENU = ("    override func canPerformAction(_ action: Selector, withSender sender: Any?) -> Bool {\n"
                      "        action == #selector(paste(_:)) || action == #selector(selectAll(_:))\n"
                      "    }\n")


# D-344 (I9a, the liaison's latn count helper): the one count helper reads a plural from the app's own catalogue by
# its key, a look-up by name the denylist refuses everywhere (`forKey`, `Bundle`, `main`). In StarCounts.swift alone,
# this exact call, its key a StarCountKey's raw value, is blanked before every reading, once; any other form, a second
# copy, or the same text in another file stays as written and fails.
SWIFT_COUNT_LOOKUP = "Bundle.main.localizedString(forKey: key.rawValue, value: nil, table: nil)"
# Formatting a count or reading a plural anywhere else (D-344): a format string, a number formatter or format style,
# a plural look-up, and a value written into the text of a view or label that SwiftUI localizes (its digits would be
# the locale's, Arabic-Indic in Arabic, and the key would not be the catalogue's).
SWIFT_COUNT_FORMAT = re.compile(
    r"(?<![\w$])(format|localizedStringWithFormat|localizedString|NumberFormatter|formatted|FormatStyle|"
    r"IntegerFormatStyle|stringsdict|LocalizedStringKey|LocalizedStringResource|LocalizationValue)(?![\w$])|"
    # read on the code with the strings' text blanked (delimiters and interpolations kept), so a multi-line, raw or
    # escaped literal reads the same, and a `\(` that is a raw string's text or an escaped backslash's is none
    r"(?<![\w$])(Text|TextField|SecureField|Button|Label|Toggle|Picker|Section|Menu|navigationTitle|"
    r"accessibilityLabel|accessibilityValue|accessibilityHint|help|alert|confirmationDialog)(?:\s*\.\s*init)?"
    r"\s*\(\s*#*\"(?:\"\")?\s*\\#*\(")
# The helper's own call, the one `format` its file may hold (the I9a review's 7).
SWIFT_COUNT_CALL = "String(format: pattern, locale: digits, tally)"
# R2's L1 on #266 (D-346): `Text(verbatim:)` keeps Western digits but skips the plural, so a value interpolated into a
# verbatim literal fails, a count included (`Text(verbatim: "\(n) new")`); a count goes through StarCounts, words
# through the catalogue, and `verbatim:` takes a literal's fixed text or a value whole. Read on the code with the
# strings' text blanked, so any literal (multi-line, raw, escaped) reads the same.
# D-347 (the liaison's terms on R2's L2): the other readable ways a value becomes text, outside StarCounts.swift:
# `String(...)` (or `String.init(...)`) of anything but a literal, and `.description` / `.debugDescription`. A form the
# gate cannot read (a value made into text by the shared core and passed as a String) is recorded in D-347, not pinned.
# R2's L1 on #275: a module's qualifier (`Foundation.String(1)`), backticks (`` `String`(1) ``) and brackets
# (`(String)(1)`) are the same call.
SWIFT_TEXT_OF_VALUE = re.compile(r"(?<![\w$])(?:(?:Swift|SwiftUI|Foundation|UIKit)\s*\.\s*)?`?String`?(?:\s*\))*\s*"
                                 r"(?:\.\s*init\s*)?\((?!\s*[\"#)])|"
                                 # R2's L5 on #275: `String.self.init(1)`, `(String.init)(1)`: String's own `.self` or
                                 # `.init` in any use but a literal call
                                 r"(?<![\w$])`?String`?\s*\.\s*(?:self|init)(?![\w$])(?!\s*\(\s*[\"#)])|"
                                 r"\.\s*(debugDescription|description)(?![\w$])")
# Each exemption is one exact text in one file, with its reason (and a test): never a path or a pattern.
SWIFT_TEXT_OF_VALUE_EXCUSED = {
    # The offline copy's files (I5e, D-330) read a sealed file's bytes back as the text they sealed: text, never a count
    ("iosApp/StarApp/Platform/EncryptedFiles.swift", "String(data: plain, encoding: .utf8)"),
    # StarDirection.plain rebuilds a person's own words without the bidi controls (Android's stripBidiControls): text
    # made from text, never a count.
    ("iosApp/StarApp/StarKit.swift", "String(words.unicodeScalars.filter { scalar in"),
    # StarCounts' own formatting, the one place a count becomes words (D-344)
    ("iosApp/StarApp/StarCounts.swift", "String(format: pattern, locale: digits, tally)"),
    # The Keychain store (I5d, D-324) reads an item's bytes back as the text it saved: text, never a count
    ("iosApp/StarApp/Platform/SecureStore.swift", "String(data: data, encoding: .utf8)"),
}
SWIFT_VERBATIM_LABEL = re.compile(r"(?<![\w$])verbatim\s*:")
SWIFT_INTERPOLATION = re.compile(r"\\#*\(")
# The liaison's condition a on I9b3 (D-349): text read as markdown, a link, a data detector or a localization key. A
# person's words (a notification's body) and the catalogue's show as plain text, a String value, so markdown, a link or
# a phone number in them stays inert; these types and labels are how text would be read otherwise.
SWIFT_RICH_TEXT = re.compile(
    r"(?<![\w$])`?(LocalizedStringKey|LocalizedStringResource|AttributedString|NSAttributedString|"
    r"NSMutableAttributedString|dataDetectorTypes)`?(?![\w$])|(?<![\w$])(markdown)\s*:")


def swift_verbatim_values(plain: str) -> list:
    """The positions of each `verbatim:` argument (in [plain]: strings' text blanked, delimiters and interpolations
    kept) that holds an interpolation anywhere in it, to its own top-level `,` or the call's `)` (the I9b1 review's
    M3: `"a" + "\\(n)"`, a ternary, parentheses, `String("\\(n)")` and a cast all hold one)."""
    out = []
    for m in SWIFT_VERBATIM_LABEL.finditer(plain):
        depth, j = 0, m.end()
        while j < len(plain):
            c = plain[j]
            if c in "([{":
                depth += 1
            elif c in ")]}":
                if depth == 0:
                    break
                depth -= 1
            elif c == "," and depth == 0:
                break
            j += 1
        if SWIFT_INTERPOLATION.search(plain, m.end(), j):
            out.append(m.start())
    return out


# D-346 (I9b1, the liaison's G8 terms): the app's one reader of the wording catalogue, StarWords.swift, reads a key's
# words from the app's bundle: the language's compiled table by that language's code (a closed enum's raw value), that
# table's look-up, and the app's own. In that file alone these exact forms are blanked, only inside SWIFT_WORDS_BLOCK
# written exactly as it is, once; a copy outside it, another form, or the same text in another file stays and fails.
SWIFT_WORDS_LOOKUPS = (
    "folder.flatMap { place in Bundle(path: place) }?.localizedString(forKey: key.rawValue, value: nil, table: nil)",
    'Bundle.main.path(forResource: tongue, ofType: "lproj")',
    "Bundle.main.localizedString(forKey: key.rawValue, value: nil, table: nil)",
    # D-351: the app's own language, the localisation the system chose for the app's bundle
    'Bundle.main.preferredLocalizations.first ?? "en"',
)
# The I9b1 review's L1: the forms are excused only inside these two functions, exactly as written, so what feeds them
# (the language's code from the closed enum, the table's folder from the one look-up) cannot be changed around them.
SWIFT_WORDS_BLOCK = (
    "    static func inLanguage(_ key: StarWordKey, _ pick: StarLanguage) -> String? {\n"
    "        let tongue: String = pick.rawValue\n"
    f"        let folder: String? = {SWIFT_WORDS_LOOKUPS[1]}\n"
    f"        let found: String? = {SWIFT_WORDS_LOOKUPS[0]}\n"
    "        return answer(found, key.rawValue)\n"
    "    }\n"
    "\n"
    # D-347: a count's plural pattern in a shown language, the same two forms for a StarCountKey
    "    /// A count's plural pattern in [pick]'s language from its compiled table, or nil (D-347: StarCounts in a shown\n"
    "    /// language, so a demo school's count has its words and its plural rule).\n"
    "    static func countPattern(_ key: StarCountKey, _ pick: StarLanguage) -> String? {\n"
    "        let tongue: String = pick.rawValue\n"
    f"        let folder: String? = {SWIFT_WORDS_LOOKUPS[1]}\n"
    f"        let found: String? = {SWIFT_WORDS_LOOKUPS[0]}\n"
    "        return answer(found, key.rawValue)\n"
    "    }\n"
    "\n"
    "    /// The words in the app's own language, or nil.\n"
    "    static func own(_ key: StarWordKey) -> String? {\n"
    f"        let found: String = {SWIFT_WORDS_LOOKUPS[2]}\n"
    "        return answer(found, key.rawValue)\n"
    "    }\n"
    "\n"
    # D-351: the app's own language, one of the closed enum's cases or English
    "    /// The app's own language (D-351, Android's currentLanguage): the catalogue's language the system chose for the\n"
    "    /// app, or English when it is none of the four.\n"
    "    static func appLanguage() -> StarLanguage {\n"
    f"        let picked: String = {SWIFT_WORDS_LOOKUPS[3]}\n"
    "        return StarLanguage.school(picked) ?? StarLanguage.english\n"
    "    }\n"
)


def _blanked(text: str) -> str:
    return "".join("\n" if c == "\n" else " " for c in text)


def swift_app_view(r: str, source: str) -> str:
    """[source] as the Swift rules read it (D-340): in StarFonts.swift each exact font look-up of a listed file is
    blanked (its length kept, on its one line); in StarKit.swift the private field's one exact override (D-341, R2
    N1); in StarCounts.swift the count helper's one exact catalogue look-up (D-344); every other file, and every other
    form, as written."""
    if r == SWIFT_PRIVATE_MENU_FILE and source.count(SWIFT_PRIVATE_MENU) == 1:
        return source.replace(SWIFT_PRIVATE_MENU, _blanked(SWIFT_PRIVATE_MENU))
    if r == SWIFT_WORDS_FILE and source.count(SWIFT_WORDS_BLOCK) == 1:
        block = SWIFT_WORDS_BLOCK
        for form in SWIFT_WORDS_LOOKUPS:
            block = block.replace(form, _blanked(form))
        return source.replace(SWIFT_WORDS_BLOCK, block)
    if r == SWIFT_COUNT_FILE and source.count(SWIFT_COUNT_LOOKUP) == 1:
        return source.replace(SWIFT_COUNT_LOOKUP, _blanked(SWIFT_COUNT_LOOKUP))
    if r != SWIFT_FONT_FILE:
        return source
    return SWIFT_FONT_URL.sub(lambda m: " " * len(m.group(0)) if m.group(1) in SWIFT_FONT_RESOURCES else m.group(0),
                              source)


SWIFT_ATTRIBUTES = frozenset({"main", "MainActor"})  # only as an attribute: @main, not Bundle.main or DispatchQueue.main
# #257 review (S2): a `#name` is a compiler directive, a literal or a macro. These are the conditional-compilation
# directives and the source-location literals; any other (#selector, #keyPath, #Preview, #dsohandle, a macro) fails.
SWIFT_DIRECTIVES = frozenset({"#if", "#elseif", "#else", "#endif", "#available", "#unavailable", "#fileID",
                              "#filePath", "#line", "#column", "#function"})
# #257 review (S1, high): the names the app's own Swift declares, as a closed list by where they are declared, pinned
# to the tree by a test, so a new declaration is a reviewed change. A type is one declared at the top level; a member
# is anything declared directly in a type's body (a nested type and an enum case too); a local is anything else: a
# global, a local, a parameter or its label, a generic parameter, a closure's parameter, a tuple's or a loop's name.
# After a `.`, an app name passes only as a member; after a module's name (`UIKit.`), only an API name does. A name
# on SWIFT_ALLOWED_API, a keyword, an attribute, a module, a denylisted name or one in Apple's own naming (UIDevice,
# NSString) is never the app's own.
SWIFT_APP_TYPES = frozenset({
    # D-374: the calendar (I10c), the screen still to come and the kit's symbol button
    "StarCalendar", "StarCalendarView", "StarIconButton", "StarPendingView",
    # D-373: the timetable (I10b)
    "StarTimetable", "StarTimetableView",
    # D-357: set-up, the recovery codes and the new password (I8b2b)
    "StarCaptureProbe", "StarCaptureWatch", "StarNewPasswordPage", "StarRecoveryCodesPage", "StarSetUpTwoStepPage",
    # D-372: Announcements (I10a) and the kit's loading block
    "StarAnnouncements", "StarAnnouncementsView", "StarLoadingBlock",
    # D-356: Sign in and the two-step code wired, behind the hold (I8b2b)
    "StarTwoStepPage", "StarWelcomeSignIn",
    # D-355: Sign in, drawn and inert (I8b2b)
    "StarSignInPage",
    # D-338: the session's Keychain seam (I8b1)
    "StarSessionEntries",
    # D-354: the onboarding pages that send nothing (I8b2a)
    "StarBrandLockup", "StarFormScreen", "StarOnboardingView", "StarWelcomePicture",
    # D-353: the Appearance sheet (I9c2b)
    "StarAppearanceApplied", "StarAppearanceButton", "StarAppearanceContent", "StarAppearanceHold", "StarAppearanceKeep", "StarAppearanceKeeping", "StarAppearanceOrder", "StarAppearancePreview", "StarAppearanceView", "StarDarkMode", "StarDisplaySize", "StarSectionTitle", "StarSizeBook", "StarThemeChips", "StarThemeKey",
    # D-352: the kit choices and the family tile (I9c2a)
    "StarChip", "StarCountBadge", "StarSegment", "StarSegmentFace", "StarSegmentedChoice", "StarSymbols", "StarTile",
    # D-351: More > Language (I9c1)
    "StarLanguageChoiceRow", "StarLanguageHold", "StarLanguageKeep", "StarLanguageView",
    "ShellCover", "ShellRoot", "ShellView", "ShellWordmark", "StarAccentColors", "StarAccents", "StarApp",
    "StarAppState", "StarCardFrame", "StarColorSet", "StarConfirm", "StarCountKey", "StarCounts", "StarCoverWindow",
    "StarDemoLine", "StarDemoPicker", "StarDemoPickerPage", "StarDemoRoleStep", "StarDemoShell", "StarDirection", "StarEnclaveLockKey", "StarEncryptedFiles", "StarLockAlgorithm", "StarLockKeyProvider", "StarLockKeyRead", "StarLockLayer",
    "StarEmptyState", "StarErrorState", "StarFieldKind", "StarFonts", "StarLanguage", "StarListRow", "StarLook",
    "StarMark", "StarMoreView", "StarNothingWaitingPicture", "StarNotice", "StarNotifications",
    "StarNotificationsView", "StarOneTry", "StarPressStyle", "StarPrimaryButton", "StarPrivateField",
    "StarQuietButton", "StarRadius", "StarSecondaryButton", "StarSecretEntry", "StarSecretKeeper", "StarSecureStore",
    "StarShellBarItem", "StarShellBell", "StarShellEnd", "StarShellNames", "StarShellPage", "StarShellState",
    "StarShellTab", "StarShownLanguage", "StarSignatureCheck", "StarSketch", "StarSpace", "StarStoreEntry",
    "StarStoreName", "StarStoreRead", "StarTagColors", "StarTags", "StarText", "StarTextField", "StarTextRole",
    "StarTextStyle", "StarThemeAccentColors", "StarThemeName", "StarThemes", "StarToastHost", "StarToday",
    "StarTodayView", "StarTone", "StarTouch", "StarType", "StarWindowEnd", "StarWordKey", "StarWords",
})
SWIFT_APP_MEMBERS = {  # by type (W1); D-340 adds the tokens', the type scale's and the fonts', D-341 the components'
    "StarCalendarView": frozenset({"body", "chosenTheme", "pickedChild", "region", "scheme", "shell", "shown", "tick",}),  # D-374: the calendar (I10c)
    "StarCalendar": frozenset({"cardPart", "childChip", "dayHeading", "dayPart", "dotted", "lineOf", "monthRow", "statesOf", "titleOf",}),  # D-374: the calendar (I10c)
    "StarIconButton": frozenset({"body", "chosenTheme", "onTap", "region", "saying", "scheme", "symbol", "usable",}),  # D-374: the calendar's month arrows (I10c)
    "StarPendingView": frozenset({"body", "chosenTheme", "module", "region", "scheme", "shown",}),  # D-374: the calendar for every role but a guardian (I10c)
    "StarTimetableView": frozenset({"body", "chosenTheme", "pickedChild", "pickedDay", "region", "scheme", "shell", "shown", "tick",}),  # D-373: the timetable (I10b)
    "StarTimetable": frozenset({"centred", "childChip", "dayChip", "dayName", "heading", "lessonPart", "slotPart",}),  # D-373: the timetable (I10b)
    "StarSetUpTwoStepPage": frozenset({"body", "captured", "chosenTheme", "code", "lead", "parts", "region", "scheme", "shown", "whenKey", "whenSent",}),  # D-357: set-up, the recovery codes and the new password (I8b2b)
    "StarRecoveryCodesPage": frozenset({"body", "captured", "chosenTheme", "lead", "parts", "region", "scheme", "shown", "whenKept",}),  # D-357: set-up, the recovery codes and the new password (I8b2b)
    "StarNewPasswordPage": frozenset({"body", "chosenTheme", "lead", "parts", "region", "scheme", "secret", "shown", "whenSent",}),  # D-357: set-up, the recovery codes and the new password (I8b2b)
    "StarCaptureWatch": frozenset({"makeUIView", "tell", "updateUIView",}),  # D-357: set-up, the recovery codes and the new password (I8b2b)
    "StarCaptureProbe": frozenset({"didMoveToWindow", "look", "told", "watching",}),  # D-357: set-up, the recovery codes and the new password (I8b2b)
    "StarAnnouncementsView": frozenset({"body", "chosenTheme", "region", "scheme", "shell", "shown", "tick",}),  # D-372: Announcements (I10a)
    "StarAnnouncements": frozenset({"card", "keptWords", "listPart",}),  # D-372: Announcements (I10a)
    "StarLoadingBlock": frozenset({"body", "look", "rows",}),  # D-372: the kit's loading block (I10a)
    "StarWelcomeSignIn": frozenset({"body", "onSignIn", "shown",}),  # D-356: Sign in and the two-step code wired, behind the hold (I8b2b)
    "StarTwoStepPage": frozenset({"body", "chosenTheme", "code", "lead", "parts", "recovery", "region", "scheme", "shown", "whenSent",}),  # D-356: Sign in and the two-step code wired, behind the hold (I8b2b)
    "StarSignInPage": frozenset({"whenSent",  # D-356: Sign in and the two-step code wired, behind the hold (I8b2b)
        "account", "body", "parts", "region", "secret", "shown",}),  # D-355: Sign in, drawn and inert (I8b2b)
    "StarWelcomePicture": frozenset({"across", "body",}),  # D-354: the onboarding pages that send nothing (I8b2a)
    "StarOnboardingView": frozenset({"givenCapture", "onCodesKept", "onShowKey", "onSubmitPassword", "onTurnOn", "watchedCapture",  # D-357: set-up, the recovery codes and the new password (I8b2b)
        "onSignIn", "onSubmitCode", "onSubmitSignIn",  # D-356: Sign in and the two-step code wired, behind the hold (I8b2b)
        "body", "chosenTheme", "onBackToSignIn", "onBackToWelcome", "onDemo", "region", "say", "scheme", "shown", "shownPage",}),  # D-354: the onboarding pages that send nothing (I8b2a)
    "StarFormScreen": frozenset({"backWords", "body", "chosenTheme", "onBack", "region", "scheme", "title",}),  # D-354: the onboarding pages that send nothing (I8b2a)
    "StarBrandLockup": frozenset({"body", "chosenTheme", "region", "scheme",}),  # D-354: the onboarding pages that send nothing (I8b2a)
    "StarAppearanceContent": frozenset({"body", "chosenTheme", "hold", "region", "scheme", "shown", "sizeKey",}),  # D-353: the Appearance sheet (I9c2b)
    "StarThemeKey": frozenset({"defaultValue",}),  # D-353: the Appearance sheet (I9c2b)
    "StarThemeChips": frozenset({"body", "chosen", "onPick", "shown",}),  # D-353: the Appearance sheet (I9c2b)
    "StarSizeBook": frozenset({"cannotTell", "kept",}),  # D-353: the Appearance sheet (I9c2b)
    "StarSectionTitle": frozenset({"body", "chosenTheme", "region", "scheme", "words",}),  # D-353: the Appearance sheet (I9c2b)
    "StarDisplaySize": frozenset({"sizeDefault", "sizeExtraLarge", "sizeLarge", "sizeSmall", "steps",}),  # D-353: the Appearance sheet (I9c2b)
    "StarDarkMode": frozenset({"alwaysDark", "alwaysLight", "samePhone",}),  # D-353: the Appearance sheet (I9c2b)
    "StarAppearanceView": frozenset({"body", "chosenTheme", "hold", "modeName", "region", "scheme", "shown", "sizeKey", "sizeName", "themeName",}),  # D-353: the Appearance sheet (I9c2b)
    "StarAppearancePreview": frozenset({"body", "chosenTheme", "region", "scheme", "shown",}),  # D-353: the Appearance sheet (I9c2b)
    "StarAppearanceOrder": frozenset({"modeLabels", "modePlace", "modes", "sizeLabels", "sizePlace", "sizes", "stepped", "themes", "typeSizes",}),  # D-353: the Appearance sheet (I9c2b)
    "StarAppearanceKeeping": frozenset({"keepMode", "keepSizes", "keepTheme",}),  # D-353: the Appearance sheet (I9c2b)
    "StarAppearanceKeep": frozenset({"keepMode", "keepSizes", "keepTheme", "mode", "modeTag", "readMode", "readSizes", "readTheme", "sizeKey", "sizeNamed", "sizeTag", "sizes", "theme", "themeTag",}),  # D-353: the Appearance sheet (I9c2b)
    "StarAppearanceHold": frozenset({"book", "chooseMode", "chooseSize", "chooseTheme", "current", "keeping", "mode", "onPhone", "scheme", "sizeFor", "theme", "untouched",}),  # D-353: the Appearance sheet (I9c2b)
    "StarAppearanceButton": frozenset({"body", "chosenTheme", "onTap", "region", "scheme", "shown",}),  # D-353: the Appearance sheet (I9c2b)
    "StarAppearanceApplied": frozenset({"body", "hold", "phoneSize", "sizeKey",}),  # D-353: the Appearance sheet (I9c2b)
    "EnvironmentValues": frozenset({"starTheme",}),  # D-353: the Appearance sheet (I9c2b)
    "StarTile": frozenset({"baseLines", "chosenTheme", "readableFloor",  # D-353: the Appearance sheet (I9c2b)
        "accent", "body", "onTap", "region", "scheme", "spoken", "symbol", "tileWords", "twoLines", "waiting", "waitingWords",}),  # D-352: the kit choices and the family tile (I9c2a)
    "StarSymbols": frozenset({"forward", "previous",  # D-374: the calendar's month arrows (I10c)
        "check", "homework", "palette",}),  # D-352: the kit choices and the family tile (I9c2a)
    "StarSegmentedChoice": frozenset({"body", "chosen", "labels", "onPick",}),  # D-352: the kit choices and the family tile (I9c2a)
    "StarSegmentFace": frozenset({"body", "look", "on", "oneLine", "words",}),  # D-352: the kit choices and the family tile (I9c2a)
    "StarSegment": frozenset({"chosenTheme",  # D-353: the Appearance sheet (I9c2b)
        "body", "on", "onTap", "region", "scheme", "sizing", "words",}),  # D-352: the kit choices and the family tile (I9c2a)
    "StarCountBadge": frozenset({"chosenTheme",  # D-353: the Appearance sheet (I9c2b)
        "body", "onColour", "region", "scheme", "tally",}),  # D-352: the kit choices and the family tile (I9c2a)
    "StarChip": frozenset({"chosenTheme",  # D-353: the Appearance sheet (I9c2b)
        "body", "chosen", "onTap", "region", "scheme", "words",}),  # D-352: the kit choices and the family tile (I9c2a)
    "StarLanguageView": frozenset({"chosenTheme",  # D-353: the Appearance sheet (I9c2b)
        "body", "hold", "keyWords", "onBack", "region", "rowKeys", "rowLanguage", "rowWords", "scheme", "school", "shown", "summary",}),  # D-351: More > Language
    "StarLanguageKeep": frozenset({"keep", "onPhone", "reading",}),  # D-351: More > Language
    "StarLanguageHold": frozenset({"choose", "demoSchoolChanged", "demoShown", "keeping", "onPhone", "phoneFollowedAt", "picked", "rowInUse",}),  # D-351: More > Language
    "StarLanguageChoiceRow": frozenset({"chosenTheme",  # D-353: the Appearance sheet (I9c2b)
        "body", "marked", "onTap", "region", "scheme", "words",}),  # D-351: More > Language
    "ShellCover": frozenset({"looks", "phone",  # D-353: the Appearance sheet (I9c2b)
        "body",}),
    "ShellRoot": frozenset({"body", "phase",}),
    "ShellView": frozenset({"looks", "sizeKey",  # D-353: the Appearance sheet (I9c2b)
        "demoSchoolKey", "tongue",  # D-351: More > Language
        "body", "sample", "scheme", "state",}),
    "ShellWordmark": frozenset({"amount", "body", "colors", "sample", "wordmark",}),
    "StarAccentColors": frozenset({"soft", "solid", "strong",}),
    "StarAccents": frozenset({"all", "blueAccent", "greenAccent", "oliveAccent", "orangeAccent", "pick",
                              "pinkAccent", "purpleAccent", "redAccent", "skyAccent", "slateAccent", "tealAccent",}),
    "StarApp": frozenset({"body", "phase",}),  # D-334: the app's aggregate phase, for the config run
    "StarAppState": frozenset({"app", "ending", "marketingVersion", "pickerSchool", "screen", "stop",}),
    "StarCardFrame": frozenset({"chosenTheme",  # D-353: the Appearance sheet (I9c2b)
        "body", "friendly", "region", "scheme",}),
    "StarColorSet": frozenset({"action", "actionBorder", "actionHover", "actionInk", "actionPressed", "actionSoft",
                               "actionText", "brandOrange", "brandOrangeHover", "canvas", "coral", "coralBorder",
                               "coralSurface", "darkSet", "divider", "emerald", "emeraldBorder", "emeraldSurface",
                               "error", "errorBorder", "errorSurface", "ink", "ldsOnBlue", "lightSet", "line", "of",
                               "onActionText", "onDark", "onDarkMint", "onDarkSlate", "onSolid", "photoFlatten",
                               "rgb", "sun", "sunBorder", "sunSurface", "surface", "surfaceMuted", "textFaint",
                               "textMuted", "warning", "warningBorder", "warningSurface",}),
    "StarConfirm": frozenset({"actionWords", "body", "cancelWords", "detail", "onAction", "removes", "shown",
                              "title",}),
    "StarCountKey": frozenset({"homeTileWaiting",  # D-352: the kit choices
        "classesStudents", "homeNeedMore", "homeSeeAll", "inboxNewGroupCount", "inboxReplies",
                               "inboxToCount", "leaveDays", "staffWaitSeconds", "todayApprovals",
                               "todayUnreadMessages", "todayUnreadNotifications", "twoStepWrong", "unreadBadge",}),
    "StarCounts": frozenset({"bare", "filled",  # D-352: the kit choices
        "latin", "words",}),
    "StarCoverWindow": frozenset({"cover", "covers", "drop", "install", "uncover",}),
    "StarEnclaveLockKey": frozenset({"delete", "keyTag", "kept", "makeKey", "opening", "query", "reading", "sealing",
                                     "unwrap", "wrap",}),  # D-332: the lock key
    "StarLockAlgorithm": frozenset({"wrapping",}),  # D-332: the one algorithm
    "StarLockKeyRead": frozenset({"absent", "found", "unavailable",}),  # R3's M1 on #282: the key's three-way read
    "StarLockLayer": frozenset({"closeKey", "dataKey", "holdsWrappedKey", "isOpen", "keys", "makeKey", "openKey", "openWords",
                                "randomKey", "replaceKey", "sealWords", "turnOff", "turnOn", "zero",}),  # D-333: the data-key layer
    "StarLockKeyProvider": frozenset({"delete", "makeKey", "unwrap", "wrap",}),  # D-332: the provider's contract
    "StarSessionEntries": frozenset({"allowed", "clearStore", "delete", "entries", "kind", "known", "put", "readKept",
                                     "stores",}),  # D-338: the session's Keychain seam
    "StarEncryptedFiles": frozenset({"clear", "digits", "fileName", "folder", "home", "key", "lockOpen", "lockSeal", "madeKey",
                                     "put", "read", "reading", "symmetric", "utf8Words", "writeOptions",}),  # D-330: the offline copy's files
    "StarDemoLine": frozenset({"chosenTheme",  # D-353: the Appearance sheet (I9c2b)
        "app", "body", "region", "roleName", "scheme", "shown",}),
    "StarDemoPicker": frozenset({"hold",  # D-351: More > Language
        "app", "body", "chosenSchool", "onDrawn", "shownLanguage", "wasReset",}),
    "StarDemoPickerPage": frozenset({"chosenTheme",  # D-353: the Appearance sheet (I9c2b)
        "app", "body", "chosenSchool", "direction", "onDrawn", "region", "scheme",
                                     "shown", "wasReset",}),
    "StarDemoRoleStep": frozenset({"chosenTheme",  # D-353: the Appearance sheet (I9c2b)
        "app", "body", "chosenSchool", "region", "roleKey", "scheme", "shown", "wasReset",}),
    "StarDemoShell": frozenset({"looks",  # D-353: the Appearance sheet (I9c2b)
        "hold",  # D-351: More > Language
        "app", "body", "held",}),
    "StarDirection": frozenset({"plain", "resolved",}),
    "StarEmptyState": frozenset({"chosenTheme",  # D-353: the Appearance sheet (I9c2b)
        "body", "detail", "friendly", "region", "scheme", "title",}),
    "StarErrorState": frozenset({"body", "friendly", "onRetry", "once", "refusal", "retryWords", "words",}),
    "StarFieldKind": frozenset({"accountName", "existingPassword", "freeText", "freshPassword", "privateText",
                                "signInCode",}),
    "StarFonts": frozenset({"arabicName", "face", "familyName", "lines", "naturalLine", "ready", "register",
                            "uiName",}),
    "StarLanguage": frozenset({"arabic", "english", "french", "german", "school",}),
    "StarListRow": frozenset({"chosenTheme",  # D-353: the Appearance sheet (I9c2b)
        "body", "detail", "eyebrow", "friendly", "onTap", "region", "scheme", "title",}),
    "StarLook": frozenset({"chosenFill",  # D-352: the kit choices
        "accent", "arabic", "colors", "friendly", "of", "reading", "style",}),
    "StarMark": frozenset({"across", "body",}),
    "StarMoreView": frozenset({"chosenTheme",  # D-353: the Appearance sheet (I9c2b)
        "languageNote", "onLanguage",  # D-351: More > Language
        "body", "entered", "onOpen", "region", "scheme", "shell", "shown",}),
    "StarNothingWaitingPicture": frozenset({"across", "body",}),
    "StarNotice": frozenset({"chosenTheme",  # D-353: the Appearance sheet (I9c2b)
        "body", "friendly", "ownDirection", "region", "scheme", "shade", "symbol", "tone",
                             "words",}),
    "StarNotifications": frozenset({"follow", "listPart", "row",}),
    "StarNotificationsView": frozenset({"chosenTheme",  # D-353: the Appearance sheet (I9c2b)
        "body", "onOpen", "region", "scheme", "shell", "shown", "tick",}),
    "StarOneTry": frozenset({"attempt", "running",}),
    "StarPressStyle": frozenset({"makeBody",}),
    "StarPrimaryButton": frozenset({"chosenTheme",  # D-353: the Appearance sheet (I9c2b)
        "body", "brand", "enabled", "friendly", "onTap", "region", "scheme", "words",}),
    "StarQuietButton": frozenset({"chosenTheme",  # D-353: the Appearance sheet (I9c2b)
        "body", "enabled", "friendly", "onTap", "region", "scheme", "words",}),
    "StarRadius": frozenset({"lg", "md", "pill", "sm", "xl", "xxl", "xxxl",}),
    "StarSecondaryButton": frozenset({"chosenTheme",  # D-353: the Appearance sheet (I9c2b)
        "body", "friendly", "onTap", "region", "scheme", "words",}),
    "StarSecretEntry": frozenset({"concealed", "entry", "face", "fieldName", "ink", "kind", "makeCoordinator",
                                  "makeUIView", "typing", "updateUIView",}),
    "StarSecretKeeper": frozenset({"entry", "restoring", "sync", "textField", "textFieldDidBeginEditing",
                                   "textFieldDidChangeSelection", "textFieldDidEndEditing", "textFieldShouldReturn",
                                   "typing",}),
    "StarSecureStore": frozenset({"add", "clear", "clearAll", "delete", "gone", "prepare", "put", "query", "read",
                                  "reading", "servicePrefix", "store",}),  # D-330: add, add-only
    "StarShellBarItem": frozenset({"chosenTheme",  # D-353: the Appearance sheet (I9c2b)
        "body", "chosen", "onTap", "region", "scheme", "words",}),
    "StarShellBell": frozenset({"chosenTheme",  # D-353: the Appearance sheet (I9c2b)
        "body", "onTap", "region", "scheme", "shown", "spoken", "waiting",}),
    "StarShellEnd": frozenset({"shell", "watch",}),
    "StarShellNames": frozenset({"moduleName",}),
    "StarShellPage": frozenset({"appearanceOpen", "chosenTheme", "looks", "sizeKey", "typeSize",  # D-353: the Appearance sheet (I9c2b)
        "hold", "languageNote", "used",  # D-351: More > Language
        "app", "body", "region", "scheme", "shell", "shown", "tab", "tick",}),
    "StarShellState": frozenset({"ending", "shell", "tick",}),
    "StarShellTab": frozenset({"calendarTab",  # D-374: the calendar (I10c)
        "barTabs", "timetableTab",  # D-373: the timetable (I10b) and the bar from barModules()
        "announcementsTab", "choosesMore",  # D-372: Announcements, opened from More (I10a)
        "languageTab",  # D-351: More > Language
        "homeTab", "moreTab", "noticesTab", "of",}),
    "StarShownLanguage": frozenset({"body", "shown",}),
    "StarSignatureCheck": frozenset({"data", "verifyEd25519",}),
    "StarSketch": frozenset({"block", "classicBrand", "school",  # D-354: the onboarding pages that send nothing (I8b2a)
        "disc", "mark", "markFolioLeft", "markFolioRight", "markOutline", "markStar",
                             "nothingWaiting", "outline", "sparkle",}),
    "StarSpace": frozenset({"lg", "md", "sm", "xl", "xs", "xxl", "xxs", "xxxl",}),
    "StarStoreEntry": frozenset({"chosenDarkMode", "chosenTheme", "displaySizes",  # D-353: the Appearance sheet (I9c2b)
        "chosenLanguage",  # D-351: More > Language
        "appLock", "appLockEarlierOwner", "appLockOwner", "checkoutHeld", "demoProgress",
                                 "expiredTryAt", "held", "lockInfo", "owner", "pendingSignOut", "sessionKey",
                                 "sessions", "offlineKey", "lockDataKey",}),  # D-330: the offline files' key; D-333: the lock's wrapped data key
    "StarStoreName": frozenset({"choices",  # D-351: More > Language
        "checkout", "demo", "lock", "offline", "pending", "pending2", "session",}),
    "StarStoreRead": frozenset({"absent", "found", "unavailable",}),
    "StarTagColors": frozenset({"ink", "soft",}),
    "StarTags": frozenset({"all", "amberTag", "blueTag", "cyanTag", "emeraldTag", "fuchsiaTag", "pair", "roseTag",
                           "tealTag", "violetTag",}),
    "StarText": frozenset({"aligned", "body", "layout", "look", "ownDirection", "paint", "scale", "which", "words",}),
    "StarTextField": frozenset({"chosenTheme",  # D-353: the Appearance sheet (I9c2b)
        "body", "contentKind", "entry", "fieldName", "friendly", "hideWords", "inPlain",
                                "kind", "region", "revealed", "scheme", "showWords", "typing",}),
    "StarTextRole": frozenset({"bodyLarge", "bodyMedium", "bodySmall", "headlineMedium", "headlineSmall",
                               "labelLarge", "labelMedium", "labelSmall", "titleLarge", "titleMedium", "titleSmall",}),
    "StarTextStyle": frozenset({"faceWeight", "fontName", "letterSpacing", "pointSize", "rowHeight", "scalesWith",
                                "starFont", "starUIFont",}),
    "StarThemeAccentColors": frozenset({"brand", "brandHover", "brandSoft", "forDark", "onDarkMuted",}),
    "StarThemeName": frozenset({"classic", "graphite", "ocean", "plum",}),
    "StarThemes": frozenset({"accents", "defaultTheme",}),
    "StarToastHost": frozenset({"chosenTheme",  # D-353: the Appearance sheet (I9c2b)
        "body", "region", "scheme", "words",}),
    "StarToday": frozenset({"chips", "comingUpPart", "joinedDetail", "monthsShort", "needsPart", "offlineWords",
                            "row", "section",}),
    "StarTodayView": frozenset({"chosenTheme",  # D-353: the Appearance sheet (I9c2b)
        "body", "onOpen", "region", "scheme", "shell", "showAll", "shown", "tick",}),
    "StarTone": frozenset({"error", "info", "success", "warning",}),
    "StarTouch": frozenset({"minTarget",}),
    "StarType": frozenset({"style",}),
    "StarWindowEnd": frozenset({"app", "finish", "watch",}),
    "StarWordKey": frozenset({"calendarAbsence", "calendarAllChildren", "calendarChildState", "calendarCollectedBy", "calendarCollectorRelation", "calendarDay", "calendarDayToday", "calendarEmpty", "calendarEvent", "calendarEventCancelled", "calendarEventSpan", "calendarHomework", "calendarMonth", "calendarNext", "calendarPayment", "calendarPickup", "calendarPrevious", "calendarStateGraded", "calendarStateMissing", "calendarStateStarted", "calendarStateTodo", "calendarTruncated", "familyListSeparator", "homeworkHandedIn", "moduleCalendar",  # D-374: the calendar (I10c)
        "moduleTimetable", "timetableNoLessons", "timetableNone", "timetableTimes", "weekdaysLong0", "weekdaysLong1", "weekdaysLong2", "weekdaysLong3", "weekdaysLong4", "weekdaysLong5", "weekdaysLong6",  # D-373: the timetable (I10b)
        "newPasswordBody", "newPasswordLabel", "newPasswordSave", "newPasswordTitle", "passwordRejectedPersonal", "passwordRejectedWeak", "passwordRules", "recoveryCodesBody", "recoveryCodesKept", "recoveryCodesOnce", "recoveryCodesSignInAgain", "recoveryCodesTitle", "setupTwoStepBody", "setupTwoStepKeyHint", "setupTwoStepKeyLabel", "setupTwoStepNewKey", "setupTwoStepShowKey", "setupTwoStepTitle", "setupTwoStepTurnOn",  # D-357: set-up, the recovery codes and the new password (I8b2b)
        "twoStepBody", "twoStepCodeLabel", "twoStepRecoveryLabel", "twoStepUseAuthenticator", "twoStepUseRecovery", "twoStepVerify",  # D-356: Sign in and the two-step code wired, behind the hold (I8b2b)
        "announcementsNone", "announcementsPinned", "familyPageMissing", "keptNote", "moduleAnnouncements", "moduleScreenPending",  # D-372: Announcements (I10a)
        "poweredBy", "signInAgainBody", "signInAgainTitle", "signInButton", "signInCheckDetails", "signInEmailLabel", "signInHidePassword", "signInPasswordLabel", "signInShowPassword", "signInTitle", "signInWrong",  # D-355: Sign in, drawn and inert (I8b2b)
        "refusalClosedBody", "refusalClosedTitle", "refusalPasswordBody", "refusalPasswordTitle", "refusalPlatformBody", "refusalPlatformTitle", "refusalStudentBody", "refusalStudentTitle", "refusalTwoStepBody", "refusalTwoStepTitle", "refusalUnknownBody", "refusalUnknownTitle", "startAgainWords", "twoStepEnded", "twoStepTitle", "updateRequiredBody", "updateRequiredTitle", "versionLine", "welcomeBody", "welcomeExploreDemo", "welcomeTitle",  # D-354: the onboarding pages that send nothing (I8b2a)
        "appearance", "appearancePreview", "appearancePreviewText", "appearanceTheme", "coloursDark", "coloursLight", "coloursMode", "coloursSystem", "displayDefault", "displayExtraLarge", "displayLarge", "displaySize", "displaySizeNote", "displaySmall", "moduleHomework", "themeClassic", "themeGraphite", "themeOcean", "themePlum",  # D-353: the Appearance sheet (I9c2b)
        "badgeOverflow",  # D-352: the kit choices
        "languageAr", "languageDe", "languageEn", "languageFr", "languageNote", "languageSystem", "settingsLanguage",  # D-351: More > Language
        "attendanceTryAgain", "brandWordmark", "cdBack", "cdNotifications", "dateDayMonthYear",
                              "demoBadge", "demoChooseRole", "demoChooseSchool", "demoEnd", "demoIntro", "demoReset",
                              "demoResetDone", "demoSwitchRole", "homeActionOpen", "homeActionPay",
                              "homeActionReview", "homeActionSign", "homeComingUp", "homeGreetingAfternoon",
                              "homeGreetingEvening", "homeGreetingMorning", "homeNeedFill", "homeNeedPay",
                              "homeNeedSign", "homeNeedsYou", "homeShowFewer", "loadMore", "moduleNotifications",
                              "moduleToday", "monthsShort0", "monthsShort1", "monthsShort10", "monthsShort11",
                              "monthsShort2", "monthsShort3", "monthsShort4", "monthsShort5", "monthsShort6",
                              "monthsShort7", "monthsShort8", "monthsShort9", "moreSearch", "moreWebOnly", "navMore",
                              "notificationsEmpty", "notificationsMarkAll", "notificationsReadFailed",
                              "notificationsUnread", "offlineDateTime", "offlineLastUpdated", "problemBusy",
                              "problemGeneric", "problemNotAvailable", "problemNotOpen", "problemOffline",
                              "problemScreenBusy", "problemScreenUnavailable", "problemServer",
                              "problemServiceUnreachable", "roleBoard", "roleGuardian", "rolePrincipal", "roleStaff",
                              "roleStudent", "roleTeacher", "roleVicePrincipal", "todayAllClear", "todayDue",
                              "todayLessonTime", "todayLessons", "todayTitle", "todayToFill", "todayToPay",
                              "todayToSign",}),
    "StarWords": frozenset({"appLanguage",  # D-351: More > Language
        "answer", "countPattern", "inLanguage", "own", "phrase", "resolve", "settle",}),
}
SWIFT_APP_LOCALS = frozenset({
    # D-374: the calendar (I10c)
    "allowed", "bar", "card", "childName", "drawing", "telling", "together", "childState", "lineText", "month", "onStep", "own", "relation", "shownBar", "shownCard", "shownDay", "stateText", "taker", "who", "whose",
    # D-373: the timetable (I10b)
    "barHeld", "chip", "lesson", "shownChip", "shownLesson", "shownSlot", "tabs", "term", "times", "week",
    # D-357: set-up, the recovery codes and the new password (I8b2b)
    "broke", "captured", "changing", "coder", "fresh", "givenCapture", "keyed", "keying", "onCodesKept", "onShowKey", "onSubmitPassword", "onTurnOn", "ownPage", "told", "uiView", "watching", "whenChanged", "whenKept", "whenKey", "whenSent",
    # D-372: Announcements (I10a)
    "loadedAt", "shownTab", "time",
    # D-356: Sign in and the two-step code wired, behind the hold (I8b2b)
    "coding", "entered", "lead", "miss", "onSignIn", "onSubmit", "onSubmitCode", "onSubmitSignIn", "word",
    # D-355: Sign in, drawn and inert (I8b2b)
    "hideSaying", "ready", "showSaying", "signing", "topNotice",
    # D-354: the onboarding pages that send nothing (I8b2a)
    "back", "backSaying", "classic", "ended", "fromLeft", "fromTop", "gable", "isWelcome", "onBackToSignIn", "onBackToWelcome", "onDemo", "onboard", "showing", "tall", "versionWords", "whenBack", "wide",
    # D-353: the Appearance sheet (I9c2b)
    "book", "by", "column", "labels", "lines", "loaded", "looks", "minScale", "mode", "modes", "phone", "step", "tag", "textScale", "themes", "under",
    # D-352: the kit choices and the family tile (I9c2a)
    "colours", "deep", "edge", "icon", "onPick", "other", "picks", "said", "slot", "slots", "titled", "waiting", "waitingSaid",
    # D-351: More > Language (I9c1)
    "appShown", "hold", "inDemoOf", "keeping", "named", "ring", "schoolKey", "talk", "verdict",
    "above", "accent", "added", "after", "amber", "amount", "app", "appPattern", "appWords", "arabic", "asInfo",
    "asked", "at", "axis", "base", "before", "bytes", "called", "caret", "change", "child", "chosen", "chosenSchool",
    "cleared", "closed", "closer", "code", "colors", "configuration", "content", "context", "core", "corner",
    "corners", "counted", "curve", "cx", "cy", "darkSoft", "darkStrong", "data", "day", "described", "digits",
    "editMenuForCharactersIn", "entry", "extra", "face", "family", "field", "figure", "file", "files", "folder",
    "folio", "found", "friendly", "given", "goal", "guardian", "heading", "heft", "held", "here", "hex", "holding",
    "ink", "inner", "isDark", "item", "joined", "keeper", "kept", "key", "keys", "kids", "kind", "known", "labelled",
    "later", "letters", "lilac", "line", "list", "look", "made", "make", "many", "mark", "marked", "marker",
    "message", "middle", "mint", "module", "moment", "monthWords", "n", "names", "next", "note", "now", "offered",
    "onDrawn", "onOpen", "onRetry", "onTap", "openModule", "opened", "order", "others", "ownDirection", "pad",
    "paint", "paper", "part", "pattern", "pick", "picked", "place", "points", "publicKey", "r", "range", "reading",
    "reason", "replacementString", "rest", "retry", "retryLabel", "row", "rows", "saved", "say", "saying", "scalar",
    "scale", "scene", "scheme", "school", "search", "secret", "seen", "shade", "shell", "shift",
    "shouldChangeCharactersIn", "showAll", "shown", "shownDay", "shownLabel", "shownLine", "shownList", "shownPart",
    "shownPattern", "shownRows", "side", "signature", "sizes", "sky", "soft", "solid", "span", "spoken", "star",
    "state", "status", "store", "string", "strong", "style", "suggestedActions", "tally", "tap", "theme", "tick",
    "tile", "tone", "tongue", "track", "tray", "trouble", "typing", "unit", "unreadWords", "used", "values",
    "waitingCount", "wght", "which", "who", "window", "wipe", "wordmark", "words", "work",
    "support", "sealed", "box", "plain", "listed", "byte", "encoded",  # D-330
    "usable", "stored",  # R3's E-M1 and E-L2 on #278
    "dataKey", "wrapped", "privateKey", "access", "privateAttributes", "attributes",  # D-332: the lock key
    "parts", "raw", "stores", "provider",  # D-333: the data-key layer, its seal, and the launch wipe
})
SWIFT_APP_NAMES = (SWIFT_APP_TYPES, SWIFT_APP_MEMBERS, SWIFT_APP_LOCALS)
# #257 delta review (U1): an SDK name without Apple's prefix (Calendar, NotificationCenter) must not become the app's
# own. A type the app declares starts with Star or Shell; a member or local starts with a lower-case letter, so it is
# never a type's name; and after a `.` an app member passes only when its receiver is `self`, an app type or an app
# local, or the result of an app type's initialiser (`ShellView().body`); never another call's result or an API name
# (`Text(...).userActivity` fails).
SWIFT_APP_TYPE_NAME = re.compile(r"(?:Star|Shell)\w*")
SWIFT_APP_VALUE_NAME = re.compile(r"[a-z_]\w*")
# #257 review (W1): a member is its own type's, so `self.` and a typed local reach only that type's members; and the
# app never declares a member named like a SwiftUI view modifier or one of the API types' members it could be confused
# with (`userActivity`, Handoff), but for the protocol requirements it must declare.
SWIFT_REQUIRED_MEMBERS = frozenset({"body"})
SWIFT_UI_MEMBER_NAMES = frozenset("""
    accessibilityAction accessibilityHidden accessibilityLabel accessibilityValue alert allowsHitTesting animation
    background blur border buttonStyle clipShape clipped contextMenu cornerRadius disabled environment
    environmentObject fileExporter fileImporter fileMover focused font foregroundColor foregroundStyle frame gesture
    handlesExternalEvents help hidden id ignoresSafeArea keyboardShortcut labelStyle layoutPriority lineLimit
    listStyle mask navigationTitle offset onAppear onChange onContinueUserActivity onDisappear onDrag onDrop
    onHover onLongPressGesture onOpenURL onReceive onSubmit onTapGesture opacity overlay padding photosPicker
    position preference privacySensitive redacted refreshable rotationEffect safeAreaInset scaleEffect searchable
    sensoryFeedback shadow sheet shareLink submitLabel swipeActions tag task textContentType textSelection tint
    toolbar transition userActivity widgetURL zIndex
    dropDestination pasteDestination importsItemProviders exportsItemProviders onCopyCommand onCutCommand
    onPasteCommand copyable cuttable draggable
""".split())  # #258 review (X1): a declared member does not hide SwiftUI's own, so `self.dropDestination` reaches View's
# A declared name in Apple's own naming (UIDevice, NSString, CLLocation): the SDK's, so the app never declares one.
SWIFT_SDK_STYLE = re.compile(r"(?:UI|NS|CF|CG|CA|CI|AV|CL|MK|UN|WK|SK|SF|LA|PH|CN|EK|HK|GK|SC|XC|OS|MT|NW)[A-Z]\w*|os_\w*|dispatch_\w*")
SWIFT_NAME = re.compile(r"(?<!\w)([@#$]?)(`?)([A-Za-z_]\w*)")
_SWIFT_TYPE_WORDS = r"struct|class|enum|actor|extension|protocol"
_SWIFT_WORD = re.compile(r"`?([A-Za-z_]\w*)`?")


def _swift_scopes(code: str) -> list:
    """For each position of [code] (strings and comments blanked), whether its innermost brace is a type's body:
    a list of (open, close, type) spans, type the type's (or the extended type's) name, or "" for another brace."""
    spans, stack = [], []
    for i, c in enumerate(code):
        if c == "{":
            head_start = max(code.rfind(x, 0, i) for x in ";{}\n") + 1
            head = code[head_start:i]
            named = re.search(rf"\b(?:{_SWIFT_TYPE_WORDS})\s+`?([A-Za-z_]\w*)", head)
            is_type = named.group(1) if named and not re.search(r"\b(?:func|init|var|let|subscript)\b|=", head) else ""
            stack.append((i, is_type))
        elif c == "}" and stack:
            start, is_type = stack.pop()
            spans.append((start, i, is_type))
    spans += [(start, len(code), is_type) for start, is_type in stack]
    return spans


def _swift_in_type(spans: list, at: int):
    """True if [at]'s innermost brace is a type's body, False if another brace's, None at the top level."""
    inner = None
    for start, end, is_type in spans:
        if start < at <= end and (inner is None or start > inner[0]):
            inner = (start, is_type)
    return None if inner is None else inner[1]


def _swift_owner(spans: list, at: int) -> str | None:
    """The type whose body most closely encloses [at] (W1), or None."""
    inner = None
    for start, end, owner in spans:
        if owner and start < at <= end and (inner is None or start > inner[0]):
            inner = (start, owner)
    return None if inner is None else inner[1]


def _swift_local_type(code: str, spans: list, declarations: list, name: str, at: int) -> str | None:
    """The app type a local [name] holds where it is used at [at] (#258 review X2): its nearest declaration before
    [at] in a scope that encloses [at], read as `let|var name: T` or `let|var name = T(...)` ending the statement.
    Any other form (a closure's or a function's parameter, `guard let`, a tuple, a ternary, `T(...).member`), or no
    such declaration, is None: the reader cannot tell, so the member fails closed."""
    def scope(pos: int):
        inner = None
        for start, end, _ in spans:
            if start < pos <= end and (inner is None or start > inner[0]):
                inner = (start, end)
        return inner
    best = None
    for n, kind, pos in declarations:
        if n != name or kind != "local" or pos >= at:
            continue
        where = scope(pos)
        if where is not None and not (where[0] < at <= where[1]):
            continue
        if best is None or pos > best:
            best = pos
    if best is None:
        return None
    head = code[max(code.rfind("\n", 0, best), max(code.rfind(c, 0, best) for c in "{(;,")) + 1:best]
    if not re.fullmatch(r"\s*(?:let|var)\s+`?", head):
        return None  # a parameter, a pattern or a tuple: not a plain declaration
    rest = code[best + len(name):].lstrip("`")
    typed = re.match(r"\s*:\s*`?([A-Za-z_]\w*)`?\s*(?:=|[;\n}])", rest)
    if typed:
        return typed.group(1)
    made = re.match(r"\s*=\s*`?([A-Za-z_]\w*)`?\s*\(", rest)
    if not made:
        return None
    depth, j = 0, made.end() - 1
    while j < len(rest):
        depth += {"(": 1, ")": -1}.get(rest[j], 0)
        if depth == 0:
            break
        j += 1
    after = rest[j + 1:]
    if re.match(r"\s*\.", after):  # #258 review (Y1): a `.member` on the next line continues the expression
        return None
    return made.group(1) if re.match(r"[ \t]*(?:[;\n}]|$)", after) else None


def _swift_top_commas(code: str, start: int, stops: str) -> list:
    """The positions just after each top-level `,` from [start] to the statement's end (a top-level newline, `;`,
    `{`, `}` or one of [stops])."""
    out, depth = [], 0
    for i in range(start, len(code)):
        c = code[i]
        if c in "([" or c == "<" and code[i - 1] != "-":
            depth += 1
        elif c in ")]" or c == ">" and code[i - 1] != "-":
            depth = max(depth - 1, 0)
        elif depth == 0 and (c in "\n;{}" or c in stops):
            break
        elif depth == 0 and c == ",":
            out.append(i + 1)
    return out


def _swift_paren_names(code: str, open_at: int) -> list:
    """The (name, position) pairs of a parameter list or tuple pattern whose `(` is at [open_at]: in each top-level
    item, every word before its first top-level `:` (a label and a name), or the item's words for a tuple."""
    out, depth, item_start, i = [], 0, open_at + 1, open_at
    items = []
    while i < len(code):
        c = code[i]
        if c in "([" or c == "<" and code[i - 1] != "-":
            depth += 1
        elif c in ")]" or c == ">" and code[i - 1] != "-":
            depth -= 1
            if depth == 0:
                items.append((item_start, i))
                break
        elif c == "," and depth == 1:
            items.append((item_start, i))
            item_start = i + 1
        i += 1
    for a, b in items:
        part = code[a:b]
        head = part.split(":", 1)[0] if ":" in part else part
        head = head.split("=", 1)[0]
        for m in _SWIFT_WORD.finditer(head):
            if m.group(1) not in SWIFT_KEYWORDS:
                out.append((m.group(1), a + m.start(1)))
    return out


def swift_declarations(source: str) -> list:
    """The names [source]'s Swift declares, as (name, kind, position): kind is "type", "member" or "local" (D-319,
    #257 review S1). It over-reads rather than under-reads: a word it takes for a declaration must be on the list."""
    code = swift_code_text(source)
    spans = _swift_scopes(code)
    out = []

    def add(name: str, at: int, kind: str | None = None) -> None:
        if name in SWIFT_KEYWORDS or name == "_" or any(at == seen for _, _, seen in out):
            return
        if kind is None:
            where = _swift_in_type(spans, at)
            kind = "member" if where else "local"
        out.append((name, kind, at))

    for m in re.finditer(r"(?<![\w.])(struct|class|enum|actor|protocol|typealias|associatedtype)\s+`?([A-Za-z_]\w*)", code):
        where = _swift_in_type(spans, m.start())
        add(m.group(2), m.start(2), "type" if where is None else "member" if where else "local")
        generic = re.compile(r"\s*<").match(code, m.end())
        if generic:
            add_names = _swift_paren_names(code, generic.end() - 1)
            for name, at in add_names:
                add(name, at, "local")
    for m in re.finditer(r"(?<![\w.])(func|init|subscript)\b\s*\??\s*`?([A-Za-z_]\w*)?`?", code):
        if m.group(2) and m.group(1) == "func":
            add(m.group(2), m.start(2))
        rest = re.compile(r"\s*(<)?").match(code, m.end())
        at = rest.end()
        if rest.group(1):
            for name, pos in _swift_paren_names(code, at - 1):
                add(name, pos, "local")
            depth, j = 0, at - 1
            while j < len(code):
                depth += {"<": 1, ">": -1}.get(code[j], 0)
                j += 1
                if depth == 0:
                    break
            at = j
        paren = re.compile(r"\s*\(").match(code, at)
        if paren:
            for name, pos in _swift_paren_names(code, paren.end() - 1):
                add(name, pos, "local")
    # D-340: after `case`, a name followed by a `.` is a pattern's type (`case StarTextRole.bodyLarge:`), never a
    # declaration, as an enum case's name is never followed by a dot; any other word is read as before.
    def a_case_pattern(keyword: str, end: int) -> bool:
        return keyword == "case" and re.compile(r"`?\s*\.").match(code, end) is not None

    for m in re.finditer(r"(?<![\w.])(let|var|case)\s+(\(|`?[A-Za-z_]\w*)", code):
        if m.group(2) == "(":
            for name, pos in _swift_paren_names(code, m.start(2)):
                add(name, pos, "local")
            continue
        if not a_case_pattern(m.group(1), m.end(2)):
            add(m.group(2).lstrip("`"), m.start(2))
        for after in _swift_top_commas(code, m.end(), ":" if m.group(1) == "case" else ""):
            nxt = re.compile(r"\s*(?:(?:let|var)\s+)?(\(|`?[A-Za-z_]\w*)").match(code, after)
            if nxt and nxt.group(1) == "(":
                for name, pos in _swift_paren_names(code, nxt.start(1)):
                    add(name, pos, "local")
            elif nxt and not a_case_pattern(m.group(1), nxt.end(1)):
                add(nxt.group(1).lstrip("`"), nxt.start(1))
    for m in re.finditer(r"(?<![\w.])for\s+(?:case\s+)?(\(|`?[A-Za-z_]\w*)", code):
        if m.group(1) == "(":
            for name, pos in _swift_paren_names(code, m.start(1)):
                add(name, pos, "local")
        else:
            add(m.group(1).lstrip("`"), m.start(1), "local")
    for m in re.finditer(r"\{\s*(?:\[[^\]]*\]\s*)?(\([^(){}]*\)|[\w\s,`]+?)\s*(?:throws\s*)?(?:->\s*[\w.?!]+\s*)?\bin\b", code):
        group = m.group(1)
        if group.startswith("("):
            for name, pos in _swift_paren_names(code, m.start(1)):
                add(name, pos, "local")
        else:
            for w in _SWIFT_WORD.finditer(group):
                add(w.group(1), m.start(1) + w.start(1), "local")
    return out


def _swift_init_callee(code: str, start: int, end: int) -> str | None:
    """D-340: when the name at [start, end) is an argument's label, `name:`, written straight after the `(` or a
    top-level `,` of a call whose callee is one plain name (`StarTextStyle(fontName: ...)`), that name; else None. A
    struct's memberwise initialiser takes its stored properties' names as labels, so such a label is that type's
    member. A callee after a `.` (`x.StarFoo(`) or a ternary's `b :` is no such label."""
    if not re.compile(r"\s*:(?!:)").match(code, end) or not re.search(r"[(,]\s*$", code[:start]):
        return None
    depth, j = 0, start - 1
    while j >= 0:
        c = code[j]
        if c in ")]}":
            depth += 1
        elif c in "([{":
            if depth == 0:
                break
            depth -= 1
        j -= 1
    if j < 0 or code[j] != "(":
        return None
    callee = re.search(r"(?<![\w.$`])([A-Za-z_]\w*)\s*$", code[:j])
    return callee.group(1) if callee else None


# D-353 (the liaison's ruling Q3): the chosen colour theme reaches every view that builds a look through one
# environment value of the app's own, declared in StarAppearance.swift's one extension of EnvironmentValues and read as
# the key path `\\.starTheme`; no other file extends EnvironmentValues, and no other value is the app's.
SWIFT_APP_ENVIRONMENT = frozenset({"starTheme"})
SWIFT_APP_ENVIRONMENT_HOME = "iosApp/StarApp/StarAppearance.swift"


def swift_environment_problems(r: str, code: str) -> list:
    """[r]'s extensions of EnvironmentValues (D-353): only in its home, once, declaring the listed value alone."""
    out = []
    found = list(re.finditer(r"(?<![\w.])extension\s+(?:SwiftUI\s*\.\s*)?EnvironmentValues\b", code))
    if found and (r != SWIFT_APP_ENVIRONMENT_HOME or len(found) != 1):
        out.append(f"{r}: extends EnvironmentValues; the app's one environment value is starTheme, in "
                   f"{SWIFT_APP_ENVIRONMENT_HOME} alone (D-353)")
    if r == SWIFT_APP_ENVIRONMENT_HOME and found:
        body = code[found[0].end():]
        depth, end = 0, 0
        for k, c in enumerate(body):
            depth += {"{": 1, "}": -1}.get(c, 0)
            if c == "}" and depth == 0:
                end = k
                break
        declared = set(re.findall(r"(?<![\w.])var\s+`?(\w+)", body[:end]))
        if declared != set(SWIFT_APP_ENVIRONMENT):
            out.append(f"{r}: the extension of EnvironmentValues declares {sorted(declared)}, not the listed "
                       f"{sorted(SWIFT_APP_ENVIRONMENT)} (D-353)")
    return out


def swift_allowlist_problems(r: str, source: str, names: tuple = SWIFT_APP_NAMES) -> list:
    """The app's Swift file [r]: every name in its code outside the closed list (D-319), and every name it declares
    that [names] (types, members, locals) does not hold. A `#name` is judged whole; a backtick name is a name, never
    a keyword; `$name` is the name. After a `.`, an app name passes only as a member; after a module, only an API
    name. Text takes only a literal, `verbatim:` or a name (a String value)."""
    types, members, locals_ = names
    source = swift_app_view(r, source)
    extra_api = SWIFT_FONT_API if r == SWIFT_FONT_FILE else frozenset()
    if not isinstance(members, dict):  # a set: the same members for every listed type (the tests' short form)
        members = {t: frozenset(members) for t in types}
    code = swift_code_text(source)
    spans = _swift_scopes(code)
    out = swift_environment_problems(r, code)

    def report(at: int, text: str) -> None:
        out.append(f"{r}:{code.count(chr(10), 0, at) + 1}: {text}")

    declarations = swift_declarations(source)
    declared_types = {code[m.start(1):m.end(1)] for m in re.finditer(
        r"(?<![\w.])(?:struct|class|enum|actor|protocol|typealias|associatedtype)\s+`?([A-Za-z_]\w*)", code)}
    for name, kind, at in declarations:
        owner = _swift_owner(spans, at) if kind == "member" else None
        held = {"type": types, "member": members.get(owner, frozenset()), "local": locals_}[kind]
        if (name in SWIFT_ALLOWED_API or name in SWIFT_IMPORTS or name in SWIFT_ATTRIBUTES or name in SWIFT_KEYWORDS
                or name in SWIFT_FONT_API or any(name in names_ for names_ in SWIFT_FILE_API.values())
                or SWIFT_SDK_STYLE.fullmatch(name) or any(rule.fullmatch(name) for rule in (SWIFT_IO, SWIFT_LOGGING))):
            report(at, f"the app declares {name}, a name of the SDK's or Swift's own, so its uses could not be told "
                       f"apart (#257 review S1, D-319)")
        elif name not in held:
            report(at, f"a name the app declares that its closed list does not hold: {name} (a {kind}; a decision "
                       f"adds it to SWIFT_APP_NAMES, D-319)")
        elif kind == "member" and name in SWIFT_UI_MEMBER_NAMES and name not in SWIFT_REQUIRED_MEMBERS:
            report(at, f"the app declares a member {name}, a SwiftUI view modifier's name, so its uses could not be "
                       f"told apart (#257 review W1, D-319)")
        elif kind != "type" and not SWIFT_APP_VALUE_NAME.fullmatch(name) and name not in declared_types:
            report(at, f"the app declares {name} as a {kind}; a member or local starts with a lower-case letter, so "
                       f"it is never an SDK type's name (#257 delta review U1, D-319)")
    for m in re.finditer(r"(?<![\w.])(?:struct|class|enum|actor|protocol|typealias|associatedtype)\s+`?([A-Za-z_]\w*)", code):
        if not SWIFT_APP_TYPE_NAME.fullmatch(m.group(1)):
            report(m.start(1), f"the app declares a type {m.group(1)}; an app type's name starts with Star or Shell, so "
                               f"it is never an SDK type's (#257 delta review U1, D-319)")
    for m in SWIFT_NAME.finditer(code):
        sigil, tick, name = m.groups()
        why = None  # a rule's own reason, when it has one
        before = code[:m.start()].rstrip()
        after_dot = before.endswith(".") and not before.endswith("..")
        module = re.search(r"(?<![\w.])(\w+)\s*\.$", before) if after_dot else None
        if sigil == "#":
            ok = f"#{name}" in SWIFT_DIRECTIVES
        elif sigil == "@" and name in SWIFT_ATTRIBUTES:
            ok = True
        elif name in SWIFT_KEYWORDS and not tick:
            ok = True
        elif module and module.group(1) in SWIFT_IMPORTS:
            ok = name in SWIFT_ALLOWED_API or name in SWIFT_FILE_API.get(r, ())  # a module-qualified name: the SDK's
        elif after_dot and (typed := re.search(r"`?([A-Za-z_]\w*)`?\s*\.$", before)) \
                and typed.group(1) in types:
            # R2's M1 on #276 (D-348): after an app type, only that type's own members pass, a name on the API list
            # (the SDK's or the core's) too, so `StarToday.needs` is no member of StarToday's for being the frame's
            ok = name in members.get(typed.group(1), frozenset()) or (
                name == "allCases" and typed.group(1) in SWIFT_CASE_ITERABLE)  # Swift's own, from CaseIterable
            if not ok:
                why = (f"a Swift name outside the closed list: {name} ({typed.group(1)} has no member {name}: after an "
                       f"app type only its own members pass, a name of the SDK's or the core's too; R2's M1 on #276, "
                       f"D-348)")
        elif name in SWIFT_ALLOWED_API or name in SWIFT_IMPORTS or name in extra_api or name in SWIFT_FILE_API.get(r, ()):  # imports: their rule
            ok = True
        elif any(r == home and name == word and code.startswith(text, m.start())
                 for home, word, text in SWIFT_EXACT_TEXT_NAMES):
            ok = True  # D-353 (R2's L4 on #287): the one exact text, in its one file
        elif after_dot and before.endswith("\\.") and name in SWIFT_APP_ENVIRONMENT:
            ok = True  # D-353: the app's one environment value, read as a key path (\\.starTheme)
        elif after_dot:
            receiver = re.search(r"(?<![\w$])`?([A-Za-z_]\w*)`?\s*\.$", before)
            if not receiver and re.search(r"\)\s*\.$", before):  # a call's result: an app type's initialiser only
                close = before.rstrip()[:-1].rstrip()
                depth, j = 0, len(close) - 1
                while j >= 0:
                    depth += {")": 1, "(": -1}.get(close[j], 0)
                    if depth == 0:
                        break
                    j -= 1
                receiver = re.search(r"(?<![\w$.])`?([A-Za-z_]\w*)`?\s*$", close[:max(j, 0)])
                receiver = receiver if receiver and receiver.group(1) in types else None
            owner = None  # W1: the receiver's own type, whose members alone pass
            if not receiver and re.search(r"(?<![\w$])self\s*\?\s*\.$", before):
                owner = _swift_owner(spans, m.start())  # D-345: a weak `self?.` is the same type's self
            elif receiver and receiver.group(1) == "self":
                owner = _swift_owner(spans, m.start())
            elif receiver and receiver.group(1) in types:
                owner = receiver.group(1)
            elif receiver and receiver.group(1) in locals_:
                owner = _swift_local_type(code, spans, declarations, receiver.group(1), m.start())
            ok = bool(owner) and owner in types and name in members.get(owner, frozenset())
        else:
            here = _swift_owner(spans, m.start())
            ok = name in types or name in locals_ or name in members.get(here, frozenset())
            if not ok:  # D-340: a memberwise initialiser's label is its type's member
                callee = _swift_init_callee(code, m.start(), m.end())
                # R2 M1: only in the file that declares the type, so no other file builds one with values of its own
                # (a StarTextStyle with another face); other files take the values the type's own file makes
                ok = callee in types and callee in declared_types and name in members.get(callee, frozenset())
                # D-334: the SDK call's own label, in its exact text (`.onChange(of: phase)`), in its one file alone
                ok = ok or any(label == name and code[max(0, m.start() - len(before)):m.start()] == before
                               and code.startswith(after, m.end())
                               for before, label, after in SWIFT_SDK_LABELS.get(r, frozenset()))
        if ok and any(name in only and r != where for where, only in SWIFT_FILE_ONLY.items()) \
                and not (r == SWIFT_COVER_FILE and name in SWIFT_COVER_STYLE and _swift_in_cover(code, m.start())) \
                and not any(r == home and name == case and re.search(r"(?<![\w.])" + kind + r"\.$", before)
                            for home, kind, case in SWIFT_STYLE_NAMES_ELSEWHERE):
            ok = False  # #259 review: a name one file alone may use
        if ok and name == "Color" and r != SWIFT_TOKEN_FILE and SWIFT_COLOR_MADE.match(code, m.end()):
            ok = False  # R2 L1: a colour is made in the token file alone
        if ok and name == "Image" and SWIFT_COLOR_MADE.match(code, m.end()) and not re.compile(
                r"`?\s*\(\s*systemName\s*:").match(code, m.end()):
            ok = False  # R2 on #262 (L1): an image only from the system's symbols, never by name from the bundle
        if not ok:
            report(m.start(), why or f"a Swift name outside the closed list: {sigil}{name} (a decision adds it, D-319)")
    code = code.replace("`", "")
    # R2 L5 and N1: outside the token file, an implicit `.init(` (no type written before the dot) fails whatever it
    # holds: from a literal it is a look-up by name (`.foregroundColor(.init("Brand"))`, `.init(("Brand"))`), and from a
    # value (`.init(sample)`) it is one made at run time; the type it infers to cannot be read here, so it is closed.
    if r != SWIFT_TOKEN_FILE:
        for m in re.finditer(r"(?<![\w$)\]?!>`])\s*\.\s*init\s*\(", code):
            report(m.start(), "an implicit initialiser (`.init(` with no type before it), outside the token file: it may "
                              "look a value up by name, such as a colour in an asset catalogue (R2 L5, N1, D-340)")
    for m in re.finditer(r"(?<![\w$.])Text\s*\(\s*(?!verbatim\s*:|\x22|#+\x22|[A-Za-z_]\w*\s*[),])", code):
        report(m.start(), "Text with something other than a literal, verbatim: or a String value (D-319)")
    return out


def swift_problems(r: str, source: str) -> list:
    """A Swift file's findings (D-316): an import outside the closed list, anywhere in iosApp/; a logging name, in
    the app's own Swift (not iosApp/StarAppTests/). Read with comments blanked, so a comment that names one is none."""
    source = swift_app_view(r, source)  # D-340: the font file's exact look-ups, blanked
    code = re.sub(r"(?<=[\w$])`+(?=[\w$])", " ", swift_comments_blanked(source)).replace("`", "")  # a backtick name is the name (re-verify N2)
    out = []
    for m in SWIFT_IMPORT.finditer(code):
        line_start = code.rfind("\n", 0, m.start()) + 1
        before = code[line_start:m.start()]
        plain = SWIFT_IMPORT_PLAIN.match(code, m.start())
        lead_ok = re.fullmatch(r"[ \t]*", before) or r.startswith(SWIFT_TESTS) and re.fullmatch(r"[ \t]*@testable[ \t]+", before)
        tests_only = plain and plain.group(1) == "XCTest" and not r.startswith(SWIFT_TESTS)  # PR review: tests only
        # D-340: CoreText in the font file alone; the app's own module, `@testable`, in the tests alone (render tests)
        listed = plain and (plain.group(1) in SWIFT_IMPORTS or plain.group(1) == "CoreText" and not before.strip() and (r == SWIFT_FONT_FILE or r.startswith(SWIFT_TESTS))
                            or plain.group(1) == "StarApp" and r.startswith(SWIFT_TESTS) and before.strip() == "@testable")
        one_file = plain and r not in SWIFT_IMPORT_FILES.get(plain.group(1), frozenset({r}))  # D-322: CryptoKit's one file
        if not (lead_ok and listed) or tests_only or one_file:
            line = code.count("\n", 0, m.start()) + 1
            out.append(f"{r}:{line}: Swift import outside the closed list ({', '.join(sorted(SWIFT_IMPORTS))}), or not "
                       f"in its plain form: a module waits for a decision (D-316)")
    if not r.startswith(SWIFT_TESTS):
        for m in SWIFT_LOGGING.finditer(code):
            line = code.count("\n", 0, m.start()) + 1
            out.append(f"{r}:{line}: logging in app code: {(m.group(1) or m.group(2)).strip()} (no logs, so no pupil data in logs; D-316)")
    if not r.startswith(SWIFT_TESTS):
        for m in SWIFT_IO.finditer(code):
            line = code.count("\n", 0, m.start()) + 1
            name = next(g for g in m.groups() if g)
            if name in SWIFT_IO_ALLOWED.get(r, ()):  # D-324: the store's own, there alone
                continue
            # Round 2 (N3): a collection's `append(contentsOf:)` and `insert(contentsOf:)` and the `#filePath` literal
            # are no file reads.
            if name == "contentsOf" and re.search(r"\b(?:append|insert)\s*\(\s*$", code[:m.start()]) \
                    or name == "filePath" and code[:m.start()].endswith("#"):
                continue
            out.append(f"{r}:{line}: file I/O, storage by key or a look-up by name in app code: {name}; it waits for I5's "
                       f"decision (D-318)")
        # D-318 (M3, N1): a link a tap opens, written in a string's text, read on the strings alone (multi-line, raw,
        # escaped and interpolated strings too): a Markdown link `](` and an autolink `<scheme:`.
        # Read joined (a `(` brought in by an interpolation or a `+` on the line) and with `\u{...}` escapes of the
        # link's characters decoded (the re-verify at 5c2c0a82).
        strings = SWIFT_ESCAPE.sub(lambda e: chr(int(e.group(1), 16)) if int(e.group(1), 16) in (0x28, 0x29, 0x3A, 0x3C, 0x5B, 0x5D)
                                   else e.group(0), swift_string_text(source, joined=True))
        # A multi-line literal's backslash-newline joins its lines (`[a]\` then `(url)`), a raw one's `\#` too.
        # Every continuation is taken out, so any number in a row joins; a line after one is reported a line or so early.
        strings = re.sub(r"\\#*[ \t]*\n", "", strings)
        # An escape the reader cannot decode fails, closed (a `\u{` that is not 1 to 8 hex digits and `}`).
        for m in re.finditer(r"\\#*u(?!\{[0-9A-Fa-f]{1,8}\})", strings):
            line = strings.count("\n", 0, m.start()) + 1
            out.append(f"{r}:{line}: a string escape the gate cannot read, so it cannot see past it (D-318)")
        for m in SWIFT_LINK_TEXT.finditer(strings):
            line = strings.count("\n", 0, m.start()) + 1
            out.append(f"{r}:{line}: a link in a string's text, which a tap opens: {m.group(0)!r}; it waits for I5's "
                       f"decision (D-318)")
    if not r.startswith(SWIFT_TESTS):
        plain = swift_code_text(source)
        for m in SWIFT_COUNT_FORMAT.finditer(plain):
            if r == SWIFT_COUNT_FILE and source.find(SWIFT_COUNT_CALL) + 7 == m.start():
                continue  # the helper's own `String(format:locale:)` (its `format`, at that one place), its file's alone
            line = plain.count("\n", 0, m.start()) + 1
            out.append(f"{r}:{line}: a count or plural formatted outside StarCounts ({m.group(1) or m.group(2)}): the "
                       f"one helper gives the language's plural form with Western digits (D-050, D-344)")
        # R2's L2 on #268 (D-347): a value interpolated into any string in the app's Swift fails, so a count is never
        # made into text first and then shown whole (`let s = "\\(n) new"; Text(verbatim: s)`), skipping its plural:
        # words come from StarWords, counts from StarCounts, and a person's text is passed whole. The app has none.
        for m in SWIFT_INTERPOLATION.finditer(plain):
            line = plain.count("\n", 0, m.start()) + 1
            out.append(f"{r}:{line}: a value interpolated into a string in app code: words come from StarWords, counts "
                       f"from StarCounts, a person's text whole (D-347)")
        for m in SWIFT_RICH_TEXT.finditer(plain):
            line = plain.count("\n", 0, m.start()) + 1
            out.append(f"{r}:{line}: text read as markdown, a link or a key in app code ({m.group(1) or m.group(2)}): a "
                       f"person's words and the catalogue's show as plain text (D-349)")
        for m in SWIFT_TEXT_OF_VALUE.finditer(plain):
            if any(r == where and source.startswith(text, m.start()) and source.count(text) == 1
                   for where, text in SWIFT_TEXT_OF_VALUE_EXCUSED):
                continue
            line = plain.count("\n", 0, m.start()) + 1
            out.append(f"{r}:{line}: a value made into text in app code ({m.group(0).strip()}): a count goes through "
                       f"StarCounts, words through StarWords, a person's text whole (D-347)")
        for at in swift_verbatim_values(plain):
            line = plain.count("\n", 0, at) + 1
            out.append(f"{r}:{line}: a value interpolated into verbatim text, which skips a count's plural form: a count "
                       f"goes through StarCounts, words through the catalogue (D-344, D-346)")
    for m in SWIFT_BINDING.finditer(code):  # the tests' too: a bound symbol is no import the list can read
        line = code.count("\n", 0, m.start()) + 1
        out.append(f"{r}:{line}: a C symbol bound by name ({m.group(0)}), outside the import list (D-316)")
    return out


def xcstrings_link_problems(r: str, text: str) -> list:
    """D-342: every value of the app's string catalogue (JSON, read strictly, so its escapes are decoded), read for a
    link a tap opens, as the app's Swift strings and .strings files are (D-318). A catalogue the reader cannot read
    fails, closed."""
    def no_twice(pairs):
        keys = [k for k, _ in pairs]
        if len(keys) != len(set(keys)):
            raise ValueError("a key twice")
        return dict(pairs)
    try:
        doc = json.loads(text, object_pairs_hook=no_twice)
    except ValueError:
        return [f"{r}: not JSON, or a key twice, so the link check cannot read it (fail closed, D-342)"]
    out, stack = [], [((), doc)]
    # The I7c review's L1: a key with no value shows as itself, and a comment is text too, so both are read.
    if isinstance(doc, dict) and isinstance(doc.get("strings"), dict):
        for key in doc["strings"]:
            for m in SWIFT_LINK_TEXT.finditer(key):
                out.append(f"{r}: a link in a key of the wording catalogue, which shows as itself: {m.group(0)!r} (D-342)")
    while stack:
        where, value = stack.pop()
        if isinstance(value, dict):
            stack += [(where + (k,), v) for k, v in value.items()]
        elif isinstance(value, list):
            stack += [(where + (str(i),), v) for i, v in enumerate(value)]
        elif isinstance(value, str) and where[-1:] in (("value",), ("comment",)):
            for m in SWIFT_LINK_TEXT.finditer(value):
                out.append(f"{r}: a link in the wording catalogue ({'/'.join(where[1:3])}), which a tap opens: "
                           f"{m.group(0)!r} (D-342)")
    return out


def deny_hit(token: str, low: str, build: bool) -> bool:
    """Whether [low] (lower case) names the tracker [token]. In build scripts, catalogues, properties and lockfiles,
    anywhere it stands alone: a dotted plugin id or group (`io.sentry.android.gradle`), a map's value, a [plugins]
    entry (review A5). In sources, after a quote or colon (a library or class name in text; a word that only begins
    with one, "adjustment_requested", is no reference), or as a package part on an import line (`import io.sentry.Sentry`, not the app's own
    `import ...components.Segment`); a plain word in code ("segment") is no reference."""
    alone = r"(?<![a-z0-9_-])" + re.escape(token) + r"(?![a-z_])"  # main's trailing edge: "sentry2" still a hit (L1)
    if build:
        return re.search(alone, low) is not None
    return re.search(r'''[":']''' + re.escape(token) + r"(?![a-z_])", low) is not None or \
        re.search(r"(?m)^\s*import\s+(?:\S*\.)?" + re.escape(token) + r"\.", low) is not None  # a package part


def toml_tables(path, text: str, problems: list) -> dict:
    """[text] read as TOML; a file TOML cannot read (invalid, a template, a duplicate key, a byte-order mark: Python's
    reader takes none of them) is a finding that names it, read as empty (fail closed; D-243 review A4)."""
    try:
        return tomllib.loads(text)
    except (tomllib.TOMLDecodeError, RecursionError, ValueError) as e:  # too deep, or an integer too long (M5, L-c)
        problems.append(f"{rel(path)}: not valid TOML, so the gate cannot read its libraries ({e}); fix it (fail closed)")
        return {}


# An existing file the gate cannot read as text: not UTF-8, or a folder in a file's place (D-246).
UNREADABLE = "the gate cannot read it as UTF-8 text"


def text_of(path, problems: list, unreadable: set) -> str:
    """A file's text, or "" with a finding when it cannot be read as UTF-8 text: never read as empty in silence (review
    R3). [unreadable] holds the paths already reported, so a file two loops read is reported once (D-246 review)."""
    text = read_text(path)
    if text is None and path.exists() and path not in unreadable:
        unreadable.add(path)
        problems.append(f"{rel(path)}: {UNREADABLE}; save it as UTF-8 (fail closed)")
    return text or ""


# D-350 (the liaison): the render tests' fixed school clock ships in the framework, so it is called from the app's
# tests alone. Its one definition is in TEST_CLOCK_HOME; no shipped Kotlin and no app Swift names it otherwise.
TEST_CLOCK = re.compile(r"(?<![\w$])fixedSchoolClock(?![\w$])")  # a backtick is no word character, so `x` is read too
TEST_CLOCK_HOME = "shared/src/iosMain/kotlin/com/starucation/core/ios/IosShell.kt"
TEST_CLOCK_DEFINITION = re.compile(r"\bfun\s+fixedSchoolClock\s*\(")


def test_clock_problems(r: str, code: str, shipped: bool) -> list:
    """[r]'s uses of the render tests' fixed clock outside the tests ([code]: comments and strings out)."""
    if not shipped:
        return []
    found = list(TEST_CLOCK.finditer(code))
    if r == TEST_CLOCK_HOME:
        defined = list(TEST_CLOCK_DEFINITION.finditer(code))
        found = [m for m in found if not any(d.start() <= m.start() < d.end() for d in defined[:1])]
    return [f"{r}:{code.count(chr(10), 0, m.start()) + 1}: the render tests' fixed clock (fixedSchoolClock) outside "
            f"iosApp/StarAppTests: the app and the shipped core keep the system clock (D-350)" for m in found]


# D-371 (the liaison's ruling on I10-0b): a school's zone text reaches a platform's zone look-up only through the common
# rule (readSchoolZone, SchoolZone.kt), so a text that is not a region name never reads as the device's zone. The
# look-ups by text are a closed list of homes, each with its exact count: java.time's in the Android clock (javaZoneOf)
# and Foundation's in the iOS clock (its import and its one call in zoneOf). Every other shipped Kotlin names none.
ZONE_LOOKUP = re.compile(
    r"(?<![\w$])(?:(?:ZoneId\s*(?:\.|::)\s*(?:of|ofOffset|from)|ZoneOffset\s*(?:\.|::)\s*of|TimeZone\s*(?:\.|::)\s*getTimeZone"
    r"|ZonedDateTime\s*(?:\.|::)\s*parse|ZoneRulesProvider"
    r"|SHORT_IDS|timeZoneWithName|timeZoneWithAbbreviation|timeZoneForSecondsFromGMT|initWithName|knownTimeZoneNames"
    r"|abbreviationDictionary)(?![\w$])|NSTimeZone\s*\(|android\s*\.\s*icu\s*\.\s*util\s*\.\s*TimeZone)")
ZONE_LOOKUP_HOMES = {
    "shared/src/androidMain/kotlin/com/starucation/core/platform/SchoolClock.android.kt": 1,
    "shared/src/iosMain/kotlin/com/starucation/core/platform/SchoolClock.ios.kt": 4,
}
# A zone class brought in under another name (`import java.time.ZoneId as Z`) would hide every look-up from the list
# above, so the zone classes are never imported under an alias in shipped Kotlin (the #-review of D-371, M1).
ZONE_ALIAS = re.compile(r"(?m)^\s*import\s+[\w.]*\b(?:ZoneId|ZoneOffset|ZonedDateTime|TimeZone|NSTimeZone|ZoneRulesProvider)\s+as\b")
# The device's zone is read only where it is the fallback of a school's zone or the phone's own clock (R3 on D-371, and
# R3's M1 on #293: every way to read it, `systemDefault` and its kin (`Clock.systemDefaultZone`), java.util's
# `TimeZone.getDefault`, and Foundation's `localTimeZone`, `systemTimeZone` and `defaultTimeZone`): the Android clock
# (the greeting's hour, the "now" fallback and Phone), the iOS clock (its import, the greeting's hour, the "now" fallback
# and Phone), the two screen helpers' default, the load problem's saved time and the offline note's default. A closed
# list by file, each with its count.
SYSTEM_ZONE = re.compile(
    r"(?<![\w$])(?:systemDefault\w*|TimeZone\s*(?:\.|::)\s*(?:getDefault|setDefault)|localTimeZone|systemTimeZone|defaultTimeZone"
    r"|setDefaultTimeZone|resetSystemTimeZone)(?![\w$])")
SYSTEM_ZONE_HOMES = {
    "shared/src/androidMain/kotlin/com/starucation/core/platform/SchoolClock.android.kt": 3,
    "shared/src/iosMain/kotlin/com/starucation/core/platform/SchoolClock.ios.kt": 4,
    "androidApp/src/main/java/com/starucation/app/ui/screens/Family.kt": 1,
    "androidApp/src/main/java/com/starucation/app/ui/screens/Calendar.kt": 1,
    "androidApp/src/main/java/com/starucation/app/ui/screens/LoadProblem.kt": 1,
    "androidApp/src/main/java/com/starucation/app/ui/components/Components.kt": 1,
}
# R3's M1 on the fallback (71260770): the count alone kept a swap of the phone's zone for UTC that left the count at 4
# (`SchoolZone.Phone -> zoneOf("UTC")` and a string or an unused val naming localTimeZone). With the iOS tests that set
# a default gone, the gate is the one iOS-side guard, so the three uses that read the device's zone in the iOS clock
# are pinned as exact whole lines, each once, in its comment-stripped code (a whole line, so nothing can follow the
# reading on it, such as `.run { zoneOf("UTC")!! }`); the count still holds the file and any other one.
IOS_CLOCK_HOME = "shared/src/iosMain/kotlin/com/starucation/core/platform/SchoolClock.ios.kt"
IOS_CLOCK_ZONE_PINS = (
    "SchoolZone.Phone -> NSTimeZone.localTimeZone",
    "private fun nowZoneOf(zone: String?): NSTimeZone = zoneOf(zone) ?: NSTimeZone.localTimeZone",
    "override fun hourOfDay(): Int = (localMillis(NSTimeZone.localTimeZone).mod(MILLIS_PER_DAY) / MILLIS_PER_HOUR).toInt()",
    # momentOf's reading of the school's zone, so no instant is read through another function than zoneOf
    "val local = wallMillis(zoneOf(zone) ?: return null, parseIsoInstantMillis(iso) ?: return null)",
)
# R3 on c95f97f4: a duplicate `when` branch above the pinned one, an upstream `readSchoolZone(zone ?: "UTC")`, or the
# pinned line kept in a raw string beside a swapped branch all passed the line pins. So zoneOf is pinned whole, its
# text with every run of blanks one space, exactly once; and every pin is read with strings blanked, so a string that
# holds the pinned text is none. zoneOf holds no string literal, so nothing of it is blanked.
IOS_CLOCK_ZONE_OF = (
    "private fun zoneOf(zone: String?): NSTimeZone? = when (val read = readSchoolZone(zone)) { "
    "SchoolZone.Phone -> NSTimeZone.localTimeZone "
    "is SchoolZone.Named -> NSTimeZone.timeZoneWithName(read.id)?.takeIf { tz -> "
    "foundationAccepts(read.id, tz.name, NSTimeZone.knownTimeZoneNames.mapNotNull { it as? String }) } "
    "SchoolZone.Refused -> null }"
)


# D-371: the iOS clock is pinned whole, so the rule keys on where the iOS actual of schoolClockAt is declared (not on the
# common file's path): an actual in any iosMain file other than IOS_CLOCK_HOME, two actuals, or an expect with no file at
# IOS_CLOCK_HOME fails closed rather than passing a pin that reads nothing. Declarations are read with comments and
# strings blanked.
IOS_CLOCK_ACTUAL = re.compile(r"\bactual\s+fun\s+schoolClockAt\b")
CLOCK_EXPECT = re.compile(r"\bexpect\s+fun\s+schoolClockAt\b")


def ios_clock_home_problems(paths: dict) -> list[str]:
    actuals, expects = [], []
    for name, path in sorted(paths.items()):
        if not name.endswith(".kt") or not name.startswith("shared/src/"):
            continue
        source = read_text(path)
        if source is None:
            continue
        plain = unwrap_names(code_only(source))[1]
        if name.startswith("shared/src/iosMain/"):
            actuals += [name] * len(IOS_CLOCK_ACTUAL.findall(plain))
        elif name.startswith("shared/src/commonMain/") and CLOCK_EXPECT.search(plain):
            expects.append(name)
    problems = []
    if len(actuals) > 1:
        problems.append(f"{IOS_CLOCK_HOME}: the iOS actual schoolClockAt is declared {len(actuals)} times "
                        f"({', '.join(dict.fromkeys(actuals))}); it must be declared once, there (D-371, fail closed)")
    elif actuals and actuals != [IOS_CLOCK_HOME]:
        problems.append(f"{IOS_CLOCK_HOME}: missing or moved; the iOS actual schoolClockAt is in {actuals[0]}, "
                        f"and the iOS clock is pinned whole at {IOS_CLOCK_HOME} (D-371, fail closed)")
    elif (actuals or expects) and IOS_CLOCK_HOME not in paths:
        problems.append(f"{IOS_CLOCK_HOME}: missing or moved; the iOS clock is pinned whole there (D-371, fail closed)")
    return problems


# R3 on 294e4031 (G13's third and last attempt on M1's class, the liaison's ruling): a member `readSchoolZone` that
# shadows the rule inside the clock, or `nowZoneOf(zone ?: "UTC")` in today's line, still passed the pins above, so
# the iOS clock is pinned whole, as D-324 and D-332 pin the store and key files and D-325 the config store: its code,
# comments blanked, strings kept and backticks unwrapped, with every run of blanks one space, must equal this text
# exactly (equality, not containment, so no token can be added, moved or changed anywhere, a string literal included).
# An edit to the clock renews this pin in the same PR, reviewed, as for the key and store files. A missing or renamed
# clock fails closed. The pins above stay for their sharper messages.
IOS_CLOCK_SOURCE = (
    'package com.starucation.core.platform import com.starucation.core.format.epochDayToDate import '
    'com.starucation.core.format.toEpochDay import com.starucation.core.model.CalendarDate import '
    'kotlin.math.floor import platform.Foundation.NSDate import platform.Foundation.NSTimeZone import '
    'platform.Foundation.dateWithTimeIntervalSince1970 import platform.Foundation.knownTimeZoneNames import '
    'platform.Foundation.localTimeZone import platform.Foundation.timeIntervalSince1970 import '
    'platform.Foundation.timeZoneWithName private class FoundationSchoolClock(private val now: () -> Long) : '
    'SchoolClock { override fun nowMillis(): Long = now() override fun today(zone: String?): CalendarDate = '
    'epochDayToDate(localMillis(nowZoneOf(zone)).floorDiv(MILLIS_PER_DAY)) override fun timeOfDay(zone: String?): '
    'String { val minute = localMillis(nowZoneOf(zone)).mod(MILLIS_PER_DAY) / MILLIS_PER_MINUTE return '
    'clockText(minute / MINUTES_PER_HOUR, minute % MINUTES_PER_HOUR) } override fun hourOfDay(): Int = '
    '(localMillis(NSTimeZone.localTimeZone).mod(MILLIS_PER_DAY) / MILLIS_PER_HOUR).toInt() override fun '
    'instantOf(zone: String?, day: CalendarDate, clock: String): String { val tz = nowZoneOf(zone) val local = '
    'day.toEpochDay() * SECONDS_PER_DAY + clockMinutes(clock) * SECONDS_PER_MINUTE val before = offsetSeconds(tz, '
    'local - SECONDS_PER_DAY) val after = offsetSeconds(tz, local + SECONDS_PER_DAY) val offset = if '
    '(offsetSeconds(tz, local - before) != before && offsetSeconds(tz, local - after) == after) after else before '
    'return isoUtcSeconds((local - offset) * MILLIS_PER_SECOND) } override fun momentOf(iso: String, zone: '
    'String?): SchoolMoment? { val local = wallMillis(zoneOf(zone) ?: return null, parseIsoInstantMillis(iso) ?: '
    'return null) val minute = local.mod(MILLIS_PER_DAY) / MILLIS_PER_MINUTE return '
    'SchoolMoment(epochDayToDate(local.floorDiv(MILLIS_PER_DAY)), clockText(minute / MINUTES_PER_HOUR, minute % '
    'MINUTES_PER_HOUR)) } private fun localMillis(tz: NSTimeZone): Long = wallMillis(tz, now()) private fun '
    'nowZoneOf(zone: String?): NSTimeZone = zoneOf(zone) ?: NSTimeZone.localTimeZone private fun zoneOf(zone: '
    'String?): NSTimeZone? = when (val read = readSchoolZone(zone)) { SchoolZone.Phone -> '
    'NSTimeZone.localTimeZone is SchoolZone.Named -> NSTimeZone.timeZoneWithName(read.id)?.takeIf { tz -> '
    'foundationAccepts(read.id, tz.name, NSTimeZone.knownTimeZoneNames.mapNotNull { it as? String }) } '
    'SchoolZone.Refused -> null } } private fun wallMillis(tz: NSTimeZone, millis: Long): Long = millis + '
    'offsetSeconds(tz, millis.floorDiv(MILLIS_PER_SECOND)) * MILLIS_PER_SECOND private fun offsetSeconds(tz: '
    'NSTimeZone, epochSecond: Long): Long = '
    'tz.secondsFromGMTForDate(NSDate.dateWithTimeIntervalSince1970(epochSecond.toDouble())).toLong() actual fun '
    'schoolClockAt(nowMillis: () -> Long): SchoolClock = FoundationSchoolClock(nowMillis) actual fun '
    'systemNowMillis(): Long = floor(NSDate().timeIntervalSince1970 * MILLIS_PER_SECOND).toLong() private const '
    'val MILLIS_PER_SECOND = 1_000L private const val MILLIS_PER_MINUTE = 60_000L private const val '
    'MILLIS_PER_HOUR = 3_600_000L private const val MILLIS_PER_DAY = 86_400_000L private const val '
    'SECONDS_PER_MINUTE = 60L private const val SECONDS_PER_DAY = 86_400L private const val MINUTES_PER_HOUR = '
    '60L'
)


def ios_clock_source_problems(r: str, code: str) -> list:
    """The iOS clock [r], as pinned, the whole file ([code]: comments blanked, strings kept, backticks unwrapped)."""
    if r != IOS_CLOCK_HOME:
        return []
    flat = _kotlin_flat(code)
    if flat == IOS_CLOCK_SOURCE:
        return []
    at = next((k for k, (x, y) in enumerate(zip(flat, IOS_CLOCK_SOURCE)) if x != y), min(len(flat), len(IOS_CLOCK_SOURCE)))
    return [f"{r}: the iOS clock must be, as pinned, the whole file; it differs at: {flat[max(0, at - 30):at + 40]!r} (D-371; "
            f"an edit to the clock renews its pin in the same PR)"]


def ios_clock_zone_pin_problems(r: str, plain: str) -> list:
    """The iOS clock [r]'s device-zone readings, each exactly once as a whole line, and zoneOf whole, exactly once
    ([plain]: comments and strings blanked)."""
    if r != IOS_CLOCK_HOME:
        return []
    lines = [line.strip() for line in plain.splitlines()]
    found = [f"{r}: the device's zone reading `{pin}` is missing, changed or doubled ({lines.count(pin)} of 1); the iOS "
             f"clock reads the device's zone by localTimeZone there (D-371, R3's M1)" for pin in IOS_CLOCK_ZONE_PINS
             if lines.count(pin) != 1]
    collapsed = " ".join(plain.split())
    if collapsed.count(IOS_CLOCK_ZONE_OF) != 1:
        found.append(f"{r}: zoneOf is missing, changed or doubled ({collapsed.count(IOS_CLOCK_ZONE_OF)} of 1): the iOS "
                     f"clock reads a school's zone by the rule and the device's by localTimeZone there (D-371)")
    return found


# The app's Swift looks no zone up by its text at all (D-319's allowlist refuses the names too; this rule says why).
SWIFT_ZONE_LOOKUP = re.compile(
    r"(?<![\w$])(?:TimeZone\s*(?:\.\s*init\s*)?\(\s*(?:identifier|abbreviation|secondsFromGMT)\s*:|NSTimeZone\s*\(|timeZoneWithName"
    r"|timeZoneWithAbbreviation|knownTimeZoneIdentifiers|abbreviationDictionary)")


def _closed_homes(r: str, code: str, pattern, homes: dict, what: str) -> list:
    found = list(pattern.finditer(code))
    allowed = homes.get(r, 0)
    if len(found) < allowed:
        return [f"{r}: {what} is missing or moved ({len(found)} of {allowed}); D-371 holds it here"]
    if len(found) == allowed:
        return []
    # R3's N2 on #293: past a home's count, which use is the new one cannot be told by reading, so every use is
    # reported at its own line with the count, and the added line is always among them (one finding each).
    count = f" ({len(found)} here, {allowed} allowed)" if allowed else ""
    return [f"{r}:{code.count(chr(10), 0, m.start()) + 1}: {what} ({m.group(0)}) outside its closed list of places{count}: "
            f"a school's zone text goes through readSchoolZone (D-371)" for m in found]


def zone_lookup_problems(r: str, code: str, shipped: bool) -> list:
    """[r]'s look-ups of a zone by its text, and its names of the device's zone ([code]: comments out, strings kept,
    so a string that names one fails closed; backtick names plain), outside the closed lists or past their counts (D-371)."""
    if not shipped:
        return []
    aliases = [f"{r}:{code.count(chr(10), 0, m.start()) + 1}: a zone class imported under another name, which would hide "
               f"its look-ups from the closed list: import it by its own name (D-371)" for m in ZONE_ALIAS.finditer(code)]
    return (_closed_homes(r, code, ZONE_LOOKUP, ZONE_LOOKUP_HOMES, "a zone looked up by its text")
            + _closed_homes(r, code, SYSTEM_ZONE, SYSTEM_ZONE_HOMES, "the device's zone named") + aliases)


# R3's L1 on #293: a `SchoolZone.Named` is made by the rule alone (readSchoolZone), once, in SchoolZone.kt; its
# constructor is internal to the shared module, so this pins that no other file of the module builds one around a text
# the rule has not judged.
NAMED_ZONE = re.compile(r"(?<![\w$])Named\s*\(|::\s*Named\b")  # a call, or a constructor reference (R3's N1)
NAMED_ZONE_HOME = "shared/src/commonMain/kotlin/com/starucation/core/platform/SchoolZone.kt"


def named_zone_problems(r: str, plain: str, shipped: bool) -> list:
    """[r]'s constructions of SchoolZone.Named ([plain]: comments and strings blanked): exactly one, in SchoolZone.kt."""
    if not shipped:
        return []
    return _closed_homes(r, plain, NAMED_ZONE, {NAMED_ZONE_HOME: 1}, "a school zone named outside the rule (Named)")


# I10b (D-373): every name of Foundation's calendar and locale (the types, the Gregorian identifier, the phone's
# locale, a locale from a tag, the first weekday), members and initialiser labels included, which no import shows,
# fails anywhere in the app's shipped Kotlin: the week is the app's own table (G13 attempt 2, the liaison's ruling), so
# the names have no home (read with comments out and strings kept, so a string that names one fails closed).
WEEK_NAMES = re.compile(r"(?<![\w$])(?:NSCalendar\w*|NSLocale\w*|currentLocale|autoupdatingCurrentLocale|systemLocale|"
                        r"firstWeekday|localeIdentifier|localeWithLocaleIdentifier|calendarIdentifier)(?![\w$])")
WEEK_NAMES_HOMES: dict = {}


def week_name_problems(r: str, code: str, shipped: bool) -> list:
    """[r]'s names of Foundation's calendar and locale ([code]: comments out, strings kept): none, anywhere (D-373)."""
    if not shipped:
        return []
    return [f"{r}:{code.count(chr(10), 0, m.start()) + 1}: Foundation's calendar or locale ({m.group(0)}) in the app's "
            f"Kotlin: the school's week is the app's own table, schoolWeekStart (D-373)" for m in WEEK_NAMES.finditer(code)]


def swift_zone_problems(r: str, code: str, shipped: bool) -> list:
    """The app's Swift [r] ([code]: comments and strings' text blanked) looks up no zone by its text (D-371)."""
    if not shipped:
        return []
    return _closed_homes(r, code, SWIFT_ZONE_LOOKUP, {}, "a zone looked up by its text")


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--merged-manifest", action="append", default=[], type=pathlib.Path)  # read_bytes takes a Path (D-270)
    args = ap.parse_args()
    problems = []
    unreadable: set = set()  # files reported as unreadable: once each, whichever loop read them first

    approved = listed(APPROVED)
    for line in (read_text(APPROVED) or "").splitlines():
        if line.strip() and not line.startswith("#") and "D-" not in line:
            problems.append(f"approved dependency without a decision record: {line.split()[0]}")

    toml = read_text(TOML) or ""
    main_tables = toml_tables(TOML, toml, problems)
    modules = catalogue_modules(toml, main_tables)
    main_plugins, plugin_problems = catalogue_plugins(main_tables)
    problems += plugin_problems
    aliases, plugin_ids = dict(main_plugins), list(main_plugins.values())
    keys = library_keys(main_tables) | {"\0libs"}
    # D-270 (review M3): an accessor's first part must name a catalogue: libs, each gradle/<name>.versions.toml, and
    # each name settings creates (`create("x")`), so `myDeps.okhttp` is no catalogue accessor.
    for p in tracked_files():
        if p.name.endswith(".versions.toml"):
            keys.add("\0" + p.name[:-len(".versions.toml")])
        if p.name in ("settings.gradle.kts", "settings.gradle"):
            keys |= {"\0" + n for n in re.findall(r"""\bcreate\s*\(\s*["'](\w+)["']""",
                                                  script_code(read_text(p) or "", script_lang(p.name)))}
    # Every catalogue (a second one can be registered from any .toml) and every build script, Kotlin or Groovy.
    # Read as TOML, so `[libraries.x]` tables count too (re-verifier, D-243); a file TOML cannot read is a finding (fail
    # closed, a message, not a traceback); a file that is not UTF-8 is a finding, never read as empty (D-246).
    for other in (p for p in tracked_files() if p.suffix == ".toml" and p != TOML):
        text = text_of(other, problems, unreadable)
        tables = toml_tables(other, text, problems)
        if "libraries" in tables:
            modules += catalogue_modules(text, tables)
        keys |= library_keys(tables)
        if "plugins" in tables:
            found, plugin_problems = catalogue_plugins(tables)
            problems += [f"{rel(other)}: {p}" for p in plugin_problems]
            plugin_ids += found.values()
            for key, value in found.items():
                aliases.setdefault(key, value)
    for kts in (p for p in tracked_files() if BUILD_SCRIPT.search(p.name) or build_logic(rel(p))):
        script, lang = text_of(kts, problems, unreadable), script_lang(kts.name)
        # As written and decoded: one Kotlin `\u` escape in a coordinate once passed (review A8f).
        modules += list(dict.fromkeys(script_modules(script) + script_modules(decoded(script))))
        for source in slashy_strings(script) if lang == "groovy" else []:
            problems.append(f"{rel(kts)}: a Groovy slashy string, which the gate does not read as Groovy does in every "
                            f"case (D-273; write it as a quoted string): {source}")
        for source in remote_script(script_code(script, lang), lang):
            problems.append(f"{rel(kts)}: a build script applied from a URL or a value, which the gate cannot read "
                            f"(D-270, F9; D-272): {source[:120]}")
        unread, kotlin_modules = dependency_problems(script, keys, lang)
        problems += [f"{rel(kts)}: {p}" for p in unread]
        modules += kotlin_modules
        modules += [m for m in script_modules(script_code(script, lang)) if m not in modules]  # comments between arguments
        for view in (script, decoded(script)):
            found, plugin_problems = script_plugins(view, aliases, lang)
            plugin_ids += found
            problems += [f"{rel(kts)}: {p}" for p in plugin_problems if f"{rel(kts)}: {p}" not in problems]
    problems += library_file_problems([rel(p) for p in tracked_files()])
    problems += ios_clock_home_problems({rel(p): p for p in tracked_files()})
    for plugin in dict.fromkeys(plugin_ids):
        if plugin not in approved:
            problems.append(f"build plugin not approved: {plugin} (add it to config/approved-dependencies.txt with a decision record)")
        if any(deny_hit(d, plugin.lower(), build=True) for d in DENY):
            problems.append(f"tracking or analytics plugin: {plugin}")
        if any(d in plugin.lower() for d in NOT_YET):
            problems.append(f"push, Firebase or Google project plugin waits for the owner's approval (D-061): {plugin}")
    # Each approved plugin id (a line without a `:`) is the main catalogue's [plugins] entry, so the list names what
    # the build can apply and no more (D-270).
    for plugin in sorted(a for a in approved if ":" not in a):
        if plugin not in main_plugins.values():
            problems.append(f"approved plugin not in gradle/libs.versions.toml [plugins]: {plugin}")
    for module in modules:
        if module not in approved:
            problems.append(f"library not approved: {module} (add it to config/approved-dependencies.txt with a decision record)")
        if any(d in module.lower() for d in DENY):
            problems.append(f"tracking or analytics library: {module}")
        if module != PUSH_LIBRARY and any(d in module.lower() for d in NOT_YET):
            problems.append(f"push, Firebase or Google project library waits for the owner's approval (D-061; only firebase-messaging is approved, D-102): {module}")

    push = PUSH_LIBRARY in modules
    if push:
        main_manifest = ROOT / "androidApp/src/main/AndroidManifest.xml"
        problems += push_manifest_problems(main_manifest, "androidApp/src/main/AndroidManifest.xml")
        removed = [el for el in ET.fromstring(read_bytes(main_manifest)).iter("service")
                   if el.get(ANDROID_NS + "name") == "com.google.firebase.messaging.FirebaseMessagingService" and el.get(TOOLS_NS + "node") == "remove"]
        if not removed:
            problems.append("androidApp/src/main/AndroidManifest.xml: must remove the library's FirebaseMessagingService (D-103)")

    allowed = listed(PERMISSIONS)
    modules = settings_modules() | {"androidApp", "shared"}  # D-270: every module settings includes, read
    code_roots = tuple(m + "/" for m in sorted(modules)) + ("iosApp/", "gradle/")
    app_swift: list = []
    darwin_files: list = []
    for path in tracked_files():
        r = rel(path)
        if SECRET_NAMES.search(r):
            problems.append(f"secret file must not be tracked: {r}")
        if path.name == "AndroidManifest.xml":
            for name in manifest_permissions(path):
                if name not in allowed:
                    problems.append(f"{r}: permission not allowed: {name}")
        if r.startswith("iosApp/") and path.suffix == ".strings":  # D-318: the app's strings files carry no link either
            text = text_of(path, problems, unreadable)
            for m in SWIFT_LINK_TEXT.finditer(text):
                problems.append(f"{r}:{text.count(chr(10), 0, m.start()) + 1}: a link in the app's strings, which a tap "
                                f"opens: {m.group(0)!r} (D-318)")
            for m in re.finditer(r"\\(.?)", text, re.S):  # #256 re-verify (R1): an escape such as \U0028 or \( could hide a link
                if m.group(1) and m.group(1) in '\\"nt':
                    continue
                problems.append(f"{r}:{text.count(chr(10), 0, m.start()) + 1}: an escape in the app's strings other than "
                                f"\\\" \\\\ \\n \\t, which the link check does not decode (D-319)")
        if r.startswith("iosApp/") and path.suffix == ".xcstrings":  # D-342: the wording catalogue carries no link either
            problems += xcstrings_link_problems(r, text_of(path, problems, unreadable))
        if path.name.lower() in (".gitattributes", ".gitmodules"):  # #256 review (K4): they change what a checkout holds
            problems.append(f"{r}: a {path.name} changes what a checkout holds (line ends, filters, submodules); it waits "
                            f"for a decision that gives it rules (D-318)")
        if path.suffix.lower() in (".kt", ".kts") and not kotlin_place_ok(r, modules):
            problems.append(f"{r}: Kotlin outside a module's src/ and the build scripts, which no gate reads as app code; it "
                            f"compiles only if a build script adds the folder (D-318, G2)")
        if UNREAD_CODE.search(r) or path.suffix.lower() == ".swift" and (path.suffix != ".swift" or not r.startswith("iosApp/")) \
                or path.suffix.lower() == ".java" and shipped_source(r, modules):
            problems.append(f"{r}: code no gate reads (Objective-C, C, C++, assembly, Metal, JavaScript, TypeScript, Swift "
                            f"outside iosApp/ or not named .swift, or Java in app code); "
                            f"it waits for a decision that gives it rules (D-316)")
        if path.suffix in (".kts", ".kt", ".toml", ".swift", ".gradle") and r.startswith(code_roots) \
                or BUILD_SCRIPT.search(path.name) or path.suffix == ".toml":  # every catalogue, its [plugins] too (round 3)
            source = text_of(path, problems, unreadable)
            low = (source + "\n" + decoded(source)).lower()  # as written and decoded (review A8f), as no_ai reads
            for d in DENY:
                if deny_hit(d, low, build=BUILD_SCRIPT.search(path.name) is not None or path.suffix in (".toml", ".gradle")):
                    problems.append(f"{r}: tracking or analytics reference: {d}")
            # No logging at all in the app's own code, so no pupil's name or record can reach a log (D-061).
            if path.suffix == ".kt" and r.startswith(tuple(m + "/src/" for m in modules)):
                unwrapped, plain = unwrap_names(code_only(source))  # backtick names read plain (re-verify N6)
                if shipped_source(r, modules):  # every module's every set but tests (D-270)
                    if KOTLIN_LOGGING_AS_WRITTEN.search(source) or KOTLIN_LOGGING.search(unwrapped) or NATIVE_LOGGING.search(unwrapped):
                        problems.append(f"{r}: logging in app code (no logs, so no pupil data in logs)")
                # The package and the platform's closed list in every set, tests too: a test links the platform too.
                problems += kotlin_platform_problems(r, plain) + suppression_problems(r, unwrapped, plain)
                problems += kotlin_demo_read_problems(r, code_only(source))
                problems += kotlin_config_store_problems(r, unwrap_names(code_only(source))[0])
                problems += test_clock_problems(r, unwrap_names(code_only(source))[0], shipped_source(r, modules))
                problems += zone_lookup_problems(r, unwrap_names(code_only(source))[0], shipped_source(r, modules))
                problems += named_zone_problems(r, plain, shipped_source(r, modules))
                problems += week_name_problems(r, unwrap_names(code_only(source))[0], shipped_source(r, modules))
                problems += ios_clock_zone_pin_problems(r, plain)
                problems += ios_clock_source_problems(r, unwrap_names(code_only(source))[0])
                if CONFINED_MAIN_SET.match(r):
                    darwin_files.append((r, plain))
            if path.suffix == ".swift":
                problems += swift_problems(r, source)
                problems += test_clock_problems(r, swift_code_text(source), not r.startswith(SWIFT_TESTS))
                problems += swift_zone_problems(r, swift_code_text(source), not r.startswith(SWIFT_TESTS))
                if not r.startswith(SWIFT_TESTS):
                    app_swift.append((r, source))
            for d in NOT_YET:
                checked = low
                for allowed_ref in PUSH_REFERENCES:
                    checked = checked.replace(allowed_ref, "")
                # Groovy and TOML quote with ' too: id 'com.google.gms.google-services' (re-verifier, D-243).
                if f'"{d}' in checked or f"'{d}" in checked or f"id(\"{d}" in checked or f"import {d}" in checked:
                    problems.append(f"{r}: push, Firebase or Google project reference waits for the owner's approval (D-061; only firebase-messaging is approved, D-102): {d}")

    for r, src in app_swift:
        problems += swift_allowlist_problems(r, src)
    problems += darwin_confinement_problems(darwin_files)

    # Every lockfile and gradle.properties: a tracker that comes only as a library of a library (transitive) fails
    # too (review A6). DENY only: the approved firebase-messaging brings com.google.firebase and Play services
    # artifacts (D-102, D-103), so NOT_YET stays a check of what the project itself names.
    for path in tracked_files():
        if path.suffix == ".lockfile" or path.name == "gradle.properties":
            low = text_of(path, problems, unreadable)
            if path.suffix == ".properties":  # continued lines joined, as written and decoded (D-270)
                low += "\n" + properties_read(low) + "\n" + decoded(properties_read(low))
            low = low.lower()
            # A lockfile line's coordinate (before "=") by the substring rule declared modules use, so a tracker's
            # artifact whose name runs on (`dd-sdk-android`, `datadoghq`) is read too (re-verify M4); every line also
            # by the stand-alone rule.
            coords = [line.split("=", 1)[0] for line in low.splitlines()] if path.suffix == ".lockfile" else []
            for d in DENY:
                if deny_hit(d, low, build=True) or any(d in c for c in coords):
                    problems.append(f"{rel(path)}: tracking or analytics library: {d}")

    for path in tracked_files():
        r = rel(path)
        if path.suffix.lower() not in BINARY_SUFFIXES:
            text = text_of(path, problems, unreadable)

            numbers = card_numbers(text)  # each one where it stands, the same card twice reported twice (D-246)
            # Decoded extras by place: a decoded finding is the same place as one as written when either's digits hold
            # the other's (decoding changes separators: NFKC turns a no-break or thin space into a space; re-check
            # M-a); each written finding answers for one decoded one, so the same card twice as references is two (L9).
            left = [card_digits(n) for n in numbers]
            extra = []
            for n in card_numbers(decoded(text)):
                d = card_digits(n)
                k = next((i for i, w in enumerate(left) if same_place(d, w)), None)
                if k is None:
                    extra.append(n)
                else:
                    left.pop(k)
            for number in numbers + extra:
                problems.append(f"{r}: looks like a card number: {number[:4]}... (demo data and screenshots never show one)")

    for merged in args.merged_manifest:
        for name in manifest_permissions(merged):
            if name not in allowed and name not in LIBRARY_INTERNAL:
                problems.append(f"merged manifest: permission added by a library: {name}")
        if push:
            problems += push_manifest_problems(merged, "merged manifest")
        # USE_FINGERPRINT is allowed only for Android 8.0 and 8.1 (D-023): the merged manifest must keep the limit.
        for el in ET.parse(merged).getroot().iter("uses-permission"):
            if el.get(ANDROID_NS + "name") == "android.permission.USE_FINGERPRINT" and el.get(ANDROID_NS + "maxSdkVersion") != "27":
                problems.append("merged manifest: USE_FINGERPRINT must have maxSdkVersion 27")

    finish("Privacy gate", problems)


if __name__ == "__main__":
    main()
