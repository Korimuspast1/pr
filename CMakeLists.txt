# Root CMake entry point referenced by app/build.gradle.kts
# (externalNativeBuild.cmake.path = ../CMakeLists.txt).
#
# The whole native reconstruction core lives in app/src/main/cpp and builds as a
# single shared library `scanner_native` consumed through JNI by Kotlin.
cmake_minimum_required(VERSION 3.22.1)

project(monoscan_native LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

if(NOT CMAKE_BUILD_TYPE)
    set(CMAKE_BUILD_TYPE Release CACHE STRING "Build type" FORCE)
endif()

add_subdirectory(app/src/main/cpp)
