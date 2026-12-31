#!/bin/bash
# Build and run the clipboard register-dump overflow harness under AddressSanitizer
# and UndefinedBehaviorSanitizer.
set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
# shellcheck source=scripts/lib/common.sh
source "$SCRIPT_DIR/../lib/common.sh"
STAGED_CPP_DIR="$(r47_staged_cpp_dir)"
TRACKED_CPP_DIR="$PROJECT_ROOT/android/app/src/main/cpp"
BUILD_DIR="$PROJECT_ROOT/android/build/clipboard-overflow-harness"
CC_BIN="${CC:-cc}"
mkdir -p "$BUILD_DIR"

JDK_HOME="$(resolve_jdk_home)"

# The app's compile flags and C files, read from its CMakeLists.txt, and GMP.
gmp_prefix="$(r47_host_gmp "$CC_BIN")"
host_flags="$(r47_host_core_flags "$TRACKED_CPP_DIR" "$STAGED_CPP_DIR" "$JDK_HOME" "$gmp_prefix")"
mapfile -t CORE_FLAGS <<<"$host_flags"
host_sources="$(r47_host_core_sources "$TRACKED_CPP_DIR" "$STAGED_CPP_DIR")"
mapfile -t CORE_SOURCES <<<"$host_sources"

# AddressSanitizer is the hard gate: any memory error aborts the run (ASan halts
# by default and ASAN_OPTIONS below makes it explicit), so a use-after-free,
# overflow, or bad free fails the harness. UndefinedBehaviorSanitizer runs
# alongside in recoverable report mode (no -fno-sanitize-recover; halt_on_error=0
# below): the upstream-owned C47 core trips portable-but-UB constructs that this
# repo cannot fix in src/ (negative left shifts in screen.c, byte-offset casts to
# aligned structs in manage.c), so UBSan surfaces every finding for triage
# without turning the lane red on un-ownable upstream UB. The alignment check is
# dropped outright because the core's single RAM blob casts unaligned offsets to
# programList_t on every program scan, which is pure host-layout noise.
# make_state_fixture.sh builds its driver from this script's text: it swaps the
# quoted harness path, drops the two -fsanitize flags where they stand side by
# side and each -Wl,--wrap= flag, and cuts from the "Built:" line on.
r47_compile_objects "$BUILD_DIR/objects" "$CC_BIN" "${CORE_FLAGS[@]}" -O1 -g -pthread \
    -fsanitize=address,undefined -fno-sanitize=alignment \
    -fno-omit-frame-pointer \
    -DHOST_TOOL_BUILD \
    -DR47_UPSTREAM_RES_DIR="\"$PROJECT_ROOT/res\"" \
    -- \
    "$SCRIPT_DIR/clipboard_overflow_harness.c" \
    "${CORE_SOURCES[@]}"
"$CC_BIN" -pthread \
    -fsanitize=address,undefined -fno-sanitize=alignment \
    "$BUILD_DIR/objects"/*.o \
    "$gmp_prefix/lib/libgmp.a" \
    -Wl,--wrap=r47_upcall_set_clipboard \
    -Wl,--wrap=sendByteIR \
    -lm \
    -o "$BUILD_DIR/clipboard-overflow-harness"

echo "Built: $BUILD_DIR/clipboard-overflow-harness"
echo "Running under ASan/UBSan..."
ASAN_OPTIONS="abort_on_error=1:halt_on_error=1" \
    UBSAN_OPTIONS="print_stacktrace=1:halt_on_error=0" \
    "$BUILD_DIR/clipboard-overflow-harness"
