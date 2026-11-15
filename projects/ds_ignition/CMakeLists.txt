# ds_ignition - ReXGlue Recompiled Project
#
# The SDK package provides rexglue_project and the rexglue_setup_* functions.

cmake_minimum_required(VERSION 3.25)
project(ds_ignition LANGUAGES C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)
set(CMAKE_CXX_STANDARD 23)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

if (REXSDK_DIR)
  add_subdirectory("${REXSDK_DIR}" rexglue-sdk)
else ()
  find_package(rexglue REQUIRED CONFIG)
endif ()
rexglue_project(ds_ignition OUTPUT_DIR generated/default)

# Host sources. src/main.cpp stays on the executable.
set(DSIGNITION_HOST_SOURCES
  src/common/fore_portable.c
  src/ds_ignition_hooks.cpp
)

# OBJECT and never STATIC, an archive drops the REX_EXPORT symbols.
add_library(ds_ignition_common OBJECT ${DSIGNITION_HOST_SOURCES})
rexglue_setup_host_library(ds_ignition_common)
target_include_directories(ds_ignition_common PRIVATE src)

if (WIN32)
  add_executable(ds_ignition WIN32 src/main.cpp)
elseif (ANDROID)
  # SDL3's Android activity loads the title entry point from libmain.so.
  # Keep the ReXGlue project target name stable while giving the APK the
  # conventional SDL shared-object name.
  add_library(ds_ignition SHARED src/main.cpp)
  set_target_properties(ds_ignition PROPERTIES OUTPUT_NAME main)
else ()
  add_executable(ds_ignition src/main.cpp)
endif ()

rexglue_setup_target(ds_ignition)
target_link_libraries(ds_ignition PRIVATE ds_ignition_common)
if (ANDROID)
  target_link_libraries(ds_ignition PRIVATE log)
endif ()

