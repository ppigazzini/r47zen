#!/bin/bash
# Contract: the glue's stand-in for a header bionic lacks at the app's minSdk
# gives what the real one gives: execinfo.h's backtrace_symbols, whose array
# upstream's freeList.c reads at strs[1]. A wrong stand-in turned upstream's
# bad-free message into a crash.
#
# native_stand_ins_contract_test.c is built with the host C compiler under
# AddressSanitizer and UBSan, with android_mocks.h forced into the unit as the
# app build forces it. Pure host test; needs cc.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/lib/ci_contract.sh
source "$SCRIPT_DIR/../lib/ci_contract.sh"
GLUE="$PROJECT_ROOT/android/app/src/main/cpp/r47zen"

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
cc -std=gnu17 -O1 -g -fsanitize=address,undefined -fno-sanitize-recover=all \
    -Wall -Wextra -Werror -DHOST_TOOL_BUILD -I"$GLUE" \
    -include "$GLUE/android_mocks.h" \
    -o "$work/stand_ins" "$SCRIPT_DIR/native_stand_ins_contract_test.c"
output="$("$work/stand_ins" 2>&1)" ||
    contract_fail "a stand-in differs from what it replaces:" "$output"

contract_pass "the glue's execinfo stand-in gives what glibc gives."
