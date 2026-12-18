# ds_ignition - ReXGlue Recompiled Project
#
# The SDK package provides rexglue_project and the rexglue_setup_* functions.

cmake_minimum_required(VERSION 3.25)
project(ds_ignition LANGUAGES C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)
set(CMAKE_CXX_STANDARD 23)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

if (CMAKE_SYSTEM_NAME STREQUAL "Linux")
  include("${CMAKE_CURRENT_SOURCE_DIR}/../../platform/linux/configure.cmake")
endif ()

option(
  HLEIG_LEADERBOARD_TRACE_TEST_ONLY
  "Build the default-off leaderboard request trace hooks"
  OFF)
option(HLEIG_GODOT_STATE_BRIDGE "Build the original title with the Godot host bridge" OFF)
option(HLEIG_ANDROID_SAVE_WRITER "Enable the Android Xbox save writer with the patched ReXGlue SDK" OFF)
option(HLEIG_ANDROID_SAVE_WRITER_QA "Allow the isolated Android save test process" OFF)

if (CMAKE_SYSTEM_NAME STREQUAL "iOS")
  include("${CMAKE_CURRENT_SOURCE_DIR}/../../platform/apple/ios-sdk.cmake")
  enable_language(OBJCXX)
  set(CMAKE_OBJCXX_STANDARD ${CMAKE_CXX_STANDARD})
  set(CMAKE_OBJCXX_STANDARD_REQUIRED ON)
  if (NOT HLEIG_GODOT_STATE_BRIDGE)
    message(FATAL_ERROR "Enable HLEIG_GODOT_STATE_BRIDGE for the Godot iOS backend")
  endif ()
elseif (REXSDK_DIR)
  add_subdirectory("${REXSDK_DIR}" rexglue-sdk)
else ()
  find_package(rexglue REQUIRED CONFIG)
endif ()
rexglue_project(ds_ignition OUTPUT_DIR generated/default)

if (HLEIG_GODOT_STATE_BRIDGE AND CMAKE_SYSTEM_NAME MATCHES "^(Darwin|iOS|Linux)$")
  set(HLEIG_PORTABLE_HOSTED_TITLE ON)
endif ()
if (HLEIG_PORTABLE_HOSTED_TITLE AND CMAKE_SYSTEM_NAME STREQUAL "Linux")
  set(CMAKE_POSITION_INDEPENDENT_CODE ON)
endif ()

# Host sources. src/main.cpp stays on the executable.
set(DSIGNITION_HOST_SOURCES
  src/common/fore_portable.c
  src/ds_ignition_hooks.c
  src/host_movie_bridge.cpp
  src/ds_ignition_movie_trace.cpp
  src/host_scene_bridge.cpp
  src/host_scene_shadow.cpp
  src/host_scene_hardware_crack.cpp
  src/host_scene_draw_lease.cpp
  src/ds_ignition_host_scene_trace.cpp
  src/ds_ignition_save_trace.cpp
  src/leaderboard_request_trace.cpp
  src/runtime_script_probe.cpp
  src/lan_latency.cpp
  src/lan_latency_overlay.cpp
  src/room_frame_link.cpp
  src/room_input_capture.cpp
  src/room_trace_admission.cpp
  src/room_trace_frontend.cpp
  src/room_trace_session.cpp
)
if (WIN32)
  list(APPEND DSIGNITION_HOST_SOURCES
    src/pc_diagnostic_overlay.cpp
    src/pc_frame_timeline.cpp
  )
endif ()

if (ANDROID)
  list(APPEND DSIGNITION_HOST_SOURCES
    src/frame_stats_bridge.cpp
    src/virtual_xinput_bridge.cpp
  )
endif ()

if (ANDROID OR (WIN32 AND HLEIG_GODOT_STATE_BRIDGE))
  list(APPEND DSIGNITION_HOST_SOURCES src/host_scene_hardware_crack_draw_shadow.cpp)
endif ()

# OBJECT and never STATIC, an archive drops the REX_EXPORT symbols.
add_library(ds_ignition_common OBJECT ${DSIGNITION_HOST_SOURCES})
if (HLEIG_LEADERBOARD_TRACE_TEST_ONLY)
  target_compile_definitions(
    ds_ignition_common PRIVATE HLEIG_LEADERBOARD_TRACE_TEST_ONLY=1)
endif()
rexglue_setup_host_library(ds_ignition_common)
target_include_directories(ds_ignition_common PRIVATE src)
if (ANDROID AND HLEIG_ANDROID_SAVE_WRITER AND NOT HLEIG_GODOT_STATE_BRIDGE)
  target_compile_definitions(ds_ignition_common PRIVATE HLEIG_ANDROID_SAVE_WRITER=1)
  if (TARGET rexxam-objects)
    target_compile_definitions(rexxam-objects PRIVATE
      REX_IGNITION_HOSTED_PROCESS="com.hleig.xbox360:campaign")
    if (HLEIG_ANDROID_SAVE_WRITER_QA)
      target_compile_definitions(rexxam-objects PRIVATE
        REX_IGNITION_QA_PROCESS="com.hleig.xbox360.francoqa:campaign")
    endif ()
  endif ()
endif ()
if (ANDROID AND HLEIG_GODOT_STATE_BRIDGE AND HLEIG_ANDROID_SAVE_WRITER_QA AND TARGET rexxam-objects)
  target_compile_definitions(rexxam-objects PRIVATE
    REX_IGNITION_HOSTED_PROCESS="com.hleig.godot.client.campaign:campaign"
    REX_IGNITION_QA_PROCESS="com.hleig.godot.client.campaign.francoqa:campaign")
endif ()
if (CMAKE_SYSTEM_NAME MATCHES "^(Darwin|Linux)$")
  option(HLEIG_POSIX_ROOM_TRANSPORT "Build desktop room support with libcurl" ON)
  if (HLEIG_POSIX_ROOM_TRANSPORT)
    find_package(CURL REQUIRED)
    target_sources(ds_ignition_common PRIVATE src/room_curl_transport.cpp)
    target_compile_definitions(ds_ignition_common PRIVATE HLEIG_POSIX_ROOM_TRANSPORT=1)
    target_link_libraries(ds_ignition_common PUBLIC CURL::libcurl)
  endif ()
elseif (CMAKE_SYSTEM_NAME STREQUAL "iOS")
  target_sources(ds_ignition_common PRIVATE src/room_ios_transport.mm)
  target_compile_definitions(ds_ignition_common PRIVATE HLEIG_IOS_ROOM_TRANSPORT=1)
  target_link_libraries(ds_ignition_common PUBLIC "-framework Foundation")
  set_source_files_properties(src/room_ios_transport.mm PROPERTIES COMPILE_OPTIONS "-fobjc-arc")
endif ()
if (HLEIG_GODOT_STATE_BRIDGE AND (ANDROID OR WIN32 OR HLEIG_PORTABLE_HOSTED_TITLE))
  add_subdirectory(host-engine/native)
  target_sources(ds_ignition_common PRIVATE src/hosted_input.cpp)
  target_compile_definitions(ds_ignition_common PRIVATE HLEIG_GODOT_STATE_BRIDGE=1)
  target_link_libraries(ds_ignition_common PUBLIC hleig_host_state)
endif ()
if (ANDROID)
  target_link_libraries(ds_ignition_common PUBLIC SDL3::SDL3-shared)
endif ()

if (WIN32 AND HLEIG_GODOT_STATE_BRIDGE)
  add_library(ds_ignition SHARED src/main.cpp)
elseif (WIN32)
  add_executable(ds_ignition WIN32 src/main.cpp)
elseif (ANDROID)
  # SDL3's Android activity loads the title entry point from libmain.so.
  # Keep the ReXGlue project target name stable while giving the APK the
  # conventional SDL shared-object name.
  add_library(ds_ignition SHARED src/main.cpp)
  set_target_properties(ds_ignition PROPERTIES OUTPUT_NAME main)
elseif (CMAKE_SYSTEM_NAME STREQUAL "iOS")
  add_library(ds_ignition STATIC src/main.cpp)
elseif (HLEIG_PORTABLE_HOSTED_TITLE)
  add_library(ds_ignition SHARED src/main.cpp)
else ()
  add_executable(ds_ignition src/main.cpp)
endif ()

if (CMAKE_SYSTEM_NAME STREQUAL "iOS")
  rexglue_setup_target(ds_ignition NO_COPY)
  if (TARGET hleig_act13_extension)
    target_link_libraries(hleig_act13_extension PRIVATE ds_ignition)
    include("${CMAKE_CURRENT_SOURCE_DIR}/../../platform/apple/ios-godot-export.cmake")
  endif ()
else ()
  rexglue_setup_target(ds_ignition)
endif ()
target_link_libraries(ds_ignition PRIVATE ds_ignition_common)
if (CMAKE_SYSTEM_NAME STREQUAL "Linux" AND HLEIG_LINUX_PACKAGE)
  include("${CMAKE_CURRENT_SOURCE_DIR}/../../platform/linux/install.cmake")
endif ()
if (HLEIG_GODOT_STATE_BRIDGE AND (ANDROID OR WIN32 OR HLEIG_PORTABLE_HOSTED_TITLE))
  target_compile_definitions(ds_ignition PRIVATE HLEIG_GODOT_STATE_BRIDGE=1)
endif ()
if (HLEIG_PORTABLE_HOSTED_TITLE)
  target_compile_definitions(ds_ignition PRIVATE HLEIG_PORTABLE_HOSTED_TITLE=1)
  target_compile_definitions(ds_ignition_common PRIVATE HLEIG_PORTABLE_HOSTED_TITLE=1)
  if (CMAKE_SYSTEM_NAME STREQUAL "Darwin")
    set_target_properties(ds_ignition PROPERTIES BUILD_RPATH "@loader_path")
  endif ()
endif ()
if (ANDROID)
  target_link_libraries(ds_ignition PRIVATE log)
elseif (WIN32)
  target_link_libraries(ds_ignition PRIVATE dxgi psapi ws2_32 winhttp)
endif ()

if (WIN32)
  enable_testing()
  add_executable(ds_ignition_pc_frame_timeline_tests
    tests/test_pc_frame_timeline.cpp
    src/pc_frame_timeline.cpp
  )
  target_include_directories(ds_ignition_pc_frame_timeline_tests PRIVATE src)
  add_test(NAME ds_ignition_pc_frame_timeline_tests
           COMMAND ds_ignition_pc_frame_timeline_tests)

  add_executable(ds_ignition_leaderboard_candidate_encoding_tests
    tests/test_leaderboard_candidate_encoding.cpp
  )
  target_include_directories(
    ds_ignition_leaderboard_candidate_encoding_tests PRIVATE src)
  add_test(NAME ds_ignition_leaderboard_candidate_encoding_tests
           COMMAND ds_ignition_leaderboard_candidate_encoding_tests)

  add_executable(ds_ignition_host_scene_shadow_tests
    tests/test_host_scene_shadow.cpp
    src/host_scene_shadow.cpp
  )
  target_include_directories(ds_ignition_host_scene_shadow_tests PRIVATE src)
  add_test(NAME ds_ignition_host_scene_shadow_tests
           COMMAND ds_ignition_host_scene_shadow_tests)

  add_executable(ds_ignition_host_scene_draw_lease_tests
    tests/test_host_scene_draw_lease.cpp
    src/host_scene_draw_lease.cpp
    src/host_scene_shadow.cpp
  )
  target_include_directories(ds_ignition_host_scene_draw_lease_tests PRIVATE src)
  add_test(NAME ds_ignition_host_scene_draw_lease_tests
           COMMAND ds_ignition_host_scene_draw_lease_tests)

  add_executable(ds_ignition_host_scene_hardware_crack_tests
    tests/test_host_scene_hardware_crack.cpp
    src/host_scene_hardware_crack.cpp
  )
  target_include_directories(
    ds_ignition_host_scene_hardware_crack_tests PRIVATE src)
  add_test(NAME ds_ignition_host_scene_hardware_crack_tests
           COMMAND ds_ignition_host_scene_hardware_crack_tests)
endif ()

