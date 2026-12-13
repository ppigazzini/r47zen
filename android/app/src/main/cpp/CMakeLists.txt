cmake_minimum_required(VERSION 3.22.1)
project("r47zen")

set(R47_TRACKED_CPP_DIR "${CMAKE_CURRENT_SOURCE_DIR}")

if("${R47_STAGED_CPP_DIR}" STREQUAL "")
    get_filename_component(R47_STAGED_CPP_DIR "${R47_TRACKED_CPP_DIR}/../../../../.staged-native/cpp" ABSOLUTE)
endif()

set(R47_STAGED_C47_DIR "${R47_STAGED_CPP_DIR}/c47")
set(R47_STAGED_DECNUMBER_DIR "${R47_STAGED_CPP_DIR}/decNumberICU")
set(R47_STAGED_GENERATED_DIR "${R47_STAGED_CPP_DIR}/generated")
set(R47_PGO_PROFILE_PATH "" CACHE FILEPATH "Indexed LLVM PGO profile used for Android release-native builds")
set(R47_RESOLVED_PGO_PROFILE_PATH "")
set(R47_ANDROID_BITNESS_DEFINE "")

# R47_GMP_HOST is the triple GMP's configure takes for the ABI.
if(ANDROID_ABI STREQUAL "arm64-v8a")
    set(R47_ANDROID_BITNESS_DEFINE OS64BIT)
    set(R47_GMP_HOST aarch64-linux-android)
elseif(ANDROID_ABI STREQUAL "x86_64")
    set(R47_ANDROID_BITNESS_DEFINE OS64BIT)
    set(R47_GMP_HOST x86_64-linux-android)
elseif(ANDROID_ABI STREQUAL "armeabi-v7a")
    set(R47_ANDROID_BITNESS_DEFINE OS32BIT)
    set(R47_GMP_HOST armv7a-linux-androideabi)
elseif(ANDROID_ABI STREQUAL "x86")
    set(R47_ANDROID_BITNESS_DEFINE OS32BIT)
    set(R47_GMP_HOST i686-linux-android)
else()
    message(FATAL_ERROR "Unsupported Android ABI for R47 shared-core bitness selection: ${ANDROID_ABI}")
endif()

if(NOT "${R47_PGO_PROFILE_PATH}" STREQUAL "")
    get_filename_component(R47_RESOLVED_PGO_PROFILE_PATH "${R47_PGO_PROFILE_PATH}" ABSOLUTE BASE_DIR "${CMAKE_CURRENT_SOURCE_DIR}")
    if(NOT EXISTS "${R47_RESOLVED_PGO_PROFILE_PATH}")
        message(FATAL_ERROR "R47_PGO_PROFILE_PATH does not exist: ${R47_RESOLVED_PGO_PROFILE_PATH}")
    endif()
    message(STATUS "Using host-collected PGO profile for Android release-native builds: ${R47_RESOLVED_PGO_PROFILE_PATH}")
endif()

set(R47_STAGED_METADATA_SCRIPT
    "${R47_TRACKED_CPP_DIR}/../../../../../scripts/android/generate_staged_native_metadata.sh"
)

execute_process(
    COMMAND bash "${R47_STAGED_METADATA_SCRIPT}" --cpp-dir "${R47_STAGED_CPP_DIR}"
    RESULT_VARIABLE R47_STAGED_METADATA_RESULT
    ERROR_VARIABLE R47_STAGED_METADATA_ERROR
)

if(NOT R47_STAGED_METADATA_RESULT EQUAL 0)
    message(FATAL_ERROR "Failed to generate staged native metadata: ${R47_STAGED_METADATA_ERROR}")
endif()

include("${R47_STAGED_CPP_DIR}/staged_native_sources.cmake")

set(DEC_SOURCES
    ${R47_STAGED_DECNUMBER_DIR}/decContext.c
    ${R47_STAGED_DECNUMBER_DIR}/decDouble.c
    ${R47_STAGED_DECNUMBER_DIR}/decNumber.c
    ${R47_STAGED_DECNUMBER_DIR}/decPacked.c
    ${R47_STAGED_DECNUMBER_DIR}/decQuad.c
    ${R47_STAGED_DECNUMBER_DIR}/decimal128.c
    ${R47_STAGED_DECNUMBER_DIR}/decimal32.c
    ${R47_STAGED_DECNUMBER_DIR}/decimal64.c
)

# The glue list lives in r47zen/glue_sources.txt, which the host harnesses read
# too. Re-run CMake when it changes.
set(R47_GLUE_SOURCE_LIST ${CMAKE_CURRENT_SOURCE_DIR}/r47zen/glue_sources.txt)
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS ${R47_GLUE_SOURCE_LIST})
file(STRINGS ${R47_GLUE_SOURCE_LIST} R47_GLUE_SOURCES REGEX "^[A-Za-z0-9_]")
list(TRANSFORM R47_GLUE_SOURCES PREPEND ${CMAKE_CURRENT_SOURCE_DIR}/r47zen/
    OUTPUT_VARIABLE ANDROID_SOURCES)

# The program-load test bridge backs androidTest's ProgramLoadTestBridge, which
# loads this app library and binds these symbols on the release build type.
# Gradle passes -DR47_INCLUDE_PROGRAM_LOAD_TEST_BRIDGE from
# r47.includeProgramLoadTestBridge, which only the instrumentation lanes set, so
# the reset/inject test entry points never ship to users; a build that passes
# nothing leaves the bridge out too.
if(NOT DEFINED R47_INCLUDE_PROGRAM_LOAD_TEST_BRIDGE)
    set(R47_INCLUDE_PROGRAM_LOAD_TEST_BRIDGE OFF)
endif()
if(R47_INCLUDE_PROGRAM_LOAD_TEST_BRIDGE)
    list(APPEND ANDROID_SOURCES
        ${CMAKE_CURRENT_SOURCE_DIR}/r47zen/jni_program_load_test.c)
endif()

# Shared library
# Warn on the Android-owned glue, not the staged upstream core, whose warning
# level is upstream's to set. A glue definition must see the declaration its
# callers use, from the header its file owns: C links a call to a definition by
# name alone, so a drifted type would otherwise compile, link, and be undefined
# behavior. Both checks are about definitions in the glue, which upstream
# cannot trip. -Werror=thread-safety holds each variable r47_thread_safety.h
# marks to the mutex that guards it; upstream is not annotated, so it cannot
# trip that either.
set_source_files_properties(${ANDROID_SOURCES} PROPERTIES COMPILE_OPTIONS
    "-Wall;-Wextra;-Werror=missing-prototypes;-Werror=missing-variable-declarations;-Wthread-safety;-Werror=thread-safety")

add_library(r47zen SHARED
    ${R47_STAGED_C47_SOURCES}
    ${DEC_SOURCES}
    ${R47_STAGED_GENERATED_SOURCES}
    ${ANDROID_SOURCES}
)

# Export only JNI_OnLoad, and the test bridge's natives, as the JNI tips ask:
# see the map's comment. A change to the map relinks.
set(R47_EXPORTS_MAP "${CMAKE_CURRENT_SOURCE_DIR}/r47zen/exports.map")
target_link_options(r47zen PRIVATE "-Wl,--version-script=${R47_EXPORTS_MAP}")
set_property(TARGET r47zen APPEND PROPERTY LINK_DEPENDS "${R47_EXPORTS_MAP}")

# Upstream's meson.build sets no c_std, so its dialect is each compiler's
# default: gnu17 on gcc 13, gnu23 on gcc 15 and later, which our Windows lane's
# gcc 16 is. C17 here keeps an NDK whose default moves from changing the
# language under the core; the live risk is the other way round, a C23
# construct upstream's newer compilers accept and this C17 build refuses.
set_target_properties(r47zen PROPERTIES
    C_STANDARD 17
    C_STANDARD_REQUIRED ON
    C_EXTENSIONS ON
)

target_compile_definitions(r47zen PRIVATE
    ANDROID_BUILD
    PC_BUILD                    # reuse the simulator's PC logic where it applies
    LINUX                       # the closest upstream platform
    ${R47_ANDROID_BITNESS_DEFINE}
    CALCMODEL=USER_R47
    $<$<BOOL:${R47_INCLUDE_PROGRAM_LOAD_TEST_BRIDGE}>:R47_TEST_BRIDGE>
)

# Every translation unit sees the Android mocks first, the core included.
target_compile_options(r47zen PRIVATE
    "SHELL:-include ${CMAKE_CURRENT_SOURCE_DIR}/r47zen/android_mocks.h"
)

# The softkey capture, softkey_capture.c, records what upstream's softmenus.c
# draws on the softkey rows: softkey_capture_redirect.h, included into that
# file alone, renames its draw calls to the capture's. With
# R47_SOFTKEY_CAPTURE_REQUIRED the capture's showSoftmenuCurrentPart is strong,
# so a softmenus.c built without the redirect fails the link, defined twice.
set_property(SOURCE ${R47_STAGED_C47_DIR}/softmenus.c APPEND PROPERTY COMPILE_OPTIONS
    -include ${CMAKE_CURRENT_SOURCE_DIR}/r47zen/softkey_capture_redirect.h
)
target_compile_definitions(r47zen PRIVATE R47_SOFTKEY_CAPTURE_REQUIRED)

# The language the shipping firmware is compiled in, from the c_args of upstream's
# src/c47-dmcp/cross_arm_gcc.build. arm64 makes a plain char unsigned and clang's -O3
# relies on strict aliasing; without both, the app would run the core in a dialect the
# shipping calculator never runs. run_core_language_flags_contract.sh holds this list
# to the cross files.
target_compile_options(r47zen PRIVATE -fsigned-char -fno-strict-aliasing)

# r47zen/stubs comes first: its GTK, GDK and cairo stand-ins satisfy upstream's
# includes without rewriting the staged tree. Its android/log.h defers to the
# NDK's own on Android.
target_include_directories(r47zen PRIVATE
    r47zen/stubs
    ${R47_STAGED_C47_DIR}
    ${R47_STAGED_C47_DIR}/core
    ${R47_STAGED_C47_DIR}/hal
    ${R47_STAGED_C47_DIR}/ui
    ${R47_STAGED_C47_DIR}/logicalOps
    ${R47_STAGED_C47_DIR}/mathematics
    ${R47_STAGED_C47_DIR}/programming
    ${R47_STAGED_C47_DIR}/solver
    ${R47_STAGED_C47_DIR}/browsers
    ${R47_STAGED_C47_DIR}/distributions
    ${R47_STAGED_C47_DIR}/c47Extensions
    ${R47_STAGED_DECNUMBER_DIR}
    ${R47_STAGED_GENERATED_DIR}
    r47zen
)

# GMP is built apart from this target (below), with the flags the core takes
# but the core's own definitions, includes, and dialect: the toolchain's, the
# build type's, and each flag this file adds to both. R47_GMP_EXTRA_C_FLAGS
# collects the last.
set(R47_GMP_EXTRA_C_FLAGS "")

# Keep ThinLTO as explicit flags on the shared-library target, scoped to the
# native shipping configs, rather than CMake's INTERPROCEDURAL_OPTIMIZATION:
# the flags pin the linker to lld, which the NDK ships, whatever CMake's IPO
# module would pick.
set(R47_ANDROID_LTO_CONFIGS Release RelWithDebInfo)
set(R47_SHIPPING_COMPILE_FLAGS -O3 -flto=thin)
if(NOT "${R47_RESOLVED_PGO_PROFILE_PATH}" STREQUAL "")
    list(APPEND R47_SHIPPING_COMPILE_FLAGS "-fprofile-use=${R47_RESOLVED_PGO_PROFILE_PATH}")
endif()
foreach(R47_ANDROID_LTO_CONFIG IN LISTS R47_ANDROID_LTO_CONFIGS)
    # AGP maps app shipping builds through RelWithDebInfo, and both shipping
    # configurations compile at -O3. That is the pre-link stage only: the link
    # line carries CMake's RelWithDebInfo -O2, so the ThinLTO backend, where
    # much of the optimization runs, works at O2 (clang -### prints
    # "-plugin-opt=O2"; measured, a trailing -O3 makes .text 6.5% larger
    # without PGO). Which level is faster on a device is not measured.
    foreach(R47_SHIPPING_COMPILE_FLAG IN LISTS R47_SHIPPING_COMPILE_FLAGS)
        target_compile_options(r47zen PRIVATE
            "$<$<CONFIG:${R47_ANDROID_LTO_CONFIG}>:${R47_SHIPPING_COMPILE_FLAG}>"
        )
    endforeach()
    target_link_options(r47zen PRIVATE
        "$<$<CONFIG:${R47_ANDROID_LTO_CONFIG}>:-flto=thin>"
        "$<$<CONFIG:${R47_ANDROID_LTO_CONFIG}>:-fuse-ld=lld>"
    )

    if(NOT "${R47_RESOLVED_PGO_PROFILE_PATH}" STREQUAL "")
        target_link_options(r47zen PRIVATE
            "$<$<CONFIG:${R47_ANDROID_LTO_CONFIG}>:-fprofile-use=${R47_RESOLVED_PGO_PROFILE_PATH}>"
        )
    endif()
endforeach()
if(CMAKE_BUILD_TYPE IN_LIST R47_ANDROID_LTO_CONFIGS)
    list(APPEND R47_GMP_EXTRA_C_FLAGS ${R47_SHIPPING_COMPILE_FLAGS})
endif()

# Hardware-assisted branch protection for arm64: AArch64 BTI landing pads plus
# PAC return-address signing (-mbranch-protection=standard). Scoped to
# arm64-v8a because -mbranch-protection is an AArch64-only option that the
# compiler rejects on the other packaged ABIs. It applies to every object in
# the shared library, the upstream core and GMP included, and capable devices
# enforce BTI through the aggregated GNU property note, which the linker drops
# when one object lacks it. The mitigation is ABI-neutral and adds negligible
# overhead, so it stays on for every configuration rather than only the
# shipping ones.
if(ANDROID_ABI STREQUAL "arm64-v8a")
    set(R47_BRANCH_PROTECTION -mbranch-protection=standard)
    target_compile_options(r47zen PRIVATE ${R47_BRANCH_PROTECTION})
    target_link_options(r47zen PRIVATE ${R47_BRANCH_PROTECTION})
    list(APPEND R47_GMP_EXTRA_C_FLAGS ${R47_BRANCH_PROTECTION})
endif()

# Stack-clash protection: probe the stack per page as it grows so a large or
# attacker-influenced allocation cannot jump the guard page into another mapping.
# Scoped to the 64-bit ABIs because clang only implements the probe sequence for
# aarch64 and x86_64 and rejects it on 32-bit arm. Active at every optimization
# level, so it applies to every configuration.
if(ANDROID_ABI STREQUAL "arm64-v8a" OR ANDROID_ABI STREQUAL "x86_64")
    set(R47_STACK_CLASH_PROTECTION -fstack-clash-protection)
    target_compile_options(r47zen PRIVATE ${R47_STACK_CLASH_PROTECTION})
    list(APPEND R47_GMP_EXTRA_C_FLAGS ${R47_STACK_CLASH_PROTECTION})
endif()

# GMP, the core's big integers: scripts/android/build_gmp.sh builds the release
# android/r47-defaults.properties pins, from its verified tarball, with this
# compiler and target and the flags above, and prints the directory it built
# into. That directory is named by every input, so a moved flag, pin, or profile
# builds GMP again, and builds that share every input share one; the pins, the
# two scripts, and the profile re-run this configure when they change.
string(TOUPPER "${CMAKE_BUILD_TYPE}" R47_BUILD_TYPE_UPPER)
list(JOIN R47_GMP_EXTRA_C_FLAGS " " R47_GMP_EXTRA_C_FLAGS_TEXT)
string(REGEX REPLACE "[ ]+" " " R47_GMP_C_FLAGS
    "${CMAKE_C_FLAGS} ${CMAKE_C_FLAGS_${R47_BUILD_TYPE_UPPER}} ${R47_GMP_EXTRA_C_FLAGS_TEXT}")
string(STRIP "${R47_GMP_C_FLAGS}" R47_GMP_C_FLAGS)
set(R47_GMP_CC "${CMAKE_C_COMPILER} --target=${CMAKE_C_COMPILER_TARGET}")
if(NOT "${CMAKE_SYSROOT}" STREQUAL "")
    string(APPEND R47_GMP_CC " --sysroot=${CMAKE_SYSROOT}")
endif()
get_filename_component(R47_PROJECT_ROOT "${R47_TRACKED_CPP_DIR}/../../../../.." ABSOLUTE)
set(R47_GMP_SCRIPT_DIR "${R47_PROJECT_ROOT}/scripts/android")
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS
    "${R47_PROJECT_ROOT}/android/r47-defaults.properties"
    "${R47_GMP_SCRIPT_DIR}/build_gmp.sh"
    "${R47_GMP_SCRIPT_DIR}/fetch_gmp_source.sh"
)
if(NOT "${R47_RESOLVED_PGO_PROFILE_PATH}" STREQUAL "")
    set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${R47_RESOLVED_PGO_PROFILE_PATH}")
endif()
cmake_host_system_information(RESULT R47_GMP_JOBS QUERY NUMBER_OF_LOGICAL_CORES)
execute_process(
    COMMAND bash "${R47_GMP_SCRIPT_DIR}/build_gmp.sh"
        --cc "${R47_GMP_CC}"
        --cflags "${R47_GMP_C_FLAGS}"
        --host "${R47_GMP_HOST}"
        --ar "${CMAKE_AR}"
        --ranlib "${CMAKE_RANLIB}"
        --nm "${CMAKE_NM}"
        --out-root "$ENV{HOME}/.cache/r47/gmp/build"
        --jobs "${R47_GMP_JOBS}"
    OUTPUT_VARIABLE R47_GMP_PREFIX
    OUTPUT_STRIP_TRAILING_WHITESPACE
    RESULT_VARIABLE R47_GMP_RESULT
    ERROR_VARIABLE R47_GMP_ERROR
)
if(NOT R47_GMP_RESULT EQUAL 0 OR NOT EXISTS "${R47_GMP_PREFIX}/lib/libgmp.a")
    message(FATAL_ERROR "Failed to build GMP: ${R47_GMP_ERROR}")
endif()
# The cache entry names the GMP this build linked, for a tool that reads the
# build: run_upstream_suite_android_config.py links the same archive.
set(R47_GMP_PREFIX "${R47_GMP_PREFIX}" CACHE INTERNAL "The GMP build_gmp.sh built for this library")
message(STATUS "GMP: ${R47_GMP_PREFIX}")
add_library(r47_gmp STATIC IMPORTED)
set_target_properties(r47_gmp PROPERTIES
    IMPORTED_LOCATION "${R47_GMP_PREFIX}/lib/libgmp.a"
    INTERFACE_INCLUDE_DIRECTORIES "${R47_GMP_PREFIX}/include"
)

# Libc calls the core makes are linked to the glue instead; a wrap reaches only this
# library's own objects. exit() on an error the core does not recover from would end the
# app with no log and no crash report, so __wrap_exit in r47zen/android_runtime.c logs and
# aborts. remove() of DELBkup names a relative path, so __wrap_remove in r47zen/hal/io.c
# removes the slot's save files.
target_link_options(r47zen PRIVATE "-Wl,--wrap=exit" "-Wl,--wrap=remove")
# Android 7.0 to 8.1 read a format string as UTF-8, so the core's glyph bytes in one
# fail it, and a fortified sprintf aborts on that: each sprintf and snprintf form goes
# to the glue's legacy_printf.c, which hands the call to the platform from API 28.
# fprintf and printf stay the platform's: stdout and stderr go nowhere in an app, and
# each fprintf to a file has an ASCII format.
foreach(R47_PRINTF_ENTRY IN ITEMS sprintf snprintf vsprintf vsnprintf
        __sprintf_chk __snprintf_chk __vsprintf_chk __vsnprintf_chk)
    target_link_options(r47zen PRIVATE "-Wl,--wrap=${R47_PRINTF_ENTRY}")
endforeach()

target_link_libraries(r47zen PRIVATE r47_gmp log m)

# Hardening this file does not set: the NDK toolchain adds
# -fstack-protector-strong, -D_FORTIFY_SOURCE=2, -Wformat
# -Werror=format-security and -fPIC to every compile, and links with full
# RELRO and a non-executable stack. scripts/security/check_native_hardening.sh
# verifies the link-time half, the compile-time half through the imports it
# leaves (__stack_chk_fail and libc's __*_chk entries), and the BTI/PAC this
# file adds, on the packaged library. This file adds stack-clash protection and AArch64 BTI/PAC above.

# Rely on the NDK toolchain's default 16 KB alignment; do not add a raw linker
# flag here. scripts/android/collect_packaging_evidence.sh checks the packaged APK.
