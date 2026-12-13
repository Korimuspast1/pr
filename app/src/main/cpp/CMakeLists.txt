# Native reconstruction core of MonoScan 3D.
#
# The sources are compiled twice:
#   * as the shared library `scanner_native` on Android (JNI entry points),
#   * as a plain host binary by tools/native_tests (no Android dependencies in
#     the core, so the whole pipeline is unit-testable on a workstation).
cmake_minimum_required(VERSION 3.22.1)

project(mscan_core LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

set(MSCAN_CORE_SOURCES
    core/src/point_cloud.cpp
    core/src/mesh.cpp
    core/src/mesh_ops.cpp
    core/src/texture.cpp
    core/src/depth_utils.cpp
    core/src/tsdf_volume.cpp
    core/src/surface_nets.cpp
    core/src/uv_atlas.cpp
    core/src/texture_baker.cpp
    core/src/keyframe_store.cpp
    core/src/pose_graph.cpp
    core/src/box_blur.cpp
    core/src/floor_detector.cpp
    core/src/gltf_writer.cpp
    core/src/ply_writer.cpp
    core/src/export_manager.cpp
    core/src/reconstruction_session.cpp
    core/src/finalizer.cpp
    core/src/splat_exporter.cpp
)

add_library(mscan_core STATIC ${MSCAN_CORE_SOURCES})
target_include_directories(mscan_core PUBLIC core/include)
target_compile_options(mscan_core PRIVATE -Wall -Wextra -Wno-unused-parameter)
if(CMAKE_BUILD_TYPE STREQUAL "Release" OR CMAKE_BUILD_TYPE STREQUAL "RelWithDebInfo")
    target_compile_options(mscan_core PRIVATE -O3 -ffast-math -funroll-loops)
endif()

if(ANDROID)
    # Licence guard (crypto + token verification + JNI facade).
    add_subdirectory(guard)

    add_library(scanner_native SHARED jni_bridge.cpp)
    target_link_libraries(scanner_native PRIVATE mscan_core scanner_guard android log)
    target_compile_options(scanner_native PRIVATE -Wall -Wextra)
    # 16 KB page size support (Android 15+).
    target_link_options(scanner_native PRIVATE "-Wl,-z,max-page-size=16384")
else()
    add_library(scanner_host STATIC jni_bridge_host.cpp)
    target_link_libraries(scanner_host PRIVATE mscan_core)
endif()
