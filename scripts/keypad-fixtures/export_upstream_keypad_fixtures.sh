#!/bin/bash
# Export the keypad scenes the JVM tests read: build keypad_fixture_exporter.c on the
# host with the staged core and the glue, then write each scene and a manifest.json that
# names the upstream commit. It needs the staged tree of a full build, and a JDK for
# jni.h.
#
# Usage: export_upstream_keypad_fixtures.sh [--output-dir <dir>]
# The default directory is the tracked test resources;
# report_keypad_fixture_drift.sh exports to a directory of its own.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
# shellcheck source=scripts/lib/common.sh
source "$SCRIPT_DIR/../lib/common.sh"
# shellcheck source=scripts/keypad-fixtures/keypad_host_build.sh
source "$SCRIPT_DIR/keypad_host_build.sh"
STAGED_CPP_DIR="$(r47_staged_cpp_dir)"
BUILD_DIR="$PROJECT_ROOT/android/build/keypad-fixtures-host"
OUTPUT_DIR="$PROJECT_ROOT/android/app/src/test/resources/keypad-fixtures"

while [ "$#" -gt 0 ]; do
    case "$1" in
        --output-dir)
            [ "$#" -gt 1 ] || {
                echo "ERROR: --output-dir needs a directory." >&2
                exit 2
            }
            OUTPUT_DIR="$2"
            shift 2
            ;;
        *)
            echo "usage: $0 [--output-dir <dir>]" >&2
            exit 2
            ;;
    esac
done

resolve_upstream_commit() {
    if [[ -n "${UPSTREAM_COMMIT:-}" ]]; then
        printf '%s\n' "$UPSTREAM_COMMIT"
        return 0
    fi

    if [[ -f "$PROJECT_ROOT/upstream.lock" ]]; then
        local lock_commit
        lock_commit="$(grep -E '^upstream_commit=' "$PROJECT_ROOT/upstream.lock" | head -n 1 | cut -d= -f2- || true)"
        if [[ -n "$lock_commit" ]]; then
            printf '%s\n' "$lock_commit"
            return 0
        fi
    fi

    # Local and empty, so only the resolve below can set it.
    local resolved_shell R47_RESOLVED_UPSTREAM_COMMIT=""
    resolved_shell="$(cd "$PROJECT_ROOT" && ./scripts/upstream-sync/upstream.sh resolve --format shell)"
    eval "$resolved_shell"
    if [[ -z "$R47_RESOLVED_UPSTREAM_COMMIT" ]]; then
        echo "ERROR: Failed to resolve the authoritative upstream commit" >&2
        exit 1
    fi
    printf '%s\n' "$R47_RESOLVED_UPSTREAM_COMMIT"
}

UPSTREAM_COMMIT_VALUE="$(resolve_upstream_commit)"
# The manifest names the core the staged tree was built from, or the fixtures lie.
STAGED_CORE="$(sed -n 's/^R47_STAGED_CORE_VERSION=//p' "$STAGED_CPP_DIR/STAGED-INPUTS.properties" 2>/dev/null || true)"
if [ -z "$STAGED_CORE" ] || [[ "$UPSTREAM_COMMIT_VALUE" != "$STAGED_CORE"* ]]; then
    echo "ERROR: upstream $UPSTREAM_COMMIT_VALUE is not the staged core (${STAGED_CORE:-none}): stage it again." >&2
    exit 1
fi

rm -rf "$BUILD_DIR"
mkdir -p "$OUTPUT_DIR"
keypad_host_build "$BUILD_DIR" "$SCRIPT_DIR/keypad_fixture_exporter.c" \
    "$BUILD_DIR/r47-keypad-fixture-exporter"

"$BUILD_DIR/r47-keypad-fixture-exporter" \
    --output-dir "$OUTPUT_DIR" \
    --upstream-commit "$UPSTREAM_COMMIT_VALUE"
