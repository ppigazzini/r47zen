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

if [ "${#failures[@]}" -ne 0 ]; then
    contract_fail "scripts/lib's helpers break a rule:" "${failures[@]}"
fi
contract_pass_count "$lib_count" "scripts/lib function" \
    "none is redefined in ${#scripts[@]} scripts, and replace_if_different, r47_fetch_upstream_commit, and r47_default behave as their callers rely on."
