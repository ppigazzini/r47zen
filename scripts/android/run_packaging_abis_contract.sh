#!/bin/bash
# Contract: build_android.sh's packaging checks expect the ABIs Gradle builds.
#
# resolve_packaging_expected_abis in scripts/lib/android_abis.sh names the ABIs
# --verify-packaging and the PGO check hold the APK to. It must read what
# android/app/build.gradle reads: R47_VERIFY_PACKAGING_ABIS when set, else a
# non-empty r47.abiFilters override, else R47_DEFAULT_ANDROID_ABI_FILTERS. Gradle
# treats an empty -Pr47.abiFilters= as absent and builds the defaults file's ABIs,
# and fails on a defaults file without the key, so the resolver does both too: a
# list of its own would let the checks pass on fewer ABIs than the APK carries.
# Pure host test on fixture defaults files.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/lib/ci_contract.sh
source "$SCRIPT_DIR/../lib/ci_contract.sh"
# shellcheck source=scripts/lib/android_abis.sh
source "$SCRIPT_DIR/../lib/android_abis.sh"

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

printf '%s\n' 'R47_DEFAULT_ANDROID_ABI_FILTERS=arm64-v8a,x86_64' >"$work/two.properties"
printf '%s\n' 'R47_DEFAULT_ANDROID_MIN_SDK=24' >"$work/no-key.properties"
printf '%s\n' 'R47_DEFAULT_ANDROID_ABI_FILTERS=' >"$work/empty-key.properties"

cases=0

# Run the resolver on DEFAULTS with the environment the remaining arguments set.
resolve() {
    local defaults="$1"
    shift
    env -u R47_VERIFY_PACKAGING_ABIS -u R47_ABI_FILTERS -u R47_GRADLE_ARGS "$@" \
        bash -c 'source "$1"; resolve_packaging_expected_abis "$2"' _ \
        "$SCRIPTS_DIR/lib/android_abis.sh" "$defaults"
}

expect() {
    local want="$1" name="$2" defaults="$3"
    shift 3
    local got status=0
    got="$(resolve "$defaults" "$@" 2>"$work/err")" || status=$?
    cases=$((cases + 1))
    if [[ "$want" == fail ]]; then
        [[ "$status" -ne 0 ]] || contract_fail "$name: expected a refusal, got '$got'"
        [ -s "$work/err" ] || contract_fail "$name: refused without saying why"
    elif [[ "$status" -ne 0 || "$got" != "$want" ]]; then
        contract_fail "$name: expected '$want', got '$got' (exit $status)" "$(cat "$work/err")"
    fi
}

expect 'arm64-v8a,x86_64' "the defaults file" "$work/two.properties"
expect 'x86_64' "an r47.abiFilters override" "$work/two.properties" \
    R47_GRADLE_ARGS='--offline -Pr47.abiFilters=x86_64'
expect 'arm64-v8a,x86_64' "an empty r47.abiFilters override" "$work/two.properties" \
    R47_GRADLE_ARGS='-Pr47.abiFilters='
expect 'x86_64' "R47_ABI_FILTERS over the Gradle arguments" "$work/two.properties" \
    R47_ABI_FILTERS=x86_64 R47_GRADLE_ARGS='-Pr47.abiFilters=arm64-v8a'
expect 'x86_64,arm64-v8a' "R47_VERIFY_PACKAGING_ABIS, trimmed" "$work/two.properties" \
    R47_VERIFY_PACKAGING_ABIS=' x86_64 , arm64-v8a '
expect fail "a defaults file without the key" "$work/no-key.properties"
expect fail "a defaults file with an empty key" "$work/empty-key.properties"

contract_pass "the packaging checks expect the ABIs Gradle builds ($cases cases)."
