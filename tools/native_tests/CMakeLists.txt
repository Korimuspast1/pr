# Host-side test harness for the native reconstruction core.
# Builds with plain g++/clang, no Android SDK required:
#   cmake -S tools/native_tests -B out/native-tests && cmake --build out/native-tests -j
cmake_minimum_required(VERSION 3.22.1)
project(mscan_native_tests LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(CMAKE_BUILD_TYPE Release CACHE STRING "" FORCE)
set(ROOT ${CMAKE_CURRENT_SOURCE_DIR}/../..)
set(MSCAN_CPP ${ROOT}/app/src/main/cpp)

enable_testing()

add_library(mscan_testcore STATIC
    ${MSCAN_CPP}/core/src/point_cloud.cpp
    ${MSCAN_CPP}/core/src/mesh.cpp
    ${MSCAN_CPP}/core/src/mesh_ops.cpp
    ${MSCAN_CPP}/core/src/texture.cpp
    ${MSCAN_CPP}/core/src/depth_utils.cpp
    ${MSCAN_CPP}/core/src/tsdf_volume.cpp
    ${MSCAN_CPP}/core/src/surface_nets.cpp
    ${MSCAN_CPP}/core/src/uv_atlas.cpp
    ${MSCAN_CPP}/core/src/texture_baker.cpp
    ${MSCAN_CPP}/core/src/keyframe_store.cpp
    ${MSCAN_CPP}/core/src/pose_graph.cpp
    ${MSCAN_CPP}/core/src/box_blur.cpp
    ${MSCAN_CPP}/core/src/floor_detector.cpp
    ${MSCAN_CPP}/core/src/gltf_writer.cpp
    ${MSCAN_CPP}/core/src/ply_writer.cpp
    ${MSCAN_CPP}/core/src/export_manager.cpp
    ${MSCAN_CPP}/core/src/reconstruction_session.cpp
    ${MSCAN_CPP}/core/src/finalizer.cpp
    ${MSCAN_CPP}/core/src/splat_exporter.cpp
    ${CMAKE_CURRENT_SOURCE_DIR}/synthetic_room.cpp
)
target_include_directories(mscan_testcore PUBLIC
    ${MSCAN_CPP}/core/include
    ${CMAKE_CURRENT_SOURCE_DIR}
)
target_compile_options(mscan_testcore PRIVATE -O3 -Wall -Wextra -Wno-unused-parameter)

add_executable(mscan_tests test_main.cpp)
target_link_libraries(mscan_tests PRIVATE mscan_testcore)
target_compile_options(mscan_tests PRIVATE -O2 -Wall -Wextra)

add_test(NAME core COMMAND mscan_tests)
