#!/bin/bash
# Build the pinned GMP into a prefix: a static, position-independent
# lib/libgmp.a and its include/gmp.h, in C alone.
#
# fetch_gmp_source.sh supplies the tarball, verified. The configure options
# are this file's, so every build of GMP here takes the same ones:
# - --disable-shared and --with-pic: the archive links into a shared library,
#   libr47zen.so, which ships no other.
# - --disable-cxx: the core is C.
# - --disable-assembly: GMP 6.3.0's arm64 assembly carries no BTI property,
#   and lld drops BTI from a library when one object lacks it, which
#   check_native_hardening.sh refuses. In C, every ABI and every host compiles
#   the same GMP code, which a sanitizer instruments whole and the PGO profile
#   covers.
# - --build from GMP's configfsf.guess, the plain triple: its own config.guess
#   names the build machine's CPU model, and the build would then depend on the
#   machine that ran it. --host defaults to that triple.
# - -std=gnu17 after the caller's flags: GMP 6.3.0's configure fails under C23,
#   in which `void g(){}` declares no parameters.
#
# The caller names the compiler, its flags, and the target triple, so the
# compiler and flags that build the core build GMP too. A stamp in the prefix
# records the tarball's SHA-256, this file's, the options, the compiler's
# version line and default target, the flags, and the SHA-256 of each profile a -fprofile-use flag
# names. A prefix whose stamp matches is left as it is; any other is built
# again from an empty directory. A prefix that holds files but no stamp or log
# of this script is refused, so a wrong --prefix never deletes a directory.
# --check runs GMP's own tests before installing; the host must run what the
# compiler emits. Each run writes configure's and make's output to
# <prefix>/r47-gmp.log, and prints its end when the build fails.
#
# Usage: build_gmp.sh --cc <compiler> --cflags <flags> --prefix <dir>
#            --jobs <n> [--host <triple>] [--ar <ar>] [--ranlib <ranlib>]
#            [--nm <nm>] [--check]

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

usage() {
    echo "Usage: build_gmp.sh --cc <compiler> --cflags <flags> --prefix <dir> --jobs <n> [--host <triple>] [--ar <ar>] [--ranlib <ranlib>] [--nm <nm>] [--check]" >&2
    exit 2
}

cc=""
cflags=""
cflags_given=0
prefix=""
jobs=""
host=""
ar=""
ranlib=""
nm=""
check=0
while [ $# -gt 0 ]; do
    case "$1" in
        --cc | --cflags | --prefix | --jobs | --host | --ar | --ranlib | --nm)
            [ $# -ge 2 ] || usage
            case "$1" in
                --cc) cc="$2" ;;
                --cflags)
                    cflags="$2"
                    cflags_given=1
                    ;;
                --prefix) prefix="$2" ;;
                --jobs) jobs="$2" ;;
                --host) host="$2" ;;
                --ar) ar="$2" ;;
                --ranlib) ranlib="$2" ;;
                --nm) nm="$2" ;;
            esac
            shift 2
            ;;
        --check)
            check=1
            shift
            ;;
        *) usage ;;
    esac
done
if [ -z "$cc" ] || [ "$cflags_given" -eq 0 ] || [ -z "$prefix" ] || [[ ! "$jobs" =~ ^[1-9][0-9]*$ ]]; then
    usage
fi
case "$prefix" in
    /*) ;;
    *) prefix="$PWD/$prefix" ;;
esac
prefix="${prefix%/}"
[ -n "$prefix" ] || usage

stamp_file="$prefix/r47-gmp.stamp"
log_file="$prefix/r47-gmp.log"
if [ -d "$prefix" ] && [ ! -f "$stamp_file" ] && [ ! -f "$log_file" ] &&
    [ -n "$(find "$prefix" -mindepth 1 -maxdepth 1 -print -quit)" ]; then
    echo "$prefix holds files and no stamp of build_gmp.sh; refusing to replace it." >&2
    exit 2
fi

tarball="$("$SCRIPT_DIR/fetch_gmp_source.sh")"

sha256_of() {
    sha256sum "$1" | cut -d' ' -f1
}

options=(--disable-shared --enable-static --with-pic --disable-cxx --disable-assembly)
build_cflags="${cflags:+$cflags }-std=gnu17"
cc_version="$("$cc" --version 2>/dev/null | head -n 1 || true)"
cc_target="$("$cc" -dumpmachine 2>/dev/null || true)"
[ -n "$cc_version" ] && [ -n "$cc_target" ] || {
    echo "$cc does not answer --version and -dumpmachine; is it a compiler?" >&2
    exit 2
}
stamp="tarball_sha256=$(sha256_of "$tarball")
script_sha256=$(sha256_of "${BASH_SOURCE[0]}")
options=${options[*]}
host=$host
cc=$cc
cc_version=$cc_version
cc_target=$cc_target
cflags=$build_cflags
ar=$ar
ranlib=$ranlib
nm=$nm
check=$check"
for flag in $cflags; do
    case "$flag" in
        -fprofile-use=* | -fprofile-instr-use=*)
            profile="${flag#*=}"
            [ -f "$profile" ] || {
                echo "$flag names no file." >&2
                exit 2
            }
            stamp+=$'\n'"profile_sha256=$(sha256_of "$profile")"
            ;;
    esac
done

if [ -f "$stamp_file" ] && [ "$(cat "$stamp_file")" = "$stamp" ] &&
    [ -f "$prefix/lib/libgmp.a" ] && [ -f "$prefix/include/gmp.h" ]; then
    echo "GMP in $prefix is up to date."
    exit 0
fi

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
rm -rf "$prefix"
mkdir -p "$prefix"
: >"$log_file"

fail_with_log() {
    echo "Building GMP into $prefix failed; the end of $log_file:" >&2
    tail -n 40 "$log_file" >&2
    exit 1
}

tar -xJf "$tarball" -C "$work" --no-same-owner --no-same-permissions
src="$(find "$work" -mindepth 1 -maxdepth 1 -type d -name 'gmp-*' -print -quit)"
[ -n "$src" ] && [ -x "$src/configure" ] && [ -f "$src/configfsf.guess" ] || {
    echo "$tarball holds no gmp-*/configure and configfsf.guess." >&2
    exit 1
}
# The tarball ships it without the execute bit; GMP's config.guess runs it
# through the shell too.
build="$(sh "$src/configfsf.guess")"
host="${host:-$build}"
mkdir -p "$work/build"
tools=(CC="$cc" CFLAGS="$build_cflags")
[ -z "$ar" ] || tools+=(AR="$ar")
[ -z "$ranlib" ] || tools+=(RANLIB="$ranlib")
[ -z "$nm" ] || tools+=(NM="$nm")
(
    cd "$work/build"
    "$src/configure" --prefix="$prefix" --build="$build" --host="$host" \
        "${options[@]}" "${tools[@]}"
    make -j"$jobs"
    if [ "$check" -eq 1 ]; then
        make -j"$jobs" check
    fi
    make install
) >>"$log_file" 2>&1 || fail_with_log
printf '%s\n' "$stamp" >"$stamp_file"
echo "GMP built into $prefix."
