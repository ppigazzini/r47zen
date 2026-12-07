#!/bin/bash
# Refuse a native library built for users that defines a test seam.
#
# The program-load test bridge, jni_program_load_test.c, and the seams the host
# harnesses drive compile only into an instrumentation or a host-tool build.
# check_shipped_symbols.sh reads what a packaged library exports; this reads
# every symbol of the library before it is stripped, local ones too, so a seam
# compiled into a production file shows here even when nothing exports it. The
# seams are:
# - the bridge's names: Java_..._ProgramLoadTestBridge_* and r47_test_bridge_*;
# - every r47_ function a glue header declares only for a host tool or the
#   bridge, in a block that opens with `#if defined(HOST_TOOL_BUILD)`,
#   `#if defined(R47_TEST_BRIDGE)`, or both joined by ||.
# A library with no symbol table, or headers that name no seam, fail too: a
# check that compared nothing would pass.
#
# Usage: check_native_test_seams.sh <unstripped library.so>
#   NM names the nm to use (llvm-nm or GNU nm); default nm.
#   R47_GLUE_DIR moves the glue tree it reads the seams from, so
#   run_native_test_seams_contract.sh can feed it one with none.
set -euo pipefail
if [[ "$#" -ne 1 ]]; then
    echo "usage: $0 <unstripped library.so>" >&2
    exit 2
fi
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
GLUE_DIR="${R47_GLUE_DIR:-$SCRIPT_DIR/../../android/app/src/main/cpp/r47zen}"

mapfile -t headers < <(find "$GLUE_DIR" -name '*.h' | LC_ALL=C sort)
host_seams="$(awk '
    /^#if defined\(HOST_TOOL_BUILD\)( \|\| defined\(R47_TEST_BRIDGE\))?$/ || /^#if defined\(R47_TEST_BRIDGE\)$/ { seam = 1; next }
    /^#(endif|else|elif)/ { seam = 0 }
    seam
' "${headers[@]}" | grep -oE '\br47_[A-Za-z0-9_]+[[:space:]]*\(' | tr -d '( ' | LC_ALL=C sort -u || true)"
[[ -n "$host_seams" ]] || {
    echo "no glue header under $GLUE_DIR declares a host-tool or bridge seam, so nothing was checked." >&2
    exit 1
}

# Defined symbols only; an LTO-promoted local carries a .llvm.<hash> suffix.
symbols="$("${NM:-nm}" --defined-only "$1" 2>/dev/null | awk 'NF >= 3 { name = $3; sub(/\.llvm\..*/, "", name); print name }')" || true
[[ -n "$symbols" ]] || {
    echo "$1 has no symbol table to read: check the library before it is stripped." >&2
    exit 1
}

found="$(awk -v seams="$host_seams" '
    BEGIN { n = split(seams, list, "\n"); for (i = 1; i <= n; i++) seam[list[i]] = 1 }
    $0 in seam || /ProgramLoadTestBridge/ || /^r47_test_bridge/ { print }
' <<<"$symbols" | LC_ALL=C sort -u)"
if [[ -n "$found" ]]; then
    echo "$1 defines test seams a library built for users must not hold:" >&2
    while IFS= read -r name; do echo "  $name"; done <<<"$found" >&2
    exit 1
fi
echo "OK: $1 defines none of the bridge's names or the $(grep -c . <<<"$host_seams") host seams the glue headers declare ($(grep -c . <<<"$symbols") symbols read)."
