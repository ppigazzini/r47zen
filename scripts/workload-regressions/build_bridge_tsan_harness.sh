#!/bin/bash
# Build and run the JNI-bridge concurrency harness under ThreadSanitizer.
#
# ThreadSanitizer is the hard gate for repo-owned synchronization: a data race
# or lock-order inversion in the Android bridge (android/app/src/main/cpp/r47zen)
# aborts the run. The upstream-owned C47 core runs only on the calculator thread
# and no lock serializes it, so a race on core state fails the run too. The
# checked-in suppression file is scoped to upstream paths, the way the
# AddressSanitizer/UndefinedBehaviorSanitizer lane defers un-ownable upstream
# undefined behavior, and holds no active entry;
# scripts/android/run_bridge_tsan_lane_contract.sh keeps halt_on_error=1 and
# admits only a suppression that names a staged upstream path. The harness
# itself (bridge_tsan_harness.c) races the live
# input/refresh producer path against the UI read path so a missing acquire on a
# generation counter, a torn read across a trylock fast path, or a lock-order
# inversion between the two display mutexes fails the run. It proves only the
# paths it drives: a new native that reads core state from another thread stays
# unseen until the harness calls it. R47_TSAN_HARNESS_ITERS bounds the run, and
# linux-ci.yml's host-workload-regressions runs it.
set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
# shellcheck source=scripts/lib/common.sh
source "$SCRIPT_DIR/../lib/common.sh"
STAGED_CPP_DIR="$(r47_staged_cpp_dir)"
TRACKED_CPP_DIR="$PROJECT_ROOT/android/app/src/main/cpp"
BUILD_DIR="$PROJECT_ROOT/android/build/bridge-tsan-harness"
SUPPRESSIONS_FILE="$SCRIPT_DIR/bridge_tsan_suppressions.txt"
CC_BIN="${CC:-cc}"
mkdir -p "$BUILD_DIR"

if [ ! -f "$STAGED_CPP_DIR/c47/defines.h" ]; then
    echo "ERROR: Missing staged native inputs at $STAGED_CPP_DIR." >&2
    echo "Run ./scripts/android/build_android.sh or scripts/android/stage_native_sources.sh first." >&2
    exit 1
fi

JDK_HOME="$(resolve_jdk_home)"

# The app's compile flags and C files, read from its CMakeLists.txt, and GMP.
gmp_prefix="$(r47_host_gmp "$CC_BIN")"
host_flags="$(r47_host_core_flags "$TRACKED_CPP_DIR" "$STAGED_CPP_DIR" "$JDK_HOME" "$gmp_prefix")"
mapfile -t CORE_FLAGS <<<"$host_flags"
host_sources="$(r47_host_core_sources "$TRACKED_CPP_DIR" "$STAGED_CPP_DIR")"
mapfile -t CORE_SOURCES <<<"$host_sources"

# ThreadSanitizer instruments the bridge and the staged core, so cross-thread
# accesses are tracked; GMP is not instrumented, and only the calculator thread
# calls it. Built at -O1 -g with frame
# pointers for readable race reports; the bridge's own locks serialize the core,
# so the core's single-threaded UB (handled by the ASan/UBSan lane) is not
# exercised here.
r47_compile_objects "$BUILD_DIR/objects" "$CC_BIN" "${CORE_FLAGS[@]}" -O1 -g -pthread \
    -fsanitize=thread \
    -fno-omit-frame-pointer \
    -DHOST_TOOL_BUILD \
    -- \
    "$SCRIPT_DIR/bridge_tsan_harness.c" \
    "${CORE_SOURCES[@]}"
"$CC_BIN" -pthread \
    -fsanitize=thread \
    "$BUILD_DIR/objects"/*.o \
    "$gmp_prefix/lib/libgmp.a" \
    -lm \
    -o "$BUILD_DIR/bridge-tsan-harness"

echo "Built: $BUILD_DIR/bridge-tsan-harness"
echo "Running under ThreadSanitizer..."

# halt_on_error=1 makes the first repo-owned race abort the run (the hard gate).
# A suppression file scoped to upstream-owned paths keeps un-ownable core races
# (if any surface) from going permanently red, matching the UBSan precedent. The
# file is optional: absent it, every race is a hard failure.
TSAN_OPTS="halt_on_error=1:exitcode=66:second_deadlock_stack=1"
if [ -f "$SUPPRESSIONS_FILE" ]; then
    TSAN_OPTS="$TSAN_OPTS:suppressions=$SUPPRESSIONS_FILE"
fi

# ThreadSanitizer maps a fixed shadow region and aborts with "unexpected memory
# mapping" when the loader places the binary at a high-entropy ASLR address
# (common on recent kernels). Disable per-process randomization with setarch -R
# when it is available and effective; otherwise run directly and let the rare
# mapping abort surface rather than masking it.
RUNNER=()
if command -v setarch >/dev/null 2>&1 && setarch -R true >/dev/null 2>&1; then
    RUNNER=(setarch -R)
fi

TSAN_OPTIONS="$TSAN_OPTS" "${RUNNER[@]}" "$BUILD_DIR/bridge-tsan-harness"
echo "ThreadSanitizer harness passed: no repo-owned data races."
