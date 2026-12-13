#!/usr/bin/env bash
# Type-check the app's Kotlin sources without an Android SDK or Gradle.
#
# Strategy
#   core  (default) : compiles everything that does NOT touch Compose — data,
#                     domain, ar, renderer, nativebridge and the ViewModels.
#                     This is the code where a compile error means a crash.
#   ui    (--ui)    : additionally compiles the Compose screens against
#                     signature-only stubs. Best effort: a missing stub shows up
#                     as an error in the *stub*, not in app code.
#
# The real gate is `./gradlew :app:assembleDebug` in CI.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
CACHE="${TMPDIR:-/tmp}/mscan-typecheck"
STUBS="$CACHE/stubs"
out_dir="$CACHE/out"
mode="${1:-core}"
KC_VERSION="2.4.21"

mkdir -p "$CACHE"

if [ ! -x "$CACHE/kotlinc/bin/kotlinc" ]; then
  echo "== downloading Kotlin compiler $KC_VERSION"
  curl -fsSL --retry 3 -o "$CACHE/kc.tgz" \
    "https://registry.npmjs.org/kotlin-compiler/-/kotlin-compiler-$KC_VERSION.tgz"
  mkdir -p "$CACHE/kc"
  tar xzf "$CACHE/kc.tgz" -C "$CACHE/kc"
  ln -sfn "$CACHE/kc/package" "$CACHE/kotlinc"
fi

if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/javac" ]; then
  JAVA_BIN="$JAVA_HOME/bin"
elif command -v javac >/dev/null 2>&1; then
  JAVA_BIN="$(dirname "$(command -v javac)")"
elif python3 -c "import jdk4py" 2>/dev/null; then
  JAVA_BIN="$(python3 -c 'import jdk4py, os; print(os.path.join(jdk4py.JAVA_HOME, "bin"))')"
else
  python3 -m venv "$CACHE/venv" >/dev/null
  "$CACHE/venv/bin/pip" install --quiet jdk4py
  JAVA_BIN="$("$CACHE/venv/bin/python" -c 'import jdk4py, os; print(os.path.join(jdk4py.JAVA_HOME, "bin"))')"
fi
export PATH="$JAVA_BIN:$PATH"

rm -rf "$STUBS"
mkdir -p "$STUBS"
cp "$ROOT"/tools/kotlin_typecheck/stubs/*.kt "$STUBS"/

SRC="$ROOT/app/src/main/java"
if [ "$mode" = "--ui" ] || [ "$mode" = "ui" ]; then
  FILES=$(find "$SRC" -name '*.kt')
  echo "== type-checking ALL sources (${mode})"
else
  # Skip Compose screens; everything else must compile cleanly.
  FILES=$(find "$SRC" -name '*.kt' \
    -not -path '*/ui/components/*' \
    -not -path '*/ui/gallery/GalleryScreen.kt' \
    -not -path '*/ui/scan/ScanScreen.kt' \
    -not -path '*/ui/scan/ScanOverlay.kt' \
    -not -path '*/ui/viewer/ViewerScreen.kt' \
    -not -path '*/ui/settings/*' \
    -not -path '*/ui/license/*' \
    -not -path '*/ui/navigation/*' \
    -not -path '*/ui/theme/*' \
    -not -name 'MainActivity.kt')
  echo "== type-checking core sources (no Compose screens)"
fi

rm -rf "$out_dir"
mkdir -p "$out_dir"
"$CACHE/kotlinc/bin/kotlinc" -nowarn -d "$out_dir" $STUBS $FILES 2>&1 | tee "$CACHE/last.log"
status=${PIPESTATUS[0]}
if [ "$status" -eq 0 ]; then
  echo "OK: Kotlin type-check passed ($mode)"
else
  echo "FAIL: see $CACHE/last.log" >&2
fi
exit "$status"
