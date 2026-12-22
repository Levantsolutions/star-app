#!/usr/bin/env bash
# Compiles the shared core (commonMain + commonTest + androidUnitTest JVM tests) with the
# Kotlin compiler that ships inside Gradle, then runs the tests. For machines with no access
# to Maven repositories. Tests under net/ktor need the Ktor and OkHttp jars, so only Gradle runs them.
# CI uses `./gradlew :shared:allTests` instead.
#
# Usage: scripts/local-core/run-core-tests.sh [GRADLE_HOME]
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
GH="${1:-${GRADLE_HOME:-/opt/gradle}}"
LIB="$GH/lib"
[ -d "$LIB" ] || { echo "Gradle lib folder not found at $LIB"; exit 2; }
jar() { ls "$LIB"/$1 2>/dev/null | head -1; }
STDLIB=$(jar 'kotlin-stdlib-[0-9]*.jar')
JSON=$(jar 'kotlinx-serialization-json-jvm-*.jar')
SERCORE=$(jar 'kotlinx-serialization-core-jvm-*.jar')
CORO=$(jar 'kotlinx-coroutines-core-jvm-*.jar')
CP_COMPILER=$(ls "$LIB"/kotlin-compiler-embeddable-*.jar "$LIB"/kotlin-stdlib-[0-9]*.jar "$LIB"/kotlin-script-runtime-*.jar \
  "$LIB"/kotlin-reflect-*.jar "$LIB"/kotlin-daemon-embeddable-*.jar "$LIB"/trove4j-*.jar "$LIB"/annotations-*.jar "$CORO" | tr '\n' ':')
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
LIBS="$STDLIB:$JSON:$SERCORE"
SRC=$(find "$ROOT/shared/src/commonMain/kotlin" -name '*.kt' -not -path '*/net/ktor/*')
TESTS=$(find "$ROOT/shared/src/commonTest/kotlin" "$ROOT/shared/src/androidUnitTest/kotlin" -name "*.kt" -not -path '*/net/ktor/*' 2>/dev/null || true)
kc() { java -cp "$CP_COMPILER" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -nowarn -no-stdlib -no-reflect -jvm-target 17 \
  -opt-in=kotlin.io.encoding.ExperimentalEncodingApi "$@"; }
echo "Compiling shared core..."
kc -classpath "$LIBS" -d "$OUT/main" $SRC
echo "Compiling tests..."
kc -classpath "$LIBS:$OUT/main" -Xallow-kotlin-package -d "$OUT/test" "$ROOT/scripts/local-core/kotlin-test-shim.kt" $TESTS
kc -classpath "$LIBS" -d "$OUT/runner" "$ROOT/scripts/local-core/TestRunner.kt"
echo "Running tests..."
java -cp "$LIBS:$OUT/main:$OUT/test:$OUT/runner" TestRunnerKt "$OUT/test"
