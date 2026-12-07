#!/bin/bash

# Build and run the main-key parity contract on the host: in a set of calculator
# states, compare the keypad scene's main-key labels with what upstream's GTK
# simulator shows, through upstream's own caption code, which
# extract_gtk_captions.py copies out of src/c47-gtk/gtkGui.c unchanged. See
# scripts/keypad-fixtures/main_key_parity.c for the classes it counts and the
# unexplained differences it fails on. It builds as the keypad fixture exporter
# does, with the staged native tree of a full build; no emulator or device.
#
# Usage: run_main_key_parity_contract.sh
# Writes every label's class to $BUILD_DIR/main-key-parity.tsv.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
# shellcheck source=scripts/lib/common.sh
source "$SCRIPT_DIR/../lib/common.sh"
# shellcheck source=scripts/keypad-fixtures/keypad_host_build.sh
source "$PROJECT_ROOT/scripts/keypad-fixtures/keypad_host_build.sh"
STAGED_CPP_DIR="$(r47_staged_cpp_dir)"
BUILD_DIR="${R47_MAIN_KEY_PARITY_BUILD_DIR:-$PROJECT_ROOT/android/build/main-key-parity-contract}"
GTK_GUI="$PROJECT_ROOT/src/c47-gtk/gtkGui.c"

if [ ! -f "$STAGED_CPP_DIR/c47/defines.h" ] || [ ! -f "$GTK_GUI" ]; then
    echo "ERROR: Missing staged native inputs at $STAGED_CPP_DIR or $GTK_GUI." >&2
    echo "Sync upstream, then run ./scripts/android/build_android.sh first." >&2
    exit 1
fi

rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR"
python3 -I "$PROJECT_ROOT/scripts/keypad-fixtures/extract_gtk_captions.py" \
    "$GTK_GUI" "$BUILD_DIR/gtk_captions.c"

# The core's requests for a view, which the app's HAL leaves empty; the lane
# draws the last one (main_key_parity.c).
keypad_host_build "$BUILD_DIR" "$PROJECT_ROOT/scripts/keypad-fixtures/main_key_parity.c" \
    "$BUILD_DIR/main-key-parity" \
    -Wl,--wrap=calcModeNormalGui -Wl,--wrap=calcModeAimGui -Wl,--wrap=calcModeTamGui

echo "--- Running the main-key parity contract ---"
mkdir -p "$BUILD_DIR/runtime"
TMPDIR="$BUILD_DIR/runtime" "$BUILD_DIR/main-key-parity" --tsv "$BUILD_DIR/main-key-parity.tsv"
