#!/usr/bin/env bash
# Type-check the VPN module's core/data logic offline (no Android SDK).
# Reuses the kotlinc + JDK that tools/kotlin_typecheck/typecheck.sh caches.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
CACHE="${TMPDIR:-/tmp}/mscan-typecheck"
KC="$CACHE/kotlinc/bin/kotlinc"
STUBS_DIR="$CACHE/vpn-stubs"
ROOT_STUBS="$ROOT/tools/kotlin_typecheck/stubs"
out_dir="$CACHE/vpn-out"

if [ ! -x "$KC" ]; then
  echo "kotlinc not cached; run typecheck.sh once to fetch it." >&2
  exit 2
fi

# JDK (reuse jdk4py venv created by typecheck.sh if present)
if python3 -c "import jdk4py" 2>/dev/null; then
  JAVA_BIN="$(python3 -c 'import jdk4py, os; print(os.path.join(jdk4py.JAVA_HOME, "bin"))')"
elif [ -x "$CACHE/venv/bin/python" ]; then
  JAVA_BIN="$($CACHE/venv/bin/python -c 'import jdk4py, os; print(os.path.join(jdk4py.JAVA_HOME, "bin"))')"
elif command -v javac >/dev/null 2>&1; then
  JAVA_BIN="$(dirname "$(command -v javac)")"
else
  echo "No JDK available" >&2; exit 3
fi
export PATH="$JAVA_BIN:$PATH"

rm -rf "$STUBS_DIR"; mkdir -p "$STUBS_DIR"
cp "$ROOT_STUBS"/*.kt "$STUBS_DIR"/

VPN="$ROOT/vpn/src/main/java/com/vpnbox/client"
FILES="$VPN/core/ConfigParser.kt $VPN/core/CoreManager.kt $VPN/core/NetworkTester.kt $VPN/data/ServerProfile.kt $VPN/data/VpnDatabase.kt $VPN/vpn/VpnState.kt"

rm -rf "$out_dir"; mkdir -p "$out_dir"
echo "== type-checking VPN core/data logic =="
"$KC" -nowarn -d "$out_dir" $STUBS_DIR/*.kt $FILES 2>&1 | tee "$CACHE/vpn-last.log"
status=${PIPESTATUS[0]}
if [ "$status" -eq 0 ]; then
  echo "OK: VPN core/data type-check passed"
else
  echo "FAIL: see $CACHE/vpn-last.log" >&2
fi
exit "$status"
