cmake_minimum_required(VERSION 3.22.1)
project("clipper" C CXX)

find_package(oboe REQUIRED CONFIG)

# The Clipper core is the firmware's own code, compiled from the repository's firmware/ folder (not a copy).
# firmware/port/clipper_core.c includes every firmware source it needs; firmware/port/gen holds the generated tables.
set(CLIPPER_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../../..")
set(PORT_DIR "${CLIPPER_ROOT}/firmware/port")

add_library(${CMAKE_PROJECT_NAME} SHARED
        native-lib.cpp
        ${PORT_DIR}/clipper_core.c)

target_include_directories(${CMAKE_PROJECT_NAME} PRIVATE
        ${PORT_DIR}
        ${PORT_DIR}/gen
        ${CLIPPER_ROOT}/firmware/src
        ${CLIPPER_ROOT}/firmware/hal)

# The engines are always built optimised, debug builds too, so what you hear in a debug run is what the
# release plays. -w: the firmware's own warnings are checked by its tests (tests/run_tests.sh), not here.
set_source_files_properties(${PORT_DIR}/clipper_core.c PROPERTIES
        COMPILE_OPTIONS "-O2;-std=gnu11;-w")

target_link_libraries(${CMAKE_PROJECT_NAME}
        android
        log
        oboe::oboe)
