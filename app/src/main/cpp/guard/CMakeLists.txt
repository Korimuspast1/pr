# Licence guard: crypto, licence verification and the SRP client, plus the JNI
# facade used by com.scanner.app.security.GuardNative.
#
# Built as a separate shared library so that scanner_native can link against
# it and so that the engine is reachable from Java only through GuardNative.
add_library(scanner_guard SHARED
    src/sha512.cpp
    src/ed25519.cpp
    src/srp.cpp
    src/license.cpp
    src/engine.cpp
    src/attest.cpp
    src/session.cpp
    src/stream.cpp
    src/sha256.cpp
    src/guard_jni.cpp
)

target_include_directories(scanner_guard PUBLIC include)
target_compile_options(scanner_guard PRIVATE -O2 -Wall -Wextra -Wno-unused-parameter)

# app/build.gradle.kts sets -fvisibility=hidden for every native source. That is
# the right default for scanner_native (JNI is resolved dynamically), but here it
# would also hide msgate:: symbols that scanner_native links against normally, so
# the guard exports them explicitly. Everything else stays internal.
target_compile_options(scanner_guard PRIVATE -fvisibility=default -fvisibility-inlines-hidden)
target_link_options(scanner_guard PRIVATE "-Wl,-z,max-page-size=16384")

# The guard has no Android-specific code on purpose: the same sources are
# compiled by tools/guard_tests and tools/license_server on the host.
