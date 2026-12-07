#!/bin/bash

# JVM unit-test coverage gate. Reads the Kover release
# XML report and fails if overall line coverage drops below the floor, or if the
# hardened live program-stop routing seam loses full line coverage.
#
# This parses the report Kover already publishes rather than using Kover's
# `verify` DSL: when this gate was written, under AGP 9.2, the per-Android-variant
# `verify` bounds did not enforce here (a 100 % floor still passed), so a
# self-contained, testable gate over the same deterministic XML is used instead.
#
# The total-line threshold is a maintainer-ratcheted FLOOR, not an auto-ratchet:
# it is sourced from R47_DEFAULT_COVERAGE_MIN_TOTAL_LINE_PERCENT in
# android/r47-defaults.properties, set just below the current measurement so a
# regression fails the gate. The report counts the activities, MainActivity
# included, which mostly only instrumented tests drive, so the number is lower
# than a filter on them would show. Bump the default up when coverage rises
# durably. The seam rule separately locks the routing-policy classes at 100 %.
#
# R47_COVERAGE_REPORT_XML and R47_COVERAGE_MIN_TOTAL_LINE_PERCENT replace the
# report and the floor, so run_test_integrity_contract.sh can feed it fixture
# reports.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
ANDROID_DIR="$PROJECT_ROOT/android"
DEFAULTS_PATH="$ANDROID_DIR/r47-defaults.properties"
REPORT_XML="${R47_COVERAGE_REPORT_XML:-$ANDROID_DIR/app/build/reports/kover/reportRelease.xml}"
# Read the ratchet floor from the defaults file. Do not swallow a missing file
# into a hardcoded fallback: a defaults-path rename would silently lower the gate
# and re-bless a real regression, so fail closed if the file or key is absent.
if [[ ! -f "$DEFAULTS_PATH" ]]; then
    echo "coverage gate: defaults file not found: $DEFAULTS_PATH" >&2
    exit 1
fi
DEFAULT_MIN_TOTAL_LINE_PERCENT="$(sed -n 's/^R47_DEFAULT_COVERAGE_MIN_TOTAL_LINE_PERCENT=//p' "$DEFAULTS_PATH" | head -1)"
if [[ -z "$DEFAULT_MIN_TOTAL_LINE_PERCENT" ]]; then
    echo "coverage gate: R47_DEFAULT_COVERAGE_MIN_TOTAL_LINE_PERCENT missing from $DEFAULTS_PATH" >&2
    exit 1
fi
MIN_TOTAL_LINE_PERCENT="${R47_COVERAGE_MIN_TOTAL_LINE_PERCENT:-$DEFAULT_MIN_TOTAL_LINE_PERCENT}"
SEAM_CLASSES=(
    "io/github/ppigazzini/r47zen/core/model/GraphGestureFlusher"
    "io/github/ppigazzini/r47zen/NativeFileRequestGate"
)

fail() {
    echo "ERROR: $*" >&2
    exit 1
}

command -v python3 >/dev/null 2>&1 || fail "python3 is required"

# A missing report is a gate that could not run: exit 2. Building one here would
# grade a report with other properties than the lane that runs the tests.
if [[ ! -f "$REPORT_XML" ]]; then
    echo "coverage gate: $REPORT_XML not found; run :app:testReleaseUnitTest :app:koverXmlReportRelease first" >&2
    exit 2
fi

seam_args=()
for seam in "${SEAM_CLASSES[@]}"; do
    seam_args+=(--seam "$seam")
done
python3 -I "$SCRIPT_DIR/check_kover_coverage.py" --report "$REPORT_XML" \
    --min-total "$MIN_TOTAL_LINE_PERCENT" "${seam_args[@]}"
