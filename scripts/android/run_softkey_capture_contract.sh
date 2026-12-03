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
STAGED_CPP_DIR="${R47_ANDROID_STAGED_CPP_DIR:-$PROJECT_ROOT/android/.staged-native/cpp}"
BUILD_DIR="${R47_SOFTKEY_CAPTURE_BUILD_DIR:-$PROJECT_ROOT/android/build/softkey-capture-contract}"
CC_BIN="${CC:-cc}"

if [ ! -f "$STAGED_CPP_DIR/c47/defines.h" ]; then
    echo "ERROR: Missing staged native inputs at $STAGED_CPP_DIR." >&2
    echo "Run ./scripts/android/build_android.sh or scripts/android/stage_native_sources.sh first." >&2
    exit 1
fi

jdk_home="$(resolve_jdk_home)"

mkdir -p "$BUILD_DIR"
output="$BUILD_DIR/softkey-capture-contract"
flags=(-std=gnu17 -O1 -g -pthread
    "-fsanitize=address,undefined" -fno-sanitize=alignment -fno-sanitize-recover=undefined
    -fno-omit-frame-pointer
    -DANDROID_BUILD -DHOST_TOOL_BUILD -DPC_BUILD -DLINUX -DOS64BIT -DCALCMODEL=USER_R47
    -DR47_SOFTKEY_CAPTURE_REQUIRED
    -I"$jdk_home/include"
    -I"$jdk_home/include/linux"
    -I"$TRACKED_CPP_DIR/stubs"
    -I"$STAGED_CPP_DIR/c47"
    -I"$STAGED_CPP_DIR/c47/core"
    -I"$STAGED_CPP_DIR/c47/hal"
    -I"$STAGED_CPP_DIR/c47/ui"
    -I"$STAGED_CPP_DIR/decNumberICU"
    -I"$STAGED_CPP_DIR/generated"
    -I"$TRACKED_CPP_DIR"
    -I"$STAGED_CPP_DIR/gmp"
    -include "$TRACKED_CPP_DIR/android_mocks.h")

"$CC_BIN" "${flags[@]}" -Wall -Wextra -Werror -c "$TRACKED_CPP_DIR/softkey_capture.c" \
    -o "$BUILD_DIR/softkey_capture.o"
"$CC_BIN" "${flags[@]}" "$SCRIPT_DIR/softkey_capture_contract_test.c" \
    "$BUILD_DIR/softkey_capture.o" -lm -o "$output"

echo "--- Running the softkey capture contract test ---"
"$output"
