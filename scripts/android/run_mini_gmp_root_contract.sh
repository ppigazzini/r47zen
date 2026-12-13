#!/bin/bash

# Contract: the mini-gmp the Android build ships roots a radicand by a degree
# at least its bit length without computing 2^(degree-1). The core's xthRoot
# of two long integers passes any degree up to 2147483640; stock mini-gmp's
# mpz_rootrem then runs for days, and no key stops it.
#
# The contract compiles mini_gmp_root_contract_test.c against
# android/compat/mini-gmp-fallback/mini-gmp.c, the file
# stage_native_sources.sh stages, under AddressSanitizer and UBSan. The test
# refuses any block a root has no need of, so the stock loop fails at once
# rather than hanging. The contract first proves the test fails on a copy with
# the short cut taken out, the stock form.
#
# Pure host: no SDK, no staged native tree.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
MINI_GMP_DIR="$PROJECT_ROOT/android/compat/mini-gmp-fallback"
BUILD_DIR="$PROJECT_ROOT/android/build/mini-gmp-root-contract"
CC_BIN="${CC:-cc}"

fail() {
    echo "FAIL: $1" >&2
    exit 1
}

[ -f "$MINI_GMP_DIR/mini-gmp.c" ] ||
    fail "missing required file: ${MINI_GMP_DIR#"$PROJECT_ROOT/"}/mini-gmp.c"

mkdir -p "$BUILD_DIR"

SANITIZE=("-fsanitize=address,undefined" -fno-sanitize-recover=all)

# build_contract_test MINI_GMP_C OUTPUT. The warning gate covers the test, not
# the vendored mini-gmp.
build_contract_test() {
    "$CC_BIN" -std=gnu17 -O1 -g "${SANITIZE[@]}" -I"$MINI_GMP_DIR" \
        -c "$1" -o "$2.mini-gmp.o"
    "$CC_BIN" -std=gnu17 -O1 -g -Wall -Wextra -Werror "${SANITIZE[@]}" -I"$MINI_GMP_DIR" \
        "$SCRIPT_DIR/mini_gmp_root_contract_test.c" "$2.mini-gmp.o" \
        -o "$2"
}

# The stock form: no short cut, so every degree takes the loop. timeout bounds
# a seeded test that would hang instead of failing.
stock_copy="$BUILD_DIR/mini-gmp-stock-root.c"
sed 's/if (mpz_sizeinbase (y, 2) <= z) {/if (0) {/' \
    "$MINI_GMP_DIR/mini-gmp.c" >"$stock_copy"
cmp -s "$MINI_GMP_DIR/mini-gmp.c" "$stock_copy" &&
    fail "could not take the short cut out of a copy of mini-gmp.c; its test changed shape."
build_contract_test "$stock_copy" "$BUILD_DIR/stock-root"
if timeout 120 "$BUILD_DIR/stock-root" >"$BUILD_DIR/stock-root.log" 2>&1; then
    fail "the root test passed on a mini-gmp without the short cut; it cannot see the defect it exists for."
fi
grep -q 'asked for a [0-9]*-byte block' "$BUILD_DIR/stock-root.log" ||
    fail "the root test failed on the stock form for another reason than a large block: $(head -3 "$BUILD_DIR/stock-root.log")"

echo "--- Running the mini-gmp root contract test ---"
build_contract_test "$MINI_GMP_DIR/mini-gmp.c" "$BUILD_DIR/mini-gmp-root-contract"
"$BUILD_DIR/mini-gmp-root-contract"
