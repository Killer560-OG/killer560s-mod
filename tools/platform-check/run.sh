#!/usr/bin/env bash
# Compiles util/Platform with PlatformCheck and runs it; with the compiled classes dir as an argument it also scans them
# for absolute Windows paths. Usage: tools/platform-check/run.sh [build/classes/java/main]   (needs JAVA_HOME = JDK 25+)
set -e
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
OUT="$(mktemp -d)"
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) OUT="$(cygpath -w "$OUT")";; esac
"$JAVA_HOME/bin/javac" -d "$OUT" "$ROOT/src/main/java/com/killer560/hub/util/Platform.java" "$ROOT/tools/platform-check/PlatformCheck.java"
"$JAVA_HOME/bin/java" -cp "$OUT" PlatformCheck "$@"
