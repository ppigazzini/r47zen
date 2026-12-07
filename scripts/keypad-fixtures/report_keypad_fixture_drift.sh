#!/bin/bash
# Report how the keypad scenes the core exports today differ from the tracked ones the
# JVM tests read. The tracked scenes name the upstream commit they came from, and this
# repo tracks upstream HEAD, so drift from an upstream move is expected: it is reported
# and the run passes. Drift with the same upstream commit on both sides came from this
# repo, a change to the glue left without its re-export, and fails the run, as do an
# export that fails and a scene it cannot read. Upstream moves most days, so that
# check holds only until upstream next moves after a re-export.
# report_keypad_fixture_drift.py, beside this script, compares the scenes.
# test_keypad_snapshot_wire_contract.py holds the scene's shape and runs that
# comparison on seeded copies.
#
# When a scene drifts, re-export with export_upstream_keypad_fixtures.sh, then re-derive
# the goldens that read the fixtures (android/docs/dev/tests-and-contracts.md, "Python Contract
# Suite"), each move root-caused, and run the JVM tests on the new scenes.
#
# Usage: report_keypad_fixture_drift.sh [<exported dir>]
# With no directory it exports to android/build/keypad-fixtures-export, which needs
# what the exporter needs, and logs the exporter to keypad-fixtures-export.log beside
# it; with one it compares that directory.
set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
TRACKED_DIR="$PROJECT_ROOT/android/app/src/test/resources/keypad-fixtures"

if [ "$#" -gt 0 ]; then
    EXPORTED_DIR="$1"
else
    EXPORTED_DIR="$PROJECT_ROOT/android/build/keypad-fixtures-export"
    log="$EXPORTED_DIR.log"
    rm -rf "$EXPORTED_DIR"
    mkdir -p "$(dirname "$EXPORTED_DIR")"
    if ! bash "$SCRIPT_DIR/export_upstream_keypad_fixtures.sh" --output-dir "$EXPORTED_DIR" >"$log" 2>&1; then
        # Its errors, not the core's hundreds of warnings, or else its last lines.
        grep -E 'error|ERROR|undefined reference' "$log" | tail -n 20 >&2 || tail -n 40 "$log" >&2
        echo "FAIL: the keypad fixture export failed; the full log is $log"
        exit 1
    fi
fi

python3 -I "$SCRIPT_DIR/report_keypad_fixture_drift.py" "$TRACKED_DIR" "$EXPORTED_DIR"
