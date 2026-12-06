#!/bin/bash

# Check that the Android-owned native glue (android/app/src/main/cpp/r47zen) and
# the host C under scripts/ match the glue's .clang-format, with the
# clang-format of the pinned NDK, so the check and the toolchain that compiles
# the glue are one LLVM release. No .clang-format sits above scripts/, so the
# glue's file is named for every file. With --fix, rewrite the files instead.
# The staged upstream core is not checked, and neither is the vendored mini-gmp:
# their authors own their style.
#
# Needs the Android SDK with the pinned NDK (ANDROID_SDK_ROOT or ANDROID_HOME).
# --hook, the pre-commit hook's mode, skips with a message when that NDK is not
# there, so a contributor without it can commit; CI's step still fails.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
# shellcheck source=scripts/lib/common.sh
source "$SCRIPT_DIR/../lib/common.sh"

fail() {
    echo "FAIL: $*" >&2
    exit 1
}

mode=(--dry-run --Werror)
hook=false
case "${1:-}" in
    --fix) mode=(-i) ;;
    --hook) hook=true ;;
    '') ;;
    *) fail "usage: $0 [--fix | --hook]" ;;
esac

no_toolchain() {
    if [ "$hook" = true ]; then
        echo "SKIP: $* The native format check runs in CI." >&2
        exit 0
    fi
    fail "$*"
}

sdk_root="$(r47_android_sdk_root)" || no_toolchain "no Android SDK resolves."
ndk_version="$(bash "$SCRIPT_DIR/resolve_android_ndk_version.sh" 2>/dev/null || true)"
[ -n "$ndk_version" ] || no_toolchain "no installed NDK resolves."
clang_format="$sdk_root/ndk/$ndk_version/toolchains/llvm/prebuilt/linux-x86_64/bin/clang-format"
[ -x "$clang_format" ] || no_toolchain "no clang-format in NDK $ndk_version: $clang_format"

cd "$PROJECT_ROOT"
style=android/app/src/main/cpp/r47zen/.clang-format
[ -f "$style" ] || fail "no $style to format with"
mapfile -t glue < <(git ls-files 'android/app/src/main/cpp/r47zen/*.c' 'android/app/src/main/cpp/r47zen/*.h')
mapfile -t host < <(git ls-files 'scripts/*.c' 'scripts/*.h')
[ "${#glue[@]}" -gt 0 ] || fail "found no native glue sources to check"
[ "${#host[@]}" -gt 0 ] || fail "found no host C sources under scripts/ to check"

if ! "$clang_format" --style="file:$style" "${mode[@]}" "${glue[@]}" "${host[@]}"; then
    fail "the native glue or the host C is not clang-formatted; run $0 --fix"
fi
echo "OK: ${#glue[@]} native glue and ${#host[@]} host C files match $style ($("$clang_format" --version | sed 's/.*version \([0-9.]*\).*/clang-format \1/'))."
