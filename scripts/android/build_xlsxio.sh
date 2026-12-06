#!/bin/bash
# Build the pinned xlsxio, static and with its tools, into a prefix.
#
# Staging the native inputs converts upstream's spreadsheets with
# xlsxio_xlsx2csv. build_android.sh, when the tool is neither on PATH nor
# cached, and the setup-xlsxio-toolchain composite both build it here, so the
# recipe lives once; the composite's cache key hashes this file, so a change to
# the recipe misses every cached copy.
#
# Extra CMake arguments after -- are appended: build_android.sh passes
# -DMINIZIP_DIR when the host has no minizip.
#
# Usage: build_xlsxio.sh --url <repository> --commit <sha> --prefix <dir>
#            --jobs <n> [--work-dir <dir>] [--cmake <binary>] [-- <cmake args>]

set -Eeuo pipefail

url=""
commit=""
prefix=""
jobs=""
work_dir=""
cmake_bin=cmake
while [[ $# -gt 0 ]]; do
    case "$1" in
        --url | --commit | --prefix | --jobs | --work-dir | --cmake)
            [[ $# -ge 2 ]] || {
                echo "$1 takes a value." >&2
                exit 2
            }
            case "$1" in
                --url) url="$2" ;;
                --commit) commit="$2" ;;
                --prefix) prefix="$2" ;;
                --jobs) jobs="$2" ;;
                --work-dir) work_dir="$2" ;;
                --cmake) cmake_bin="$2" ;;
            esac
            shift 2
            ;;
        --)
            shift
            break
            ;;
        *)
            echo "Unknown argument: $1" >&2
            exit 2
            ;;
    esac
done
if [[ -z "$url" || ! "$commit" =~ ^[0-9a-f]{40}$ || -z "$prefix" || ! "$jobs" =~ ^[1-9][0-9]*$ ]]; then
    echo "Usage: build_xlsxio.sh --url <repository> --commit <40-hex sha> --prefix <dir> --jobs <n> [--work-dir <dir>] [--cmake <binary>] [-- <cmake args>]" >&2
    exit 2
fi
work_dir="${work_dir:-${TMPDIR:-/tmp}/r47-xlsxio-$commit}"

rm -rf "$work_dir"
git init -q --initial-branch=main "$work_dir"
git -C "$work_dir" remote add origin "$url"
git -C "$work_dir" fetch -q --depth 1 origin "$commit"
git -C "$work_dir" checkout -q --detach FETCH_HEAD

mkdir -p "$prefix"
"$cmake_bin" -S "$work_dir" -B "$work_dir/build" \
    -DCMAKE_POLICY_VERSION_MINIMUM=3.5 \
    -DBUILD_STATIC=ON \
    -DBUILD_SHARED=OFF \
    -DBUILD_DOCUMENTATION=FALSE \
    -DBUILD_EXAMPLES=FALSE \
    -DBUILD_TOOLS=ON \
    -DWITH_LIBZIP=OFF \
    "$@"
"$cmake_bin" --build "$work_dir/build" --parallel "$jobs"
"$cmake_bin" --install "$work_dir/build" --prefix "$prefix"
"$prefix/bin/xlsxio_xlsx2csv" -h >/dev/null
