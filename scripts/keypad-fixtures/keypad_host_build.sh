#!/bin/bash
# Build a host program against the staged core and the glue, compiled the way
# the app's keypad scenes come out of them. The fixture exporter and the softkey
# parity contract both build through keypad_host_build, so the scenes one
# exports are the scenes the other checks. Sourced, after scripts/lib/common.sh.
#
# keypad_host_build <build-dir> <main-source> <output> [link-argument...]
# compiles <main-source>, the core files upstream compiles, its generated files,
# mini-gmp, decNumber, and the glue into <build-dir>/objects, one object each,
# in parallel, then links <output> with the link arguments, a --wrap list for
# instance. It needs the staged tree of a full build and a JDK for jni.h.
#
# softmenus.c is compiled with softkey_capture_redirect.h and the glue with
# R47_SOFTKEY_CAPTURE_REQUIRED, as CMakeLists.txt does, so the softkey capture
# records here as it does in the app.

keypad_host_build() {
    local build_dir="$1" main_source="$2" output="$3"
    shift 3
    local project_root staged_cpp_dir tracked_cpp_dir jdk_home c47_list
    project_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
    staged_cpp_dir="$project_root/android/.staged-native/cpp"
    tracked_cpp_dir="$project_root/android/app/src/main/cpp"

    # Objects are numbered by position in the source list, so an earlier
    # build's would link beside this one's.
    rm -rf "$build_dir/objects"
    mkdir -p "$build_dir/objects"
    bash "$project_root/scripts/android/generate_staged_native_metadata.sh" --cpp-dir "$staged_cpp_dir"
    jdk_home="$(resolve_jdk_home)"

    # The core files upstream compiles, from its own list (r47_core_c47_sources).
    c47_list="$(r47_core_c47_sources "$staged_cpp_dir/c47")"
    local -a c47_sources generated_sources gmp_sources glue_sources
    mapfile -t c47_sources <<<"$c47_list"
    mapfile -t generated_sources < <(find "$staged_cpp_dir/generated" -type f -name '*.c' | LC_ALL=C sort)
    mapfile -t gmp_sources < <(find "$staged_cpp_dir/gmp" -type f -name '*.c' | LC_ALL=C sort)
    mapfile -t glue_sources < <(r47_glue_sources "$tracked_cpp_dir")
    [ "${#glue_sources[@]}" -gt 0 ] || return 1
    local -a dec_sources=(
        "$staged_cpp_dir/decNumberICU/decContext.c"
        "$staged_cpp_dir/decNumberICU/decDouble.c"
        "$staged_cpp_dir/decNumberICU/decNumber.c"
        "$staged_cpp_dir/decNumberICU/decPacked.c"
        "$staged_cpp_dir/decNumberICU/decQuad.c"
        "$staged_cpp_dir/decNumberICU/decimal128.c"
        "$staged_cpp_dir/decNumberICU/decimal32.c"
        "$staged_cpp_dir/decNumberICU/decimal64.c"
    )

    local -a compile_flags=(-std=gnu17 -O0 -g -pthread
        -D_GNU_SOURCE -D_DEFAULT_SOURCE
        -DANDROID_BUILD -DHOST_TOOL_BUILD -DPC_BUILD -DLINUX -DOS64BIT -DCALCMODEL=USER_R47
        -DR47_SOFTKEY_CAPTURE_REQUIRED
        -I"$jdk_home/include"
        -I"$jdk_home/include/linux"
        -I"$tracked_cpp_dir/r47zen/stubs"
        -I"$staged_cpp_dir/c47"
        -I"$staged_cpp_dir/c47/core"
        -I"$staged_cpp_dir/c47/hal"
        -I"$staged_cpp_dir/c47/ui"
        -I"$staged_cpp_dir/c47/logicalOps"
        -I"$staged_cpp_dir/c47/mathematics"
        -I"$staged_cpp_dir/c47/programming"
        -I"$staged_cpp_dir/c47/solver"
        -I"$staged_cpp_dir/c47/browsers"
        -I"$staged_cpp_dir/c47/distributions"
        -I"$staged_cpp_dir/c47/c47Extensions"
        -I"$staged_cpp_dir/decNumberICU"
        -I"$staged_cpp_dir/generated"
        -I"$tracked_cpp_dir/r47zen"
        -I"$staged_cpp_dir/gmp"
        -include "$tracked_cpp_dir/r47zen/android_mocks.h")

    # softmenus.c, alone, takes the redirect, so it builds on its own.
    local softmenus="$staged_cpp_dir/c47/softmenus.c" source
    local -a other_c47_sources=()
    for source in "${c47_sources[@]}"; do
        [ "$source" = "$softmenus" ] || other_c47_sources+=("$source")
    done
    [ "${#other_c47_sources[@]}" -lt "${#c47_sources[@]}" ] || {
        echo "ERROR: upstream's source list has no $softmenus." >&2
        return 1
    }
    cc "${compile_flags[@]}" -include "$tracked_cpp_dir/r47zen/softkey_capture_redirect.h" \
        -c -o "$build_dir/objects/softmenus.o" "$softmenus" &
    local softmenus_job=$!

    # One object per source, numbered so that two files of the same name cannot
    # collide, compiled in parallel; then one link.
    local -a sources=(
        "$main_source"
        "${other_c47_sources[@]}"
        "${generated_sources[@]}"
        "${gmp_sources[@]}"
        "${dec_sources[@]}"
        "${glue_sources[@]}"
    )
    local index
    for index in "${!sources[@]}"; do
        printf '%s\0%s\0' "$build_dir/objects/$index.o" "${sources[$index]}"
    done | xargs -0 -n 2 -P "$(detect_job_count)" cc "${compile_flags[@]}" -c -o
    wait "$softmenus_job"
    cc -pthread "$build_dir"/objects/*.o -lm "$@" -o "$output"
}
