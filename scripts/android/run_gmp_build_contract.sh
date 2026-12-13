#!/bin/bash

# Contract: fetch_gmp_source.sh hands a build only the tarball the defaults pin,
# and build_gmp.sh configures every GMP with its own options and rebuilds only
# when an input moved.
#
# On a copy of the two scripts, common.sh, and a defaults file that pins a fake
# gmp-0.0.0.tar.xz and two mirrors, with a curl first on PATH that serves each
# mirror a file the contract chooses:
# 1. fetch prints R47_GMP_TARBALL when it matches the pin, and refuses one that
#    does not; it prints a cached tarball that matches without a download, and
#    removes one that does not; it names each mirror that serves nothing or a
#    tarball that does not match, caches the first that does, and refuses an
#    argument;
# 2. build runs the fake configure by the relative path ../gmp-0.0.0/configure,
#    with the options build_gmp.sh documents, -std=gnu17 last in CFLAGS, the
#    build triple configfsf.guess prints, and a compiler that carries
#    arguments; runs make check for --check alone; prints
#    the same directory without configuring again while every input holds, and
#    another one when the flags or a profile they name move; refuses a compiler
#    that does not answer, a profile that is missing, and a missing argument;
#    and leaves no directory behind when configure fails.
#
# Pure host: no network, no SDK. The real tarball and the real build are
# measured where the build runs them.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"

fail() {
    echo "FAIL: $1" >&2
    exit 1
}

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
tree="$work/tree"
mkdir -p "$tree/scripts/android" "$tree/scripts/lib" "$tree/android" "$work/home"
cp "$SCRIPT_DIR/fetch_gmp_source.sh" "$SCRIPT_DIR/build_gmp.sh" "$tree/scripts/android/"
cp "$PROJECT_ROOT/scripts/lib/common.sh" "$tree/scripts/lib/"
fetch="$tree/scripts/android/fetch_gmp_source.sh"
build="$tree/scripts/android/build_gmp.sh"

# A GMP whose configure and make record what they were asked to do.
src="$work/src/gmp-0.0.0"
mkdir -p "$src"
cat >"$src/configure" <<'SH'
#!/bin/sh
echo configure >>"$FAKE_GMP_LOG"
printf '%s\n' "$0" >configure.path
prefix=
for arg in "$@"; do
    case "$arg" in
        --prefix=*) prefix="${arg#--prefix=}" ;;
        CFLAGS=*FAIL*) exit 1 ;;
    esac
done
printf '%s\n' "$@" >configure.args
cat >Makefile <<EOF
all:
	@echo make >>"\$(FAKE_GMP_LOG)"
check:
	@echo check >>"\$(FAKE_GMP_LOG)"
install:
	mkdir -p "$prefix/lib" "$prefix/include"
	: >"$prefix/lib/libgmp.a"
	: >"$prefix/include/gmp.h"
	cp configure.args configure.path "$prefix/"
EOF
SH
chmod +x "$src/configure"
printf '#!/bin/sh\necho fake-pc-linux-gnu\n' >"$src/configfsf.guess"
tarball="$work/gmp-0.0.0.tar.xz"
tar -cJf "$tarball" -C "$work/src" gmp-0.0.0
sha="$(sha256sum "$tarball" | cut -d' ' -f1)"
cat >"$tree/android/r47-defaults.properties" <<EOF
R47_DEFAULT_GMP_VERSION=0.0.0
R47_DEFAULT_GMP_SHA256=$sha
R47_DEFAULT_GMP_MIRRORS=https://127.0.0.1:9/one,https://127.0.0.1:9/two
EOF
tampered="$work/tampered.tar.xz"
cp "$tarball" "$tampered"
printf 'x' >>"$tampered"

# A curl that writes, for --output, the file FAKE_CURL_ONE or FAKE_CURL_TWO
# names for the mirror the URL is under, and fails as a refused connection
# when that is unset.
mkdir -p "$work/bin"
cat >"$work/bin/curl" <<'SH'
#!/bin/sh
output=
url=
while [ $# -gt 0 ]; do
    case "$1" in
        --output) output="$2"; shift 2 ;;
        -*) case "$1" in --proto | --proto-redir | --connect-timeout | --max-time | --retry) shift ;; esac; shift ;;
        *) url="$1"; shift ;;
    esac
done
case "$url" in
    */one/*) served="${FAKE_CURL_ONE:-}" ;;
    */two/*) served="${FAKE_CURL_TWO:-}" ;;
    *) served= ;;
esac
[ -n "$served" ] || exit 7
cp "$served" "$output"
SH
chmod +x "$work/bin/curl"
export PATH="$work/bin:$PATH"
export HOME="$work/home"
export FAKE_GMP_LOG="$work/fake.log"
cache="$HOME/.cache/r47/gmp/gmp-0.0.0.tar.xz"

# --- 1. fetch ----------------------------------------------------------------
out="$(R47_GMP_TARBALL="$tarball" "$fetch")" || fail "fetch refused a tarball that matches the pin"
[ "$out" = "$tarball" ] || fail "fetch printed $out, not R47_GMP_TARBALL"

if out="$(R47_GMP_TARBALL="$tampered" "$fetch" 2>"$work/err")"; then
    fail "fetch took an R47_GMP_TARBALL whose SHA-256 is not the pin"
fi
[ -z "$out" ] || fail "fetch printed a path for a tarball it refused"
grep -q "is not gmp-0.0.0.tar.xz with SHA-256 $sha" "$work/err" ||
    fail "fetch refused a tampered R47_GMP_TARBALL without naming the pin"

mkdir -p "$(dirname "$cache")"
cp "$tarball" "$cache"
out="$("$fetch")" || fail "fetch refused a cached tarball that matches the pin"
[ "$out" = "$cache" ] || fail "fetch printed $out, not the cached tarball"

cp "$tampered" "$cache"
if "$fetch" >"$work/out" 2>"$work/err"; then
    fail "fetch took a cached tarball whose SHA-256 is not the pin"
fi
[ ! -e "$cache" ] || fail "fetch left a cached tarball that does not match"
[ ! -s "$work/out" ] || fail "fetch printed a path with no tarball to give"
for mirror in one two; do
    grep -q "https://127.0.0.1:9/$mirror/gmp-0.0.0.tar.xz: no download" "$work/err" ||
        fail "fetch did not name the mirror $mirror it tried"
done
if out="$(FAKE_CURL_ONE="$tampered" FAKE_CURL_TWO="$tarball" "$fetch" 2>"$work/err")"; then
    [ "$out" = "$cache" ] || fail "fetch printed $out, not the tarball it cached"
else
    fail "fetch refused the second mirror's tarball, which matches the pin"
fi
cmp -s "$cache" "$tarball" || fail "fetch cached a tarball other than the one that matches"
grep -q "https://127.0.0.1:9/one/gmp-0.0.0.tar.xz: SHA-256 .*, not $sha" "$work/err" ||
    fail "fetch did not name the mirror that served a tarball that does not match"
if FAKE_CURL_ONE="$tampered" "$fetch" >/dev/null 2>&1; then
    : # the cached tarball matches, so no mirror is asked
else
    fail "fetch asked a mirror with a cached tarball that matches"
fi
rm -f "$cache"
if FAKE_CURL_ONE="$tampered" FAKE_CURL_TWO="$tampered" "$fetch" >/dev/null 2>&1; then
    fail "fetch took a download whose SHA-256 is not the pin"
fi
[ ! -e "$cache" ] || fail "fetch cached a download whose SHA-256 is not the pin"
if "$fetch" extra 2>/dev/null; then
    fail "fetch took an argument"
else
    [ $? -eq 2 ] || fail "fetch refused an argument with an exit other than 2"
fi

# --- 2. build ----------------------------------------------------------------
cp "$tarball" "$cache"
cc="$work/fakecc"
cat >"$cc" <<'SH'
#!/bin/sh
for arg in "$@"; do
    case "$arg" in
        --version) echo fakecc 1.0 ;;
        -dumpmachine) echo fake-linux ;;
    esac
done
SH
chmod +x "$cc"
root="$work/gmp"
runs() {
    grep -c "^$1\$" "$FAKE_GMP_LOG" 2>/dev/null || true
}

first="$("$build" --cc "$cc --fake-target" --cflags "-O2" --ldflags "-fuse-ld=fake" --out-root "$root" --jobs 2 --host fake-linux-android)" ||
    fail "build failed on the fake GMP"
case "$first" in
    "$root"/????????????????) ;;
    *) fail "build printed $first, not a directory under $root named by a key" ;;
esac
for file in lib/libgmp.a include/gmp.h r47-gmp.stamp; do
    [ -f "$first/$file" ] || fail "build left no $file in $first"
done
args="$first/configure.args"
for option in --disable-shared --enable-static --with-pic --disable-cxx --disable-assembly \
    --build=fake-pc-linux-gnu --host=fake-linux-android "CC=$cc --fake-target" "CFLAGS=-O2 -std=gnu17" \
    LDFLAGS=-fuse-ld=fake; do
    grep -qxF -- "$option" "$args" || fail "configure was not given $option"
done
[ "$(runs check)" -eq 0 ] || fail "build ran make check without --check"
[ "$(cat "$first/configure.path")" = ../gmp-0.0.0/configure ] ||
    fail "configure ran as $(cat "$first/configure.path"), not ../gmp-0.0.0/configure: a static function's profile name would carry the temporary directory"

again="$("$build" --cc "$cc --fake-target" --cflags "-O2" --ldflags "-fuse-ld=fake" --out-root "$root" --jobs 2 --host fake-linux-android)"
[ "$again" = "$first" ] || fail "build printed $again for the inputs that gave $first"
[ "$(runs configure)" -eq 1 ] || fail "build configured again with every input unchanged"

moved="$("$build" --cc "$cc --fake-target" --cflags "-O1" --ldflags "-fuse-ld=fake" --out-root "$root" --jobs 2 --host fake-linux-android --check)"
[ "$moved" != "$first" ] || fail "build kept the directory of other flags"
[ "$(runs configure)" -eq 2 ] || fail "build did not configure for flags that moved"
[ "$(runs check)" -eq 1 ] || fail "build did not run make check for --check"

profile="$work/default.profdata"
echo one >"$profile"
one="$("$build" --cc "$cc" --cflags "-fprofile-use=$profile" --out-root "$root" --jobs 2)"
echo two >"$profile"
two="$("$build" --cc "$cc" --cflags "-fprofile-use=$profile" --out-root "$root" --jobs 2)"
[ "$one" != "$two" ] || fail "build kept the directory of a profile that moved"

expect_refusal() {
    local why="$1"
    shift
    if "$build" "$@" >/dev/null 2>&1; then
        fail "build took $why"
    else
        [ $? -eq 2 ] || fail "build refused $why with an exit other than 2"
    fi
}
expect_refusal "a compiler that does not answer" --cc /bin/false --cflags "" --out-root "$root" --jobs 2
expect_refusal "a profile that is missing" --cc "$cc" --cflags "-fprofile-use=$work/none" --out-root "$root" --jobs 2
expect_refusal "no --cflags" --cc "$cc" --out-root "$root" --jobs 2
expect_refusal "no --out-root" --cc "$cc" --cflags "" --jobs 2

before="$(find "$root" -mindepth 1 -maxdepth 1 | LC_ALL=C sort)"
if "$build" --cc "$cc" --cflags "-DFAIL" --out-root "$root" --jobs 2 >/dev/null 2>&1; then
    fail "build passed a configure that failed"
fi
after="$(find "$root" -mindepth 1 -maxdepth 1 | LC_ALL=C sort)"
[ "$before" = "$after" ] || fail "build left a directory behind when configure failed"

echo "OK: the GMP fetch takes only the pinned tarball, and the GMP build configures with its own options into a directory its inputs name."
