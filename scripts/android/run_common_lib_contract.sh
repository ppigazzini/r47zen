#!/bin/bash
# Contract: each helper scripts/lib defines has one owner, and the shared ones
# behave as their callers rely on.
#
# 1. No tracked script outside scripts/lib defines a function a scripts/lib file
#    defines: a copy drifts from the lib, and a script that sources the lib
#    silently runs whichever definition came last. A seeded copy is refused
#    first.
# 2. replace_if_different leaves an unchanged file and its mtime alone, so a
#    build that depends on it does not rerun, and replaces a changed or missing
#    one.
# 3. r47_fetch_upstream_commit, run against a scratch upstream repository,
#    fetches a commit through the r47-c43-upstream remote, points that remote at
#    the URL it is given, does not fetch a commit already local, and fails when
#    the commit cannot be fetched.
# 4. r47_default prints a key set once, and refuses a missing, empty, or
#    repeated key and a missing file; with no file it reads the tracked
#    defaults.
# 5. r47_android_sdk_root, from a copy of the lib in a scratch tree, takes
#    ANDROID_HOME or ANDROID_SDK_ROOT as set, refuses the two when they differ,
#    and with neither reads local.properties' sdk.dir, escapes undone, then a
#    default install path that holds an SDK directory, and refuses when none
#    does.
# 6. r47_staged_cpp_dir honors R47_ANDROID_STAGED_CPP_DIR, which Gradle exports,
#    and defaults to android/.staged-native/cpp; the fonts r47_font_asset_files
#    lists are the ones android/app/build.gradle's runtimeFontAssetNames ships.
# 7. r47_host_gmp, over a stub build_gmp.sh, asks for the same GMP however its
#    CFLAGS are spaced, -O2 when they are empty, and another GMP for other flags.
# 8. r47_compile_objects, over a stub compiler and two processors, runs two
#    compilers at once, passes each flag whole, gives two sources of one name an
#    object each, leaves no object of an earlier build, fails when a source does
#    not compile, and says what it needs when the compiler, the --, or the
#    sources are missing.
#
# Pure host test: git only, no network.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/lib/ci_contract.sh
source "$SCRIPT_DIR/../lib/ci_contract.sh"
# shellcheck source=scripts/lib/common.sh
source "$SCRIPT_DIR/../lib/common.sh"

# Run from a pre-commit hook, git exports GIT_INDEX_FILE and the other
# repository-local variables; clear them before driving scratch repositories.
mapfile -t git_local_vars < <(git rev-parse --local-env-vars)
unset "${git_local_vars[@]}"

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
failures=()

# --- 1. one owner per lib function -------------------------------------------
defined_functions() {
    grep -ohE '^[A-Za-z_][A-Za-z0-9_]*\(\) *\{' "$@" | sed -E 's/\(\) *\{$//' | sort -u
}
# Print "script: function" for each function a script outside the lib redefines.
redefinitions() {
    local lib_dir="$1" script fn
    shift
    local lib_functions
    lib_functions="$(defined_functions "$lib_dir"/*.sh)"
    for script in "$@"; do
        while IFS= read -r fn; do
            [ -n "$fn" ] && grep -qx -- "$fn" <<<"$lib_functions" && printf '%s: %s\n' "$script" "$fn"
        done < <(defined_functions "$script")
    done
    return 0
}

lib_count="$(defined_functions "$PROJECT_ROOT"/scripts/lib/*.sh | wc -l)"
printf 'replace_if_different() {\n    :\n}\n' >"$work/seeded.sh"
grep -q 'seeded.sh: replace_if_different' <<<"$(redefinitions "$PROJECT_ROOT/scripts/lib" "$work/seeded.sh")" ||
    failures+=("the redefinition check passed a seeded copy of replace_if_different")
tracked="$(git -C "$PROJECT_ROOT" ls-files 'scripts/*.sh' ':!scripts/lib/*')" ||
    contract_fail "git cannot list the tracked scripts"
mapfile -t scripts < <(sed "s#^#$PROJECT_ROOT/#" <<<"$tracked")
[ "${#scripts[@]}" -gt 0 ] || contract_fail "git lists no script outside scripts/lib"
found="$(redefinitions "$PROJECT_ROOT/scripts/lib" "${scripts[@]}")"
[ -z "$found" ] || failures+=("scripts redefine a lib function: $found")

# --- 2. replace_if_different --------------------------------------------------
printf 'same\n' >"$work/final"
touch -d '2000-01-01' "$work/final"
before="$(stat -c %Y "$work/final")"
printf 'same\n' >"$work/temp"
replace_if_different "$work/temp" "$work/final"
[ "$(stat -c %Y "$work/final")" = "$before" ] && [ ! -e "$work/temp" ] ||
    failures+=("replace_if_different rewrote an unchanged file or left its temp")
printf 'changed\n' >"$work/temp"
replace_if_different "$work/temp" "$work/final"
[ "$(cat "$work/final")" = changed ] || failures+=("replace_if_different kept a stale file")
printf 'new\n' >"$work/temp"
replace_if_different "$work/temp" "$work/absent"
[ "$(cat "$work/absent")" = new ] || failures+=("replace_if_different did not write a missing file")

# --- 3. r47_fetch_upstream_commit ---------------------------------------------
GIT=(git -c user.name=contract -c user.email=contract@example.org -c commit.gpgsign=false
    -c core.hooksPath=/dev/null -c init.defaultBranch=main)
"${GIT[@]}" init -q "$work/upstream"
printf 'core\n' >"$work/upstream/core.c"
"${GIT[@]}" -C "$work/upstream" add core.c
"${GIT[@]}" -C "$work/upstream" commit -qm core
commit="$(git -C "$work/upstream" rev-parse HEAD)"
"${GIT[@]}" -C "$work/upstream" config uploadpack.allowReachableSHA1InWant true
"${GIT[@]}" init -q "$work/consumer"
export R47_NET_RETRY_ATTEMPTS=1 R47_NET_RETRY_DELAY=0

if ! r47_fetch_upstream_commit "$work/consumer" "$work/upstream" "$commit" >/dev/null 2>&1; then
    failures+=("r47_fetch_upstream_commit could not fetch a commit the upstream has")
elif [ "$(git -C "$work/consumer" remote get-url r47-c43-upstream)" != "$work/upstream" ]; then
    failures+=("r47_fetch_upstream_commit left the remote off the URL it was given")
fi
if ! r47_fetch_upstream_commit "$work/consumer" "$work/no-such-upstream" "$commit" >/dev/null 2>&1; then
    failures+=("r47_fetch_upstream_commit fetched a commit already local, from an unreachable URL")
elif [ "$(git -C "$work/consumer" remote get-url r47-c43-upstream)" != "$work/no-such-upstream" ]; then
    failures+=("r47_fetch_upstream_commit did not point the existing remote at the new URL")
fi
missing=0123456789abcdef0123456789abcdef01234567
if r47_fetch_upstream_commit "$work/consumer" "$work/upstream" "$missing" >/dev/null 2>&1; then
    failures+=("r47_fetch_upstream_commit passed a commit the upstream does not have")
fi

# --- 4. r47_default -----------------------------------------------------------
printf 'ONE=1\nEMPTY=\nTWICE=a\nTWICE=b\n# NOTE=commented\n' >"$work/defaults"
[ "$(r47_default ONE "$work/defaults")" = 1 ] || failures+=("r47_default misread a key set once")
for key in MISSING EMPTY TWICE NOTE; do
    if r47_default "$key" "$work/defaults" >/dev/null 2>&1; then
        failures+=("r47_default read $key, which is not set exactly once to a value")
    fi
done
r47_default ONE "$work/no-such-defaults" >/dev/null 2>&1 &&
    failures+=("r47_default read a file that does not exist")
[ -n "$(r47_default R47_DEFAULT_ANDROID_MIN_SDK)" ] ||
    failures+=("r47_default with no file does not read the tracked defaults")

# --- 5. r47_android_sdk_root ---------------------------------------------------
mkdir -p "$work/tree/scripts/lib" "$work/tree/android" "$work/home" "$work/s:dk/platform-tools"
cp "$PROJECT_ROOT/scripts/lib/common.sh" "$work/tree/scripts/lib/common.sh"
sdk_root_in() { # ENV... -- run the copied lib's reader under env ENV
    env -u ANDROID_HOME -u ANDROID_SDK_ROOT HOME="$work/home" "$@" \
        bash -c 'source "$1"; r47_android_sdk_root' _ "$work/tree/scripts/lib/common.sh" 2>/dev/null
}
[ "$(sdk_root_in ANDROID_HOME=/a)" = /a ] && [ "$(sdk_root_in ANDROID_SDK_ROOT=/b)" = /b ] &&
    [ "$(sdk_root_in ANDROID_HOME=/c ANDROID_SDK_ROOT=/c)" = /c ] ||
    failures+=("r47_android_sdk_root did not take the environment's SDK as set")
sdk_root_in ANDROID_HOME=/a ANDROID_SDK_ROOT=/b >/dev/null &&
    failures+=("r47_android_sdk_root took ANDROID_HOME and ANDROID_SDK_ROOT naming different SDKs")
printf 'sdk.dir=%s\n' "${work//:/\\:}/s\\:dk" >"$work/tree/android/local.properties"
[ "$(sdk_root_in)" = "$work/s:dk" ] ||
    failures+=("r47_android_sdk_root misread local.properties' escaped sdk.dir: '$(sdk_root_in)'")
rm "$work/tree/android/local.properties"
sdk_root_in >/dev/null && failures+=("r47_android_sdk_root found an SDK where none is")
mkdir -p "$work/home/Android/Sdk/build-tools"
[ "$(sdk_root_in)" = "$work/home/Android/Sdk" ] ||
    failures+=("r47_android_sdk_root missed an SDK at a default install path")

# --- 6. r47_staged_cpp_dir and r47_font_asset_files ---------------------------
[ "$(R47_ANDROID_STAGED_CPP_DIR=/x r47_staged_cpp_dir)" = /x ] ||
    failures+=("r47_staged_cpp_dir ignored R47_ANDROID_STAGED_CPP_DIR")
[ "$(env -u R47_ANDROID_STAGED_CPP_DIR bash -c 'source "$1"; r47_staged_cpp_dir' _ "$PROJECT_ROOT/scripts/lib/common.sh")" = \
    "$PROJECT_ROOT/android/.staged-native/cpp" ] || failures+=("r47_staged_cpp_dir has the wrong default")
gradle_fonts="$(awk '/^def runtimeFontAssetNames = \[/ { on = 1; next } on && /^\]/ { exit }
    on { gsub(/[ \t,'\'']/, ""); if ($0 != "") print }' "$PROJECT_ROOT/android/app/build.gradle" | sort)"
[ -n "$gradle_fonts" ] || failures+=("found no runtimeFontAssetNames list in android/app/build.gradle")
[ "$gradle_fonts" = "$(r47_font_asset_files | grep '\.ttf$' | sort)" ] ||
    failures+=("android/app/build.gradle's runtimeFontAssetNames and r47_font_asset_files' fonts differ")

# --- 7. r47_host_gmp ----------------------------------------------------------
mkdir -p "$work/tree/scripts/android"
printf '#!/bin/bash\nprintf "<%%s>" "$@"\n' >"$work/tree/scripts/android/build_gmp.sh"
gmp_request() { # ARG... : what the copied lib's r47_host_gmp asks build_gmp.sh for
    bash -c 'source "$1"; shift; r47_host_gmp "$@"' _ "$work/tree/scripts/lib/common.sh" "$@"
}
default_gmp="$(gmp_request cc)"
[[ "$default_gmp" == *"<--cflags><-O2>"* ]] ||
    failures+=("r47_host_gmp with no CFLAGS does not ask for -O2: $default_gmp")
for spelling in '-O2 ' ' -O2' ' '; do
    [ "$(gmp_request cc "$spelling")" = "$default_gmp" ] ||
        failures+=("r47_host_gmp asks for a second GMP for CFLAGS '$spelling'")
done
[[ "$(gmp_request cc '-O2  -fsanitize=thread ')" == *"<--cflags><-O2 -fsanitize=thread>"* ]] ||
    failures+=("r47_host_gmp does not pass its CFLAGS on one space apart")

# --- 8. r47_compile_objects ---------------------------------------------------
# The stub compiler, run as cc FLAG... -c -o OBJECT SOURCE, writes its flags and
# its source into the object, refuses a source that holds FAIL, and waits up to
# five seconds for a second one to start, so one compiler at a time fails.
mkdir -p "$work/bin" "$work/one" "$work/two" "$work/started"
printf '#!/bin/sh\necho 2\n' >"$work/bin/nproc"
cat >"$work/bin/cc" <<'SH'
#!/bin/bash
source="${*: -1}" object="${*: -2:1}"
: >"$STARTED/$$"
for ((i = 0; i < 50; i++)); do
    running=("$STARTED"/*)
    [ "${#running[@]}" -lt 2 ] || break
    sleep 0.1
done
[ "${#running[@]}" -ge 2 ] && ! grep -q FAIL "$source" || exit 1
{ printf '<%s>' "${@:1:$#-4}" && cat "$source"; } >"$object"
SH
chmod +x "$work/bin/nproc" "$work/bin/cc"
compile_objects() {
    STARTED="$work/started" PATH="$work/bin:$PATH" r47_compile_objects "$@" 2>/dev/null
}
echo one >"$work/one/same.c"
echo two >"$work/two/same.c"
echo FAIL >"$work/bad.c"
mkdir "$work/objects"
echo stale >"$work/objects/9.o"
compile_objects "$work/objects" cc '-DDIR="a b"' -g -- "$work/one/same.c" "$work/two/same.c" ||
    failures+=("r47_compile_objects did not run two compilers at once on two processors")
[ "$(cat "$work/objects"/*.o 2>/dev/null)" = '<-DDIR="a b"><-g>one
<-DDIR="a b"><-g>two' ] ||
    failures+=("r47_compile_objects did not leave one object per source, built with the flags it was given: $(cat "$work/objects"/*.o 2>/dev/null)")
compile_objects "$work/objects" cc -- "$work/bad.c" "$work/one/same.c" &&
    failures+=("r47_compile_objects passed a source that does not compile")
for arguments in "-- one.c" "cc -g one.c" "cc -g --"; do
    # shellcheck disable=SC2086 # each word is an argument
    refusal="$(r47_compile_objects "$work/objects" $arguments 2>&1)" &&
        failures+=("r47_compile_objects took '$arguments'")
    [ "$refusal" = "r47_compile_objects needs a compiler, then --, then a source." ] ||
        failures+=("r47_compile_objects does not say what '$arguments' is missing: $refusal")
done

if [ "${#failures[@]}" -ne 0 ]; then
    contract_fail "scripts/lib's helpers break a rule:" "${failures[@]}"
fi
contract_pass_count "$lib_count" "scripts/lib function" \
    "none is redefined in ${#scripts[@]} scripts, and the shared readers behave as their callers rely on."
