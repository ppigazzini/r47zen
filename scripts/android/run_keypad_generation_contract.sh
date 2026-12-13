#!/bin/bash

# Build and run the host keypad-snapshot generation contract test on Linux.
# No emulator or device is required: it links hal/lcd.c alone on the host and
# holds six of its contracts, each a section of
# scripts/android/keypad_generation_contract_test.c: a screen refresh
# (LCD_write_line) marks the keypad dirty, which the Android display loop relies
# on to re-read dynamic softkeys such as the EQN editor; bitblt24's fill semantics
# are upstream's; lcd_buffer has the upstream simulator HALs' polarity; a packed
# row is flagged only when its pixels change, and the snapshot take copies every
# row and refuses while its lock is held; a dark pixel lands where
# PackedLcdRaster decodes it; and fills and clears reach the softkey capture.
# linux-ci.yml runs it as a step of its own, since it needs the staged tree.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
# shellcheck source=scripts/lib/common.sh
source "$SCRIPT_DIR/../lib/common.sh"
TRACKED_CPP_DIR="$PROJECT_ROOT/android/app/src/main/cpp/r47zen"
STAGED_CPP_DIR="$(r47_staged_cpp_dir)"
BUILD_DIR="$PROJECT_ROOT/android/build/keypad-generation-contract"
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
output="$BUILD_DIR/keypad-generation-contract"

"$CC_BIN" "${CORE_FLAGS[@]}" -O0 -g -pthread -DHOST_TOOL_BUILD \
    "$SCRIPT_DIR/keypad_generation_contract_test.c" \
    "$TRACKED_CPP_DIR/hal/lcd.c" \
    -lm \
    -o "$output"

echo "--- Running host keypad-snapshot generation contract test ---"
"$output"
