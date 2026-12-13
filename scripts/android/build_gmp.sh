#!/bin/bash
# Build the pinned GMP: a static, position-independent lib/libgmp.a and its
# include/gmp.h, in C alone.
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
# - configure runs as ../gmp-<version>/configure from a build directory beside
#   the source, so make compiles each file by a path relative to it. The PGO
#   profile names a static function by its file's path, and a temporary
#   directory's name in that path would differ between the build that trains
#   and the build that uses the profile: millerrabin, ISPRIME's loop, would
#   then never take its counts.
#
# The caller names the compiler, which may carry arguments ("clang
# --target=..."), its compile and link flags, and the target triple, so the
# compiler and flags that build the core build GMP too. A build goes into
# <out-root>/<key>, the key a hash of its stamp: the tarball's SHA-256, this
# file's, the options, the compiler's version line and default target, the
# flags, and the SHA-256 of each profile a -fprofile-use flag names. A
# directory of a key that exists is used as it is, so builds that share every
# input share one GMP, and a moved input gives a new key, never a stale build.
# Nothing removes a key no build names any more; each holds a few megabytes.
# A build runs in a temporary directory and takes the key's name only once
# installed; a profile an instrumented configure test or make check writes
# stays there, since it is not the caller's program. The stamp stays in the
# directory as r47-gmp.stamp, for a reader that wants the flags GMP was built
# with. --check runs GMP's own tests before installing; the host must run what
# the compiler emits. The script prints the directory, and on a failed build
# the end of configure's and make's output.
#
# Usage: build_gmp.sh --cc <compiler> --cflags <flags> --out-root <dir>
#            --jobs <n> [--ldflags <flags>] [--host <triple>] [--ar <ar>]
#            [--ranlib <ranlib>] [--nm <nm>] [--check]

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

usage() {
    echo "Usage: build_gmp.sh --cc <compiler> --cflags <flags> --out-root <dir> --jobs <n> [--ldflags <flags>] [--host <triple>] [--ar <ar>] [--ranlib <ranlib>] [--nm <nm>] [--check]" >&2
    exit 2
}

cc=""
cflags=""
cflags_given=0
ldflags=""
out_root=""
jobs=""
host=""
ar=""
ranlib=""
nm=""
check=0
while [ $# -gt 0 ]; do
    case "$1" in
        --cc | --cflags | --ldflags | --out-root | --jobs | --host | --ar | --ranlib | --nm)
            [ $# -ge 2 ] || usage
            case "$1" in
                --cc) cc="$2" ;;
                --cflags)
                    cflags="$2"
                    cflags_given=1
                    ;;
                --ldflags) ldflags="$2" ;;
                --out-root) out_root="$2" ;;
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
if [ -z "$cc" ] || [ "$cflags_given" -eq 0 ] || [ -z "$out_root" ] || [[ ! "$jobs" =~ ^[1-9][0-9]*$ ]]; then
    usage
fi
read -r -a cc_words <<<"$cc"

tarball="$("$SCRIPT_DIR/fetch_gmp_source.sh")"

sha256_of() {
    sha256sum "$1" | cut -d' ' -f1
}

options=(--disable-shared --enable-static --with-pic --disable-cxx --disable-assembly)
build_cflags="${cflags:+$cflags }-std=gnu17"
cc_version="$("${cc_words[@]}" --version 2>/dev/null | head -n 1 || true)"
cc_target="$("${cc_words[@]}" -dumpmachine 2>/dev/null || true)"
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
ldflags=$ldflags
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

mkdir -p "$out_root"
out_root="$(cd "$out_root" && pwd)"
key="$(printf '%s\n' "$stamp" | sha256sum | cut -c 1-16)"
prefix="$out_root/$key"
if [ -f "$prefix/r47-gmp.stamp" ] && [ -f "$prefix/lib/libgmp.a" ] && [ -f "$prefix/include/gmp.h" ]; then
    printf '%s\n' "$prefix"
    exit 0
fi

work="$(mktemp -d "$out_root/.building-$key.XXXXXX")"
trap 'rm -rf "$work"' EXIT
staging="$work/prefix"
log_file="$work/r47-gmp.log"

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
[ -z "$ldflags" ] || tools+=(LDFLAGS="$ldflags")
[ -z "$ar" ] || tools+=(AR="$ar")
[ -z "$ranlib" ] || tools+=(RANLIB="$ranlib")
[ -z "$nm" ] || tools+=(NM="$nm")
if ! (
    cd "$work/build"
    export LLVM_PROFILE_FILE="$work/conftest-%p.profraw"
    "../$(basename "$src")/configure" --prefix="$staging" --build="$build" --host="$host" \
        "${options[@]}" "${tools[@]}"
    make -j"$jobs"
    if [ "$check" -eq 1 ]; then
        make -j"$jobs" check
    fi
    make install
) >"$log_file" 2>&1; then
    echo "Building GMP for key $key failed; the end of its log:" >&2
    tail -n 40 "$log_file" >&2
    exit 1
fi
# libtool's .la and pkg-config's .pc name the temporary prefix, and no build
# here reads them.
rm -rf "$staging/lib/libgmp.la" "$staging/lib/pkgconfig"
cp "$log_file" "$staging/r47-gmp.log"
printf '%s\n' "$stamp" >"$staging/r47-gmp.stamp"
# Another build of the same key may have finished first; its result is the same.
mv -T "$staging" "$prefix" 2>/dev/null || [ -f "$prefix/r47-gmp.stamp" ] || {
    echo "Could not move the GMP build to $prefix." >&2
    exit 1
}
printf '%s\n' "$prefix"
