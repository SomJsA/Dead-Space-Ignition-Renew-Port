# ds_ignition - ReXGlue Recompiled Project
#
# The SDK package provides rexglue_project and the rexglue_setup_* functions.

cmake_minimum_required(VERSION 3.25)
project(ds_ignition LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 23)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

if (REXSDK_DIR)
  add_subdirectory("${REXSDK_DIR}" rexglue-sdk)
else ()
  find_package(rexglue REQUIRED CONFIG)
endif ()
rexglue_project(ds_ignition OUTPUT_DIR generated/default)

# Host sources. src/main.cpp stays on the executable.
set(DSIGNITION_HOST_SOURCES src/ds_ignition_hooks.cpp)

# OBJECT and never STATIC, an archive drops the REX_EXPORT symbols.
add_library(ds_ignition_common OBJECT ${DSIGNITION_HOST_SOURCES})
rexglue_setup_host_library(ds_ignition_common)

if (WIN32)
  add_executable(ds_ignition WIN32 src/main.cpp)
else ()
  add_executable(ds_ignition src/main.cpp)
endif ()

rexglue_setup_target(ds_ignition)
target_link_libraries(ds_ignition PRIVATE ds_ignition_common)

