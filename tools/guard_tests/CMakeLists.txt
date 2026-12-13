# Host-side tests for the licence guard (app/src/main/cpp/guard).
#
#   cmake -S tools/guard_tests -B out/guard-tests
#   cmake --build out/guard-tests -j
#   ./out/guard-tests/guard_tests
#
# The guard sources have no Android dependencies, so the exact code that ships
# in the APK is exercised here against RFC vectors and a model of the licence
# lifecycle. CI runs this job before building the APK.
cmake_minimum_required(VERSION 3.22.1)
project(mscan_guard_tests LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)
set(CMAKE_BUILD_TYPE Release CACHE STRING "" FORCE)

set(ROOT ${CMAKE_CURRENT_SOURCE_DIR}/../..)
set(GUARD_CPP ${ROOT}/app/src/main/cpp/guard)

enable_testing()

add_library(msgate STATIC
    ${GUARD_CPP}/src/sha512.cpp
    ${GUARD_CPP}/src/ed25519.cpp
    ${GUARD_CPP}/src/srp.cpp
    ${GUARD_CPP}/src/license.cpp
    ${GUARD_CPP}/src/engine.cpp
    ${GUARD_CPP}/src/session.cpp
    ${GUARD_CPP}/src/stream.cpp
    ${GUARD_CPP}/src/sha256.cpp
    ${GUARD_CPP}/src/attest.cpp
)
target_include_directories(msgate PUBLIC ${GUARD_CPP}/include)
target_compile_options(msgate PRIVATE -O2 -Wall -Wextra -Wno-unused-parameter)

add_executable(guard_tests
    test_main.cpp
    test_sha512.cpp
    test_ed25519.cpp
    test_srp.cpp
    test_license.cpp
    test_attest.cpp
    test_session.cpp
)
target_link_libraries(guard_tests PRIVATE msgate)
target_include_directories(guard_tests PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})
target_compile_options(guard_tests PRIVATE -O2 -Wall -Wextra)

add_test(NAME guard COMMAND guard_tests)
