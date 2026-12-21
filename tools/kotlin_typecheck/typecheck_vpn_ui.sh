#!/usr/bin/env bash
# Broad offline type-check of the VPN module's UI + repository layers.
# Excludes files that depend on heavy Android framework stubs not modeled
# here (VpnService/Notification, TileService, and the DataStore delegate in
# SettingsRepository); those are validated by GitHub Actions CI.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
CACHE="${TMPDIR:-/tmp}/mscan-typecheck"
KC="$CACHE/kotlinc/bin/kotlinc"
STUBS_DIR="$CACHE/vpn-stubs"
ROOT_STUBS="$ROOT/tools/kotlin_typecheck/stubs"
out_dir="$CACHE/vpn-ui-out"

if [ ! -x "$KC" ]; then echo "kotlinc not cached; run typecheck.sh first." >&2; exit 2; fi
if python3 -c "import jdk4py" 2>/dev/null; then
  JAVA_BIN="$(python3 -c 'import jdk4py, os; print(os.path.join(jdk4py.JAVA_HOME, "bin"))')"
elif [ -x "$CACHE/venv/bin/python" ]; then
  JAVA_BIN="$($CACHE/venv/bin/python -c 'import jdk4py, os; print(os.path.join(jdk4py.JAVA_HOME, "bin"))')"
elif command -v javac >/dev/null 2>&1; then
  JAVA_BIN="$(dirname "$(command -v javac)")"
else echo "No JDK" >&2; exit 3
fi
export PATH="$JAVA_BIN:$PATH"

rm -rf "$STUBS_DIR"; mkdir -p "$STUBS_DIR"
cp "$ROOT_STUBS"/*.kt "$STUBS_DIR"/

VPN="$ROOT/vpn/src/main/java/com/vpnbox/client"
FILES=$(find "$VPN" -name '*.kt' \
  -not -path '*/vpn/BoxVpnService.kt' \
  -not -path '*/vpn/VpnTileService.kt' \
  -not -path '*/vpn/BootReceiver.kt' \
  -not -path '*/data/SettingsRepository.kt' \
  -not -path '*/core/SingBoxConfigGenerator.kt')

rm -rf "$out_dir"; mkdir -p "$out_dir"
echo "== type-checking VPN UI/repository sources =="
"$KC" -nowarn -d "$out_dir" $STUBS_DIR/*.kt $FILES 2>&1 | tee "$CACHE/vpn-ui-last.log"
status=${PIPESTATUS[0]}
if [ "$status" -eq 0 ]; then echo "OK: VPN UI/repo type-check passed"; else echo "FAIL: see $CACHE/vpn-ui-last.log" >&2; fi
exit "$status"
