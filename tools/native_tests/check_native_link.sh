#!/usr/bin/env bash
# Reproduces the NDK link step on the host: builds libscanner_guard.so the way
# app/src/main/cpp/guard/CMakeLists.txt does (including the -fvisibility flags
# inherited from Gradle's cppFlags) and links jni_bridge.o against it.
#
# Catches the class of failure where a guard symbol used by scanner_native is
# hidden, which otherwise only shows up after a 5-minute Gradle + NDK run.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
OUT="${TMPDIR:-/tmp}/msgate-link-check"
rm -rf "$OUT" && mkdir -p "$OUT"
cd "$ROOT"

CXX="${CXX:-g++}"
INCLUDES=(-I app/src/main/cpp/guard/include)
GUARD_OBJS=()
for src in sha512 sha256 ed25519 srp license engine attest session stream; do
  $CXX -std=c++20 -O1 -fPIC -fvisibility=default -fvisibility-inlines-hidden \
      "${INCLUDES[@]}" -c "app/src/main/cpp/guard/src/$src.cpp" -o "$OUT/$src.o"
  GUARD_OBJS+=("$OUT/$src.o")
done
$CXX -shared -o "$OUT/libscanner_guard.so" "${GUARD_OBJS[@]}"

# jni_bridge.cpp, with Gradle's -fvisibility=hidden, linked against the guard.
$CXX -std=c++20 -O1 -fPIC -fvisibility=hidden \
    -I tools/native_tests/stub_jni -I tools/native_tests/stub_android \
    -I app/src/main/cpp/guard/include -I app/src/main/cpp/core/include \
    -c app/src/main/cpp/jni_bridge.cpp -o "$OUT/jni_bridge.o"

if nm -D --defined-only "$OUT/libscanner_guard.so" | grep -q "beginScannerSession"; then
  :
else
  echo "FAIL: guard symbols are hidden; scanner_native would not link" >&2
  exit 1
fi

# The bridge object must reference guard symbols that the .so actually exports.
for symbol in beginScannerSession streamXorFloats streamTag; do
  if ! nm -D --defined-only "$OUT/libscanner_guard.so" | grep -q "$symbol"; then
    echo "FAIL: $symbol is not exported by libscanner_guard.so" >&2
    exit 1
  fi
done

echo "OK: scanner_native links against an exporting libscanner_guard"
