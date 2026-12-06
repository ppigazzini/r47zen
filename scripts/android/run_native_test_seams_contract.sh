#!/bin/bash
# Contract: the shipped-shape build refuses a library that defines a test seam.
#
# check_native_test_seams.sh is run on shared objects built here with the host C
# compiler: a clean one passes; one defining a host seam the glue headers
# declare, a ProgramLoadTestBridge entry, or file-local state named
# r47_test_bridge_ fails, the last though it exports nothing; a stripped one
# and headers that declare no seam fail, since then nothing was compared. Then
# android-ci.yml must run it after the shipped-shape build. Pure host test;
# needs cc, nm, and strip.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/lib/ci_contract.sh
source "$SCRIPT_DIR/../lib/ci_contract.sh"
CHECK="$SCRIPT_DIR/check_native_test_seams.sh"

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

library() {
    local name="$1" source="$2"
    printf '%s\n' "$source" >"$work/$name.c"
    cc -shared -fPIC -o "$work/$name.so" "$work/$name.c"
}

library clean 'int r47_keys_pending(void) { return 0; }'
library host_seam 'void r47_run_at_rest(void (*fn)(void *), void *arg) { fn(arg); }'
library bridge 'int Java_io_github_ppigazzini_r47zen_ProgramLoadTestBridge_seedXNative(void) { return 0; }'
library bridge_state 'static int r47_test_bridge_file_override = -1; int take(void) { return r47_test_bridge_file_override++; }'
cp "$work/clean.so" "$work/stripped.so"
strip --strip-all "$work/stripped.so"
mkdir "$work/no-seams"
printf '%s\n' '#if defined(ANDROID_BUILD)' 'void r47_run_at_rest(void);' '#endif' >"$work/no-seams/host.h"

bash "$CHECK" "$work/clean.so" >/dev/null 2>&1 ||
    contract_fail "check_native_test_seams.sh refused a library that defines no test seam"
for name in host_seam bridge bridge_state stripped; do
    if bash "$CHECK" "$work/$name.so" >/dev/null 2>&1; then
        contract_fail "check_native_test_seams.sh passed the $name library"
    fi
done
if R47_GLUE_DIR="$work/no-seams" bash "$CHECK" "$work/clean.so" >/dev/null 2>&1; then
    contract_fail "check_native_test_seams.sh passed with headers that declare no seam"
fi

workflow="$(strip_hash_comments <"$PROJECT_ROOT/.github/workflows/android-ci.yml")"
grep -q 'check_native_test_seams.sh' <<<"$workflow" ||
    contract_fail "android-ci.yml does not check the shipped-shape library for test seams"

contract_pass "the shipped-shape build refuses a library that defines a test seam."
