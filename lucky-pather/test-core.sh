#!/usr/bin/env bash
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
JAVA=${JAVA:-java}
if command -v javac >/dev/null 2>&1; then
  javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -d "$OUT" $(find "$ROOT/lucky-pather/src/main/java/com/luckypather/core" -name '*.java' | sort) "$ROOT/lucky-pather/src/test/java/com/luckypather/core/CoreTests.java"
elif [[ -n "${ECJ_JAR:-}" && -n "${JAVA:-}" ]]; then
  "$JAVA" -cp "$ECJ_JAR" org.eclipse.jdt.internal.compiler.batch.Main -proc:none -encoding UTF-8 -1.8 -d "$OUT" $(find "$ROOT/lucky-pather/src/main/java/com/luckypather/core" -name '*.java' | sort) "$ROOT/lucky-pather/src/test/java/com/luckypather/core/CoreTests.java"
else
  echo 'Требуется JDK 8+ (javac), либо ECJ_JAR и JAVA.' >&2
  exit 1
fi
"$JAVA" -Dfile.encoding=UTF-8 -cp "$OUT" com.luckypather.core.CoreTests
