#!/bin/bash
# Build a host program against the staged core and the glue, compiled the way
# the app's keypad scenes come out of them. The fixture exporter and the softkey
# parity contract both build through keypad_host_build, so the scenes one
# exports are the scenes the other checks. Sourced, after scripts/lib/common.sh.
#
# keypad_host_build <build-dir> <main-source> <output> [link-argument...]
# compiles <main-source>, the core files upstream compiles, its generated files,
# decNumber, and the glue into <build-dir>/objects, one object each, in
# parallel, then links <output> with the GMP r47_host_gmp builds and the link
# arguments, a --wrap list for instance. <main-source> may include, by a quoted name, a file its runner wrote
# into <build-dir>. It needs the staged tree of a full build and a JDK for jni.h.
#
# softmenus.c is compiled with softkey_capture_redirect.h and the glue with
# R47_SOFTKEY_CAPTURE_REQUIRED, as CMakeLists.txt does, so the softkey capture
# records here as it does in the app.

keypad_host_build() {
    local build_dir="$1" main_source="$2" output="$3"
    shift 3
    local project_root staged_cpp_dir tracked_cpp_dir jdk_home
    project_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
    staged_cpp_dir="$(r47_staged_cpp_dir)"
    tracked_cpp_dir="$project_root/android/app/src/main/cpp"

    # Objects are numbered by position in the source list, so an earlier
    # build's would link beside this one's.
    rm -rf "$build_dir/objects"
    mkdir -p "$build_dir/objects"
    bash "$project_root/scripts/android/generate_staged_native_metadata.sh" --cpp-dir "$staged_cpp_dir"
    jdk_home="$(resolve_jdk_home)"

    # The app's compile flags and C files, read from its CMakeLists.txt, GMP, and
    # the capture's requirement, which holds with softmenus.c built as below.
    local host_flags host_sources gmp_prefix
    gmp_prefix="$(r47_host_gmp cc)" || return 1
    host_flags="$(r47_host_core_flags "$tracked_cpp_dir" "$staged_cpp_dir" "$jdk_home" "$gmp_prefix")" || return 1
    host_sources="$(r47_host_core_sources "$tracked_cpp_dir" "$staged_cpp_dir")" || return 1
    local -a compile_flags core_sources
    mapfile -t compile_flags <<<"$host_flags"
    compile_flags+=(-O0 -g -pthread -DHOST_TOOL_BUILD -DR47_SOFTKEY_CAPTURE_REQUIRED -iquote "$build_dir")
    mapfile -t core_sources <<<"$host_sources"

    # softmenus.c, alone, takes the redirect, so it builds on its own.
    local softmenus="$staged_cpp_dir/c47/softmenus.c" source
    local -a other_sources=()
    for source in "${core_sources[@]}"; do
        [ "$source" = "$softmenus" ] || other_sources+=("$source")
    done
    [ "${#other_sources[@]}" -lt "${#core_sources[@]}" ] || {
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
        "${other_sources[@]}"
    )
    local index
    for index in "${!sources[@]}"; do
        printf '%s\0%s\0' "$build_dir/objects/$index.o" "${sources[$index]}"
    done | xargs -0 -n 2 -P "$(detect_job_count)" cc "${compile_flags[@]}" -c -o
    wait "$softmenus_job"
    cc -pthread "$build_dir"/objects/*.o "$gmp_prefix/lib/libgmp.a" -lm "$@" -o "$output"
}
