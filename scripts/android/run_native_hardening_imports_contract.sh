#!/bin/bash
# Contract: check_native_hardening.sh sees the compiler's hardening in what the
# library imports.
#
# The NDK compiles every unit with -fstack-protector-strong and
# -D_FORTIFY_SOURCE=2; neither shows in the library's segments, only in its
# calls into libc. The same source is built here with the host C compiler with
# both and with neither: the first must pass the __stack_chk_fail and __*_chk
# lines and the second fail them. The host library fails the script's Android
# checks either way, so only those two lines are compared. Pure host test;
# needs cc and binutils.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/lib/ci_contract.sh
source "$SCRIPT_DIR/../lib/ci_contract.sh"
CHECK="$PROJECT_ROOT/scripts/security/check_native_hardening.sh"

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
cat >"$work/lib.c" <<'SRC'
#include <string.h>
int fill(char *out, const char *in) {
  char buf[64];
  strcpy(buf, in);
  memcpy(out, buf, strlen(buf) + 1);
  return (int)strlen(buf);
}
SRC
cc -shared -fPIC -O2 -fstack-protector-strong -U_FORTIFY_SOURCE -D_FORTIFY_SOURCE=2 \
    -o "$work/hardened.so" "$work/lib.c"
cc -shared -fPIC -O2 -fno-stack-protector -U_FORTIFY_SOURCE -o "$work/bare.so" "$work/lib.c"

hardened="$(READELF=readelf bash "$CHECK" "$work/hardened.so" 2>&1 || true)"
bare="$(READELF=readelf bash "$CHECK" "$work/bare.so" 2>&1 || true)"
grep -q 'PASS  imports __stack_chk_fail' <<<"$hardened" ||
    contract_fail "check_native_hardening.sh missed the stack protector's import:" "$hardened"
grep -qE 'PASS  imports [0-9]+ __\*_chk entries' <<<"$hardened" ||
    contract_fail "check_native_hardening.sh missed the FORTIFY imports:" "$hardened"
grep -q 'FAIL  imports no __stack_chk_fail' <<<"$bare" ||
    contract_fail "check_native_hardening.sh passed a library built without the stack protector:" "$bare"
grep -q 'FAIL  imports no __\*_chk entry' <<<"$bare" ||
    contract_fail "check_native_hardening.sh passed a library built without _FORTIFY_SOURCE:" "$bare"

contract_pass "check_native_hardening.sh passes a library with the stack protector and FORTIFY and fails one without."
