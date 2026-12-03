#!/bin/bash

# Build and run the softkey parity contract on the host: for every softmenu,
# page, and softkey row, in a set of calculator states, compare the keypad
# scene's softkeys and the softkey capture with what upstream's own softkey
# code draws on the LCD, and press each softkey to see whether it acts. See
# scripts/keypad-fixtures/softkey_parity.c for the classes it enforces and the
# ones it measures. It builds as the keypad fixture exporter does, with the
# staged native tree of a full build; no emulator or device.
#
# A run over every state also holds LABELS, every distinct softkey label
# upstream draws, which the JVM tests read, to what upstream draws today, and
# fails when it is stale; --write-labels rewrites it instead.
#
# Usage: run_softkey_parity_contract.sh [--write-labels] [--state <name>]

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
# shellcheck source=scripts/lib/common.sh
source "$SCRIPT_DIR/../lib/common.sh"
# shellcheck source=scripts/keypad-fixtures/keypad_host_build.sh
source "$PROJECT_ROOT/scripts/keypad-fixtures/keypad_host_build.sh"
STAGED_CPP_DIR="$PROJECT_ROOT/android/.staged-native/cpp"
BUILD_DIR="${R47_SOFTKEY_PARITY_BUILD_DIR:-$PROJECT_ROOT/android/build/softkey-parity-contract}"
LABELS="$PROJECT_ROOT/android/app/src/test/resources/softkey-labels/upstream-labels.txt"

write_labels=false
one_state=false
args=()
for arg in "$@"; do
    case "$arg" in
        --write-labels) write_labels=true ;;
        --state)
            one_state=true
            args+=("$arg")
            ;;
        *) args+=("$arg") ;;
    esac
done

if [ ! -f "$STAGED_CPP_DIR/c47/defines.h" ]; then
    echo "ERROR: Missing staged native inputs at $STAGED_CPP_DIR." >&2
    echo "Run ./scripts/android/build_android.sh or scripts/android/stage_native_sources.sh first." >&2
    exit 1
fi

# The functions whose calls from the core the contract records, and the softkey
# capture's renamed calls (softkey_capture_redirect.h), which it watches to
# tell the writes that went through the capture from those that went around
# it; each wrapper in softkey_parity.c calls the real one.
WRAPPED=(
    showString showStringEnhanced
    RB_UNCHECKED RB_CHECKED CB_UNCHECKED CB_CHECKED MB_MACRO MB_MACRO_CHECKED
    bitblt24 lcd_fill_rect plotline1 runFunction showEquation
    r47_capture_showString r47_capture_showStringEnhanced
    r47_capture_RB_UNCHECKED r47_capture_RB_CHECKED
    r47_capture_CB_UNCHECKED r47_capture_CB_CHECKED
    r47_capture_MB_MACRO r47_capture_MB_MACRO_CHECKED
    r47_capture_plotline1 r47_capture_bitblt24 r47_capture_lcd_fill_rect
    showSoftmenuCurrentPart
)
link_flags=()
for symbol in "${WRAPPED[@]}"; do
    link_flags+=("-Wl,--wrap=$symbol")
done

rm -rf "$BUILD_DIR"
keypad_host_build "$BUILD_DIR" "$PROJECT_ROOT/scripts/keypad-fixtures/softkey_parity.c" \
    "$BUILD_DIR/softkey-parity" "${link_flags[@]}"

echo "--- Running the softkey parity contract ---"
mkdir -p "$BUILD_DIR/runtime"
TMPDIR="$BUILD_DIR/runtime" "$BUILD_DIR/softkey-parity" --tsv "$BUILD_DIR/softkey-parity.tsv" "${args[@]}"

if [ "$one_state" = true ]; then
    exit 0
fi
# The upstream column of the TSV, the seventh, without its header; LC_ALL=C
# sorts by byte, so the order does not hang on the locale.
fresh="$BUILD_DIR/upstream-labels.txt"
tail -n +2 "$BUILD_DIR/softkey-parity.tsv" | cut -f7 | grep -v '^$' | LC_ALL=C sort -u >"$fresh"
if [ "$write_labels" = true ]; then
    mkdir -p "$(dirname "$LABELS")"
    cp "$fresh" "$LABELS"
    echo "Wrote $(wc -l <"$LABELS") labels to $LABELS."
elif ! cmp -s "$fresh" "$LABELS"; then
    diff -u "$LABELS" "$fresh" | head -40 >&2 || true
    echo "FAILED: $LABELS is not what upstream draws today; check the" >&2
    echo "difference, then rerun with --write-labels and commit it." >&2
    exit 1
else
    echo "OK: $LABELS holds the $(wc -l <"$LABELS") labels upstream draws."
fi
