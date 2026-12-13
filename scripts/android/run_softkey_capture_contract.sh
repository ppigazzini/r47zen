#!/bin/bash

# Build and run the host unit test of the softkey capture
# (android/app/src/main/cpp/r47zen/softkey_capture.c) on Linux, under
# AddressSanitizer and UndefinedBehaviorSanitizer: synthetic draw calls,
# including the overflows upstream's softkeys never make. The capture builds
# as the app builds it, with R47_SOFTKEY_CAPTURE_REQUIRED, and with -Werror on
# the glue's warnings. See scripts/android/softkey_capture_contract_test.c.
# No emulator or device; it needs the staged native inputs for upstream's
# headers.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
# shellcheck source=scripts/lib/common.sh
source "$SCRIPT_DIR/../lib/common.sh"
TRACKED_CPP_DIR="$PROJECT_ROOT/android/app/src/main/cpp/r47zen"
STAGED_CPP_DIR="$(r47_staged_cpp_dir)"
BUILD_DIR="$PROJECT_ROOT/android/build/softkey-capture-contract"
CC_BIN="${CC:-cc}"

if [ ! -f "$STAGED_CPP_DIR/c47/defines.h" ]; then
    echo "ERROR: Missing staged native inputs at $STAGED_CPP_DIR." >&2
    echo "Run ./scripts/android/build_android.sh or scripts/android/stage_native_sources.sh first." >&2
    exit 1
fi

jdk_home="$(resolve_jdk_home)"
# The app's compile flags, read from its CMakeLists.txt, and GMP's header,
# which the core's headers include.
gmp_prefix="$(r47_host_gmp "$CC_BIN")"
host_flags="$(r47_host_core_flags "$PROJECT_ROOT/android/app/src/main/cpp" "$STAGED_CPP_DIR" "$jdk_home" "$gmp_prefix")"
mapfile -t CORE_FLAGS <<<"$host_flags"

mkdir -p "$BUILD_DIR"
output="$BUILD_DIR/softkey-capture-contract"
flags=("${CORE_FLAGS[@]}" -O1 -g -pthread
    "-fsanitize=address,undefined" -fno-sanitize=alignment -fno-sanitize-recover=undefined
    -fno-omit-frame-pointer
    -DHOST_TOOL_BUILD -DR47_SOFTKEY_CAPTURE_REQUIRED)

"$CC_BIN" "${flags[@]}" -Wall -Wextra -Werror -c "$TRACKED_CPP_DIR/softkey_capture.c" \
    -o "$BUILD_DIR/softkey_capture.o"
"$CC_BIN" "${flags[@]}" "$SCRIPT_DIR/softkey_capture_contract_test.c" \
    "$BUILD_DIR/softkey_capture.o" -lm -o "$output"

echo "--- Running the softkey capture contract test ---"
"$output"
