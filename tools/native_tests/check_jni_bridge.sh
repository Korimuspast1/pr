#!/usr/bin/env bash
# Compiles app/src/main/cpp/jni_bridge.cpp against signature-only JNI/android
# stubs. The JNI bridge is not built by tools/native_tests (no android/log.h on
# a host), so without this step a typo in the bridge only shows up after a
# 5-minute Gradle + NDK round trip in CI. Runs in ~1 s.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT"
CXX="${CXX:-g++}"
$CXX -std=c++20 -fsyntax-only -Wall -Wextra -Wno-unused-parameter \
    -I tools/native_tests/stub_jni \
    -I tools/native_tests/stub_android \
    -I app/src/main/cpp/guard/include \
    -I app/src/main/cpp/core/include \
    app/src/main/cpp/jni_bridge.cpp
echo "OK: jni_bridge.cpp compiles against the guard/core headers"
